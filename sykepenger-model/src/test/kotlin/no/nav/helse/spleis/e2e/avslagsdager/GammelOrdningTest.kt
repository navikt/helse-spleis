package no.nav.helse.spleis.e2e.avslagsdager

import no.nav.helse.Toggle
import no.nav.helse.dsl.AbstractDslTest
import no.nav.helse.dsl.a1
import no.nav.helse.dsl.a2
import no.nav.helse.dsl.nyttVedtak
import no.nav.helse.februar
import no.nav.helse.hendelser.Avslagsdager
import no.nav.helse.hendelser.Behandlingsporing
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Sykdom
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Utlandsopphold
import no.nav.helse.hendelser.til
import no.nav.helse.januar
import no.nav.helse.person.EventSubscription
import no.nav.helse.person.GrunnlagForLøpendeVilkårId
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVSLUTTET
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVSLUTTET_UTEN_UTBETALING
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_AVSLUTTET_UTEN_UTBETALING
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_HISTORIKK_REVURDERING
import no.nav.helse.økonomi.Prosentdel.Companion.prosent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Perioder som ble fattet eller avsluttet etter gammel ordning, før behovet for avslagsdager ble skrudd på, er ikke med
 * i behovet. Et vedtak er fra gammel ordning når siste behandling har fattet vedtak uten grunnlag for løpende vilkår.
 * En AUU er fra gammel ordning når sykefraværstilfellet har et slikt vedtak som ikke slutter før AUU-en.
 */
internal class GammelOrdningTest : AbstractDslTest() {
    @Test
    fun `vedtak fattet uten grunnlag er ikke med i behovet for forlengelsen`() {
        val søknadFebruar = UUID.randomUUID()
        a1 {
            nyttVedtak(januar)
            håndterSøknad(februar, søknadId = søknadFebruar)
        }

        val behov = sisteBehov()
        assertEquals(februar, behov.periodeForLøpendeVilkår)
        val yrkesaktivitet = behov.yrkesaktiviteterForLøpendeVilkår.single()
        assertEquals(februar.toList(), yrkesaktivitet.datoer())
        assertEquals(setOf(søknadFebruar), yrkesaktivitet.søknadIder)
    }

    @Test
    fun `AUU før et vedtak fattet uten grunnlag er ikke med i behovet for forlengelsen`() {
        val søknadFebruar = UUID.randomUUID()
        a1 {
            håndterSøknad(1.januar til 16.januar)
            håndterSøknad(17.januar til 31.januar)
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar), vedtaksperiodeId = 2.vedtaksperiode)
            håndterVilkårsgrunnlag(2.vedtaksperiode)
            håndterYtelser(2.vedtaksperiode)
            håndterSimulering(2.vedtaksperiode)
            håndterUtbetalingsgodkjenning(2.vedtaksperiode)
            håndterUtbetalt()
            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            håndterSøknad(februar, søknadId = søknadFebruar)
        }

        val behov = sisteBehov()
        assertEquals(februar, behov.periodeForLøpendeVilkår)
        val yrkesaktivitet = behov.yrkesaktiviteterForLøpendeVilkår.single()
        assertEquals(februar.toList(), yrkesaktivitet.datoer())
        assertEquals(setOf(søknadFebruar), yrkesaktivitet.søknadIder)
    }

    @Test
    fun `AUU hos en annen arbeidsgiver som overlapper et vedtak fattet uten grunnlag er ikke med`() {
        a2 {
            håndterSøknad(1.januar til 10.januar)
            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
        }
        a1 {
            håndterSøknad(januar)
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar))
            håndterVilkårsgrunnlagFlereArbeidsgivere(1.vedtaksperiode, a1, a2)
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
            håndterUtbetalt()
            håndterSøknad(februar)
        }

        val behov = sisteBehov()
        assertEquals(februar, behov.periodeForLøpendeVilkår)
        assertEquals(listOf(arbeidstaker(a1)), behov.yrkesaktiviteterForLøpendeVilkår.map { it.yrkesaktivitetssporing })
    }

    @Test
    fun `revurdering av et vedtak fattet uten grunnlag tar vedtaket med i behovet`() =
        Toggle.Avslagsdagerbehov.enable {
            a1 {
                nyttVedtak(januar)
                håndterSøknad(Sykdom(1.januar, 31.januar, 100.prosent), Utlandsopphold(20.januar, 24.januar))
                assertSisteTilstand(1.vedtaksperiode, AVVENTER_HISTORIKK_REVURDERING)
            }

            val behov = sisteBehov()
            assertEquals(januar, behov.periodeForLøpendeVilkår)
            assertEquals(januar.toList(), behov.yrkesaktiviteterForLøpendeVilkår.single().datoer())
        }

    @Test
    fun `en ny søknad som overlapper et fattet vedtak, åpner vedtaket igjen`() {
        a1 {
            håndterSøknad(januar)
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar))
            håndterVilkårsgrunnlag(1.vedtaksperiode)
            håndterYtelser(1.vedtaksperiode, avslagsdager = grunnlag())
            håndterSimulering(1.vedtaksperiode)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
            håndterUtbetalt()
            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET)
        }
        a2 {
            håndterSøknad(Sykdom(10.januar, 20.januar, 100.prosent), Utlandsopphold(15.januar, 17.januar))
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING)
        }
        a1 {
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_HISTORIKK_REVURDERING)
        }
        val behov = sisteBehov()
        assertEquals(januar, behov.periodeForLøpendeVilkår)
        assertTrue(behov.yrkesaktiviteterForLøpendeVilkår.any { it.yrkesaktivitetssporing == arbeidstaker(a2) })
    }

    private fun sisteBehov(): EventSubscription.TrengerInformasjonTilBeregningEvent =
        observatør.trengerInformasjonTilBeregningEventer.last()

    private fun EventSubscription.TrengerInformasjonTilBeregningEvent.YrkesaktivitetForLøpendeVilkår.datoer() =
        sykdomstidslinje.dager.map { it.dato }

    private fun arbeidstaker(orgnummer: String) = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer)

    private fun grunnlag() =
        Avslagsdager(
            avslagsdager = emptyList(),
            grunnlagForLøpendeVilkårId = GrunnlagForLøpendeVilkårId(UUID.randomUUID()),
        )
}
