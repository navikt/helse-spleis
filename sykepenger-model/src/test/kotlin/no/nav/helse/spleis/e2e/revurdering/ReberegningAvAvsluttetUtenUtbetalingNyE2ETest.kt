package no.nav.helse.spleis.e2e.revurdering

import no.nav.helse.*
import no.nav.helse.dsl.*
import no.nav.helse.hendelser.*
import no.nav.helse.hendelser.Arbeidsgiveropplysning.Companion.fraInntektsmelding
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Ferie
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Sykdom
import no.nav.helse.inspectors.inspektør
import no.nav.helse.person.Behandlinger.Behandling.Tilstand.AvsluttetUtenVedtak
import no.nav.helse.person.aktivitetslogg.Varselkode
import no.nav.helse.person.aktivitetslogg.Varselkode.*
import no.nav.helse.person.infotrygdhistorikk.ArbeidsgiverUtbetalingsperiode
import no.nav.helse.person.infotrygdhistorikk.PersonUtbetalingsperiode
import no.nav.helse.person.tilstandsmaskin.TilstandType.*
import no.nav.helse.spleis.e2e.AktivitetsloggFilter.Companion.filter
import no.nav.helse.spleis.e2e.enesteGodkjenningsbehovSomFølgeAv
import no.nav.helse.sykdomstidslinje.Dag
import no.nav.helse.økonomi.Inntekt.Companion.daglig
import no.nav.helse.økonomi.Inntekt.Companion.månedlig
import no.nav.helse.økonomi.Prosentdel.Companion.prosent
import no.nav.helse.økonomi.inspectors.inspektør
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

internal class ReberegningAvAvsluttetUtenUtbetalingNyE2ETest : AbstractDslTest() {
    @Test
    fun `arbeidsgiver opplyser om egenmeldinger og bruker opplyser om ferie`() =
        a1 {
            håndterSøknad(Sykdom(1.februar, 10.februar, 100.prosent))
            assertTilstander(
                1.vedtaksperiode,
                START,
                AVVENTER_INFOTRYGDHISTORIKK,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
            )

            nullstillTilstandsendringer()
            håndterSøknad(Sykdom(10.januar, 28.januar, 100.prosent), Ferie(10.januar, 28.januar))
            håndterSelvbestemtArbeidsgiveropplysninger(listOf(10.januar til 25.januar), beregnetInntekt = INNTEKT)

            assertEquals("UUUGG UUUUUGG UUUUFFF", inspektør.vedtaksperiodeSykdomstidslinje(2.vedtaksperiode).toShortString())
            assertTilstander(
                1.vedtaksperiode,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_INNTEKTSMELDING,
            )
            assertTilstander(
                2.vedtaksperiode,
                START,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
            )
        }

    @Test
    fun `omgjøre kort periode etter mottatt im - med eldre utbetalt periode`() {
        a1 {
            nyttVedtak(januar)
            nyPeriode(10.august til 20.august)
            håndterSelvbestemtArbeidsgiveropplysninger(
                listOf(1.august til 16.august),
                beregnetInntekt = INNTEKT,
            )
            assertVarsel(RV_AO_3, 2.vedtaksperiode.filter())
            håndterVilkårsgrunnlag(2.vedtaksperiode)
            håndterYtelser(2.vedtaksperiode)
            håndterSimulering(2.vedtaksperiode)

            val førsteUtbetaling = inspektør.utbetaling(0)
            inspektør.utbetaling(1).also { utbetalingInspektør ->
                assertNotEquals(førsteUtbetaling.korrelasjonsId, utbetalingInspektør.korrelasjonsId)
                assertNotEquals(
                    førsteUtbetaling.arbeidsgiverOppdrag.inspektør.fagsystemId(),
                    utbetalingInspektør.arbeidsgiverOppdrag.inspektør.fagsystemId(),
                )
                assertNotEquals(
                    førsteUtbetaling.personOppdrag.inspektør.fagsystemId(),
                    utbetalingInspektør.personOppdrag.inspektør.fagsystemId(),
                )
                assertEquals(1.august til 20.august, utbetalingInspektør.periode)
            }
        }
    }

    @Test
    fun `AI fjerner gammel IM - inntektsmelding på kort periode gjør at en nyere kort periode skal utbetales`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(10.januar, 20.januar))
            håndterSøknad(Sykdom(10.januar, 20.januar, 100.prosent))
            håndterSykmelding(Sykmeldingsperiode(9.februar, 20.februar))
            håndterSøknad(Sykdom(9.februar, 20.februar, 100.prosent))
            nullstillTilstandsendringer()
            håndterSelvbestemtArbeidsgiveropplysninger(listOf(10.januar til 25.januar), beregnetInntekt = INNTEKT)
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(
                2.vedtaksperiode,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
            )
            assertFalse(
                (21.januar til 25.januar).all {
                    inspektør.sykdomstidslinje[it] is Dag.UkjentDag
                },
            )
            assertVarsel(Varselkode.RV_AO_3, 2.vedtaksperiode.filter())
        }

    @Test
    fun `AI fjerner gammel IM - revurderer eldre skjæringstidspunkt`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))
            nyttVedtak(mars)
            nullstillTilstandsendringer()
            håndterKorrigerteArbeidsgiveropplysninger(listOf(1.januar til 16.januar), beregnetInntekt = INNTEKT)
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVSLUTTET, AVVENTER_REVURDERING, AVVENTER_HISTORIKK_REVURDERING)
            assertVarsel(Varselkode.RV_IM_24, 2.vedtaksperiode.filter())
            assertVarsel(Varselkode.RV_IM_4, 2.vedtaksperiode.filter())
        }

    @Test
    fun `AI fjerner gammel IM - revurderer eldre skjæringstidspunkt selv ved flere mindre perioder`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 26.januar))
            håndterSøknad(Sykdom(21.januar, 26.januar, 100.prosent))

            nyttVedtak(mars)

            nullstillTilstandsendringer()
            håndterKorrigerteArbeidsgiveropplysninger(
                listOf(10.januar til 25.januar),
                beregnetInntekt = INNTEKT,
            )

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(3.vedtaksperiode, AVSLUTTET, AVVENTER_REVURDERING, AVVENTER_HISTORIKK_REVURDERING)
            assertVarsel(Varselkode.RV_IM_24, 3.vedtaksperiode.filter())
            assertVarsel(Varselkode.RV_IM_4, 3.vedtaksperiode.filter())
        }

    @Test
    fun `AI fjerner gammel IM - gjenopptar ikke behandling dersom det er nyere periode som er utbetalt`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))
            nyttVedtak(mars)
            håndterKorrigerteArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
            )

            håndterSykmelding(Sykmeldingsperiode(1.mai, 15.mai))
            håndterSykmelding(Sykmeldingsperiode(16.mai, 28.mai))
            håndterSøknad(Sykdom(1.mai, 15.mai, 100.prosent))
            håndterSøknad(Sykdom(16.mai, 28.mai, 100.prosent))

            assertTilstander(
                1.vedtaksperiode,
                START,
                AVVENTER_INFOTRYGDHISTORIKK,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
            )
            assertTilstander(3.vedtaksperiode, START, AVVENTER_INNTEKTSMELDING, AVVENTER_AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(4.vedtaksperiode, START, AVVENTER_INNTEKTSMELDING)
            assertVarsel(Varselkode.RV_IM_24, 2.vedtaksperiode.filter())
            assertVarsel(Varselkode.RV_IM_4, 2.vedtaksperiode.filter())
        }

    @Test
    fun `revurderer ikke avsluttet periode dersom perioden fortsatt er innenfor agp etter IM`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            nullstillTilstandsendringer()
            håndterSelvbestemtArbeidsgiveropplysninger(listOf(5.januar til 20.januar), beregnetInntekt = INNTEKT)
            assertVarsel(RV_AO_3, 1.vedtaksperiode.filter())

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
        }

    @Test
    fun `avvist revurdering uten tidligere utbetaling kan forkastes`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 27.januar))
            håndterSøknad(Sykdom(21.januar, 27.januar, 100.prosent))

            håndterSelvbestemtArbeidsgiveropplysninger(
                listOf(10.januar til 25.januar),
                beregnetInntekt = INNTEKT,
            )
            assertVarsel(RV_AO_3, 2.vedtaksperiode.filter())

            håndterVilkårsgrunnlag(2.vedtaksperiode)
            håndterYtelser(2.vedtaksperiode)
            håndterSimulering(2.vedtaksperiode)

            nullstillTilstandsendringer()
            håndterUtbetalingsgodkjenning(2.vedtaksperiode, godkjent = false)
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertForkastetPeriodeTilstander(2.vedtaksperiode, AVVENTER_GODKJENNING, TIL_INFOTRYGD)
        }

    @Test
    fun `infotrygd har utbetalt perioden - vi har kun arbeidsgiverperiode`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 27.januar))
            håndterSøknad(Sykdom(21.januar, 27.januar, 100.prosent))

            håndterSelvbestemtArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
            )
            assertVarsel(RV_AO_3, 2.vedtaksperiode.filter())
            håndterVilkårsgrunnlag(1.vedtaksperiode)
            nullstillTilstandsendringer()
            håndterUtbetalingshistorikkEtterInfotrygdendring(
                ArbeidsgiverUtbetalingsperiode(a1, 17.januar, 27.januar),
            )
            håndterYtelser(1.vedtaksperiode)
            assertTilstander(1.vedtaksperiode, AVVENTER_HISTORIKK, AVVENTER_BLOKKERENDE_PERIODE, AVVENTER_HISTORIKK, AVVENTER_SIMULERING)
            assertTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)
            assertVarsel(RV_IT_3, 1.vedtaksperiode.filter())
        }

    @Test
    fun `infotrygd har utbetalt perioden - vi har ingenting`() =
        a1 {
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))
            håndterSøknad(Sykdom(21.januar, 27.januar, 100.prosent))
            håndterSelvbestemtArbeidsgiveropplysninger(listOf(1.januar til 16.januar), beregnetInntekt = INNTEKT)
            assertVarsel(RV_AO_3, 2.vedtaksperiode.filter())
            håndterVilkårsgrunnlag(1.vedtaksperiode)
            nullstillTilstandsendringer()
            håndterUtbetalingshistorikkEtterInfotrygdendring(
                PersonUtbetalingsperiode(a1, 1.januar, 27.januar),
            )
            håndterYtelser(1.vedtaksperiode)

            assertVarsel(RV_IT_3, 1.vedtaksperiode.filter())
            assertTilstander(1.vedtaksperiode, AVVENTER_HISTORIKK, AVVENTER_BLOKKERENDE_PERIODE, AVVENTER_HISTORIKK, AVVENTER_SIMULERING)
            assertTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)
        }

    @Test
    fun `infotrygd har utbetalt perioden - vi har ingenting - flere ag`() {
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))
            håndterSykmelding(Sykmeldingsperiode(21.januar, 27.januar))
            håndterSøknad(Sykdom(21.januar, 27.januar, 100.prosent))
            håndterSelvbestemtArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
            )
            assertVarsel(RV_AO_3, 2.vedtaksperiode.filter())
            håndterVilkårsgrunnlag(1.vedtaksperiode)
        }
        nullstillTilstandsendringer()
        a2 {
            håndterUtbetalingshistorikkEtterInfotrygdendring(
                PersonUtbetalingsperiode(a2, 1.januar, 27.januar),
            )
            håndterYtelser(1.vedtaksperiode)
        }
        a2 { assertVarsel(RV_IT_3, 1.vedtaksperiode.filter()) }

        a1 { assertTilstander(1.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING) }
        a2 {
            assertTilstander(1.vedtaksperiode, AVVENTER_HISTORIKK, AVVENTER_BLOKKERENDE_PERIODE, AVVENTER_HISTORIKK, AVVENTER_SIMULERING)
            assertTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)
        }
    }

    @Test
    fun `tildele utbetaling etter reberegning`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 27.januar))
            håndterSøknad(Sykdom(21.januar, 27.januar, 100.prosent))

            håndterSelvbestemtArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
            )
            assertVarsel(RV_AO_3, 2.vedtaksperiode.filter())

            håndterVilkårsgrunnlag(1.vedtaksperiode)
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)
            nullstillTilstandsendringer()
            håndterOverstyrTidslinje(listOf(ManuellOverskrivingDag(20.januar, Dagtype.Feriedag)))
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
            håndterUtbetalt()

            val vedtaksperiode1Utbetalinger = inspektør.utbetalinger(1.vedtaksperiode)
            val vedtaksperiode2Utbetalinger = inspektør.utbetalinger(2.vedtaksperiode)
            assertEquals(2, vedtaksperiode1Utbetalinger.size)
            assertEquals(0, vedtaksperiode2Utbetalinger.size)

            assertTilstander(
                1.vedtaksperiode,
                AVVENTER_GODKJENNING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_HISTORIKK,
                AVVENTER_SIMULERING,
                AVVENTER_GODKJENNING,
                TIL_UTBETALING,
                AVSLUTTET,
            )
            assertTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE, AVVENTER_HISTORIKK)
        }

    @Test
    fun `avvist omgjøring uten tidligere utbetaling forkaster nyere forlengelser`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 27.januar))
            håndterSøknad(Sykdom(21.januar, 27.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(28.januar, 27.februar))
            håndterSøknad(Sykdom(28.januar, 27.februar, 100.prosent))

            håndterArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
            )
            håndterVilkårsgrunnlag(1.vedtaksperiode)
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)

            nullstillTilstandsendringer()
            håndterUtbetalingsgodkjenning(1.vedtaksperiode, godkjent = false)

            assertForkastetPeriodeTilstander(1.vedtaksperiode, AVVENTER_GODKJENNING, TIL_INFOTRYGD)
            assertForkastetPeriodeTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE, TIL_INFOTRYGD)
            assertForkastetPeriodeTilstander(3.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE, TIL_INFOTRYGD)
        }

    @Test
    fun `AI fjerner gammel IM - avvist omgjøring uten tidligere utbetaling forkaster ikke nyere perioder`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 27.januar))
            håndterSøknad(Sykdom(21.januar, 27.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(31.januar, 27.februar))
            håndterSøknad(Sykdom(31.januar, 27.februar, 100.prosent))

            håndterSelvbestemtArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
                vedtaksperiodeId = 1.vedtaksperiode,
            )
            håndterVilkårsgrunnlag(1.vedtaksperiode)
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)

            nullstillTilstandsendringer()
            håndterUtbetalingsgodkjenning(1.vedtaksperiode, godkjent = false)

            assertForkastetPeriodeTilstander(1.vedtaksperiode, AVVENTER_GODKJENNING, TIL_INFOTRYGD)
            assertForkastetPeriodeTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE, TIL_INFOTRYGD)
            assertForkastetPeriodeTilstander(3.vedtaksperiode, AVVENTER_INNTEKTSMELDING, TIL_INFOTRYGD)
            assertVarsel(Varselkode.RV_AO_3, 1.vedtaksperiode.filter())
        }

    @Test
    fun `AI fjerner gammel IM - avvist omgjøring uten tidligere utbetaling gjenopptar nyere perioder som har inntekt`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 27.januar))
            håndterSøknad(Sykdom(21.januar, 27.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(31.januar, 27.februar))
            håndterSøknad(Sykdom(31.januar, 27.februar, 100.prosent))

            håndterSelvbestemtArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
                vedtaksperiodeId = 1.vedtaksperiode,
            )

            håndterVilkårsgrunnlag(1.vedtaksperiode)
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)

            håndterArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
            )
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_HISTORIKK)
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)

            nullstillTilstandsendringer()
            håndterUtbetalingsgodkjenning(1.vedtaksperiode, godkjent = false)

            assertForkastetPeriodeTilstander(1.vedtaksperiode, AVVENTER_GODKJENNING, TIL_INFOTRYGD)
            assertForkastetPeriodeTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE, TIL_INFOTRYGD)
            assertForkastetPeriodeTilstander(3.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE, TIL_INFOTRYGD)
            assertVarsel(Varselkode.RV_AO_3, 1.vedtaksperiode.filter())
            assertVarsel(Varselkode.RV_IM_24, 1.vedtaksperiode.filter())
        }

    @Test
    fun `inntektsmelding gjør om kort periode til arbeidsdager`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(19.januar, 20.januar))
            håndterSøknad(Sykdom(18.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 3.februar))
            håndterSøknad(Sykdom(21.januar, 3.februar, 100.prosent))

            nullstillTilstandsendringer()

            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)

            håndterArbeidsgiveropplysninger(
                listOf(10.januar til 20.januar, 28.januar til 1.februar),
                beregnetInntekt = INNTEKT,
            )

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(
                2.vedtaksperiode,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
            )

            assertTrue(inspektør.sykdomstidslinje[21.januar] is Dag.FriskHelgedag)
            assertTrue(inspektør.sykdomstidslinje[27.januar] is Dag.FriskHelgedag)

            håndterVilkårsgrunnlag(2.vedtaksperiode)
            håndterYtelser(2.vedtaksperiode)

            nullstillTilstandsendringer()

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVVENTER_SIMULERING)
        }

    @Test
    fun `AI fjerner gammel IM - støtter omgjøring om det er utbetalt en senere periode på nyere skjæringstidspunkt`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(19.januar, 20.januar))
            håndterSøknad(Sykdom(18.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 2.februar))
            håndterSøknad(Sykdom(21.januar, 2.februar, 100.prosent))

            nyttVedtak(mai)
            nullstillTilstandsendringer()

            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertSisteTilstand(2.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertSisteTilstand(3.vedtaksperiode, AVSLUTTET)

            håndterKorrigerteArbeidsgiveropplysninger(
                listOf(10.januar til 20.januar, 28.januar til 1.februar),
                beregnetInntekt = INNTEKT,
            )

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(3.vedtaksperiode, AVSLUTTET, AVVENTER_REVURDERING, AVVENTER_HISTORIKK_REVURDERING)
            assertVarsel(Varselkode.RV_IM_24, 3.vedtaksperiode.filter())
            assertVarsel(Varselkode.RV_IM_4, 3.vedtaksperiode.filter())
        }

    @Test
    fun `inntektsmelding gjør at kort periode faller utenfor agp - før vilkårsprøving`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 27.januar))
            håndterSøknad(Sykdom(21.januar, 27.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(28.januar, 31.januar))
            håndterSøknad(Sykdom(28.januar, 31.januar, 100.prosent))

            nullstillTilstandsendringer()

            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertSisteTilstand(2.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertSisteTilstand(3.vedtaksperiode, AVVENTER_INNTEKTSMELDING)

            håndterArbeidsgiveropplysninger(listOf(10.januar til 25.januar), beregnetInntekt = INNTEKT)

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(
                2.vedtaksperiode,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
            )
            assertTilstander(3.vedtaksperiode, AVVENTER_INNTEKTSMELDING, AVVENTER_BLOKKERENDE_PERIODE)

            assertEquals(
                listOf(
                    10.januar til 25.januar,
                ),
                inspektør.venteperiode(3.vedtaksperiode),
            )
        }

    @Test
    fun `AI fjerner gammel IM - inntektsmelding gjør at kort periode faller utenfor agp - etter vilkårsprøving`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 27.januar))
            håndterSøknad(Sykdom(21.januar, 27.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(28.januar, 31.januar))
            håndterSøknad(Sykdom(28.januar, 31.januar, 100.prosent))
            håndterArbeidsgiveropplysninger(listOf(12.januar til 27.januar), beregnetInntekt = INNTEKT)
            håndterVilkårsgrunnlag(3.vedtaksperiode)
            håndterYtelser(3.vedtaksperiode)
            håndterSimulering(3.vedtaksperiode)

            nullstillTilstandsendringer()

            håndterKorrigerteArbeidsgiveropplysninger(listOf(10.januar til 25.januar), beregnetInntekt = INNTEKT)

            assertVarsler(emptyList(), 1.vedtaksperiode.filter())
            assertVarsler(emptyList(), 2.vedtaksperiode.filter())
            assertVarsler(listOf(RV_IM_4, RV_IM_24), 3.vedtaksperiode.filter())

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(3.vedtaksperiode, AVVENTER_GODKJENNING, AVVENTER_BLOKKERENDE_PERIODE, AVVENTER_HISTORIKK)
        }

    @Test
    fun `revurderer ikke avsluttet periode dersom perioden fortsatt er innenfor agp etter IM selv ved flere mindre`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))
            håndterSykmelding(Sykmeldingsperiode(21.januar, 25.januar))

            håndterSøknad(Sykdom(21.januar, 25.januar, 100.prosent))

            nullstillTilstandsendringer()
            håndterSelvbestemtArbeidsgiveropplysninger(listOf(10.januar til 25.januar), beregnetInntekt = INNTEKT)
            assertVarsel(RV_AO_3, 2.vedtaksperiode.filter())

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
        }

    @Test
    fun `AI fjerner gammel IM - avsluttet periode trenger egen inntektsmelding etter at inntektsmelding treffer forrige`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(23.januar, 25.januar))
            håndterSøknad(Sykdom(23.januar, 25.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(29.januar, 29.januar))
            håndterSøknad(Sykdom(29.januar, 29.januar, 100.prosent))

            nullstillTilstandsendringer()
            håndterSelvbestemtArbeidsgiveropplysninger(listOf(5.januar til 20.januar), beregnetInntekt = INNTEKT)

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_INNTEKTSMELDING)
            assertTilstander(3.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_BLOKKERENDE_PERIODE)
        }

    @Test
    fun `AI fjerner gammel IM - avsluttet periode trenger egen inntektsmelding etter at inntektsmelding treffer forrige 2`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 25.januar))
            håndterSøknad(Sykdom(21.januar, 25.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(29.januar, 29.januar))
            håndterSøknad(Sykdom(29.januar, 29.januar, 100.prosent))

            nullstillTilstandsendringer()
            håndterSelvbestemtArbeidsgiveropplysninger(listOf(5.januar til 20.januar), beregnetInntekt = INNTEKT)

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_INNTEKTSMELDING)
            assertTilstander(3.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_BLOKKERENDE_PERIODE)
        }

    @Test
    fun `gjenopptar behandling på neste periode dersom inntektsmelding treffer avsluttet periode`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))
            håndterSykmelding(Sykmeldingsperiode(21.januar, 31.januar))
            håndterSøknad(Sykdom(21.januar, 31.januar, 100.prosent))
            håndterArbeidsgiveropplysninger(listOf(5.januar til 20.januar), beregnetInntekt = INNTEKT)
            assertTilstander(
                1.vedtaksperiode,
                START,
                AVVENTER_INFOTRYGDHISTORIKK,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
            )
            assertTilstander(
                2.vedtaksperiode,
                START,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
            )
            assertEquals(listOf(5.januar til 20.januar), inspektør.venteperiode(2.vedtaksperiode))
        }

    @Test
    fun `AI fjerner gammel IM - revurderer ved mottatt inntektsmelding - påfølgende periode med im går i vanlig løype`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 26.januar))
            håndterSøknad(Sykdom(21.januar, 26.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(30.januar, 31.januar))
            håndterSøknad(Sykdom(30.januar, 31.januar, 100.prosent))

            nullstillTilstandsendringer()
            håndterArbeidsgiveropplysninger(listOf(10.januar til 25.januar), beregnetInntekt = INNTEKT)
            håndterKorrigerteArbeidsgiveropplysninger(
                listOf(10.januar til 25.januar),
                beregnetInntekt = INNTEKT,
            )

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_INNTEKTSMELDING)
            assertTilstander(3.vedtaksperiode, AVVENTER_INNTEKTSMELDING, AVVENTER_BLOKKERENDE_PERIODE)
            assertVarsel(Varselkode.RV_IM_4, 3.vedtaksperiode.filter())
        }

    @Test
    fun `AI fjerner gammel IM - omgjører ved mottatt inntektsmelding - påfølgende periode med im går i vanlig løype - omvendt`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(12.januar, 20.januar))
            håndterSøknad(Sykdom(12.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 26.januar))
            håndterSøknad(Sykdom(21.januar, 26.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(30.januar, 31.januar))
            håndterSøknad(Sykdom(30.januar, 31.januar, 100.prosent))

            nullstillTilstandsendringer()
            håndterArbeidsgiveropplysninger(
                listOf(10.januar til 25.januar),
                beregnetInntekt = INNTEKT,
            )
            håndterKorrigerteArbeidsgiveropplysninger(
                listOf(10.januar til 25.januar),
                beregnetInntekt = INNTEKT,
            )

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_INNTEKTSMELDING)
            assertTilstander(3.vedtaksperiode, AVVENTER_INNTEKTSMELDING, AVVENTER_BLOKKERENDE_PERIODE)
            assertVarsel(Varselkode.RV_IM_4, 3.vedtaksperiode.filter())
        }

    @Test
    fun `inntektsmelding ag1 - ag1 må vente på inntekt for ag2`() {
        a1 {
            håndterSykmelding(Sykmeldingsperiode(3.januar, 18.januar))
            håndterSøknad(Sykdom(3.januar, 18.januar, 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(3.januar, 18.januar))
            håndterSøknad(Sykdom(3.januar, 18.januar, 100.prosent))
        }
        a1 {
            håndterSykmelding(Sykmeldingsperiode(19.januar, 31.januar))
            håndterSøknad(Sykdom(19.januar, 31.januar, 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(19.januar, 31.januar))
            håndterSøknad(Sykdom(19.januar, 31.januar, 100.prosent))
        }

        nullstillTilstandsendringer()
        a1 {
            håndterArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
            )
        }

        a1 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER)
        }
        a2 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
        }
    }

    @Test
    fun `inntektsmelding ag2 - ag2 må vente på inntekt for ag1`() {
        a1 {
            håndterSykmelding(Sykmeldingsperiode(3.januar, 18.januar))
            håndterSøknad(Sykdom(3.januar, 18.januar, 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(3.januar, 18.januar))
            håndterSøknad(Sykdom(3.januar, 18.januar, 100.prosent))
        }
        a1 {
            håndterSykmelding(Sykmeldingsperiode(19.januar, 31.januar))
            håndterSøknad(Sykdom(19.januar, 31.januar, 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(19.januar, 31.januar))
            håndterSøknad(Sykdom(19.januar, 31.januar, 100.prosent))
        }

        nullstillTilstandsendringer()
        a2 {
            håndterArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
            )
        }

        a1 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
        }
        a2 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER)
        }
    }

    @Test
    fun `inntektsmelding for begge arbeidsgivere - bare én av de korte periodene skal utbetales`() {
        a1 {
            håndterSykmelding(Sykmeldingsperiode(3.januar, 18.januar))
            håndterSøknad(Sykdom(3.januar, 18.januar, 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(3.januar, 18.januar))
            håndterSøknad(Sykdom(3.januar, 18.januar, 100.prosent))
        }
        a1 {
            håndterSykmelding(Sykmeldingsperiode(19.januar, 31.januar))
            håndterSøknad(Sykdom(19.januar, 31.januar, 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(19.januar, 31.januar))
            håndterSøknad(Sykdom(19.januar, 31.januar, 100.prosent))
        }

        nullstillTilstandsendringer()
        a1 {
            håndterArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
            )
        }

        a1 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER)
        }
        a2 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
        }

        nullstillTilstandsendringer()
        a2 {
            håndterArbeidsgiveropplysninger(
                listOf(3.januar til 18.januar),
                beregnetInntekt = INNTEKT,
            )
        }
        a1 {
            håndterVilkårsgrunnlag(1.vedtaksperiode)
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)
        }

        a1 {
            assertTilstander(
                1.vedtaksperiode,
                AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
                AVVENTER_SYKEPENGEGRUNNLAG,
                AVVENTER_HISTORIKK,
                AVVENTER_SIMULERING,
                AVVENTER_GODKJENNING,
            )
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER, AVVENTER_BLOKKERENDE_PERIODE)
        }
        a2 {
            assertTilstander(1.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, AVVENTER_BLOKKERENDE_PERIODE)
        }
    }

    @Test
    fun `inntektsmelding for begge arbeidsgivere - begge de korte periodene skal utbetales`() {
        a1 {
            håndterSykmelding(Sykmeldingsperiode(3.januar, 18.januar))
            håndterSøknad(Sykdom(3.januar, 18.januar, 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(3.januar, 18.januar))
            håndterSøknad(Sykdom(3.januar, 18.januar, 100.prosent))
        }
        a1 {
            håndterSykmelding(Sykmeldingsperiode(19.januar, 31.januar))
            håndterSøknad(Sykdom(19.januar, 31.januar, 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(19.januar, 31.januar))
            håndterSøknad(Sykdom(19.januar, 31.januar, 100.prosent))
        }

        nullstillTilstandsendringer()
        a1 {
            håndterArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
            )
        }

        a1 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER)
        }
        a2 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
        }

        nullstillTilstandsendringer()
        a2 {
            håndterArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
            )
        }
        a1 {
            assertTilstander(
                1.vedtaksperiode,
                AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
            )
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER, AVVENTER_BLOKKERENDE_PERIODE)
        }
        a2 {
            assertTilstander(1.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVVENTER_BLOKKERENDE_PERIODE)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, AVVENTER_BLOKKERENDE_PERIODE)
        }

        a1 {
            håndterVilkårsgrunnlag(1.vedtaksperiode)
            håndterYtelser(1.vedtaksperiode)
            val godkjennignsbehov =
                enesteGodkjenningsbehovSomFølgeAv({ 1.vedtaksperiode }) {
                    håndterSimulering(1.vedtaksperiode)
                }
            assertEquals("FLERE_ARBEIDSGIVERE", godkjennignsbehov.event.inntektskilde)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
        }

        a1 {
            assertTilstander(
                1.vedtaksperiode,
                AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
                AVVENTER_SYKEPENGEGRUNNLAG,
                AVVENTER_HISTORIKK,
                AVVENTER_SIMULERING,
                AVVENTER_GODKJENNING,
                TIL_UTBETALING,
            )
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER, AVVENTER_BLOKKERENDE_PERIODE)
        }
        a2 {
            assertTilstander(1.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVVENTER_BLOKKERENDE_PERIODE)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, AVVENTER_BLOKKERENDE_PERIODE)
        }

        nullstillTilstandsendringer()
        a1 { håndterUtbetalt() }
        a2 {
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
        }

        a1 {
            assertTilstander(1.vedtaksperiode, TIL_UTBETALING, AVSLUTTET)
            assertTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)
        }
        a2 {
            assertTilstander(
                1.vedtaksperiode,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_HISTORIKK,
                AVVENTER_SIMULERING,
                AVVENTER_GODKJENNING,
                TIL_UTBETALING,
            )
            assertTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)
        }

        nullstillTilstandsendringer()
        a2 { håndterUtbetalt() }

        a1 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET)
            assertTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE, AVVENTER_HISTORIKK)
        }
        a2 {
            assertTilstander(1.vedtaksperiode, TIL_UTBETALING, AVSLUTTET)
            assertTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)
        }
    }

    @Test
    fun `AI fjerner gammel IM - arbeidsgiver 1 er utenfor arbeidsgiverperioden, men ikke arbeidsgiver 2`() {
        a1 {
            håndterSykmelding(Sykmeldingsperiode(17.juni(2022), 21.juni(2022)))
            håndterSøknad(Sykdom(17.juni(2022), 21.juni(2022), 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(17.juni(2022), 21.juni(2022)))
            håndterSøknad(Sykdom(17.juni(2022), 21.juni(2022), 100.prosent))
        }
        a1 {
            håndterSykmelding(Sykmeldingsperiode(22.juni(2022), 3.juli(2022)))
            håndterSøknad(Sykdom(22.juni(2022), 3.juli(2022), 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(22.juni(2022), 3.juli(2022)))
            håndterSøknad(Sykdom(22.juni(2022), 3.juli(2022), 100.prosent))
        }
        a1 {
            håndterSykmelding(Sykmeldingsperiode(20.juli(2022), 28.juli(2022)))
            håndterSøknad(Sykdom(20.juli(2022), 28.juli(2022), 100.prosent))
            håndterSykmelding(Sykmeldingsperiode(29.juli(2022), 3.august(2022)))
            håndterSøknad(Sykdom(29.juli(2022), 3.august(2022), 100.prosent))
        }

        nullstillTilstandsendringer()

        a1 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
            assertTilstander(3.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(4.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING)
        }
        a2 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
        }

        nullstillTilstandsendringer()

        a1 {
            håndterSelvbestemtArbeidsgiveropplysninger(
                listOf(
                    7.juni(2022) til 7.juni(2022),
                    9.juni(2022) til 10.juni(2022),
                    17.juni(2022) til 29.juni(2022),
                ),
                beregnetInntekt = INNTEKT,
            )
        }
        a2 {
            håndterArbeidsgiveropplysninger(
                listOf(
                    17.juni(2022) til 2.juli(2022),
                ),
                beregnetInntekt = INNTEKT,
            )
        }

        a1 {
            assertTilstander(
                1.vedtaksperiode,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
            )
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
            assertTilstander(3.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(4.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING)
            assertVarsel(Varselkode.RV_AO_3, 4.vedtaksperiode.filter())
            assertVarsel(Varselkode.RV_IM_3, 4.vedtaksperiode.filter())
        }
        a2 {
            assertTilstander(
                1.vedtaksperiode,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
            )
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER)
        }
    }

    @Test
    fun `AI fjerner gammel IM - arbeidsgiver 1 er utenfor arbeidsgiverperioden, men ikke arbeidsgiver 2 - feil ved revurdering forkaster periodene`() {
        a1 {
            håndterSykmelding(Sykmeldingsperiode(17.juni(2022), 21.juni(2022)))
            håndterSøknad(Sykdom(17.juni(2022), 21.juni(2022), 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(17.juni(2022), 21.juni(2022)))
            håndterSøknad(Sykdom(17.juni(2022), 21.juni(2022), 100.prosent))
        }
        a1 {
            håndterSykmelding(Sykmeldingsperiode(22.juni(2022), 3.juli(2022)))
            håndterSøknad(Sykdom(22.juni(2022), 3.juli(2022), 100.prosent))
        }
        a2 {
            håndterSykmelding(Sykmeldingsperiode(22.juni(2022), 3.juli(2022)))
            håndterSøknad(Sykdom(22.juni(2022), 3.juli(2022), 100.prosent))
        }
        a1 {
            håndterSykmelding(Sykmeldingsperiode(20.juli(2022), 28.juli(2022)))
            håndterSøknad(Sykdom(20.juli(2022), 28.juli(2022), 100.prosent))
            håndterSykmelding(Sykmeldingsperiode(29.juli(2022), 3.august(2022)))
            håndterSøknad(Sykdom(29.juli(2022), 3.august(2022), 100.prosent))
            håndterArbeidsgiveropplysninger(
                listOf(
                    7.juni(2022) til 7.juni(2022),
                    9.juni(2022) til 10.juni(2022),
                    17.juni(2022) til 29.juni(2022),
                ),
                beregnetInntekt = INNTEKT,
                vedtaksperiodeId = 2.vedtaksperiode,
            )
        }
        a2 { håndterArbeidsgiveropplysninger(listOf(17.juni(2022) til 2.juli(2022)), beregnetInntekt = INNTEKT) }
        a1 {
            håndterVilkårsgrunnlag(2.vedtaksperiode)
            håndterYtelser(2.vedtaksperiode)
            håndterSimulering(2.vedtaksperiode)
        }

        nullstillTilstandsendringer()
        a1 { håndterUtbetalingsgodkjenning(2.vedtaksperiode, godkjent = false) }

        a1 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertForkastetPeriodeTilstander(2.vedtaksperiode, AVVENTER_GODKJENNING, TIL_INFOTRYGD)
            assertForkastetPeriodeTilstander(3.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING, TIL_INFOTRYGD)
            assertForkastetPeriodeTilstander(4.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING, TIL_INFOTRYGD)
        }
        a2 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertForkastetPeriodeTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE, TIL_INFOTRYGD)
        }
    }

    @Test
    fun `infotrygd har plutselig utbetalt`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(10.januar, 20.januar))
            håndterSøknad(Sykdom(10.januar, 20.januar, 100.prosent))
            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)

            håndterSelvbestemtArbeidsgiveropplysninger(listOf(1.januar til 16.januar), beregnetInntekt = INNTEKT)
            assertVarsel(RV_AO_3, 1.vedtaksperiode.filter())
            håndterVilkårsgrunnlag(1.vedtaksperiode)
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_GODKJENNING)

            nullstillTilstandsendringer()
            val utbetalinger = listOf(ArbeidsgiverUtbetalingsperiode(a1, 17.januar, 20.januar))
            håndterUtbetalingshistorikkEtterInfotrygdendring(*utbetalinger.toTypedArray())
            håndterYtelser(1.vedtaksperiode)

            assertTilstander(1.vedtaksperiode, AVVENTER_GODKJENNING, AVVENTER_BLOKKERENDE_PERIODE, AVVENTER_HISTORIKK, AVVENTER_SIMULERING)
            assertVarsel(RV_IT_3, 1.vedtaksperiode.filter())
        }

    @Test
    fun `omgjøring med ghost`() =
        a1 {
            val beregnetInntektA1 = 31000.månedlig

            håndterSykmelding(Sykmeldingsperiode(10.januar, 25.januar))
            håndterSøknad(Sykdom(10.januar, 25.januar, 100.prosent))
            håndterSelvbestemtArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = beregnetInntektA1,
            )
            assertVarsel(RV_AO_3, 1.vedtaksperiode.filter())
            håndterVilkårsgrunnlagFlereArbeidsgivere(1.vedtaksperiode, a1, a2)
            assertVarsel(Varselkode.RV_VV_2, 1.vedtaksperiode.filter())

            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)

            inspektør.utbetalingstidslinjer(1.vedtaksperiode)[17.januar].let {
                assertEquals(1080.daglig, it.økonomi.inspektør.arbeidsgiverbeløp)
                assertEquals(0.daglig, it.økonomi.inspektør.personbeløp)
                assertEquals(beregnetInntektA1, it.økonomi.inspektør.aktuellDagsinntekt)
            }

            assertTilstander(
                1.vedtaksperiode,
                START,
                AVVENTER_INFOTRYGDHISTORIKK,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
                AVVENTER_SYKEPENGEGRUNNLAG,
                AVVENTER_HISTORIKK,
                AVVENTER_SIMULERING,
                AVVENTER_GODKJENNING,
            )
        }

    @Test
    fun `revurdere etter at én arbeidsgiver har blitt til to`() {
        a1 {
            håndterSykmelding(Sykmeldingsperiode(1.januar, 31.januar))
            håndterSøknad(Sykdom(1.januar, 31.januar, 100.prosent))
        }
        a1 {
            håndterArbeidsgiveropplysninger(
                listOf(1.januar til 16.januar),
                beregnetInntekt = INNTEKT,
                vedtaksperiodeId = 1.vedtaksperiode,
            )
        }
        a1 { håndterVilkårsgrunnlagFlereArbeidsgivere(1.vedtaksperiode, a1, a2) }
        a1 { assertVarsel(Varselkode.RV_VV_2, 1.vedtaksperiode.filter()) }

        a1 {
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
            håndterUtbetalt()
        }

        a1 { forlengVedtak(februar) }

        a2 {
            håndterSykmelding(Sykmeldingsperiode(10.mars, 22.mars))
            håndterSøknad(Sykdom(10.mars, 22.mars, 100.prosent))
        }
        a1 {
            håndterSykmelding(Sykmeldingsperiode(1.mars, 31.mars))
            håndterSøknad(Sykdom(1.mars, 31.mars, 100.prosent))
        }

        a1 {
            håndterOverstyrTidslinje(
                listOf(
                    ManuellOverskrivingDag(27.februar, Dagtype.Feriedag),
                ),
            )
        }

        a1 {
            håndterYtelser(2.vedtaksperiode)
            assertVarsel(Varselkode.RV_UT_23, 2.vedtaksperiode.filter())
            håndterSimulering(2.vedtaksperiode)
            håndterUtbetalingsgodkjenning(2.vedtaksperiode)
            håndterUtbetalt()
        }

        nullstillTilstandsendringer()

        a1 {
            assertTilstander(1.vedtaksperiode, AVSLUTTET)
            assertTilstander(2.vedtaksperiode, AVSLUTTET)
            assertTilstander(3.vedtaksperiode, AVVENTER_HISTORIKK)
        }
        a2 { assertTilstander(1.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING) }
    }

    @Test
    fun `forkaster vedtaksperioder i revurdering som kun består av AUU`() =
        a1 {
            håndterSykmelding(Sykmeldingsperiode(10.januar, 20.januar))
            håndterSøknad(Sykdom(10.januar, 20.januar, 100.prosent))

            håndterSykmelding(Sykmeldingsperiode(21.januar, 25.januar))
            håndterSøknad(Sykdom(21.januar, 25.januar, 100.prosent))

            håndterSelvbestemtArbeidsgiveropplysninger(listOf(2.januar til 17.januar), beregnetInntekt = INNTEKT)
            assertVarsel(RV_AO_3, 2.vedtaksperiode.filter())
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_VILKÅRSPRØVING)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)

            nullstillTilstandsendringer()
            håndterSøknad(Sykdom(1.januar, 20.januar, 100.prosent))

            assertFunksjonellFeil(RV_SØ_13, 1.vedtaksperiode.filter())
            assertForkastetPeriodeTilstander(3.vedtaksperiode, START, TIL_INFOTRYGD)
            assertForkastetPeriodeTilstander(1.vedtaksperiode, AVVENTER_VILKÅRSPRØVING, TIL_INFOTRYGD)
            assertForkastetPeriodeTilstander(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE, TIL_INFOTRYGD)
        }

    @Test
    fun `AI fjerner gammel IM - Skal ikke forkaste vedtaksperioder med overlappende utbetaling som treffes av søknad som forkastes på direkten`() =
        a1 {
            håndterSøknad(Sykdom(10.januar, 20.januar, 100.prosent))
            håndterSøknad(Sykdom(21.januar, 31.januar, 100.prosent))

            håndterArbeidsgiveropplysninger(listOf(5.januar til 20.januar), beregnetInntekt = INNTEKT)
            assertTilstander(
                1.vedtaksperiode,
                START,
                AVVENTER_INFOTRYGDHISTORIKK,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
            )
            assertTilstander(
                2.vedtaksperiode,
                START,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
            )

            håndterVilkårsgrunnlag(2.vedtaksperiode)
            håndterYtelser(2.vedtaksperiode)
            håndterSimulering(2.vedtaksperiode)
            håndterUtbetalingsgodkjenning(2.vedtaksperiode)
            håndterUtbetalt()

            nullstillTilstandsendringer()

            assertEquals(5.januar, inspektør.skjæringstidspunkt(1.vedtaksperiode))
            assertEquals(5.januar, inspektør.skjæringstidspunkt(2.vedtaksperiode))

            val arbeidsgiverperioder = listOf(2.januar til 17.januar)
            håndterKorrigerteArbeidsgiveropplysninger(
                arbeidsgiverperioder,
                beregnetInntekt = INNTEKT * 1.2,
            )
            assertSkjæringstidspunktOgVenteperiode(1.vedtaksperiode, 5.januar, listOf(5.januar til 20.januar))
            assertSkjæringstidspunktOgVenteperiode(2.vedtaksperiode, 5.januar, listOf(5.januar til 20.januar))

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            assertTilstander(2.vedtaksperiode, AVSLUTTET, AVVENTER_REVURDERING, AVVENTER_HISTORIKK_REVURDERING)

            nullstillTilstandsendringer()
            håndterSøknad(Sykdom(1.januar, 20.januar, 100.prosent))

            assertTilstander(
                1.vedtaksperiode,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
            )
            assertTilstander(2.vedtaksperiode, AVVENTER_HISTORIKK_REVURDERING, AVVENTER_REVURDERING)
            assertForkastetPeriodeTilstander(3.vedtaksperiode, START, TIL_INFOTRYGD)

            håndterVilkårsgrunnlag(1.vedtaksperiode)
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_HISTORIKK)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_REVURDERING)

            assertEquals(1.januar til 20.januar, inspektør.periode(1.vedtaksperiode))
            assertEquals(21.januar til 31.januar, inspektør.periode(2.vedtaksperiode))
            assertEquals(1.januar, inspektør.skjæringstidspunkt(1.vedtaksperiode))
            assertEquals(1.januar, inspektør.skjæringstidspunkt(2.vedtaksperiode))
            assertVarsel(Varselkode.RV_IV_7, 2.vedtaksperiode.filter())
            assertVarsel(Varselkode.RV_IM_24, 2.vedtaksperiode.filter())
            assertVarsel(Varselkode.RV_IM_4, 2.vedtaksperiode.filter())
            assertVarsel(Varselkode.RV_SØ_13, 1.vedtaksperiode.filter())
        }

    @Test
    fun `allerede utbetalt i Infotrygd uten utbetaling etterpå`() =
        a1 {
            nyPeriode(2.januar til 17.januar)
            håndterUtbetalingshistorikkEtterInfotrygdendring(ArbeidsgiverUtbetalingsperiode(a1, 17.januar, 17.januar))
            assertForkastetPeriodeTilstander(
                1.vedtaksperiode,
                START,
                AVVENTER_INFOTRYGDHISTORIKK,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_AVSLUTTET_UTEN_UTBETALING,
                AVSLUTTET_UTEN_UTBETALING,
                AVVENTER_INNTEKTSMELDING,
                TIL_INFOTRYGD,
            )
        }

    @Test
    fun `AI fjerner gammel IM - omgjøring med funksjonell feil, som blir varsel, i inntektsmelding fra Altinn eller LPS`() =
        a1 {
            håndterSøknad(Sykdom(2.januar, 17.januar, 100.prosent))
            nyttVedtak(18.januar til 31.januar, arbeidsgiverperiode = listOf(2.januar til 17.januar))
            nullstillTilstandsendringer()
            val im =
                håndterKorrigerteArbeidsgiveropplysninger(
                    listOf(1.januar til 16.januar),
                    beregnetInntekt = INNTEKT,
                    begrunnelseForReduksjonEllerIkkeUtbetalt = "FiskerMedHyre",
                )

            assertEquals(emptyList<Periode>(), inspektør.vedtaksperioder(1.vedtaksperiode).inspektør.dagerNavOvertarAnsvar)
            assertEquals(2.januar, inspektør.skjæringstidspunkt(1.vedtaksperiode))
            assertTrue(im !in observatør.inntektsmeldingIkkeHåndtert)
            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            inspektør.vedtaksperioder(1.vedtaksperiode).inspektør.behandlinger.let {
                assertEquals(3, it.size)
                assertEquals(AvsluttetUtenVedtak, it[0].tilstand)
                assertEquals(AvsluttetUtenVedtak, it[1].tilstand)
                assertEquals(AvsluttetUtenVedtak, it[2].tilstand)
                assertEquals(im, it[2].kilde.meldingsreferanseId.id)
            }
            assertVarsel(Varselkode.RV_IM_24, 2.vedtaksperiode.filter())
            assertVarsel(Varselkode.RV_IM_4, 2.vedtaksperiode.filter())
            assertVarsel(Varselkode.RV_IM_8, 2.vedtaksperiode.filter())
        }

    @Test
    fun `omgjøring med funksjonell feil i inntektsmelding fra portalen`() =
        a1 {
            håndterSøknad(Sykdom(2.januar, 17.januar, 100.prosent))
            nyttVedtak(18.januar til 31.januar, arbeidsgiverperiode = listOf(2.januar til 17.januar))
            nullstillTilstandsendringer()
            val im =
                a1 {
                    håndterKorrigerteArbeidsgiveropplysninger(
                        2.vedtaksperiode,
                        *fraInntektsmelding(
                            beregnetInntekt = INNTEKT,
                            refusjon = Inntektsmelding.Refusjon(INNTEKT, null, emptyList()),
                            arbeidsgiverperioder = listOf(1.januar til 16.januar),
                            begrunnelseForReduksjonEllerIkkeUtbetalt = "FiskerMedHyre",
                            opphørAvNaturalytelser = emptyList(),
                            harFlereArbeidsforhold = false,
                            refusjonskravGyldigFra = null,
                        ).toTypedArray(),
                    )
                }
            assertVarsler(listOf(RV_IM_4, RV_IM_24, RV_IM_8), 2.vedtaksperiode.filter())
            assertEquals(2.januar, inspektør.skjæringstidspunkt(1.vedtaksperiode))
            assertInntektshistorikkForDato(INNTEKT, 2.januar, inspektør)

            assertTrue(im in observatør.inntektsmeldingHåndtert.map { it.first })
            assertFalse(im in observatør.inntektsmeldingIkkeHåndtert)

            assertTilstander(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING, AVVENTER_AVSLUTTET_UTEN_UTBETALING, AVSLUTTET_UTEN_UTBETALING)
            inspektør.vedtaksperioder(1.vedtaksperiode).inspektør.behandlinger.let {
                assertEquals(3, it.size)
                assertTrue(it.all { behalding -> behalding.tilstand == AvsluttetUtenVedtak })
                assertEquals(im, it[2].kilde.meldingsreferanseId.id)
            }
        }
}
