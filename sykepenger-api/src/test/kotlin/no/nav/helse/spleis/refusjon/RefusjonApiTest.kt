package no.nav.helse.spleis.refusjon

import com.github.navikt.tbd_libs.personpseudoid.PersonPseudoId
import com.github.navikt.tbd_libs.populasjonstilgang.api.TilgangSomMangler
import com.github.navikt.tbd_libs.populasjonstilgang.api.TilgangskontrollResultat
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import no.nav.helse.februar
import no.nav.helse.hendelser.Inntektsmelding
import no.nav.helse.hendelser.Inntektsmelding.Refusjon.EndringIRefusjon
import no.nav.helse.hendelser.til
import no.nav.helse.januar
import no.nav.helse.mars
import no.nav.helse.spleis.AbstractPersonressursTest
import no.nav.helse.spleis.Applikasjonsservere.BlackboxTestContext
import no.nav.helse.spleis.assertApiMetrikker
import no.nav.helse.spleis.assertStørrelsesmetrikker
import no.nav.helse.spleis.saksbehandlertoken
import no.nav.helse.økonomi.Inntekt.Companion.månedlig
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
    fun `gir refusjonsopplysningene til hver arbeidsgiver på skjæringstidspunktet`() {
        håndterSøknad(1.januar til 31.januar, orgnummer = a1)
        håndterSøknad(1.januar til 31.januar, orgnummer = a2)
        val inntektsmeldingA1 = håndterArbeidsgiveropplysninger(1.januar, orgnummer = a1)
        val inntektsmeldingA2 = håndterArbeidsgiveropplysninger(1.januar, orgnummer = a2, beregnetInntekt = 20000.månedlig)
        håndterVilkårsgrunnlag(arbeidsgivere = listOf(a1 to INNTEKT, a2 to 20000.månedlig))

        medApp { personPseudoId ->
            val response = hentRefusjoner(personPseudoId, "2018-01-01")

            assertEquals(HttpStatusCode.OK, response.status)

            @Language("JSON")
            val forventet = """
                [
                  {
                    "arbeidsgiver": "a1",
                    "refusjonsopplysninger": [
                      { "fom": "2018-01-01", "tom": null, "belop": 48000.0, "meldingsreferanseId": "$inntektsmeldingA1" }
                    ]
                  },
                  {
                    "arbeidsgiver": "a2",
                    "refusjonsopplysninger": [
                      { "fom": "2018-01-01", "tom": null, "belop": 20000.0, "meldingsreferanseId": "$inntektsmeldingA2" }
                    ]
                  }
                ]
            """
            JSONAssert.assertEquals(forventet, response.bodyAsText(), STRICT)
        }
    }

    @Test
    fun `tar med endring i refusjon etter siste vedtaksperiode`() {
        håndterSøknad(1.januar til 31.januar)
        val inntektsmeldingId =
            håndterArbeidsgiveropplysninger(
                arbeidsgiverperioder = listOf(1.januar til 16.januar),
                refusjon = Inntektsmelding.Refusjon(INNTEKT, null, listOf(EndringIRefusjon(30000.månedlig, 15.februar))),
            )
        håndterVilkårsgrunnlag()

        medApp { personPseudoId ->
            val response = hentRefusjoner(personPseudoId, "2018-01-01")

            assertEquals(HttpStatusCode.OK, response.status)

            @Language("JSON")
            val forventet = """
                [
                  {
                    "arbeidsgiver": "a1",
                    "refusjonsopplysninger": [
                      { "fom": "2018-01-01", "tom": "2018-02-14", "belop": 48000.0, "meldingsreferanseId": "$inntektsmeldingId" },
                      { "fom": "2018-02-15", "tom": null, "belop": 30000.0, "meldingsreferanseId": "$inntektsmeldingId" }
                    ]
                  }
                ]
            """
            JSONAssert.assertEquals(forventet, response.bodyAsText(), STRICT)
        }
    }

    @Test
    fun `slår sammen refusjonen fra sammenhengende vedtaksperioder`() {
        håndterSøknad(1.januar til 31.januar)
        val inntektsmeldingId =
            håndterArbeidsgiveropplysninger(
                arbeidsgiverperioder = listOf(1.januar til 16.januar),
                refusjon = Inntektsmelding.Refusjon(INNTEKT, null, listOf(EndringIRefusjon(30000.månedlig, 15.februar))),
            )
        håndterVilkårsgrunnlag()
        håndterYtelserTilGodkjenning()
        håndterUtbetalingsgodkjenning()
        håndterUtbetalt()
        forlengVedtak(1.februar, 28.februar)

        medApp { personPseudoId ->
            val response = hentRefusjoner(personPseudoId, "2018-01-01")

            assertEquals(HttpStatusCode.OK, response.status)

            @Language("JSON")
            val forventet = """
                [
                  {
                    "arbeidsgiver": "a1",
                    "refusjonsopplysninger": [
                      { "fom": "2018-01-01", "tom": "2018-02-14", "belop": 48000.0, "meldingsreferanseId": "$inntektsmeldingId" },
                      { "fom": "2018-02-15", "tom": null, "belop": 30000.0, "meldingsreferanseId": "$inntektsmeldingId" }
                    ]
                  }
                ]
            """
            JSONAssert.assertEquals(forventet, response.bodyAsText(), STRICT)
        }
    }

    @Test
    fun `gir bare refusjonsopplysningene for det etterspurte sykefraværstilfellet`() {
        nyttVedtak(1.januar, 31.januar)
        håndterSøknad(1.mars til 31.mars)
        val inntektsmeldingId = håndterArbeidsgiveropplysninger(1.mars, vedtaksperiode = 2, beregnetInntekt = 30000.månedlig)
        håndterVilkårsgrunnlag(arbeidsgivere = listOf(a1 to 30000.månedlig))

        medApp { personPseudoId ->
            val response = hentRefusjoner(personPseudoId, "2018-03-01")

            assertEquals(HttpStatusCode.OK, response.status)

            @Language("JSON")
            val forventet = """
                [
                  {
                    "arbeidsgiver": "a1",
                    "refusjonsopplysninger": [
                      { "fom": "2018-03-01", "tom": null, "belop": 30000.0, "meldingsreferanseId": "$inntektsmeldingId" }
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
                operasjoner = setOf("hent_person", "deserialiser_person", "map_til_api", "serialiser_svar"),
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
