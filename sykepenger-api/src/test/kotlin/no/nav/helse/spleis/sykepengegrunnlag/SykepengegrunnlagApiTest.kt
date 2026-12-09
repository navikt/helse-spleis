package no.nav.helse.spleis.sykepengegrunnlag

import io.ktor.http.HttpStatusCode
import no.nav.helse.dto.serialisering.VilkårsgrunnlagUtDto
import no.nav.helse.hendelser.OverstyrArbeidsforhold
import no.nav.helse.hendelser.Søknad
import no.nav.helse.hendelser.til
import no.nav.helse.januar
import no.nav.helse.mars
import no.nav.helse.nyttFødselsnummer
import no.nav.helse.spleis.Applikasjonsservere
import no.nav.helse.spleis.Applikasjonsservere.BlackboxTestContext
import no.nav.helse.spleis.objectMapper
import no.nav.helse.spleis.speil.AbstractSpeilBuilderTest
import no.nav.helse.spleis.testhelpers.OverstyrtArbeidsgiveropplysning
import no.nav.helse.testdatabase.TestDataSource
import no.nav.helse.økonomi.Inntekt
import no.nav.helse.økonomi.Inntekt.Companion.INGEN
import no.nav.helse.økonomi.Inntekt.Companion.månedlig
import no.nav.helse.økonomi.Inntekt.Companion.årlig
import org.intellij.lang.annotations.Language
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.skyscreamer.jsonassert.JSONAssert
import org.skyscreamer.jsonassert.JSONCompareMode.LENIENT
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode
import java.time.LocalDateTime
import java.time.Year
import java.util.UUID

internal class SykepengegrunnlagApiTest : AbstractSpeilBuilderTest() {
    @Test
    fun `person som ikke finnes har ingen sykepengegrunnlag`() {
        medApp {
            "/api/sykepengegrunnlag".httpPost(HttpStatusCode.OK, mapOf("fødselsnummer" to nyttFødselsnummer())) {
                JSONAssert.assertEquals("""{ "sykepengegrunnlag": [] }""", this, true)
            }
        }
    }

    @Test
    fun `arbeidstaker med inntekt fra inntektsmelding`() {
        håndterSøknad(1.januar til 31.januar)
        val inntektsmeldingId = håndterArbeidsgiveropplysninger(1.januar)
        håndterVilkårsgrunnlag()
        val vilkårsgrunnlag = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Spleis>().single()

        @Language("JSON")
        val forventet = """
        {
          "sykepengegrunnlag": [
            {
              "vilkårsgrunnlagId": "${vilkårsgrunnlag.vilkårsgrunnlagId}",
              "sykepengegrunnlagId": "${UUID.nameUUIDFromBytes("${vilkårsgrunnlag.vilkårsgrunnlagId}:Sykepengegrunnlag".toByteArray())}",
              "skjæringstidspunkt": "2018-01-01",
              "opprettet": "<tidspunkt>",
              "opphav": "BACKFILL_SPLEIS",
              "rettighetskategoriId": "${vilkårsgrunnlag.rettighetskategoriId}",
              "vurdertInfotrygd": false,
              "beregningsgrunnlag": 576000.0,
              "totalOmregnetÅrsinntekt": 576000.0,
              "sykepengegrunnlag": 561804.0,
              "seksG": 561804.0,
              "er6GBegrenset": true,
              "grunnbeløp": 93634.0,
              "arbeidsgivere": [
                {
                  "orgnummer": "a1",
                  "deaktivert": false,
                  "årsak": "SØKNAD",
                  "inntektskilde": "INNTEKTSMELDING",
                  "faktaavklartInntekt": {
                    "hendelseId": "$inntektsmeldingId",
                    "dato": "2018-01-01",
                    "beløp": 576000.0,
                    "tidsstempel": "<tidspunkt>"
                  },
                  "omregnetÅrsinntekt": 576000.0,
                  "korrigertInntekt": null,
                  "skjønnsmessigFastsatt": null,
                  "skatteopplysninger": []
                }
              ],
              "selvstendig": null
            }
          ]
        }
        """
        JSONAssert.assertEquals(forventet, hentSykepengegrunnlag(), true)
    }

    @Test
    fun `selvstendig næringsdrivende`() {
        val søknadId =
            håndterSøknadSelvstendig(
                1.januar til 31.januar,
                1.januar til 16.januar,
                pensjonsgivendeInntekter = (2015..2017).map { pensjonsgivendeInntekt(it, 1_000_000.årlig) },
            )
        håndterVilkårsgrunnlag()

        @Language("JSON")
        val forventet = """
        {
          "sykepengegrunnlag": [
            {
              "opphav": "BACKFILL_SPLEIS",
              "sykepengegrunnlag": 561804.0,
              "grunnbeløp": 93634.0,
              "arbeidsgivere": [],
              "selvstendig": {
                "faktaavklartInntekt": {
                  "hendelseId": "$søknadId",
                  "dato": "2018-01-01",
                  "beløp": 1023532.0,
                  "tidsstempel": "<tidspunkt>"
                },
                "pensjonsgivendeInntekter": [
                  { "år": 2017, "beløp": 1000000.0 },
                  { "år": 2016, "beløp": 1000000.0 },
                  { "år": 2015, "beløp": 1000000.0 }
                ],
                "anvendtGrunnbeløp": 93634.0,
                "beregningsgrunnlag": 715713.0,
                "skjønnsmessigFastsatt": null
              }
            }
          ]
        }
        """
        JSONAssert.assertEquals(forventet, hentSykepengegrunnlag(), LENIENT)
    }

    @Test
    fun `ghost-arbeidsgiver med inntekt fra a-ordningen`() {
        håndterSøknad(1.januar til 31.januar)
        håndterArbeidsgiveropplysninger(1.januar)
        håndterVilkårsgrunnlag(listOf(a1 to INNTEKT, a2 to 10000.månedlig))
        val vilkårsgrunnlagId = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Spleis>().single().meldingsreferanseId!!.id

        fun skatteopplysning(måned: String) =
            """{ "hendelseId": "$vilkårsgrunnlagId", "måned": "$måned", "beløp": 10000.0, "type": "LØNNSINNTEKT", "fordel": "", "beskrivelse": "", "tidsstempel": "<tidspunkt>" }"""

        @Language("JSON")
        val forventet = """
        {
          "sykepengegrunnlag": [
            {
              "beregningsgrunnlag": 696000.0,
              "totalOmregnetÅrsinntekt": 696000.0,
              "sykepengegrunnlag": 561804.0,
              "arbeidsgivere": [
                { "orgnummer": "a1", "deaktivert": false, "årsak": "SØKNAD", "inntektskilde": "INNTEKTSMELDING", "skatteopplysninger": [] },
                {
                  "orgnummer": "a2",
                  "deaktivert": false,
                  "årsak": "GHOST",
                  "inntektskilde": "A_ORDNINGEN",
                  "faktaavklartInntekt": {
                    "hendelseId": "$vilkårsgrunnlagId",
                    "dato": "2018-01-01",
                    "beløp": 120000.0,
                    "tidsstempel": "<tidspunkt>"
                  },
                  "omregnetÅrsinntekt": 120000.0,
                  "korrigertInntekt": null,
                  "skjønnsmessigFastsatt": null,
                  "skatteopplysninger": [
                    ${skatteopplysning("2017-12")},
                    ${skatteopplysning("2017-11")},
                    ${skatteopplysning("2017-10")}
                  ]
                }
              ]
            }
          ]
        }
        """
        JSONAssert.assertEquals(forventet, hentSykepengegrunnlag(), LENIENT)
    }

    @Test
    fun `deaktivert arbeidsforhold`() {
        håndterSøknad(1.januar til 31.januar)
        håndterArbeidsgiveropplysninger(1.januar)
        håndterVilkårsgrunnlag(listOf(a1 to INNTEKT, a2 to 10000.månedlig))
        håndterYtelserTilGodkjenning()
        håndterOverstyrArbeidsforhold(1.januar, listOf(OverstyrArbeidsforhold.ArbeidsforholdOverstyrt(a2, deaktivert = true, "forklaring")))
        val (nyeste, eldste) = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Spleis>()

        @Language("JSON")
        val forventet = """
        {
          "sykepengegrunnlag": [
            {
              "vilkårsgrunnlagId": "${nyeste.vilkårsgrunnlagId}",
              "beregningsgrunnlag": 576000.0,
              "arbeidsgivere": [
                { "orgnummer": "a1", "deaktivert": false, "årsak": "SØKNAD" },
                { "orgnummer": "a2", "deaktivert": true, "årsak": "GHOST", "inntektskilde": "A_ORDNINGEN", "omregnetÅrsinntekt": 120000.0 }
              ]
            },
            {
              "vilkårsgrunnlagId": "${eldste.vilkårsgrunnlagId}",
              "beregningsgrunnlag": 696000.0,
              "arbeidsgivere": [
                { "orgnummer": "a1", "deaktivert": false, "årsak": "SØKNAD" },
                { "orgnummer": "a2", "deaktivert": false, "årsak": "GHOST" }
              ]
            }
          ]
        }
        """
        JSONAssert.assertEquals(forventet, hentSykepengegrunnlag(), LENIENT)
    }

    @Test
    fun `inntekt korrigert av saksbehandler`() {
        nyttVedtak(1.januar, 31.januar)
        val overstyringId = UUID.randomUUID()
        håndterOverstyrArbeidsgiveropplysninger(1.januar, listOf(OverstyrtArbeidsgiveropplysning(a1, 50000.månedlig)), overstyringId)
        val nyeste = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Spleis>().first()

        @Language("JSON")
        val forventet = """
        {
          "sykepengegrunnlag": [
            {
              "vilkårsgrunnlagId": "${nyeste.vilkårsgrunnlagId}",
              "beregningsgrunnlag": 600000.0,
              "totalOmregnetÅrsinntekt": 600000.0,
              "arbeidsgivere": [
                {
                  "orgnummer": "a1",
                  "inntektskilde": "INNTEKTSMELDING",
                  "faktaavklartInntekt": { "beløp": 576000.0 },
                  "omregnetÅrsinntekt": 600000.0,
                  "korrigertInntekt": {
                    "hendelseId": "$overstyringId",
                    "dato": "2018-01-01",
                    "beløp": 600000.0,
                    "tidsstempel": "<tidspunkt>"
                  },
                  "skjønnsmessigFastsatt": null
                }
              ]
            },
            {
              "beregningsgrunnlag": 576000.0,
              "arbeidsgivere": [{ "orgnummer": "a1", "omregnetÅrsinntekt": 576000.0, "korrigertInntekt": null }]
            }
          ]
        }
        """
        JSONAssert.assertEquals(forventet, hentSykepengegrunnlag(), LENIENT)
    }

    @Test
    fun `skjønnsmessig fastsatt inntekt`() {
        nyttVedtak(1.januar, 31.januar)
        val skjønnsfastsettelseId = UUID.randomUUID()
        håndterSkjønnsmessigFastsettelse(1.januar, listOf(OverstyrtArbeidsgiveropplysning(a1, 50000.månedlig)), skjønnsfastsettelseId)
        val nyeste = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Spleis>().first()

        @Language("JSON")
        val forventet = """
        {
          "sykepengegrunnlag": [
            {
              "vilkårsgrunnlagId": "${nyeste.vilkårsgrunnlagId}",
              "beregningsgrunnlag": 600000.0,
              "totalOmregnetÅrsinntekt": 576000.0,
              "sykepengegrunnlag": 561804.0,
              "arbeidsgivere": [
                {
                  "orgnummer": "a1",
                  "omregnetÅrsinntekt": 576000.0,
                  "korrigertInntekt": null,
                  "skjønnsmessigFastsatt": {
                    "hendelseId": "$skjønnsfastsettelseId",
                    "dato": "2018-01-01",
                    "beløp": 600000.0,
                    "tidsstempel": "<tidspunkt>"
                  }
                }
              ]
            },
            {
              "beregningsgrunnlag": 576000.0,
              "arbeidsgivere": [{ "orgnummer": "a1", "skjønnsmessigFastsatt": null }]
            }
          ]
        }
        """
        JSONAssert.assertEquals(forventet, hentSykepengegrunnlag(), LENIENT)
    }

    @Test
    fun `vilkårsgrunnlag fra Infotrygd får grunnbeløpet fra lagret 6G`() {
        createOvergangFraInfotrygdPerson()
        forlengVedtak(1.mars, 31.mars)
        val vilkårsgrunnlag = vilkårsgrunnlag<VilkårsgrunnlagUtDto.Infotrygd>().single()

        @Language("JSON")
        val forventet = """
        {
          "sykepengegrunnlag": [
            {
              "vilkårsgrunnlagId": "83d1fbd3-5e75-4489-ab24-a04b043bd8f1",
              "sykepengegrunnlagId": "${UUID.nameUUIDFromBytes("83d1fbd3-5e75-4489-ab24-a04b043bd8f1:Sykepengegrunnlag".toByteArray())}",
              "skjæringstidspunkt": "2018-01-01",
              "opprettet": "2022-08-31T09:52:08.49402",
              "opphav": "BACKFILL_INFOTRYGD",
              "rettighetskategoriId": "${vilkårsgrunnlag.rettighetskategoriId}",
              "vurdertInfotrygd": true,
              "beregningsgrunnlag": 372000.0,
              "totalOmregnetÅrsinntekt": 372000.0,
              "sykepengegrunnlag": 372000.0,
              "seksG": 561804.0,
              "er6GBegrenset": false,
              "grunnbeløp": 93634.00,
              "arbeidsgivere": [
                {
                  "orgnummer": "a1",
                  "deaktivert": false,
                  "årsak": null,
                  "inntektskilde": "INFOTRYGD",
                  "faktaavklartInntekt": {
                    "hendelseId": "38b07028-2da3-4d82-8e56-54ca69505642",
                    "dato": "2018-01-01",
                    "beløp": 372000.0,
                    "tidsstempel": "<tidspunkt>"
                  },
                  "omregnetÅrsinntekt": 372000.0,
                  "korrigertInntekt": null,
                  "skjønnsmessigFastsatt": null,
                  "skatteopplysninger": []
                }
              ],
              "selvstendig": null
            }
          ]
        }
        """
        JSONAssert.assertEquals(forventet, hentSykepengegrunnlag(), true)
    }

    @Test
    fun `krever token`() {
        medApp {
            post("/api/sykepengegrunnlag", """{ "fødselsnummer": "${nyttFødselsnummer()}" }""", HttpStatusCode.Unauthorized, null)
        }
    }

    private fun pensjonsgivendeInntekt(
        år: Int,
        næringsinntekt: Inntekt,
    ) = Søknad.PensjonsgivendeInntekt(Year.of(år), næringsinntekt, INGEN, INGEN, INGEN, erFerdigLignet = true)

    private inline fun <reified T : VilkårsgrunnlagUtDto> vilkårsgrunnlag() =
        dto()
            .vilkårsgrunnlagHistorikk.historikk
            .flatMap { it.vilkårsgrunnlag }
            .filterIsInstance<T>()
            .distinctBy { it.vilkårsgrunnlagId }

    private fun hentSykepengegrunnlag(): String {
        val fødselsnummer = nyttFødselsnummer()
        var svar = ""
        medApp({ lagrePerson(it.ds, fødselsnummer) }) {
            "/api/sykepengegrunnlag".httpPost(HttpStatusCode.OK, mapOf("fødselsnummer" to fødselsnummer)) {
                svar = this
            }
        }
        return objectMapper.readTree(svar).also(::erstattTidspunkter).toString()
    }

    private fun medApp(
        testdata: (TestDataSource) -> Unit = {},
        testblokk: suspend BlackboxTestContext.() -> Unit,
    ) {
        val appservere = Applikasjonsservere()
        try {
            appservere.kjørTest(testdata, testblokk)
        } finally {
            appservere.ryddOpp()
        }
    }

    private fun erstattTidspunkter(node: JsonNode) {
        if (node is ObjectNode) {
            val tidspunkter =
                if (node.path("opphav").asString() ==
                    "BACKFILL_INFOTRYGD"
                ) {
                    listOf("tidsstempel")
                } else {
                    listOf("opprettet", "tidsstempel")
                }
            tidspunkter
                .filter { node.hasNonNull(it) }
                .forEach { felt ->
                    assertDoesNotThrow { LocalDateTime.parse(node.path(felt).asString()) }
                    node.put(felt, "<tidspunkt>")
                }
        }
        node.forEach(::erstattTidspunkter)
    }
}
