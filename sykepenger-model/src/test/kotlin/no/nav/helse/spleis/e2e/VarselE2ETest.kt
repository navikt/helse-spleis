package no.nav.helse.spleis.e2e

import no.nav.helse.dsl.*
import no.nav.helse.februar
import no.nav.helse.hendelser.*
import no.nav.helse.januar
import no.nav.helse.mars
import no.nav.helse.person.aktivitetslogg.Varselkode
import no.nav.helse.person.aktivitetslogg.Varselkode.*
import no.nav.helse.person.infotrygdhistorikk.ArbeidsgiverUtbetalingsperiode
import no.nav.helse.person.tilstandsmaskin.TilstandType.*
import no.nav.helse.spleis.e2e.AktivitetsloggFilter.Companion.filter
import no.nav.helse.utbetalingslinjer.Oppdragstatus
import no.nav.helse.økonomi.Prosentdel.Companion.prosent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class VarselE2ETest : AbstractDslTest() {
    @Test
    fun `varsel - Sykmeldingen er tilbakedatert, vurder fra og med dato for utbetaling`() {
        a1 {
            håndterSøknad(
                Søknad.Søknadsperiode.Sykdom(1.januar, 31.januar, 100.prosent),
                merknaderFraSykmelding = listOf(Søknad.Merknad("UGYLDIG_TILBAKEDATERING")),
            )
            assertVarsel(RV_SØ_3, 1.vedtaksperiode.filter())
        }
    }

    @Test
    fun `varsel - Perioden er avslått på grunn av at den sykmeldte ikke er medlem av Folketrygden`() {
        a1 {
            håndterSykmelding(januar)
            håndterSøknad(januar)
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar))
            håndterVilkårsgrunnlag(medlemskapstatus = Medlemskapsvurdering.Medlemskapstatus.Nei)
            håndterYtelser(1.vedtaksperiode, medlemskapsvurderingResultat = Medlemskapsvurdering.Medlemskapstatus.Nei)

            assertVarsel(RV_MV_2, 1.vedtaksperiode.filter())
        }
    }

    @Test
    fun `varsel - Endrer tidligere oppdrag, Kontroller simuleringen`() {
        a1 {
            nyttVedtak(3.januar til 26.januar)
            nullstillTilstandsendringer()

            håndterOverstyrTidslinje((20.januar til 22.januar).map { manuellFeriedag(it) })
            håndterYtelser(1.vedtaksperiode)
            assertVarsler(listOf(Varselkode.RV_UT_23), 1.vedtaksperiode.filter())
            håndterSimulering(1.vedtaksperiode)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode, true)
            håndterUtbetalt()

            håndterOverstyrTidslinje((23.januar til 23.januar).map { manuellFeriedag(it) })
            håndterYtelser(1.vedtaksperiode)
            assertVarsler(listOf(Varselkode.RV_UT_23), 1.vedtaksperiode.filter())
        }
    }

    @Test
    fun `varsel - Det er institusjonsopphold i perioden - Vurder retten til sykepenger`() {
        a1 {
            nyttVedtak(januar)
            håndterOverstyrTidslinje(listOf(ManuellOverskrivingDag(17.januar, Dagtype.Feriedag)))
            håndterYtelser(
                1.vedtaksperiode,
                institusjonsoppholdsperioder = listOf(Institusjonsopphold.Institusjonsoppholdsperiode(1.januar, 31.januar)),
            )

            assertVarsler(listOf(RV_AY_9, Varselkode.RV_UT_23), 1.vedtaksperiode.filter())
        }
    }

    @Test
    fun `varsel - Utbetalingen ble gjennomført, men med advarsel`() {
        a1 {
            tilGodkjenning(januar)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
            håndterUtbetalt(status = Oppdragstatus.AKSEPTERT_MED_FEIL)
            assertInfo("Utbetalingen ble gjennomført, men med advarsel", AktivitetsloggFilter.arbeidsgiver(a1))
        }
    }

    @Test
    fun `varsel revurdering - Støtter ikke overgang fra infotrygd for flere arbeidsgivere`() {
        a1 {
            nyttVedtak(januar)
            håndterOverstyrTidslinje(listOf(ManuellOverskrivingDag(17.januar, Dagtype.Feriedag)))
            håndterUtbetalingshistorikkEtterInfotrygdendring()
            håndterYtelser(1.vedtaksperiode)
            assertVarsler(listOf(Varselkode.RV_UT_23), 1.vedtaksperiode.filter())
            assertIngenFunksjonelleFeil(1.vedtaksperiode.filter())
        }
    }

    @Test
    fun `varsel revurdering - Forlenger en Infotrygdperiode på tvers av arbeidsgivere`() {
        a1 {
            nyttVedtak(januar)
            forlengVedtak(februar)
            håndterOverstyrTidslinje(listOf(ManuellOverskrivingDag(17.februar, Dagtype.Feriedag)))
            håndterUtbetalingshistorikkEtterInfotrygdendring(
                utbetalinger = listOf(ArbeidsgiverUtbetalingsperiode(a1, 17.januar, 31.januar)),
            )
            håndterYtelser(1.vedtaksperiode)
            assertVarsel(RV_IT_3, 1.vedtaksperiode.filter())
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
            håndterYtelser(2.vedtaksperiode)
            assertVarsel(RV_IT_14, 2.vedtaksperiode.filter())
            assertIngenFunksjonelleFeil(2.vedtaksperiode.filter())
        }
    }

    @Test
    fun `varsel - skjæringstidspunkt endres som følge av historikk fra IT`() {
        a1 {
            håndterSøknad(10.januar til 25.januar)
            håndterSøknad(26.januar til 31.januar)
            håndterArbeidsgiveropplysninger(listOf(10.januar til 25.januar))
            håndterVilkårsgrunnlag(2.vedtaksperiode)
            nullstillTilstandsendringer()
            assertEquals(listOf(10.januar til 25.januar), inspektør.venteperiode(1.vedtaksperiode))
            håndterUtbetalingshistorikkEtterInfotrygdendring(
                utbetalinger = listOf(ArbeidsgiverUtbetalingsperiode(a1, 1.januar, 9.januar)),
            )
            assertEquals(emptyList<Periode>(), inspektør.venteperiode(1.vedtaksperiode))
            håndterVilkårsgrunnlag(1.vedtaksperiode)
            håndterYtelser(1.vedtaksperiode)

            assertVarsler(listOf(RV_IT_14), 1.vedtaksperiode.filter())

            assertVarsler(emptyList(), 2.vedtaksperiode.filter())
            assertTilstander(
                1.vedtaksperiode,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
                AVVENTER_SYKEPENGEGRUNNLAG,
                AVVENTER_HISTORIKK,
                AVVENTER_SIMULERING,
            )
            assertTilstander(2.vedtaksperiode, AVVENTER_HISTORIKK, AVVENTER_BLOKKERENDE_PERIODE)
        }
    }

    @Test
    fun `varsel - skjæringstidspunkt endres som følge av historikk fra IT - forlengelse`() {
        a1 {
            nyttVedtak(10.februar til 28.februar)
            håndterSykmelding(Sykmeldingsperiode(1.mars, 31.mars))
            håndterSøknad(mars)

            assertEquals(listOf(10.februar til 25.februar), inspektør.venteperiode(1.vedtaksperiode))
            håndterUtbetalingshistorikkEtterInfotrygdendring(
                listOf(ArbeidsgiverUtbetalingsperiode(a1, 5.februar, 11.februar)),
            )
            assertEquals(emptyList<Periode>(), inspektør.venteperiode(1.vedtaksperiode))

            håndterVilkårsgrunnlag(1.vedtaksperiode)
            assertVarsel(RV_IV_7, 1.vedtaksperiode.filter())

            håndterYtelser(1.vedtaksperiode)
            assertVarsel(RV_IT_3, 1.vedtaksperiode.filter())
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_SIMULERING_REVURDERING)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)
        }
    }
}
