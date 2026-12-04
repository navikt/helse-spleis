package no.nav.helse.spleis.mediator.e2e

import no.nav.helse.Toggle
import no.nav.helse.flex.sykepengesoknad.kafka.ArbeidssituasjonDTO
import no.nav.helse.flex.sykepengesoknad.kafka.PeriodeDTO
import no.nav.helse.flex.sykepengesoknad.kafka.SoknadsperiodeDTO
import no.nav.helse.hendelser.Dagtype
import no.nav.helse.hendelser.ForsikringsvurderingResultat
import no.nav.helse.hendelser.ManuellOverskrivingDag
import no.nav.helse.hendelser.Periode
import no.nav.helse.hendelser.til
import no.nav.helse.januar
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import java.util.UUID

internal class SelvstendigMediatorTest : AbstractEndToEndMediatorTest() {
    @Test
    fun selvstendigsøknad() {
        nyttVedtak(3.januar til 26.januar)
        assertTilstander(
            0,
            "AVVENTER_INFOTRYGDHISTORIKK",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
            "TIL_UTBETALING",
            "AVSLUTTET",
        )
    }

    @Test
    fun `annullere utbetalt periode`() {
        nyttVedtak(januar)
        sendAnnulleringSelvstendig(0)
        sendUtbetaling()
        assertTilstander(
            0,
            "AVVENTER_INFOTRYGDHISTORIKK",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
            "TIL_UTBETALING",
            "AVSLUTTET",
            "AVVENTER_ANNULLERING",
            "TIL_ANNULLERING",
            "TIL_INFOTRYGD",
        )
    }

    @Test
    fun fisker() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.FISKER,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid =
                3.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.FISKER,
        )
        assertTilstander(
            0,
            "TIL_INFOTRYGD",
        )
    }

    @Test
    fun `jordbruker forkastes når togglen er av`() =
        Toggle.Jordbruker.disable {
            sendJordbrukersøknad()
            assertTilstander(
                0,
                "TIL_INFOTRYGD",
            )
        }

    @Test
    fun `jordbruker behandles som selvstendig når togglen er på`() =
        Toggle.Jordbruker.enable {
            sendJordbrukersøknad()
            assertTilstander(
                0,
                "AVVENTER_INFOTRYGDHISTORIKK",
                "AVVENTER_BLOKKERENDE_PERIODE",
                "AVVENTER_RETTIGHETSKATEGORI",
                "AVVENTER_VILKÅRSPRØVING",
            )
        }

    private fun sendJordbrukersøknad() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.JORDBRUKER,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid =
                3.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.JORDBRUKER,
        )
    }

    @Test
    fun annet() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.ANNET,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid =
                3.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.ANNET,
        )
        assertTilstander(
            0,
            "TIL_INFOTRYGD",
        )
    }

    @Test
    fun `overstyrer tidslinje i avventer godkjenning`() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid =
                3.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        val forsikringsvurderingId = UUID.randomUUID()
        sendVilkårsgrunnlagSelvstendig(vedtaksperiodeIndeks = 0, forsikringsvurderingId = forsikringsvurderingId)
        val forsikringsvurderingResultat =
            ForsikringsvurderingResultat(
                forsikringsvurderingId = forsikringsvurderingId,
                dekning = null,
                opphørsdato = null,
                harIndividuellForsikring = false,
                villeHattForsikringOmDenVarBetalt = false,
                harForsikringSomIkkePasserMedSøknadstype = false,
            )
        sendYtelser(
            vedtaksperiodeIndeks = 0,
            forsikringsvurderingResultat = forsikringsvurderingResultat,
            orgnummer = "SELVSTENDIG",
        )
        sendSimuleringSelvstendig(0)
        assertTilstander(
            0,
            "AVVENTER_INFOTRYGDHISTORIKK",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
        )

        sendOverstyringTidslinjeSelvstendig((3.januar til 26.januar).map { ManuellOverskrivingDag(it, Dagtype.Sykedag, grad = 80) })
        sendYtelser(
            vedtaksperiodeIndeks = 0,
            forsikringsvurderingResultat = forsikringsvurderingResultat,
            orgnummer = "SELVSTENDIG",
        )
        sendSimuleringSelvstendig(0)
        sendUtbetalingsgodkjenningSelvstendig(0, true)
        sendUtbetaling()
        assertUtbetalingTilstander(1, "NY", "IKKE_UTBETALT", "OVERFØRT", "UTBETALT")
        assertUtbetalingTilstander(0, "NY", "IKKE_UTBETALT", "FORKASTET")
        assertTilstander(
            0,
            "AVVENTER_INFOTRYGDHISTORIKK",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
            "TIL_UTBETALING",
            "AVSLUTTET",
        )
    }

    @Test
    fun `overstyrer tidslinje i avventer godkjenning med melding til nav dager`() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid =
                3.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        val forsikringsvurderingId = UUID.randomUUID()
        sendVilkårsgrunnlagSelvstendig(vedtaksperiodeIndeks = 0, forsikringsvurderingId = forsikringsvurderingId)
        sendYtelser(
            vedtaksperiodeIndeks = 0,
            forsikringsvurderingResultat =
                ForsikringsvurderingResultat(
                    forsikringsvurderingId = forsikringsvurderingId,
                    dekning = null,
                    opphørsdato = null,
                    harIndividuellForsikring = false,
                    villeHattForsikringOmDenVarBetalt = false,
                    harForsikringSomIkkePasserMedSøknadstype = false,
                ),
            orgnummer = "SELVSTENDIG",
        )
        sendSimuleringSelvstendig(0)
        assertTilstander(
            0,
            "AVVENTER_INFOTRYGDHISTORIKK",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
        )

        sendOverstyringTidslinjeSelvstendig((1.januar til 2.januar).map { ManuellOverskrivingDag(it, Dagtype.MeldingTilNavdag) })

        sendVilkårsgrunnlagSelvstendig(vedtaksperiodeIndeks = 0, forsikringsvurderingId = forsikringsvurderingId)
        sendYtelser(
            vedtaksperiodeIndeks = 0,
            forsikringsvurderingResultat =
                ForsikringsvurderingResultat(
                    forsikringsvurderingId = forsikringsvurderingId,
                    dekning = null,
                    opphørsdato = null,
                    harIndividuellForsikring = false,
                    villeHattForsikringOmDenVarBetalt = false,
                    harForsikringSomIkkePasserMedSøknadstype = false,
                ),
            orgnummer = "SELVSTENDIG",
        )
        sendSimuleringSelvstendig(0)
        sendUtbetalingsgodkjenningSelvstendig(0, true)
        sendUtbetaling()

        assertUtbetalingTilstander(1, "NY", "IKKE_UTBETALT", "OVERFØRT", "UTBETALT")
        assertUtbetalingTilstander(0, "NY", "IKKE_UTBETALT", "FORKASTET")
        assertTilstander(
            0,
            "AVVENTER_INFOTRYGDHISTORIKK",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
            "TIL_UTBETALING",
            "AVSLUTTET",
        )
    }

    @Disabled
    @Test
    fun selvstendigBarnepasserSøknad() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.BARNEPASSER,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid =
                3.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.BARNEPASSER,
        )
        val forsikringsvurderingId = UUID.randomUUID()
        sendVilkårsgrunnlagSelvstendig(vedtaksperiodeIndeks = 0, forsikringsvurderingId = forsikringsvurderingId)
        sendYtelser(
            vedtaksperiodeIndeks = 0,
            forsikringsvurderingResultat =
                ForsikringsvurderingResultat(
                    forsikringsvurderingId = forsikringsvurderingId,
                    dekning = null,
                    opphørsdato = null,
                    harIndividuellForsikring = false,
                    villeHattForsikringOmDenVarBetalt = false,
                    harForsikringSomIkkePasserMedSøknadstype = false,
                ),
            orgnummer = "SELVSTENDIG",
        )
        sendSimuleringSelvstendig(0, orgnummer = "SELVSTENDIG")
        sendUtbetalingsgodkjenningSelvstendig(0, orgnummer = "SELVSTENDIG")
        sendUtbetaling()
        assertTilstander(
            0,
            "AVVENTER_INFOTRYGDHISTORIKK",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
            "TIL_UTBETALING",
            "AVSLUTTET",
        )
    }

    @Disabled
    @Test
    fun `overstyrer tidslinje i avventer godkjenning for Barnepasser`() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.BARNEPASSER,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid =
                3.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.BARNEPASSER,
        )
        val forsikringsvurderingId = UUID.randomUUID()
        sendVilkårsgrunnlagSelvstendig(vedtaksperiodeIndeks = 0, forsikringsvurderingId = forsikringsvurderingId)
        sendYtelser(
            vedtaksperiodeIndeks = 0,
            forsikringsvurderingResultat =
                ForsikringsvurderingResultat(
                    forsikringsvurderingId = forsikringsvurderingId,
                    dekning = null,
                    opphørsdato = null,
                    harIndividuellForsikring = false,
                    villeHattForsikringOmDenVarBetalt = false,
                    harForsikringSomIkkePasserMedSøknadstype = false,
                ),
            orgnummer = "SELVSTENDIG",
        )
        sendSimuleringSelvstendig(0, orgnummer = "SELVSTENDIG")
        assertTilstander(
            0,
            "AVVENTER_INFOTRYGDHISTORIKK",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
        )

        sendOverstyringTidslinjeSelvstendig(
            (3.januar til 26.januar).map {
                ManuellOverskrivingDag(it, Dagtype.Sykedag, grad = 80)
            },
            orgnummer = "SELVSTENDIG",
        )
        sendYtelser(
            vedtaksperiodeIndeks = 0,
            orgnummer = "SELVSTENDIG",
        )
        sendSimuleringSelvstendig(0, orgnummer = "SELVSTENDIG")
        sendUtbetalingsgodkjenningSelvstendig(0, true, orgnummer = "SELVSTENDIG")
        sendUtbetaling()
        assertUtbetalingTilstander(1, "NY", "IKKE_UTBETALT", "OVERFØRT", "UTBETALT")
        assertUtbetalingTilstander(0, "NY", "IKKE_UTBETALT", "FORKASTET")
        assertTilstander(
            0,
            "AVVENTER_INFOTRYGDHISTORIKK",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
            "TIL_UTBETALING",
            "AVSLUTTET",
        )
    }

    @Test
    fun `Kaster ut selvstendig søknad med oppgitt avvikling av foretak`() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid =
                3.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
            harOppgittAvvikling = true,
        )
        assertTilstander(
            0,
            "TIL_INFOTRYGD",
        )
    }

    @Test
    fun `Kaster ut selvstendig søknad med oppgitt ny i arbeidslivet`() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid =
                3.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
            harOppgittNyIArbeidslivet = true,
        )
        assertTilstander(
            0,
            "TIL_INFOTRYGD",
        )
    }

    @Test
    fun `Kaster ut selvstendig søknad med oppgitt varig endring i inntekter`() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid =
                3.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
            harOppgittVarigEndring = true,
        )
        assertTilstander(
            0,
            "TIL_INFOTRYGD",
        )
    }

    @Test
    fun `Selvstendig søknad uten forsikring går gjennom til godkjenning`() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 3.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid =
                3.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        val forsikringsvurderingId = UUID.randomUUID()
        sendVilkårsgrunnlagSelvstendig(vedtaksperiodeIndeks = 0, forsikringsvurderingId = forsikringsvurderingId)
        sendYtelser(
            vedtaksperiodeIndeks = 0,
            forsikringsvurderingResultat =
                ForsikringsvurderingResultat(
                    forsikringsvurderingId = forsikringsvurderingId,
                    dekning = null,
                    opphørsdato = null,
                    harIndividuellForsikring = false,
                    villeHattForsikringOmDenVarBetalt = false,
                    harForsikringSomIkkePasserMedSøknadstype = false,
                ),
            orgnummer = "SELVSTENDIG",
        )
        sendSimuleringSelvstendig(0, orgnummer = "SELVSTENDIG")
        assertTilstander(
            0,
            "AVVENTER_INFOTRYGDHISTORIKK",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
        )
    }

    @Test
    fun `Selvstendig Søknad med melding til Nav dager`() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 4.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 4.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid = 1.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
            meldingTilNavDager = listOf(PeriodeDTO(fom = 1.januar, tom = 3.januar)),
        )
        val forsikringsvurderingId = UUID.randomUUID()
        sendVilkårsgrunnlagSelvstendig(vedtaksperiodeIndeks = 0, forsikringsvurderingId = forsikringsvurderingId)
        sendYtelser(
            vedtaksperiodeIndeks = 0,
            forsikringsvurderingResultat =
                ForsikringsvurderingResultat(
                    forsikringsvurderingId = forsikringsvurderingId,
                    dekning = null,
                    opphørsdato = null,
                    harIndividuellForsikring = false,
                    villeHattForsikringOmDenVarBetalt = false,
                    harForsikringSomIkkePasserMedSøknadstype = false,
                ),
            orgnummer = "SELVSTENDIG",
        )
        sendSimuleringSelvstendig(0)
        sendUtbetalingsgodkjenningSelvstendig(0)
        sendUtbetaling()
        assertTilstander(
            0,
            "AVVENTER_INFOTRYGDHISTORIKK",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
            "TIL_UTBETALING",
            "AVSLUTTET",
        )
    }

    @Test
    fun `Selvstendig søknad med melding til Nav dager i to perioder`() {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = 6.januar, tom = 26.januar, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = 6.januar, tom = 26.januar, sykmeldingsgrad = 100)),
            ventetid = 1.januar til 18.januar,
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
            meldingTilNavDager = listOf(PeriodeDTO(fom = 1.januar, tom = 3.januar), PeriodeDTO(fom = 4.januar, tom = 5.januar)),
        )
        val forsikringsvurderingId = UUID.randomUUID()
        sendVilkårsgrunnlagSelvstendig(vedtaksperiodeIndeks = 0, forsikringsvurderingId = forsikringsvurderingId)
        sendYtelser(
            vedtaksperiodeIndeks = 0,
            forsikringsvurderingResultat =
                ForsikringsvurderingResultat(
                    forsikringsvurderingId = forsikringsvurderingId,
                    dekning = null,
                    opphørsdato = null,
                    harIndividuellForsikring = false,
                    villeHattForsikringOmDenVarBetalt = false,
                    harForsikringSomIkkePasserMedSøknadstype = false,
                ),
            orgnummer = "SELVSTENDIG",
        )
        sendSimuleringSelvstendig(0)
        sendUtbetalingsgodkjenningSelvstendig(0)
        sendUtbetaling()
        assertTilstander(
            0,
            "AVVENTER_INFOTRYGDHISTORIKK",
            "AVVENTER_BLOKKERENDE_PERIODE",
            "AVVENTER_RETTIGHETSKATEGORI",
            "AVVENTER_VILKÅRSPRØVING",
            "AVVENTER_SYKEPENGEGRUNNLAG",
            "AVVENTER_HISTORIKK",
            "AVVENTER_SIMULERING",
            "AVVENTER_GODKJENNING",
            "TIL_UTBETALING",
            "AVSLUTTET",
        )
    }

    private fun nyttVedtak(periode: Periode) {
        sendNySøknadSelvstendig(
            SoknadsperiodeDTO(fom = periode.start, tom = periode.endInclusive, sykmeldingsgrad = 100),
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        sendSelvstendigsøknad(
            perioder = listOf(SoknadsperiodeDTO(fom = periode.start, tom = periode.endInclusive, sykmeldingsgrad = 100)),
            ventetid =
                periode.start til periode.start.plusDays(15),
            arbeidssituasjon = ArbeidssituasjonDTO.SELVSTENDIG_NARINGSDRIVENDE,
        )
        val forsikringsvurderingId = UUID.randomUUID()
        sendVilkårsgrunnlagSelvstendig(vedtaksperiodeIndeks = 0, forsikringsvurderingId = forsikringsvurderingId)
        sendYtelser(
            vedtaksperiodeIndeks = 0,
            forsikringsvurderingResultat =
                ForsikringsvurderingResultat(
                    forsikringsvurderingId = forsikringsvurderingId,
                    dekning = null,
                    opphørsdato = null,
                    harIndividuellForsikring = false,
                    villeHattForsikringOmDenVarBetalt = false,
                    harForsikringSomIkkePasserMedSøknadstype = false,
                ),
            orgnummer = "SELVSTENDIG",
        )
        sendSimuleringSelvstendig(0)
        sendUtbetalingsgodkjenningSelvstendig(0)
        sendUtbetaling()
    }
}
