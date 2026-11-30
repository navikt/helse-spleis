package no.nav.helse.spleis.tilgang

import com.github.navikt.tbd_libs.personpseudoid.Identitetsnummer
import com.github.navikt.tbd_libs.populasjonstilgang.api.TilgangSomMangler
import com.github.navikt.tbd_libs.populasjonstilgang.api.TilgangskontrollResultat
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import no.nav.helse.nyttFødselsnummer
import no.nav.helse.spleis.objectMapper
import no.nav.sykepenger.libs.ktor.auth.AZURE_AD_AUTHENTICATION_NAME
import no.nav.sykepenger.libs.ktor.auth.AccessToken
import no.nav.sykepenger.libs.ktor.auth.NavIdent
import no.nav.sykepenger.libs.ktor.auth.Saksbehandler
import no.nav.sykepenger.libs.ktor.auth.SaksbehandlerOid
import no.nav.sykepenger.libs.ktor.auth.SaksbehandlerPrincipal
import no.nav.sykepenger.libs.ktor.auth.Tilgang
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class PersonoppslagTest {
    private val fødselsnummer = nyttFødselsnummer()
    private val saksbehandler = Saksbehandler(NavIdent("Z999999"), SaksbehandlerOid("oid"), "Saksbehandler")
    private var tilganger: Set<Tilgang>? = setOf(Tilgang.Les)

    private val personProvider = FakePersonProvider()
    private val pseudoId = personProvider.nyPersonPseudoId(Identitetsnummer(fødselsnummer))
    private val tilgangskontroll = FakeTilgangskontroll()
    private val auditlogger = FakeAuditlogger()
    private val personoppslag = Personoppslag(personProvider, tilgangskontroll, auditlogger)
    private var handlerenKjørte = false

    private fun Application.settOpp() {
        install(Authentication) {
            provider(AZURE_AD_AUTHENTICATION_NAME) {
                authenticate { context ->
                    tilganger?.let { context.principal(SaksbehandlerPrincipal(saksbehandler, it, AccessToken("token"))) }
                }
            }
        }
        routing {
            personressurser(personoppslag) {
                get("/test") {
                    handlerenKjørte = true
                    call.respondText(call.fødselsnummer.value)
                }
            }
        }
    }

    @Test
    fun `gir fødselsnummeret og auditlogger oppslaget når saksbehandleren har tilgang`() =
        testApplication {
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/test")

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(fødselsnummer, response.bodyAsText())
            assertEquals(listOf(FakeAuditlogger.Innslag(saksbehandler.navIdent, fødselsnummer, tillatt = true)), auditlogger.innslag)
        }

    @Test
    fun `svarer 403 og auditlogger avslag når saksbehandleren mangler lesetilgang`() =
        testApplication {
            tilganger = emptySet()
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/test")

            assertProblem(HttpStatusCode.Forbidden, response)
            assertEquals(listOf(FakeAuditlogger.Innslag(saksbehandler.navIdent, fødselsnummer, tillatt = false)), auditlogger.innslag)
        }

    @Test
    fun `svarer 403 og auditlogger avslag når saksbehandleren mangler tilgang til personen`() =
        testApplication {
            tilgangskontroll.resultat = { TilgangskontrollResultat.ManglerTilgang(TilgangSomMangler.FortroligAdresse) }
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/test")

            assertProblem(HttpStatusCode.Forbidden, response)
            assertEquals(listOf(FakeAuditlogger.Innslag(saksbehandler.navIdent, fødselsnummer, tillatt = false)), auditlogger.innslag)
        }

    @Test
    fun `svarer 403 og auditlogger avslag når tilgangskontrollen gir en uventet feil`() =
        testApplication {
            tilgangskontroll.resultat = { TilgangskontrollResultat.UventetFeil("Noe gikk galt") }
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/test")

            assertProblem(HttpStatusCode.Forbidden, response)
            assertEquals(listOf(FakeAuditlogger.Innslag(saksbehandler.navIdent, fødselsnummer, tillatt = false)), auditlogger.innslag)
        }

    @Test
    fun `svarer 403 og auditlogger avslag når tilgangskontrollen ikke svarer`() =
        testApplication {
            tilgangskontroll.resultat = { throw IOException("Tilgangsmaskinen svarer ikke") }
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/test")

            assertProblem(HttpStatusCode.Forbidden, response)
            assertEquals(listOf(FakeAuditlogger.Innslag(saksbehandler.navIdent, fødselsnummer, tillatt = false)), auditlogger.innslag)
        }

    @ParameterizedTest
    @ValueSource(strings = ["ukjent", "ugyldig"])
    fun `svarer 404 uten auditlogging når personen ikke finnes`(variant: String) =
        testApplication {
            application { settOpp() }
            val ukjentPseudoId = if (variant == "ukjent") UUID.randomUUID().toString() else "ikke-en-uuid"

            val response = client.get("/api/personer/$ukjentPseudoId/test")

            assertProblem(HttpStatusCode.NotFound, response)
            assertEquals(emptyList(), auditlogger.innslag)
        }

    @Test
    fun `svarer 404 og auditlogger avslag når tilgangsmaskinen ikke finner personen`() =
        testApplication {
            tilgangskontroll.resultat = { TilgangskontrollResultat.IdentIkkeFunnet }
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/test")

            assertProblem(HttpStatusCode.NotFound, response)
            assertEquals(listOf(FakeAuditlogger.Innslag(saksbehandler.navIdent, fødselsnummer, tillatt = false)), auditlogger.innslag)
        }

    @Test
    fun `svarer 401 uten saksbehandlertoken`() =
        testApplication {
            tilganger = null
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/test")

            assertEquals(HttpStatusCode.Unauthorized, response.status)
            assertEquals(emptyList(), auditlogger.innslag)
            assertFalse(handlerenKjørte)
        }

    private suspend fun assertProblem(
        forventetStatus: HttpStatusCode,
        response: HttpResponse,
    ) {
        assertEquals(forventetStatus, response.status)
        assertEquals(ContentType.Application.ProblemJson, response.contentType()?.withoutParameters())
        val problem = objectMapper.readTree(response.bodyAsText())
        assertEquals(forventetStatus.value, problem["status"].asInt())
        assertTrue(problem["title"].asString().isNotBlank())
        assertTrue(problem["detail"].asString().isNotBlank())
        assertFalse(handlerenKjørte, "Handleren skal ikke kjøre når tilgangssjekken avviser kallet")
    }
}
