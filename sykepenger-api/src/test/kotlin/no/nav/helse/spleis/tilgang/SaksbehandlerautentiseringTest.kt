package no.nav.helse.spleis.tilgang

import com.auth0.jwk.JwkProviderBuilder
import com.github.navikt.tbd_libs.personpseudoid.Identitetsnummer
import com.github.navikt.tbd_libs.signed_jwt_issuer_test.Issuer
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import no.nav.helse.nyttFødselsnummer
import no.nav.helse.spleis.azureAdAppAuthentication
import no.nav.helse.spleis.config.AzureAdAppConfig
import no.nav.sykepenger.libs.ktor.auth.AzureAdConfig
import no.nav.sykepenger.libs.ktor.auth.TilgangsgrupperTilTilganger
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import kotlin.test.assertEquals

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
internal class SaksbehandlerautentiseringTest {
    private val issuer = Issuer("Microsoft AD", "spleis_azure_ad_app_id")
    private val lesegruppe = "lesegruppe"
    private val fødselsnummer = nyttFødselsnummer()
    private val personProvider = FakePersonProvider()
    private val pseudoId = personProvider.nyPersonPseudoId(Identitetsnummer(fødselsnummer))
    private val auditlogger = FakeAuditlogger()

    @BeforeAll
    fun start() {
        issuer.start()
    }

    @AfterAll
    fun stopp() {
        issuer.stop()
    }

    private fun Application.settOpp() {
        azureAdAppAuthentication(
            appConfig =
                AzureAdAppConfig(
                    clientId = issuer.audience,
                    issuer = issuer.navn,
                    jwkProvider = JwkProviderBuilder(issuer.jwksUri().toURL()).build(),
                    grupperUtenPopulasjonskontroll = emptySet(),
                ),
            saksbehandlerConfig =
                AzureAdConfig(
                    clientId = issuer.audience,
                    issuerUrl = issuer.navn,
                    jwkProviderUri = issuer.jwksUri().toString(),
                ),
            tilgangsgrupper =
                TilgangsgrupperTilTilganger(
                    tilgangLesGruppeIder = setOf(lesegruppe),
                    tilgangSkrivGruppeIder = emptySet(),
                ),
        )
        val personoppslag = Personoppslag(personProvider, FakeTilgangskontroll(), auditlogger)
        routing {
            personressurser(personoppslag) {
                get("/test") { call.respondText(call.fødselsnummer.value) }
            }
        }
    }

    @Test
    fun `saksbehandlertoken med lesegruppen slipper gjennom`() =
        testApplication {
            application { settOpp() }

            val token =
                issuer.accessToken {
                    withClaim("NAVident", "Z999999")
                    withClaim("oid", "oid")
                    withClaim("groups", listOf(lesegruppe))
                }
            val response = client.get("/api/personer/$pseudoId/test") { bearerAuth(token) }

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(fødselsnummer, response.bodyAsText())
        }

    @Test
    fun `token uten NAVident avvises`() =
        testApplication {
            application { settOpp() }

            val token =
                issuer.accessToken {
                    withClaim("oid", "oid")
                    withClaim("groups", listOf(lesegruppe))
                }
            val response = client.get("/api/personer/$pseudoId/test") { bearerAuth(token) }

            assertEquals(HttpStatusCode.Unauthorized, response.status)
        }
}
