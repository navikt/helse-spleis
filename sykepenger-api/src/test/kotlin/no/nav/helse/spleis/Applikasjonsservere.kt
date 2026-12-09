package no.nav.helse.spleis

import com.auth0.jwk.JwkProviderBuilder
import com.github.navikt.tbd_libs.signed_jwt_issuer_test.Issuer
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.jackson3.*
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import kotlinx.coroutines.*
import no.nav.helse.spleis.config.AzureAdAppConfig
import no.nav.helse.spleis.testhelpers.FakeSpekemat
import no.nav.helse.spleis.tilgang.FakeAuditlogger
import no.nav.helse.spleis.tilgang.FakePersonProvider
import no.nav.helse.spleis.tilgang.FakeTilgangskontroll
import no.nav.helse.spleis.tilgang.Personoppslag
import no.nav.helse.testdatabase.TestDataSource
import no.nav.sykepenger.libs.ktor.auth.AzureAdConfig
import no.nav.sykepenger.libs.ktor.auth.TilgangsgrupperTilTilganger
import org.junit.jupiter.api.Assertions
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

private class SuspendableIssuer {
    val issuer = Issuer("Microsoft AD", "spleis_azure_ad_app_id")

    suspend fun start(): Boolean =
        suspendCoroutine { continuation ->
            issuer.start()
            retry {
                if (issuer.startet()) {
                    true
                } else {
                    error("Issuer ${issuer.navn} ble aldri klar!!")
                }
            }
            continuation.resume(true) // returnerer true bare for å ha en verdi
        }

    suspend fun stop() =
        suspendCoroutine {
            issuer.stop()
            it.resume(true) // returnerer true bare for å ha en verdi
        }
}

internal const val GRUPPE_UTEN_POPULASJONSKONTROLL = "gruppe-uten-populasjonskontroll"

internal const val LESEGRUPPE = "lesegruppe"

/** Maskintoken fra Entra ID har alltid `idtyp=app`. */
internal fun Issuer.apptoken() = accessToken { withClaim("idtyp", "app") }

internal fun Issuer.saksbehandlertoken(grupper: List<String> = listOf(LESEGRUPPE)) =
    accessToken {
        withClaim("NAVident", "Z999999")
        withClaim("oid", UUID.randomUUID().toString())
        withClaim("groups", grupper)
    }

internal class Applikasjonsservere {
    private val suspendableIssuer = SuspendableIssuer()
    private val azureConfig =
        AzureAdAppConfig(
            clientId = "spleis_azure_ad_app_id",
            issuer = suspendableIssuer.issuer.navn,
            jwkProvider = JwkProviderBuilder(suspendableIssuer.issuer.jwksUri().toURL()).build(),
            grupperUtenPopulasjonskontroll = setOf(GRUPPE_UTEN_POPULASJONSKONTROLL),
        )
    private val appserver by lazy { Applikasjonserver(azureConfig, suspendableIssuer.issuer) }

    init {
        runBlocking(Dispatchers.IO) {
            suspendableIssuer.start()
        }
    }

    fun kjørTest(
        testdata: (TestDataSource) -> Unit,
        testblokk: suspend BlackboxTestContext.() -> Unit,
    ) {
        appserver.kjørTest(testdata, testblokk)
    }

    fun ryddOpp() {
        runBlocking(Dispatchers.IO) {
            listOf(
                async { appserver.stopp() },
                async { suspendableIssuer.stop() },
            ).awaitAll()
        }
    }

    internal class Applikasjonserver(
        azureConfig: AzureAdAppConfig,
        issuer: Issuer,
    ) {
        private lateinit var testDataSource: TestDataSource
        private val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
        private val spekemat = FakeSpekemat()
        private val personProvider = FakePersonProvider()
        private val tilgangskontroll = FakeTilgangskontroll()
        private val auditlogger = FakeAuditlogger()
        private val app =
            createApp(
                azureConfig = azureConfig,
                saksbehandlerAzureConfig =
                    AzureAdConfig(
                        clientId = "spleis_azure_ad_app_id",
                        issuerUrl = issuer.navn,
                        jwkProviderUri = issuer.jwksUri().toString(),
                    ),
                tilgangsgrupper =
                    TilgangsgrupperTilTilganger(
                        tilgangLesGruppeIder = setOf(LESEGRUPPE),
                        tilgangSkrivGruppeIder = emptySet(),
                    ),
                personoppslag = Personoppslag(personProvider, tilgangskontroll, auditlogger),
                spekematClient = spekemat,
                dataSourceProvider = { testDataSource.ds },
                meterRegistry = registry,
                port = 0,
            )

        private val testContext by lazy {
            app.start(wait = false)
            val port =
                runBlocking {
                    app.engine
                        .resolvedConnectors()
                        .first()
                        .port
                }
            BlackboxTestContext(lagHttpklient(port), issuer, tilgangskontroll, auditlogger, personProvider, spekemat, registry)
        }

        fun kjørTest(
            testdata: (TestDataSource) -> Unit = {},
            testblokk: suspend BlackboxTestContext.() -> Unit,
        ) {
            testDataSource = databaseContainer.nyTilkobling()
            startOpp(testdata)
            runBlocking {
                testblokk(testContext)
            }
        }

        private fun startOpp(testdata: (TestDataSource) -> Unit) {
            runBlocking(context = Dispatchers.IO) {
                // starter opp ting, i parallell
                listOf(
                    launch { testdata(testDataSource) },
                    launch { testContext },
                ).joinAll()
            }
        }

        fun stopp() {
            app.stop()
        }

        private companion object {
            private fun lagHttpklient(port: Int) =
                HttpClient {
                    defaultRequest {
                        host = "localhost"
                        this.port = port
                    }
                    install(ContentNegotiation) {
                        register(ContentType.Application.Json, JacksonConverter(objectMapper))
                    }
                }
        }
    }

    internal class BlackboxTestContext(
        val client: HttpClient,
        val issuer: Issuer,
        val tilgangskontroll: FakeTilgangskontroll,
        val auditlogger: FakeAuditlogger,
        val personProvider: FakePersonProvider,
        val spekemat: FakeSpekemat,
        val meterRegistry: MeterRegistry,
    ) {
        suspend fun post(
            path: String,
            body: String,
            forventetStatusCode: HttpStatusCode,
            accessToken: String?,
        ) = client
            .post(path) {
                contentType(ContentType.Application.Json)
                accessToken?.also { bearerAuth(accessToken) }
                setBody(body)
            }.also {
                Assertions.assertEquals(forventetStatusCode, it.status)
            }

        fun String.httpGet(
            expectedStatus: HttpStatusCode = HttpStatusCode.OK,
            headers: Map<String, String> = emptyMap(),
            testBlock: String.() -> Unit = {},
        ) {
            val token = issuer.apptoken()

            runBlocking {
                client
                    .get(this@httpGet) {
                        bearerAuth(token)
                        headers.forEach { (k, v) ->
                            header(k, v)
                        }
                    }.also {
                        Assertions.assertEquals(expectedStatus, it.status)
                    }.bodyAsText()
            }.also(testBlock)
        }

        fun String.httpPost(
            expectedStatus: HttpStatusCode = HttpStatusCode.OK,
            postBody: Map<String, String> = emptyMap(),
            testBlock: String.() -> Unit = {},
        ) {
            val token = issuer.apptoken()

            runBlocking {
                client
                    .post(this@httpPost) {
                        bearerAuth(token)
                        contentType(ContentType.Application.Json)
                        setBody(postBody)
                    }.also {
                        Assertions.assertEquals(expectedStatus, it.status)
                    }.bodyAsText()
            }.also(testBlock)
        }
    }
}
