package no.nav.helse.spleis

import io.ktor.http.HttpStatusCode
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.test.assertEquals

internal class RessurserUtenPopulasjonskontrollTest : AbstractApiTest() {
    private val body = """{"fødselsnummer": "11111111111"}"""

    @Test
    fun `ressurser utenfor personressursene auditlogger ikke og spør ikke tilgangsmaskinen ved maskintoken`() =
        blackboxTestApplication({}) {
            post("/api/opptjeningsvurderinger", body, HttpStatusCode.OK, accessToken = issuer.apptoken())
            "/api/hendelse-json/${UUID.randomUUID()}".httpGet(HttpStatusCode.NotFound)

            assertEquals(0, tilgangskontroll.antallKall)
            assertEquals(emptyList(), auditlogger.innslag)
        }

    @Test
    fun `ressurser utenfor personressursene auditlogger ikke og spør ikke tilgangsmaskinen ved saksbehandlertoken`() =
        blackboxTestApplication({}) {
            post("/api/opptjeningsvurderinger", body, HttpStatusCode.OK, accessToken = saksbehandlertoken(GRUPPE_UTEN_POPULASJONSKONTROLL))

            assertEquals(0, tilgangskontroll.antallKall)
            assertEquals(emptyList(), auditlogger.innslag)
        }

    @Test
    fun `saksbehandler uten gruppe i TILGANG_UTEN_POPULASJONSKONTROLL slipper ikke inn på ressurser utenfor personressursene`() =
        blackboxTestApplication({}) {
            post(
                "/api/opptjeningsvurderinger",
                body,
                HttpStatusCode.Unauthorized,
                accessToken = saksbehandlertoken("bare-lesetilgang-til-personressursene"),
            )
            post("/api/opptjeningsvurderinger", body, HttpStatusCode.Unauthorized, accessToken = saksbehandlertoken())
        }

    @Test
    fun `personressursene avviser maskintoken`() =
        blackboxTestApplication({}) {
            "/api/personer/${UUID.randomUUID()}/inntektsmeldinger?fom=2018-01-01&tom=2018-01-31&organisasjonsnummer=987123456".httpGet(
                HttpStatusCode.Unauthorized,
            )

            assertEquals(0, tilgangskontroll.antallKall)
            assertEquals(emptyList(), auditlogger.innslag)
        }

    private fun Applikasjonsservere.BlackboxTestContext.saksbehandlertoken(vararg grupper: String) =
        issuer.accessToken {
            withClaim("NAVident", "Z999999")
            withClaim("oid", UUID.randomUUID().toString())
            if (grupper.isNotEmpty()) withArrayClaim("groups", arrayOf(*grupper))
        }
}
