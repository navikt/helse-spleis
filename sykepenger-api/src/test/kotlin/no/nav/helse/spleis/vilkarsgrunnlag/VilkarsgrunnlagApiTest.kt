package no.nav.helse.spleis.vilkarsgrunnlag

import com.github.navikt.tbd_libs.personpseudoid.Identitetsnummer
import com.github.navikt.tbd_libs.personpseudoid.PersonPseudoId
import com.github.navikt.tbd_libs.populasjonstilgang.api.TilgangSomMangler
import com.github.navikt.tbd_libs.populasjonstilgang.api.TilgangskontrollResultat
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import no.nav.helse.dto.serialisering.VilkårsgrunnlagUtDto
import no.nav.helse.hendelser.til
import no.nav.helse.januar
import no.nav.helse.mars
import no.nav.helse.nyttFødselsnummer
import no.nav.helse.spleis.Applikasjonsservere
import no.nav.helse.spleis.Applikasjonsservere.BlackboxTestContext
import no.nav.helse.spleis.saksbehandlertoken
import no.nav.helse.spleis.speil.AbstractSpeilBuilderTest
import no.nav.helse.spleis.testhelpers.OverstyrtArbeidsgiveropplysning
import no.nav.helse.økonomi.Inntekt.Companion.månedlig
import org.intellij.lang.annotations.Language
import org.junit.jupiter.api.Test
import org.skyscreamer.jsonassert.JSONAssert
import org.skyscreamer.jsonassert.JSONCompareMode.LENIENT
import org.skyscreamer.jsonassert.JSONCompareMode.STRICT
import java.util.UUID
import kotlin.test.assertEquals

internal class VilkarsgrunnlagApiTest : AbstractSpeilBuilderTest() {
    @Test
    fun `henter vilkårsgrunnlag fra Spleis`() {
        håndterSøknad(1.januar til 31.januar)
        val inntektsmeldingId = håndterArbeidsgiveropplysninger(1.januar)
        håndterVilkårsgrunnlag()
        håndterYtelserTilGodkjenning()
        håndterUtbetalingsgodkjenning()
        håndterUtbetalt()
        val vilkårsgrunnlag = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Spleis>().single()

        medApp { personPseudoId ->
            val response = hentVilkårsgrunnlag(personPseudoId, vilkårsgrunnlag.vilkårsgrunnlagId)

            assertEquals(HttpStatusCode.OK, response.status)

            @Language("JSON")
            val forventet = """
                {
                  "type": "SPLEIS",
                  "id": "${vilkårsgrunnlag.vilkårsgrunnlagId}",
                  "skjaeringstidspunkt": "2018-01-01",
                  "sykepengegrunnlag": 561804.0,
                  "inntekter": [
                    {
                      "arbeidsgiver": "a1",
                      "omregnetArsinntekt": {
                        "belop": 576000.0,
                        "manedsbelop": 48000.0,
                        "kilde": "INNTEKTSMELDING",
                        "inntektFraAOrdningen": null
                      },
                      "skjonnsmessigFastsatt": null,
                      "deaktivert": false,
                      "fom": "2018-01-01",
                      "tom": null
                    }
                  ],
                  "arbeidsgiverrefusjoner": [
                    {
                      "arbeidsgiver": "a1",
                      "refusjonsopplysninger": [
                        { "fom": "2018-01-01", "tom": null, "belop": 48000.0, "meldingsreferanseId": "$inntektsmeldingId" }
                      ]
                    }
                  ],
                  "opptjeningsvurderingId": "${vilkårsgrunnlag.opptjeningsvurderingId}",
                  "medlemskapsvurderingId": "${vilkårsgrunnlag.medlemskapsvurderingId}",
                  "beregningsgrunnlag": "576000.0",
                  "skjonnsmessigFastsattAarlig": null,
                  "grunnbelop": 93634,
                  "sykepengegrunnlagsgrense": { "grunnbelop": 93634, "grense": 561804, "virkningstidspunkt": "2017-05-01" },
                  "antallOpptjeningsdagerErMinst": 17532,
                  "oppfyllerKravOmMinstelonn": true,
                  "oppfyllerKravOmOpptjening": true,
                  "opptjeningFra": "1970-01-01",
                  "vurderingAvKravOmMedlemskap": "OPPFYLT",
                  "forsikringsvurderingId": null
                }
            """
            JSONAssert.assertEquals(forventet, response.bodyAsText(), STRICT)
        }
    }

    @Test
    fun `henter vilkårsgrunnlag fra Infotrygd`() {
        createOvergangFraInfotrygdPerson()
        forlengVedtak(1.mars, 31.mars)
        val vilkårsgrunnlag = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Infotrygd>().single()

        medApp { personPseudoId ->
            val response = hentVilkårsgrunnlag(personPseudoId, "83d1fbd3-5e75-4489-ab24-a04b043bd8f1")

            assertEquals(HttpStatusCode.OK, response.status)

            @Language("JSON")
            val forventet = """
                {
                  "type": "INFOTRYGD",
                  "id": "83d1fbd3-5e75-4489-ab24-a04b043bd8f1",
                  "skjaeringstidspunkt": "2018-01-01",
                  "sykepengegrunnlag": 372000.0,
                  "inntekter": [
                    {
                      "arbeidsgiver": "a1",
                      "omregnetArsinntekt": {
                        "belop": 372000.0,
                        "manedsbelop": 31000.0,
                        "kilde": "INFOTRYGD",
                        "inntektFraAOrdningen": null
                      },
                      "skjonnsmessigFastsatt": null,
                      "deaktivert": false,
                      "fom": null,
                      "tom": null
                    }
                  ],
                  "arbeidsgiverrefusjoner": [
                    {
                      "arbeidsgiver": "a1",
                      "refusjonsopplysninger": [
                        { "fom": "2018-02-01", "tom": null, "belop": 31000.0, "meldingsreferanseId": "38b07028-2da3-4d82-8e56-54ca69505642" }
                      ]
                    }
                  ],
                  "opptjeningsvurderingId": "${vilkårsgrunnlag.opptjeningsvurderingId}",
                  "medlemskapsvurderingId": "${vilkårsgrunnlag.medlemskapsvurderingId}",
                  "omregnetArsinntekt": 372000.0
                }
            """
            JSONAssert.assertEquals(forventet, response.bodyAsText(), STRICT)
        }
    }

    @Test
    fun `eldre vilkårsgrunnlag for samme skjæringstidspunkt kan hentes med id-en sin`() {
        nyttVedtak(1.januar, 31.januar)
        val eldste = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Spleis>().single()
        håndterSkjønnsmessigFastsettelse(1.januar, listOf(OverstyrtArbeidsgiveropplysning(a1, 50000.månedlig)))
        håndterYtelserTilGodkjenning()
        val nyeste = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Spleis>().single { it.vilkårsgrunnlagId != eldste.vilkårsgrunnlagId }

        medApp { personPseudoId ->
            val eldsteResponse = hentVilkårsgrunnlag(personPseudoId, eldste.vilkårsgrunnlagId)
            assertEquals(HttpStatusCode.OK, eldsteResponse.status)
            JSONAssert.assertEquals(
                """{ "id": "${eldste.vilkårsgrunnlagId}", "beregningsgrunnlag": "576000.0", "skjonnsmessigFastsattAarlig": null }""",
                eldsteResponse.bodyAsText(),
                LENIENT,
            )

            val nyesteResponse = hentVilkårsgrunnlag(personPseudoId, nyeste.vilkårsgrunnlagId)
            assertEquals(HttpStatusCode.OK, nyesteResponse.status)
            JSONAssert.assertEquals(
                """
                {
                  "id": "${nyeste.vilkårsgrunnlagId}",
                  "skjaeringstidspunkt": "2018-01-01",
                  "beregningsgrunnlag": "600000.0",
                  "skjonnsmessigFastsattAarlig": 600000.0,
                  "inntekter": [
                    {
                      "arbeidsgiver": "a1",
                      "omregnetArsinntekt": { "belop": 576000.0, "kilde": "INNTEKTSMELDING" },
                      "skjonnsmessigFastsatt": { "belop": 600000.0, "manedsbelop": 50000.0, "kilde": "SKJONNSMESSIG_FASTSATT", "inntektFraAOrdningen": null }
                    }
                  ]
                }
                """,
                nyesteResponse.bodyAsText(),
                LENIENT,
            )
        }
    }

    @Test
    fun `ukjent vilkårsgrunnlag gir 404 med problem details`() {
        nyttVedtak(1.januar, 31.januar)
        val ukjentId = UUID.randomUUID()

        medApp { personPseudoId ->
            val response = hentVilkårsgrunnlag(personPseudoId, ukjentId)

            assertProblem(response, HttpStatusCode.NotFound, "/api/personer/$personPseudoId/vilkarsgrunnlag/$ukjentId")
        }
    }

    @Test
    fun `rettighetskategorigrunnlag gir 404 med problem details`() {
        nyttVedtak(1.januar, 31.januar)
        val rettighetskategorigrunnlag = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Rettighetskategori>().first()

        medApp { personPseudoId ->
            val response = hentVilkårsgrunnlag(personPseudoId, rettighetskategorigrunnlag.vilkårsgrunnlagId)

            assertProblem(response, HttpStatusCode.NotFound, "/api/personer/$personPseudoId/vilkarsgrunnlag/${rettighetskategorigrunnlag.vilkårsgrunnlagId}")
        }
    }

    @Test
    fun `ugyldig UUID gir 400 med problem details`() {
        nyttVedtak(1.januar, 31.januar)

        medApp { personPseudoId ->
            val response = hentVilkårsgrunnlag(personPseudoId, "ikke-en-uuid")

            assertProblem(response, HttpStatusCode.BadRequest, "/api/personer/$personPseudoId/vilkarsgrunnlag/ikke-en-uuid")
        }
    }

    @Test
    fun `oppslaget auditlogges`() {
        nyttVedtak(1.januar, 31.januar)
        val vilkårsgrunnlag = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Spleis>().single()

        medApp { personPseudoId ->
            val response = hentVilkårsgrunnlag(personPseudoId, vilkårsgrunnlag.vilkårsgrunnlagId)

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(listOf(true), auditlogger.innslag.map { it.tillatt })
        }
    }

    @Test
    fun `saksbehandler uten tilgang til personen får 403 og auditlogges`() {
        nyttVedtak(1.januar, 31.januar)
        val vilkårsgrunnlag = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Spleis>().single()

        medApp { personPseudoId ->
            tilgangskontroll.resultat = { TilgangskontrollResultat.ManglerTilgang(TilgangSomMangler.FortroligAdresse) }

            val response = hentVilkårsgrunnlag(personPseudoId, vilkårsgrunnlag.vilkårsgrunnlagId)

            assertProblem(response, HttpStatusCode.Forbidden, "/api/personer/$personPseudoId/vilkarsgrunnlag/${vilkårsgrunnlag.vilkårsgrunnlagId}")
            assertEquals(listOf(false), auditlogger.innslag.map { it.tillatt })
        }
    }

    @Test
    fun `ukjent person gir 404 med problem details`() {
        nyttVedtak(1.januar, 31.januar)
        val vilkårsgrunnlag = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Spleis>().single()

        medApp { _ ->
            val ukjentPerson = PersonPseudoId(UUID.randomUUID())

            val response = hentVilkårsgrunnlag(ukjentPerson, vilkårsgrunnlag.vilkårsgrunnlagId)

            assertProblem(response, HttpStatusCode.NotFound, "/api/personer/$ukjentPerson/vilkarsgrunnlag/${vilkårsgrunnlag.vilkårsgrunnlagId}")
        }
    }

    private suspend fun assertProblem(
        response: HttpResponse,
        status: HttpStatusCode,
        instance: String,
    ) {
        assertEquals(status, response.status)
        assertEquals(ContentType.Application.ProblemJson, response.contentType()?.withoutParameters())
        JSONAssert.assertEquals("""{ "status": ${status.value}, "instance": "$instance" }""", response.bodyAsText(), LENIENT)
    }

    private inline fun <reified T : VilkårsgrunnlagUtDto> vilkårsgrunnlag() =
        dto()
            .vilkårsgrunnlagHistorikk.historikk
            .flatMap { it.vilkårsgrunnlag }
            .filterIsInstance<T>()
            .distinctBy { it.vilkårsgrunnlagId }

    private fun medApp(testblokk: suspend BlackboxTestContext.(PersonPseudoId) -> Unit) {
        val fødselsnummer = nyttFødselsnummer()
        val appservere = Applikasjonsservere()
        try {
            appservere.kjørTest({ lagrePerson(it.ds, fødselsnummer) }) {
                spekemat.leggTil(fødselsnummer, spekematresultat())
                testblokk(personProvider.nyPersonPseudoId(Identitetsnummer(fødselsnummer)))
            }
        } finally {
            appservere.ryddOpp()
        }
    }

    private suspend fun BlackboxTestContext.hentVilkårsgrunnlag(
        personPseudoId: PersonPseudoId,
        vilkårsgrunnlagId: Any,
    ): HttpResponse =
        client.get("/api/personer/$personPseudoId/vilkarsgrunnlag/$vilkårsgrunnlagId") {
            bearerAuth(issuer.saksbehandlertoken())
        }
}
