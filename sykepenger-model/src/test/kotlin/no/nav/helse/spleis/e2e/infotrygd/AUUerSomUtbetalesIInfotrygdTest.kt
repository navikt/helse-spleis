package no.nav.helse.spleis.e2e.infotrygd

import no.nav.helse.dsl.AbstractDslTest
import no.nav.helse.dsl.a1
import no.nav.helse.dsl.nyttVedtak
import no.nav.helse.dsl.tilGodkjenning
import no.nav.helse.hendelser.til
import no.nav.helse.januar
import no.nav.helse.juni
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_AO_3
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_IM_8
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_IT_3
import no.nav.helse.person.infotrygdhistorikk.PersonUtbetalingsperiode
import no.nav.helse.spleis.e2e.AktivitetsloggFilter.Companion.filter
import no.nav.helse.person.tilstandsmaskin.TilstandType.*
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class AUUerSomUtbetalesIInfotrygdTest : AbstractDslTest() {
    @Test
    fun `Vi sender ut unødvendig forespørsel når en AUU utbetales i infotrygd`() {
        a1 {
            nyPeriode(1.januar til 16.januar)
            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            håndterUtbetalingshistorikkEtterInfotrygdendring(listOf(PersonUtbetalingsperiode(a1, 2.januar, 31.januar)))
            assertEquals(
                "AVSLUTTET_UTEN_UTBETALING",
                observatør.overlappendeInfotrygdperioder
                    .last()
                    .overlappendeInfotrygdperioder
                    .single()
                    .vedtaksperiodetilstand,
            )

            assertEquals(
                0,
                observatør.trengerArbeidsgiveropplysningerVedtaksperioder.count {
                    it.opplysninger.vedtaksperiodeId ==
                        1.vedtaksperiode
                },
            )
            assertSisteForkastetTilstand(1.vedtaksperiode, TIL_INFOTRYGD)
            håndterAnmodningOmForkasting(1.vedtaksperiode)
        }
    }

    @Test
    fun `utbetalt i infotrygd rett før`() {
        a1 {
            nyPeriode(2.januar til 16.januar)
            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            håndterUtbetalingshistorikkEtterInfotrygdendring(listOf(PersonUtbetalingsperiode(a1, 1.januar, 1.januar)))
            assertSisteForkastetTilstand(1.vedtaksperiode, TIL_INFOTRYGD)
        }
    }

    @Test
    fun `utbetalt i It med 1 dags gap og ikke forkasta`() {
        a1 {
            nyPeriode(3.januar til 16.januar)
            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            håndterUtbetalingshistorikkEtterInfotrygdendring(listOf(PersonUtbetalingsperiode(a1, 1.januar, 1.januar)))
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
        }
    }

    @Test
    fun `perioder langt frem i tid som står til godkjenning`() {
        a1 {
            nyPeriode(1.januar til 5.januar)
            nyPeriode(6.januar til 16.januar)
            tilGodkjenning(juni)

            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertSisteTilstand(2.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertSisteTilstand(3.vedtaksperiode, AVVENTER_GODKJENNING)

            håndterUtbetalingshistorikkEtterInfotrygdendring(listOf(PersonUtbetalingsperiode(a1, 1.januar, 1.januar)))

            assertSisteForkastetTilstand(1.vedtaksperiode, TIL_INFOTRYGD)
            assertSisteForkastetTilstand(2.vedtaksperiode, TIL_INFOTRYGD)
            assertSisteForkastetTilstand(3.vedtaksperiode, TIL_INFOTRYGD)
        }
    }

    // Infotrygd utbetaler 10.–16. januar, inne i arbeidsgiverperioden til en AUU på 1.–16. januar.
    // Hva som skjer med AUU-en, avhenger av om den har inntekt.

    @Test
    fun `AUU uten inntekt forkastes når Infotrygd utbetaler i arbeidsgiverperioden`() {
        a1 {
            nyPeriode(1.januar til 16.januar)
            håndterUtbetalingshistorikkEtterInfotrygdendring(listOf(PersonUtbetalingsperiode(a1, 10.januar, 16.januar)))
            assertSisteForkastetTilstand(1.vedtaksperiode, TIL_INFOTRYGD)
        }
    }

    @Test
    fun `AUU uten inntekt forkastes sammen med forlengelse som venter på inntektsmelding`() {
        a1 {
            nyPeriode(1.januar til 16.januar)
            nyPeriode(17.januar til 31.januar)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)

            håndterUtbetalingshistorikkEtterInfotrygdendring(listOf(PersonUtbetalingsperiode(a1, 10.januar, 16.januar)))

            assertSisteForkastetTilstand(1.vedtaksperiode, TIL_INFOTRYGD)
            assertSisteForkastetTilstand(2.vedtaksperiode, TIL_INFOTRYGD)
        }
    }

    @Test
    fun `AUU med inntekt fra forlengelse til godkjenning går selv til godkjenning når Infotrygd utbetaler i arbeidsgiverperioden`() {
        a1 {
            nyPeriode(1.januar til 16.januar)
            tilGodkjenning(17.januar til 31.januar, arbeidsgiverperiode = listOf(1.januar til 16.januar))

            håndterUtbetalingshistorikkEtterInfotrygdendring(listOf(PersonUtbetalingsperiode(a1, 10.januar, 16.januar)))
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_HISTORIKK)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)

            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)

            assertSisteTilstand(1.vedtaksperiode, AVVENTER_GODKJENNING)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)
            assertVarsler(listOf(RV_IT_3), 1.vedtaksperiode.filter())
        }
    }

    @Test
    fun `AUU med inntekt fra forlengelse med vedtak går selv til godkjenning når Infotrygd utbetaler i arbeidsgiverperioden`() {
        a1 {
            nyPeriode(1.januar til 16.januar)
            nyttVedtak(17.januar til 31.januar, arbeidsgiverperiode = listOf(1.januar til 16.januar))

            håndterUtbetalingshistorikkEtterInfotrygdendring(listOf(PersonUtbetalingsperiode(a1, 10.januar, 16.januar)))
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_HISTORIKK)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_REVURDERING)

            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)

            assertSisteTilstand(1.vedtaksperiode, AVVENTER_GODKJENNING)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_REVURDERING)
            assertVarsler(listOf(RV_IT_3), 1.vedtaksperiode.filter())
        }
    }

    @Test
    fun `AUU med selvbestemte arbeidsgiveropplysninger går til godkjenning når Infotrygd utbetaler i arbeidsgiverperioden`() {
        a1 {
            nyPeriode(1.januar til 16.januar)
            håndterSelvbestemtArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                begrunnelseForReduksjonEllerIkkeUtbetalt = "ManglerOpptjening",
                vedtaksperiodeId = 1.vedtaksperiode,
            )
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_VILKÅRSPRØVING)

            håndterUtbetalingshistorikkEtterInfotrygdendring(listOf(PersonUtbetalingsperiode(a1, 10.januar, 16.januar)))
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_VILKÅRSPRØVING)

            håndterVilkårsgrunnlag(1.vedtaksperiode)
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)

            assertSisteTilstand(1.vedtaksperiode, AVVENTER_GODKJENNING)
            assertVarsler(listOf(RV_AO_3, RV_IM_8, RV_IT_3), 1.vedtaksperiode.filter())
        }
    }

    @Test
    fun `bare AUU-en som overlapper med Infotrygd forkastes når arbeidsgiverperioden er delt i to AUU-er`() {
        a1 {
            nyPeriode(1.januar til 10.januar)
            nyPeriode(11.januar til 16.januar)
            håndterUtbetalingshistorikkEtterInfotrygdendring(listOf(PersonUtbetalingsperiode(a1, 12.januar, 16.januar)))

            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertSisteForkastetTilstand(2.vedtaksperiode, TIL_INFOTRYGD)
        }
    }
}
