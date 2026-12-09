package no.nav.helse.spleis.refusjon

import com.github.navikt.tbd_libs.personpseudoid.PersonPseudoId
import com.github.navikt.tbd_libs.populasjonstilgang.api.TilgangSomMangler
import com.github.navikt.tbd_libs.populasjonstilgang.api.TilgangskontrollResultat
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import no.nav.helse.hendelser.til
import no.nav.helse.januar
import no.nav.helse.spleis.AbstractPersonressursTest
import no.nav.helse.spleis.Applikasjonsservere.BlackboxTestContext
import no.nav.helse.spleis.assertApiMetrikker
import no.nav.helse.spleis.assertStørrelsesmetrikker
import no.nav.helse.spleis.saksbehandlertoken
import org.intellij.lang.annotations.Language
import org.junit.jupiter.api.Test
import org.skyscreamer.jsonassert.JSONAssert
import org.skyscreamer.jsonassert.JSONCompareMode.STRICT
import kotlin.test.assertEquals

internal class RefusjonApiTest : AbstractPersonressursTest() {
    @Test
    fun `henter gjeldende refusjonsopplysninger for sykefraværstilfellet`() {
        håndterSøknad(1.januar til 31.januar)
        val inntektsmeldingId = håndterArbeidsgiveropplysninger(1.januar)
        håndterVilkårsgrunnlag()
        håndterYtelserTilGodkjenning()
        håndterUtbetalingsgodkjenning()
        håndterUtbetalt()

        medApp { personPseudoId ->
            val response = hentRefusjoner(personPseudoId, "2018-01-01")

            assertEquals(HttpStatusCode.OK, response.status)

            @Language("JSON")
            val forventet = """
                [
                  {
                    "arbeidsgiver": "a1",
                    "refusjonsopplysninger": [
                      { "fom": "2018-01-01", "tom": null, "belop": 48000.0, "meldingsreferanseId": "$inntektsmeldingId" }
                    ]
                  }
                ]
            """
            JSONAssert.assertEquals(forventet, response.bodyAsText(), STRICT)
        }
    }

    @Test
    fun `ukjent skjæringstidspunkt gir 404 med problem details`() {
        nyttVedtak(1.januar, 31.januar)

        medApp { personPseudoId ->
            val response = hentRefusjoner(personPseudoId, "2018-01-02")

            assertProblem(response, HttpStatusCode.NotFound, "/api/personer/$personPseudoId/sykefravaerstilfeller/2018-01-02/refusjoner")
        }
    }

    @Test
    fun `ugyldig dato gir 400 med problem details`() {
        nyttVedtak(1.januar, 31.januar)

        medApp { personPseudoId ->
            val response = hentRefusjoner(personPseudoId, "ikke-en-dato")

            assertProblem(
                response,
                HttpStatusCode.BadRequest,
                "/api/personer/$personPseudoId/sykefravaerstilfeller/ikke-en-dato/refusjoner",
            )
        }
    }

    @Test
    fun `saksbehandler uten tilgang til personen får 403 og auditlogges`() {
        nyttVedtak(1.januar, 31.januar)

        medApp { personPseudoId ->
            tilgangskontroll.resultat = { TilgangskontrollResultat.ManglerTilgang(TilgangSomMangler.FortroligAdresse) }

            val response = hentRefusjoner(personPseudoId, "2018-01-01")

            assertProblem(response, HttpStatusCode.Forbidden, "/api/personer/$personPseudoId/sykefravaerstilfeller/2018-01-01/refusjoner")
            assertEquals(listOf(false), auditlogger.innslag.map { it.tillatt })
        }
    }

    @Test
    fun `publiserer tid og allokering for hvert steg`() {
        nyttVedtak(1.januar, 31.januar)

        medApp { personPseudoId ->
            assertEquals(HttpStatusCode.OK, hentRefusjoner(personPseudoId, "2018-01-01").status)

            assertApiMetrikker(
                meterRegistry,
                ressurs = "refusjoner",
                operasjoner = setOf("hent_person", "deserialiser_person", "bygg_snapshot", "map_til_api", "serialiser_svar"),
            )
        }
    }

    @Test
    fun `publiserer størrelsen på personen og svaret`() {
        nyttVedtak(1.januar, 31.januar)

        medApp { personPseudoId ->
            assertEquals(HttpStatusCode.OK, hentRefusjoner(personPseudoId, "2018-01-01").status)

            assertStørrelsesmetrikker(
                meterRegistry,
                ressurs = "refusjoner",
                metrikker = setOf("spleis_api_person_json_bytes", "spleis_api_svar_bytes"),
            )
        }
    }

    private suspend fun BlackboxTestContext.hentRefusjoner(
        personPseudoId: PersonPseudoId,
        skjæringstidspunkt: String,
    ): HttpResponse =
        client.get("/api/personer/$personPseudoId/sykefravaerstilfeller/$skjæringstidspunkt/refusjoner") {
            bearerAuth(issuer.saksbehandlertoken())
        }
}
