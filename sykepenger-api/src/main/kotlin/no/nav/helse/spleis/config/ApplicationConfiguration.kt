package no.nav.helse.spleis.config

import com.auth0.jwk.JwkProvider
import com.auth0.jwk.JwkProviderBuilder
import com.github.navikt.tbd_libs.access_token.TexasClient
import com.github.navikt.tbd_libs.azure.createAzureTokenClientFromEnvironment
import com.github.navikt.tbd_libs.naisful.postgres.ConnectionConfigFactory
import com.github.navikt.tbd_libs.naisful.postgres.jdbcUrlWithGoogleSocketFactory
import com.github.navikt.tbd_libs.personpseudoid.ValkeyPersonPseudoIdProvider
import com.github.navikt.tbd_libs.populasjonstilgang.client.PopulasjonstilgangConfig
import com.github.navikt.tbd_libs.populasjonstilgang.client.tilgangsmaskinenClient
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.ktor.server.auth.jwt.*
import io.micrometer.core.instrument.MeterRegistry
import no.nav.helse.spleis.SpekematClient
import no.nav.helse.spleis.objectMapper
import no.nav.helse.spleis.tilgang.Personoppslag
import no.nav.helse.spleis.tilgang.Syslogauditlogger
import no.nav.sykepenger.libs.ktor.auth.AzureAdConfig
import no.nav.sykepenger.libs.ktor.auth.TilgangsgrupperTilTilganger
import java.net.URI

internal class ApplicationConfiguration(
    meterRegistry: MeterRegistry,
    env: Map<String, String> = System.getenv(),
) {
    // TILGANG_UTEN_POPULASJONSKONTROLL: Entra-grupper som får bruke de eksisterende ressursene i spleis-api med
    // saksbehandlertoken (OBO fra Speil og Spanner). Disse ressursene har ingen populasjonstilgangskontroll, så lista
    // skal bare inneholde gruppene som hadde tilgang før ressursene under /api/personer/{personPseudoId} kom.
    // Maskintoken (idtyp=app) slipper inn som før. På sikt skal lista erstattes av et kall til tilgangsmaskinen.
    internal val azureConfig =
        AzureAdAppConfig(
            clientId = env.getValue("AZURE_APP_CLIENT_ID"),
            issuer = env.getValue("AZURE_OPENID_CONFIG_ISSUER"),
            jwkProvider = JwkProviderBuilder(URI(env.getValue("AZURE_OPENID_CONFIG_JWKS_URI")).toURL()).build(),
            grupperUtenPopulasjonskontroll = env.gruppeIder("TILGANG_UTEN_POPULASJONSKONTROLL"),
        )

    internal val saksbehandlerAzureConfig = AzureAdConfig.fraEnv(env)

    // spleis-api har bare lesing for saksbehandlere, så appen har ingen skrivegruppe (TILGANG_SKRIV).
    internal val tilgangsgrupper =
        TilgangsgrupperTilTilganger(
            tilgangLesGruppeIder = env.gruppeIder("TILGANG_LES"),
            tilgangSkrivGruppeIder = emptySet(),
        )

    // Tas i bruk av ressursene under /api/personer/{personPseudoId}. Opprettes ved oppstart, så manglende konfigurasjon stopper appen.
    internal val personoppslag =
        Personoppslag(
            personProvider = ValkeyPersonPseudoIdProvider.fraEnv("personpseudoid", env),
            tilgangskontroll = PopulasjonstilgangConfig.fraEnv(env).tilgangsmaskinenClient(TexasClient.fromEnv()),
            auditlogger = Syslogauditlogger,
        )

    internal val spekematClient =
        SpekematClient(
            tokenProvider = createAzureTokenClientFromEnvironment(env),
            objectMapper = objectMapper,
            scope = env.getValue("SPEKEMAT_SCOPE"),
        )

    private val hikariConfig =
        HikariConfig().apply {
            jdbcUrl =
                jdbcUrlWithGoogleSocketFactory(
                    databaseInstance = env.getValue("DATABASE_INSTANCE"),
                    metode = ConnectionConfigFactory.MountPath("/var/run/secrets/spleis_sql"),
                )
            poolName = "app"
            maximumPoolSize = 5
            metricRegistry = meterRegistry
        }

    internal val dataSource by lazy {
        HikariDataSource(hikariConfig)
    }
}

/** Kommaseparerte Entra-gruppe-ID-er. */
private fun Map<String, String>.gruppeIder(navn: String): Set<String> =
    getValue(navn)
        .split(",")
        .map(String::trim)
        .filter(String::isNotEmpty)
        .toSet()

internal class AzureAdAppConfig(
    private val clientId: String,
    private val issuer: String,
    private val jwkProvider: JwkProvider,
    private val grupperUtenPopulasjonskontroll: Set<String>,
) {
    fun configureVerification(configuration: JWTAuthenticationProvider.Config) {
        configuration.verifier(jwkProvider, issuer) {
            withAudience(clientId)
        }
        configuration.validate { credentials ->
            if (credentials.erMaskintoken() || credentials.harGruppeUtenPopulasjonskontroll()) JWTPrincipal(credentials.payload) else null
        }
    }

    private fun JWTCredential.erMaskintoken() = payload.getClaim("idtyp").asString() == "app"

    private fun JWTCredential.harGruppeUtenPopulasjonskontroll() =
        payload
            .getClaim("groups")
            .asList(String::class.java)
            .orEmpty()
            .any { it in grupperUtenPopulasjonskontroll }
}
