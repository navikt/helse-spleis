package no.nav.helse.hendelser

import no.nav.helse.april
import no.nav.helse.dsl.lagStandardSykepengegrunnlag
import no.nav.helse.februar
import no.nav.helse.hendelser.ArbeidsgiverInntekt.Companion.antallMåneder
import no.nav.helse.hendelser.ArbeidsgiverInntekt.MånedligInntekt.Inntekttype.LØNNSINNTEKT
import no.nav.helse.januar
import no.nav.helse.person.aktivitetslogg.Aktivitetslogg
import no.nav.helse.person.aktivitetslogg.Varselkode
import no.nav.helse.spleis.e2e.assertFunksjonellFeil
import no.nav.helse.økonomi.Inntekt.Companion.månedlig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.YearMonth

internal class InntektForInntektsgrunnlagTest {
    @Test
    fun `Beregner riktig antall måneder mellom første og siste inntektsmåned i sykepengegrunnlaget`() {
        val inntekter =
            listOf(
                ArbeidsgiverInntekt(
                    "orgnummer",
                    (1..3).map {
                        ArbeidsgiverInntekt.MånedligInntekt(
                            YearMonth.of(2017, it),
                            31000.månedlig,
                            LØNNSINNTEKT,
                            "hva som helst",
                            "hva som helst",
                        )
                    },
                ),
                ArbeidsgiverInntekt(
                    "orgnummer2",
                    (1..2).map {
                        ArbeidsgiverInntekt.MånedligInntekt(
                            YearMonth.of(2017, it),
                            31000.månedlig,
                            LØNNSINNTEKT,
                            "hva som helst",
                            "hva som helst",
                        )
                    },
                ),
            )
        assertEquals(3, inntekter.antallMåneder())
    }

    @Test
    fun `Gir error hvis inntekter for sykepengegrunnlag har mer enn 3 inntektsmåneder`() {
        val inntekter =
            listOf(
                ArbeidsgiverInntekt(
                    "orgnummer",
                    (1..4).map {
                        ArbeidsgiverInntekt.MånedligInntekt(
                            YearMonth.of(2017, it),
                            31000.månedlig,
                            LØNNSINNTEKT,
                            "hva som helst",
                            "hva som helst",
                        )
                    },
                ),
            )
        assertThrows<IllegalArgumentException> {
            InntektForSykepengegrunnlag(inntekter = inntekter)
        }
    }

    @Test
    fun `Frilansoppdrag med inntekt fra oppdragsgiveren gir funksjonell feil`() {
        val aktivitetslogg = Aktivitetslogg()
        val inntektForSykepengegrunnlag = lagStandardSykepengegrunnlag("orgnummer", 31000.månedlig, 1.april(2017))
        val arbeidsforhold =
            Vilkårsgrunnlag.Arbeidsforhold(
                "orgnummer",
                1.januar(2017),
                28.februar(2017),
                Vilkårsgrunnlag.Arbeidsforhold.Arbeidsforholdtype.FRILANSER,
            )
        arbeidsforhold.validerFrilans(aktivitetslogg, 1.februar(2017), emptyList(), inntektForSykepengegrunnlag)
        aktivitetslogg.assertFunksjonellFeil(Varselkode.RV_IV_3)
    }

    @Test
    fun `Frilansinntekt i en måned uten frilansoppdrag gir ikke funksjonell feil`() {
        val aktivitetslogg = Aktivitetslogg()
        val inntekter =
            listOf(
                ArbeidsgiverInntekt(
                    "orgnummer",
                    listOf(
                        ArbeidsgiverInntekt.MånedligInntekt(
                            YearMonth.of(2017, 1),
                            31000.månedlig,
                            LØNNSINNTEKT,
                            "hva som helst",
                            "hva som helst",
                        ),
                    ),
                ),
            )
        val inntektForSykepengegrunnlag = InntektForSykepengegrunnlag(inntekter)
        val arbeidsforhold =
            Vilkårsgrunnlag.Arbeidsforhold(
                "orgnummer",
                1.februar(2017),
                28.februar(2017),
                Vilkårsgrunnlag.Arbeidsforhold.Arbeidsforholdtype.FRILANSER,
            )
        arbeidsforhold.validerFrilans(aktivitetslogg, 1.februar(2017), emptyList(), inntektForSykepengegrunnlag)
        assertFalse(aktivitetslogg.harFunksjonelleFeil())
    }

    @Test
    fun `Frilansoppdrag uten inntekt fra oppdragsgiveren gir ikke funksjonell feil`() {
        val aktivitetslogg = Aktivitetslogg()
        val inntektForSykepengegrunnlag = lagStandardSykepengegrunnlag("orgnummer", 31000.månedlig, 1.april(2017))
        val arbeidsforhold =
            Vilkårsgrunnlag.Arbeidsforhold(
                "orgnummer2",
                1.januar(2017),
                31.januar(2017),
                Vilkårsgrunnlag.Arbeidsforhold.Arbeidsforholdtype.FRILANSER,
            )
        arbeidsforhold.validerFrilans(aktivitetslogg, 1.februar(2017), emptyList(), inntektForSykepengegrunnlag)
        assertFalse(aktivitetslogg.harFunksjonelleFeil())
    }

    @Test
    fun `Frilansoppdrag med inntekt fra oppdragsgiveren tre måneder før skjæringstidspunktet gir funksjonell feil`() {
        val inntektForSykepengegrunnlag = lagStandardSykepengegrunnlag("orgnummer", 31000.månedlig, 1.april(2017))
        val arbeidsforhold =
            Vilkårsgrunnlag.Arbeidsforhold(
                "orgnummer",
                1.januar(2017),
                31.januar(2017),
                Vilkårsgrunnlag.Arbeidsforhold.Arbeidsforholdtype.FRILANSER,
            )
        val aktivitetslogg = Aktivitetslogg()
        arbeidsforhold.validerFrilans(aktivitetslogg, 1.april(2017), emptyList(), inntektForSykepengegrunnlag)
        aktivitetslogg.assertFunksjonellFeil(Varselkode.RV_IV_3)
    }

    @Test
    fun `Frilansoppdrag uten inntekt fra oppdragsgiveren tre måneder før skjæringstidspunktet gir ikke funksjonell feil`() {
        val inntektForSykepengegrunnlag = lagStandardSykepengegrunnlag("orgnummer", 31000.månedlig, 1.april(2017))
        val arbeidsforhold =
            Vilkårsgrunnlag.Arbeidsforhold(
                "orgnummer2",
                1.januar(2017),
                31.januar(2017),
                Vilkårsgrunnlag.Arbeidsforhold.Arbeidsforholdtype.FRILANSER,
            )
        val aktivitetslogg = Aktivitetslogg()
        arbeidsforhold.validerFrilans(aktivitetslogg, 1.april(2017), emptyList(), inntektForSykepengegrunnlag)
        assertFalse(aktivitetslogg.harFunksjonelleFeil())
    }
}
