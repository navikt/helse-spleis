package no.nav.helse.spleis

import no.nav.helse.dto.SimuleringResultatDto
import no.nav.helse.februar
import no.nav.helse.hendelser.*
import no.nav.helse.hendelser.InntekterForBeregning.Inntektsperiode
import no.nav.helse.hendelser.Søknad.Søknadsperiode
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Sykdom
import no.nav.helse.hendelser.Vilkårsgrunnlag.Arbeidsforhold.Arbeidsforholdtype
import no.nav.helse.nyttFødselsnummer
import no.nav.helse.person.Person
import no.nav.helse.person.infotrygdhistorikk.InfotrygdhistorikkElement
import no.nav.helse.spleis.testhelpers.TestObservatør
import no.nav.helse.spleis.testhelpers.inntektperioderForSykepengegrunnlag
import no.nav.helse.utbetalingslinjer.Oppdragstatus
import no.nav.helse.utbetalingslinjer.Oppdragstatus.AKSEPTERT
import no.nav.helse.økonomi.Inntekt
import no.nav.helse.økonomi.Inntekt.Companion.månedlig
import no.nav.helse.økonomi.Prosentdel.Companion.prosent
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.util.*

internal abstract class AbstractObservableTest {
    // unikt per testinstans - trygt å dele database med andre tester uten kollisjon
    protected val UNG_PERSON_FNR = nyttFødselsnummer()

    protected companion object {
        val UNG_PERSON_FØDSELSDATO = 12.februar(1992)
        const val ORGNUMMER = "987654321"
        val INNTEKTSMELDING_ID: UUID = UUID.randomUUID()
        val SØKNAD_ID: UUID = UUID.randomUUID()
        val SYKMELDING_ID: UUID = UUID.randomUUID()
        val INNTEKT: Inntekt = 31000.00.månedlig
        val FOM: LocalDate = LocalDate.of(2018, 1, 1)
        val TOM: LocalDate = LocalDate.of(2018, 1, 30)
    }

    protected lateinit var person: Person
    internal lateinit var observatør: TestObservatør

    private val Int.vedtaksperiode: IdInnhenter get() = IdInnhenter { orgnummer -> this.vedtaksperiode(orgnummer) }

    private fun Int.vedtaksperiode(orgnummer: String) = observatør.vedtaksperiode(orgnummer, this - 1)

    protected fun sykmelding(
        id: UUID = SYKMELDING_ID,
        sykeperioder: List<Sykmeldingsperiode> = listOf(Sykmeldingsperiode(FOM, TOM)),
        orgnummer: String = ORGNUMMER,
    ): Sykmelding =
        Sykmelding(
            meldingsreferanseId = MeldingsreferanseId(id),
            behandlingsporing = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer),
            sykeperioder = sykeperioder,
        )

    protected fun søknad(
        id: UUID = SØKNAD_ID,
        vararg perioder: Søknadsperiode = arrayOf(Sykdom(FOM, TOM, 100.prosent)),
        andreInntektskilder: Boolean = false,
        sendtTilNAVEllerArbeidsgiver: LocalDate = TOM.plusDays(1),
        orgnummer: String = ORGNUMMER,
        sykmeldingSkrevet: LocalDateTime = FOM.atStartOfDay(),
        egenmeldinger: List<Periode> = emptyList(),
    ): Søknad =
        Søknad(
            meldingsreferanseId = MeldingsreferanseId(id),
            behandlingsporing = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer),
            perioder = listOf(*perioder),
            andreInntektskilder = andreInntektskilder,
            ikkeJobbetIDetSisteFraAnnetArbeidsforhold = false,
            sendtTilNAVEllerArbeidsgiver = sendtTilNAVEllerArbeidsgiver.atStartOfDay(),
            permittert = false,
            merknaderFraSykmelding = emptyList(),
            sykmeldingSkrevet = sykmeldingSkrevet,
            opprinneligSendt = null,
            utenlandskSykmelding = false,
            arbeidUtenforNorge = false,
            sendTilGosys = false,
            yrkesskade = false,
            egenmeldinger = egenmeldinger,
            arbeidssituasjon = Søknad.Arbeidssituasjon.ARBEIDSTAKER,
            registrert = LocalDateTime.now(),
            inntekterFraNyeArbeidsforhold = false,
            pensjonsgivendeInntekter = null,
            harOppgittAvvikling = null,
            harOppgittNyIArbeidslivet = null,
            harOppgittVarigEndring = null,
            harOppgittOpprettholdtInntekt = null,
            harOppgittOppholdIUtlandet = null,
        )

    protected fun utbetalinghistorikk() =
        UtbetalingshistorikkEtterInfotrygdendring(
            meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
            element =
                InfotrygdhistorikkElement.opprett(
                    oppdatert = LocalDateTime.now(),
                    hendelseId = MeldingsreferanseId(UUID.randomUUID()),
                    perioder = emptyList(),
                ),
            besvart = LocalDateTime.now(),
        )

    protected fun rettighetskategori(
        vedtaksperiodeIdInnhenter: IdInnhenter = 1.vedtaksperiode,
        orgnummer: String = ORGNUMMER,
    ): Rettighetskategori =
        Rettighetskategori(
            meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
            vedtaksperiodeId = vedtaksperiodeIdInnhenter.id(orgnummer),
            skjæringstidspunkt = FOM,
            behandlingsporing = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer),
            rettighetskategoriId = UUID.randomUUID(),
            hovedkategori = Rettighetskategori.Hovedkategori.ARBEIDSTAKER,
        )

    protected fun sykepengegrunnlag(
        vedtaksperiodeIdInnhenter: IdInnhenter = 1.vedtaksperiode,
        orgnummer: String = ORGNUMMER,
    ): Sykepengegrunnlag =
        Sykepengegrunnlag(
            meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
            vedtaksperiodeId = vedtaksperiodeIdInnhenter.id(orgnummer),
            skjæringstidspunkt = FOM,
            behandlingsporing = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer),
        )

    protected fun vilkårsgrunnlag(
        vedtaksperiodeIdInnhenter: IdInnhenter = 1.vedtaksperiode,
        medlemskapstatus: Medlemskapsvurdering.Medlemskapstatus = Medlemskapsvurdering.Medlemskapstatus.Ja,
        orgnummer: String = ORGNUMMER,
        arbeidsforhold: List<Vilkårsgrunnlag.Arbeidsforhold> =
            listOf(Vilkårsgrunnlag.Arbeidsforhold(orgnummer, FOM.minusYears(1), type = Arbeidsforholdtype.ORDINÆRT)),
        inntektsvurderingForSykepengegrunnlag: InntektForSykepengegrunnlag =
            InntektForSykepengegrunnlag(
                inntekter =
                    inntektperioderForSykepengegrunnlag {
                        Periode(FOM.minusMonths(3), FOM.minusDays(1)) inntekter {
                            ORGNUMMER inntekt INNTEKT
                        }
                    },
            ),
        inntekterForOpptjeningsvurdering: InntekterForOpptjeningsvurdering =
            InntekterForOpptjeningsvurdering(
                listOf(
                    ArbeidsgiverInntekt(
                        ORGNUMMER,
                        listOf(
                            ArbeidsgiverInntekt.MånedligInntekt(
                                YearMonth.from(FOM.minusMonths(1)),
                                INNTEKT,
                                ArbeidsgiverInntekt.MånedligInntekt.Inntekttype.LØNNSINNTEKT,
                                "kontantytelse",
                                "fastloenn",
                            ),
                        ),
                    ),
                ),
            ),
    ): Vilkårsgrunnlag =
        Vilkårsgrunnlag(
            meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
            vedtaksperiodeId = vedtaksperiodeIdInnhenter.id(orgnummer).toString(),
            skjæringstidspunkt = FOM,
            behandlingsporing = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer),
            medlemskapsvurdering = Medlemskapsvurdering(medlemskapstatus),
            inntektsvurderingForSykepengegrunnlag = inntektsvurderingForSykepengegrunnlag,
            inntekterForOpptjeningsvurdering = inntekterForOpptjeningsvurdering,
            arbeidsforhold = arbeidsforhold,
            forsikringsvurderingId = null,
            opptjeningsvurderingId = null,
            medlemskapsvurderingId = null,
        )

    protected fun ytelser(
        vedtaksperiodeIdInnhenter: IdInnhenter = 1.vedtaksperiode,
        foreldrepenger: List<GradertPeriode> = emptyList(),
        svangerskapspenger: List<GradertPeriode> = emptyList(),
        pleiepenger: List<GradertPeriode> = emptyList(),
        omsorgspenger: List<GradertPeriode> = emptyList(),
        opplæringspenger: List<GradertPeriode> = emptyList(),
        institusjonsoppholdsperioder: List<Institusjonsopphold.Institusjonsoppholdsperiode> = emptyList(),
        orgnummer: String = ORGNUMMER,
        arbeidsavklaringspengerV2: List<Periode> = emptyList(),
        inntekterForBeregning: List<Inntektsperiode> = emptyList(),
        dagpenger: List<Periode> = emptyList(),
        forsikringsvurderingResultat: ForsikringsvurderingResultat? = null,
        opptjeningsvurderingResultatOk: Boolean = true,
        graderteAndreYtelser: List<GraderteAndreYtelserForBeregning> = emptyList(),
        avslagsdager: Avslagsdager? = null,
    ): Ytelser {
        val meldingsreferanseId = UUID.randomUUID()
        return Ytelser(
            meldingsreferanseId = MeldingsreferanseId(meldingsreferanseId),
            behandlingsporing = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer),
            vedtaksperiodeId = vedtaksperiodeIdInnhenter.id(orgnummer).toString(),
            foreldrepenger = Foreldrepenger(foreldrepengeytelse = foreldrepenger),
            svangerskapspenger = Svangerskapspenger(svangerskapsytelse = svangerskapspenger),
            pleiepenger =
                Pleiepenger(
                    perioder = pleiepenger,
                ),
            omsorgspenger =
                Omsorgspenger(
                    perioder = omsorgspenger,
                ),
            opplæringspenger =
                Opplæringspenger(
                    perioder = opplæringspenger,
                ),
            institusjonsopphold =
                Institusjonsopphold(
                    perioder = institusjonsoppholdsperioder,
                ),
            arbeidsavklaringspenger = Arbeidsavklaringspenger(arbeidsavklaringspengerV2),
            inntekterForBeregning = InntekterForBeregning(inntekterForBeregning),
            dagpenger = Dagpenger(dagpenger),
            forsikringsvurderingResultat = forsikringsvurderingResultat,
            opptjeningsvurderingResultatOk = opptjeningsvurderingResultatOk,
            graderteAndreYtelser = graderteAndreYtelser,
            avslagsdager = avslagsdager,
        )
    }

    protected fun simulering(
        vedtaksperiodeIdInnhenter: IdInnhenter = 1.vedtaksperiode,
        simuleringOK: Boolean = true,
        orgnummer: String = ORGNUMMER,
        fom: LocalDate = FOM.plusDays(16),
        tom: LocalDate = TOM,
        fagsystemId: String,
        fagområde: String,
        utbetalingId: UUID,
    ) = Simulering(
        meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
        vedtaksperiodeId = vedtaksperiodeIdInnhenter.id(orgnummer).toString(),
        behandlingsporing = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer),
        fagsystemId = fagsystemId,
        fagområde = fagområde,
        simuleringOK = simuleringOK,
        melding = "",
        utbetalingId = utbetalingId,
        simuleringsResultat =
            SimuleringResultatDto(
                totalbeløp = 2000,
                perioder =
                    listOf(
                        SimuleringResultatDto.SimulertPeriode(
                            fom = fom,
                            tom = tom,
                            utbetalinger =
                                listOf(
                                    SimuleringResultatDto.SimulertUtbetaling(
                                        forfallsdato = tom.plusDays(1),
                                        utbetalesTil =
                                            SimuleringResultatDto.Mottaker(
                                                id = orgnummer,
                                                navn = "Org Orgesen AS",
                                            ),
                                        feilkonto = false,
                                        detaljer =
                                            listOf(
                                                SimuleringResultatDto.Detaljer(
                                                    fom = fom,
                                                    tom = tom,
                                                    konto = "81549300",
                                                    beløp = 2000,
                                                    klassekode =
                                                        SimuleringResultatDto.Klassekode(
                                                            kode = "SPREFAG-IOP",
                                                            beskrivelse = "Sykepenger, Refusjon arbeidsgiver",
                                                        ),
                                                    uføregrad = 100,
                                                    utbetalingstype = "YTEL",
                                                    tilbakeføring = false,
                                                    sats =
                                                        SimuleringResultatDto.Sats(
                                                            sats = 1000.0,
                                                            antall = 2,
                                                            type = "DAG",
                                                        ),
                                                    refunderesOrgnummer = orgnummer,
                                                ),
                                            ),
                                    ),
                                ),
                        ),
                    ),
            ),
    )

    protected fun utbetalingsgodkjenning(
        vedtaksperiodeIdInnhenter: IdInnhenter = 1.vedtaksperiode,
        behandlingId: UUID,
        utbetalingGodkjent: Boolean = true,
        orgnummer: String = ORGNUMMER,
        automatiskBehandling: Boolean = false,
        utbetalingId: UUID,
    ) = Utbetalingsgodkjenning(
        meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
        behandlingsporing = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer),
        utbetalingId = utbetalingId,
        vedtaksperiodeId = vedtaksperiodeIdInnhenter.id(orgnummer),
        behandlingId = behandlingId,
        saksbehandler = "Ola Nordmann",
        saksbehandlerEpost = "ola.nordmann@nav.no",
        utbetalingGodkjent = utbetalingGodkjent,
        godkjenttidspunkt = LocalDateTime.now(),
        automatiskBehandling = automatiskBehandling,
    )

    protected fun utbetaling(
        vedtaksperiodeId: UUID,
        behandlingId: UUID,
        fagsystemId: String,
        status: Oppdragstatus = AKSEPTERT,
        orgnummer: String = ORGNUMMER,
        meldingsreferanseId: UUID = UUID.randomUUID(),
        utbetalingId: UUID,
    ) = UtbetalingHendelse(
        meldingsreferanseId = MeldingsreferanseId(meldingsreferanseId),
        behandlingsporing = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer),
        vedtaksperiodeId = vedtaksperiodeId,
        behandlingId = behandlingId,
        fagsystemId = fagsystemId,
        utbetalingId = utbetalingId,
        status = status,
        melding = "hei",
        avstemmingsnøkkel = 123456L,
        overføringstidspunkt = LocalDateTime.now(),
    )
}

internal fun interface IdInnhenter {
    fun id(orgnummer: String): UUID
}
