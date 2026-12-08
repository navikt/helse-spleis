package no.nav.helse.spleis

import com.github.navikt.tbd_libs.naisful.naisApp
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.request.*
import io.ktor.server.routing.routing
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import no.nav.helse.serde.spleisJsonMapperBuilder
import no.nav.helse.spleis.config.ApplicationConfiguration
import no.nav.helse.spleis.config.AzureAdAppConfig
import no.nav.helse.spleis.dao.HendelseDao
import no.nav.helse.spleis.dao.PersonDao
import no.nav.helse.spleis.dao.SendtDao
import no.nav.helse.spleis.inntektsmeldinger.inntektsmeldingerApi
import no.nav.helse.spleis.maksdato.maksdatoApi
import no.nav.helse.spleis.medlemskap.medlemskapApi
import no.nav.helse.spleis.opptjening.opptjeningApi
import no.nav.helse.spleis.rest.personApi
import no.nav.helse.spleis.rettighetskategori.rettighetskategoriApi
import no.nav.helse.spleis.sykepengegrunnlag.sykepengegrunnlagApi
import no.nav.helse.spleis.tilgang.Personoppslag
import no.nav.helse.spleis.tilgang.personressurser
import no.nav.helse.spleis.refusjon.refusjonApi
import no.nav.helse.spleis.vilkarsgrunnlag.vilkarsgrunnlagApi
import no.nav.sykepenger.libs.ktor.openapi.configureOpenApi
import no.nav.sykepenger.libs.ktor.auth.AzureAdConfig
import no.nav.sykepenger.libs.ktor.auth.TilgangsgrupperTilTilganger
import org.slf4j.LoggerFactory
import tools.jackson.core.util.DefaultIndenter
import tools.jackson.core.util.DefaultPrettyPrinter
import javax.sql.DataSource

internal val nyObjectmapper
    get() =
        spleisJsonMapperBuilder()
            .defaultPrettyPrinter(
                DefaultPrettyPrinter().apply {
                    indentArraysWith(DefaultPrettyPrinter.FixedSpaceIndenter.instance())
                    indentObjectsWith(DefaultIndenter("  ", "\n"))
                },
            ).build()

internal val objectMapper = nyObjectmapper
internal val logg = LoggerFactory.getLogger("no.nav.helse.spleis.api.Application")

fun main() {
    Thread.setDefaultUncaughtExceptionHandler { thread, err ->
        logg.error("Uncaught exception in thread ${thread.name}: {}", err.message, err)
    }

    val meterRegistry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
    val config = ApplicationConfiguration(meterRegistry)
    val app =
        createApp(
            azureConfig = config.azureConfig,
            saksbehandlerAzureConfig = config.saksbehandlerAzureConfig,
            tilgangsgrupper = config.tilgangsgrupper,
            personoppslag = config.personoppslag,
            spekematClient = config.spekematClient,
            dataSourceProvider = { config.dataSource },
            meterRegistry = meterRegistry,
        )
    app.start(wait = true)
}

internal fun createApp(
    azureConfig: AzureAdAppConfig,
    saksbehandlerAzureConfig: AzureAdConfig,
    tilgangsgrupper: TilgangsgrupperTilTilganger,
    personoppslag: Personoppslag,
    spekematClient: Spekematoppslag,
    dataSourceProvider: () -> DataSource,
    meterRegistry: PrometheusMeterRegistry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT),
    port: Int = 8080,
) = naisApp(
    meterRegistry = meterRegistry,
    objectMapper = objectMapper,
    applicationLogger = logg,
    callLogger = LoggerFactory.getLogger("no.nav.helse.spleis.api.CallLogging"),
    timersConfig = { call, _ ->
        this
            .tag("azp_name", call.principal<JWTPrincipal>()?.get("azp_name") ?: "n/a")
            // https://github.com/linkerd/polixy/blob/main/DESIGN.md#l5d-client-id-client-id
            // eksempel: <APP>.<NAMESPACE>.serviceaccount.identity.linkerd.cluster.local
            .tag("konsument", call.request.header("L5d-Client-Id") ?: "n/a")
    },
    mdcEntries =
        mapOf(
            "azp_name" to { call: ApplicationCall -> call.principal<JWTPrincipal>()?.get("azp_name") },
            "konsument" to { call: ApplicationCall -> call.request.header("L5d-Client-Id") },
        ),
    port = port,
    applicationModule = {
        azureAdAppAuthentication(azureConfig, saksbehandlerAzureConfig, tilgangsgrupper)
        lagApplikasjonsmodul(
            spekematClient = spekematClient,
            dataSourceProvider = dataSourceProvider,
            meterRegistry = meterRegistry,
        )
        configureOpenApi(tittel = "spleis-api", versjon = "1")
        routing {
            val hendelseDao = HendelseDao(dataSourceProvider, meterRegistry)
            val personDao = PersonDao(dataSourceProvider, meterRegistry)
            personressurser(personoppslag) {
                inntektsmeldingerApi(hendelseDao)
                vilkarsgrunnlagApi(spekematClient, personDao, ApiMetrikker(meterRegistry, Ressurs.VILKARSGRUNNLAG))
                refusjonApi(personDao, ApiMetrikker(meterRegistry, Ressurs.REFUSJONER))
            }
        }
    },
)

internal fun Application.lagApplikasjonsmodul(
    spekematClient: Spekematoppslag,
    dataSourceProvider: () -> DataSource,
    meterRegistry: PrometheusMeterRegistry,
) {
    requestResponseTracing(LoggerFactory.getLogger("no.nav.helse.spleis.api.Tracing"), meterRegistry)

    val hendelseDao = HendelseDao(dataSourceProvider, meterRegistry)
    val personDao = PersonDao(dataSourceProvider, meterRegistry)
    val sendtDao = SendtDao(dataSourceProvider)

    val annenMetrikker = ApiMetrikker(meterRegistry, Ressurs.ANNEN)
    spannerApi(hendelseDao, personDao, sendtDao, annenMetrikker)
    personApi(
        spekematClient = spekematClient,
        hendelseDao = hendelseDao,
        personDao = personDao,
        metrikker = ApiMetrikker(meterRegistry, Ressurs.PERSON),
    )
    opptjeningApi(personDao, annenMetrikker)
    medlemskapApi(personDao, annenMetrikker)
    rettighetskategoriApi(personDao, annenMetrikker)
    sykepengegrunnlagApi(personDao, annenMetrikker)
    behandlingApi(personDao, annenMetrikker)
    maksdatoApi(personDao, annenMetrikker)
}
