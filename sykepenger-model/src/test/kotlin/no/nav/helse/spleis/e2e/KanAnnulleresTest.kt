package no.nav.helse.spleis.e2e

import no.nav.helse.Toggle
import no.nav.helse.dsl.AbstractDslTest
import no.nav.helse.dsl.a1
import no.nav.helse.dsl.nyttVedtak
import no.nav.helse.hendelser.Dagtype
import no.nav.helse.hendelser.ManuellOverskrivingDag
import no.nav.helse.hendelser.til
import no.nav.helse.januar
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_UT_23
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVSLUTTET_UTEN_UTBETALING
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_GODKJENNING_REVURDERING
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_HISTORIKK_REVURDERING
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_RETTIGHETSKATEGORI
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_REVURDERING_TIL_UTBETALING
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_SIMULERING_REVURDERING
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_SYKEPENGEGRUNNLAG_REVURDERING
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_VILKÅRSPRØVING_REVURDERING
import no.nav.helse.person.tilstandsmaskin.TilstandType.TIL_UTBETALING
import no.nav.helse.spleis.e2e.AktivitetsloggFilter.Companion.filter
import no.nav.helse.utbetalingslinjer.Oppdragstatus
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

internal class KanAnnulleresTest : AbstractDslTest() {
    @Test
    fun `revurdering kan annulleres i hvert steg fram til godkjenning`() {
        a1 {
            nyttVedtak(januar)
            håndterOverstyrTidslinje(listOf(ManuellOverskrivingDag(31.januar, Dagtype.Sykedag, 90)))
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_HISTORIKK_REVURDERING)
            assertTrue(inspektør(1.vedtaksperiode).kanAnnulleres)

            håndterYtelser(1.vedtaksperiode)
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_SIMULERING_REVURDERING)
            assertTrue(inspektør(1.vedtaksperiode).kanAnnulleres)

            håndterSimulering(1.vedtaksperiode)
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_GODKJENNING_REVURDERING)
            assertTrue(inspektør(1.vedtaksperiode).kanAnnulleres)
            assertVarsel(RV_UT_23, 1.vedtaksperiode.filter())
        }
    }

    @Test
    fun `revurdering som venter på at forrige utbetaling skal gå gjennom kan annulleres`() {
        a1 {
            nyttVedtak(januar)
            håndterOverstyrTidslinje(listOf(ManuellOverskrivingDag(31.januar, Dagtype.Sykedag, 90)))
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
            assertSisteTilstand(1.vedtaksperiode, TIL_UTBETALING)

            håndterOverstyrTidslinje(listOf(ManuellOverskrivingDag(31.januar, Dagtype.Sykedag, 100)))
            håndterUtbetalt(status = Oppdragstatus.OVERFØRT)
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_REVURDERING_TIL_UTBETALING)
            assertTrue(inspektør(1.vedtaksperiode).kanAnnulleres)
            assertVarsel(RV_UT_23, 1.vedtaksperiode.filter())
        }
    }

    @Test
    fun `revurdering som venter på vilkårsprøving og sykepengegrunnlag kan annulleres`() =
        Toggle.AvventerSykepengegrunnlag.enable {
            a1 {
                håndterSøknad(januar)
                håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar))
                håndterVilkårsgrunnlag(1.vedtaksperiode)
                håndterSykepengegrunnlag(1.vedtaksperiode)
                håndterYtelser(1.vedtaksperiode)
                håndterSimulering(1.vedtaksperiode)
                håndterUtbetalingsgodkjenning(1.vedtaksperiode)
                håndterUtbetalt()

                håndterRettighetskategoriEndret(1.januar, UUID.randomUUID())
                assertSisteTilstand(1.vedtaksperiode, AVVENTER_VILKÅRSPRØVING_REVURDERING)
                assertTrue(inspektør(1.vedtaksperiode).kanAnnulleres)

                håndterVilkårsgrunnlag(1.vedtaksperiode)
                assertSisteTilstand(1.vedtaksperiode, AVVENTER_SYKEPENGEGRUNNLAG_REVURDERING)
                assertTrue(inspektør(1.vedtaksperiode).kanAnnulleres)
            }
        }

    @Test
    fun `revurdering som venter på rettighetskategori kan annulleres`() {
        a1 {
            nyttVedtak(januar)
            testperson.behovshåndterer.besvarRettighetskategoriAutomatisk = false
            håndterOverstyrTidslinje(
                listOf(
                    ManuellOverskrivingDag(1.januar, Dagtype.Arbeidsdag, 100),
                    ManuellOverskrivingDag(4.januar, Dagtype.Arbeidsdag, 100),
                ),
            )
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_RETTIGHETSKATEGORI)
            assertTrue(inspektør(1.vedtaksperiode).kanAnnulleres)
        }
    }

    @Test
    fun `førstegangsbehandling som venter på rettighetskategori kan ikke annulleres`() {
        testperson.behovshåndterer.besvarRettighetskategoriAutomatisk = false
        a1 {
            håndterSøknad(januar)
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar))
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_RETTIGHETSKATEGORI)
            assertFalse(inspektør(1.vedtaksperiode).kanAnnulleres)
        }
    }

    @Test
    fun `periode innenfor arbeidsgiverperioden kan ikke annulleres`() {
        a1 {
            håndterSøknad(1.januar til 16.januar)
            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertFalse(inspektør(1.vedtaksperiode).kanAnnulleres)
        }
    }
}
