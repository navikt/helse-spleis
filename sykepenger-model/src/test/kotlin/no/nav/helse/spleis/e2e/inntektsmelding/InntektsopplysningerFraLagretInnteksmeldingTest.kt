package no.nav.helse.spleis.e2e.inntektsmelding

import no.nav.helse.dsl.*
import no.nav.helse.februar
import no.nav.helse.hendelser.Avsender.ARBEIDSGIVER
import no.nav.helse.hendelser.Dagtype
import no.nav.helse.hendelser.ManuellOverskrivingDag
import no.nav.helse.hendelser.MeldingsreferanseId
import no.nav.helse.hendelser.til
import no.nav.helse.inspectors.beløp
import no.nav.helse.inspectors.hendelseId
import no.nav.helse.januar
import no.nav.helse.person.aktivitetslogg.Varselkode
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_IM_27
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_IV_10
import no.nav.helse.person.beløp.Beløpstidslinje
import no.nav.helse.person.beløp.Kilde
import no.nav.helse.person.tilstandsmaskin.TilstandType
import no.nav.helse.person.tilstandsmaskin.TilstandType.*
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertNull
import java.time.LocalDateTime
import java.util.*

internal class InntektsopplysningerFraLagretInnteksmeldingTest : AbstractDslTest() {
    @Test
    fun `periode i AvventerInntektsmelding`() {
        a1 {
            håndterSøknad(januar)
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
            assertNull(inspektør.faktaavklartInntekt(1.vedtaksperiode))
            assertEquals(Beløpstidslinje(), inspektør.refusjon(1.vedtaksperiode))

            val inntektssmeldingMeldingsreferanseId = MeldingsreferanseId(UUID.randomUUID())
            val inntektsmeldingMottatt = LocalDateTime.now().minusYears(3)

            håndterInntektsopplysningerFraLagretInnteksmelding(
                vedtaksperiodeId = 1.vedtaksperiode,
                inntekt = INNTEKT,
                refusjon = INNTEKT * 0.8,
                inntektssmeldingMeldingsreferanseId = inntektssmeldingMeldingsreferanseId,
                inntektsmeldingMottatt = inntektsmeldingMottatt,
            )
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_VILKÅRSPRØVING)
            assertVarsler(1.vedtaksperiode, RV_IM_27)

            inspektør.faktaavklartInntekt(1.vedtaksperiode).apply {
                assertEquals(this?.beløp, INNTEKT)
                assertEquals(this?.hendelseId, inntektssmeldingMeldingsreferanseId.id)
            }

            val forventetRefusjonstidslinje =
                Beløpstidslinje.fra(
                    periode = januar,
                    beløp = INNTEKT * 0.8,
                    kilde = Kilde(inntektssmeldingMeldingsreferanseId, ARBEIDSGIVER, inntektsmeldingMottatt),
                )

            assertEquals(forventetRefusjonstidslinje, inspektør.refusjon(1.vedtaksperiode))

            assertEquals(inntektssmeldingMeldingsreferanseId.id to 1.vedtaksperiode, observatør.inntektsmeldingHåndtert.single())
        }
    }

    @Test
    fun `periode i AvventerGodkjenning etter bruk av inntekt fra a-ordningen`() {
        a1 {
            tilGodkjenningMedInntektFraAOrdningen()
            assertInntektsgrunnlag(1.januar, forventetAntallArbeidsgivere = 1) {
                assertInntektsgrunnlag(a1, INNTEKT, forventetkilde = Arbeidstakerkilde.AOrdningen)
            }

            val inntektssmeldingMeldingsreferanseId = MeldingsreferanseId(UUID.randomUUID())
            val inntektsmeldingMottatt = LocalDateTime.now().minusMonths(1)

            håndterInntektsopplysningerFraLagretInnteksmelding(
                vedtaksperiodeId = 1.vedtaksperiode,
                inntekt = INNTEKT * 1.1,
                refusjon = INNTEKT * 0.8,
                inntektssmeldingMeldingsreferanseId = inntektssmeldingMeldingsreferanseId,
                inntektsmeldingMottatt = inntektsmeldingMottatt,
            )

            assertSisteTilstand(1.vedtaksperiode, AVVENTER_HISTORIKK)
            assertVarsler(1.vedtaksperiode, RV_IV_10, RV_IM_27)
            assertInntektsgrunnlag(1.januar, forventetAntallArbeidsgivere = 1) {
                assertInntektsgrunnlag(a1, INNTEKT * 1.1, forventetKildeId = inntektssmeldingMeldingsreferanseId.id)
            }

            val forventetRefusjonstidslinje =
                Beløpstidslinje.fra(
                    periode = januar,
                    beløp = INNTEKT * 0.8,
                    kilde = Kilde(inntektssmeldingMeldingsreferanseId, ARBEIDSGIVER, inntektsmeldingMottatt),
                )
            assertEquals(forventetRefusjonstidslinje, inspektør.refusjon(1.vedtaksperiode))
            assertEquals(inntektssmeldingMeldingsreferanseId.id to 1.vedtaksperiode, observatør.inntektsmeldingHåndtert.single())
            assertEquals(
                inntektssmeldingMeldingsreferanseId.id,
                observatør.korrigertInntektsmeldingEventer.single().inntektsmeldingMeldingsreferanseId,
            )
        }
    }

    @Test
    fun `lagret inntektsmelding med samme beløp som a-ordningen gjør arbeidsgiver til kilde i vilkårsgrunnlaget`() {
        a1 {
            tilGodkjenningMedInntektFraAOrdningen()

            val inntektssmeldingMeldingsreferanseId = MeldingsreferanseId(UUID.randomUUID())
            håndterInntektsopplysningerFraLagretInnteksmelding(
                vedtaksperiodeId = 1.vedtaksperiode,
                inntekt = INNTEKT,
                refusjon = INNTEKT,
                inntektssmeldingMeldingsreferanseId = inntektssmeldingMeldingsreferanseId,
            )

            assertSisteTilstand(1.vedtaksperiode, AVVENTER_HISTORIKK)
            assertVarsler(1.vedtaksperiode, RV_IV_10, RV_IM_27)
            assertInntektsgrunnlag(1.januar, forventetAntallArbeidsgivere = 1) {
                assertInntektsgrunnlag(a1, INNTEKT, forventetKildeId = inntektssmeldingMeldingsreferanseId.id)
            }
        }
    }

    @Test
    fun `arbeidsgiveropplysninger håndteres fortsatt ikke i AvventerGodkjenning`() {
        a1 {
            tilGodkjenningMedInntektFraAOrdningen()
            nullstillTilstandsendringer()

            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar), beregnetInntekt = INNTEKT * 1.1, vedtaksperiodeId = 1.vedtaksperiode)

            assertTilstander(1.vedtaksperiode, AVVENTER_GODKJENNING)
            assertVarsler(1.vedtaksperiode, RV_IV_10)
            assertInntektsgrunnlag(1.januar, forventetAntallArbeidsgivere = 1) {
                assertInntektsgrunnlag(a1, INNTEKT, forventetkilde = Arbeidstakerkilde.AOrdningen)
            }
        }
    }

    @Test
    fun `periode i noe annet enn AvventerInntektsmelding`() {
        a1 {
            nyttVedtak(januar)
            nullstillTilstandsendringer()

            håndterInntektsopplysningerFraLagretInnteksmelding(
                vedtaksperiodeId = 1.vedtaksperiode,
                inntekt = INNTEKT,
                refusjon = INNTEKT,
            )

            assertTilstander(1.vedtaksperiode, AVSLUTTET)
            assertInfo("Håndterer ikke inntektsopplysninger fra lagret inntektsmelding i tilstand Avsluttet")
        }
    }

    @Test
    fun `annen periode enn den som er til behandling mangler inntektsmelding`() {
        a1 {
            nyttVedtak(januar, ghosts = listOf(a2))
            håndterOverstyrTidslinje((1.januar til 31.januar).map { ManuellOverskrivingDag(it, Dagtype.Svangerskapspengerdag) })
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode, true)
            håndterUtbetalt()
            håndterSøknad(februar)

            assertVarsler(1.vedtaksperiode, Varselkode.RV_VV_2, Varselkode.RV_UT_23)
        }

        a2 {
            håndterSøknad(1.januar til 9.februar)
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar))
        }

        a1 {
            håndterInntektsopplysningerFraLagretInnteksmelding(
                vedtaksperiodeId = 2.vedtaksperiode,
                inntekt = INNTEKT,
                refusjon = INNTEKT,
            )
            assertVarsler(2.vedtaksperiode, RV_IM_27)
            assertSisteTilstand(1.vedtaksperiode, TilstandType.AVVENTER_HISTORIKK_REVURDERING)
        }
    }

    private fun TestPerson.TestArbeidsgiver.tilGodkjenningMedInntektFraAOrdningen() {
        håndterSøknad(januar)
        håndterPåminnelse(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))
        håndterVilkårsgrunnlag(1.vedtaksperiode)
        håndterYtelser(1.vedtaksperiode)
        håndterSimulering(1.vedtaksperiode)
        assertSisteTilstand(1.vedtaksperiode, AVVENTER_GODKJENNING)
    }
}
