package no.nav.helse.spleis.testhelpers

import no.nav.helse.dto.SimuleringResultatDto
import no.nav.helse.hendelser.AnmodningOmForkasting
import no.nav.helse.hendelser.AnnullerUtbetaling
import no.nav.helse.hendelser.Arbeidsavklaringspenger
import no.nav.helse.hendelser.Avslagsdager
import no.nav.helse.hendelser.Arbeidsgiveropplysning
import no.nav.helse.hendelser.Arbeidsgiveropplysninger
import no.nav.helse.hendelser.Behandlingsporing
import no.nav.helse.hendelser.Dagpenger
import no.nav.helse.hendelser.Foreldrepenger
import no.nav.helse.hendelser.ForkastSykmeldingsperioder
import no.nav.helse.hendelser.ForsikringsvurderingResultat
import no.nav.helse.hendelser.GradertPeriode
import no.nav.helse.hendelser.GraderteAndreYtelserForBeregning
import no.nav.helse.hendelser.Grunnbeløpsregulering
import no.nav.helse.hendelser.IdentOpphørt
import no.nav.helse.hendelser.InntektForSykepengegrunnlag
import no.nav.helse.hendelser.InntekterForBeregning
import no.nav.helse.hendelser.InntekterForBeregning.Inntektsperiode
import no.nav.helse.hendelser.InntekterForOpptjeningsvurdering
import no.nav.helse.hendelser.Inntektsmelding
import no.nav.helse.hendelser.InntektsmeldingerReplay
import no.nav.helse.hendelser.Institusjonsopphold
import no.nav.helse.hendelser.KanIkkeBehandlesHer
import no.nav.helse.hendelser.KorrigerteArbeidsgiveropplysninger
import no.nav.helse.hendelser.ManuellOverskrivingDag
import no.nav.helse.hendelser.Medlemskapsvurdering
import no.nav.helse.hendelser.MeldingsreferanseId
import no.nav.helse.hendelser.Omsorgspenger
import no.nav.helse.hendelser.Opplæringspenger
import no.nav.helse.hendelser.OverstyrTidslinje
import no.nav.helse.hendelser.Periode
import no.nav.helse.hendelser.Pleiepenger
import no.nav.helse.hendelser.Påminnelse
import no.nav.helse.hendelser.Rettighetskategori
import no.nav.helse.hendelser.SelvbestemteArbeidsgiveropplysninger
import no.nav.helse.hendelser.Simulering
import no.nav.helse.hendelser.Svangerskapspenger
import no.nav.helse.hendelser.Sykepengegrunnlag
import no.nav.helse.hendelser.Sykmelding
import no.nav.helse.hendelser.Sykmeldingsperiode
import no.nav.helse.hendelser.Søknad
import no.nav.helse.hendelser.Søknad.PensjonsgivendeInntekt
import no.nav.helse.hendelser.UtbetalingHendelse
import no.nav.helse.hendelser.Utbetalingsgodkjenning
import no.nav.helse.hendelser.Utbetalingshistorikk
import no.nav.helse.hendelser.UtbetalingshistorikkEtterInfotrygdendring
import no.nav.helse.hendelser.VedtakFattet
import no.nav.helse.hendelser.Vilkårsgrunnlag
import no.nav.helse.hendelser.Ytelser
import no.nav.helse.person.infotrygdhistorikk.InfotrygdhistorikkElement
import no.nav.helse.person.infotrygdhistorikk.Infotrygdperiode
import no.nav.helse.person.tilstandsmaskin.TilstandType
import no.nav.helse.utbetalingslinjer.Oppdragstatus
import no.nav.helse.økonomi.Inntekt
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

internal class YrkesaktivitetHendelsefabrikk(
    private val behandlingsporing: Behandlingsporing.Yrkesaktivitet,
) {
    private val sykmeldinger = mutableListOf<Sykmelding>()
    private val søknader = mutableListOf<Søknad>()

    internal fun lagSykmelding(
        vararg sykeperioder: Sykmeldingsperiode,
        id: UUID = UUID.randomUUID(),
    ): Sykmelding =
        Sykmelding(
            meldingsreferanseId = MeldingsreferanseId(id),
            behandlingsporing = behandlingsporing,
            sykeperioder = listOf(*sykeperioder),
        ).apply {
            sykmeldinger.add(this)
        }

    internal fun lagSøknad(
        vararg perioder: Søknad.Søknadsperiode,
        andreInntektskilder: Boolean = false,
        sendtTilNAVEllerArbeidsgiver: LocalDateTime = LocalDateTime.now(),
        sykmeldingSkrevet: LocalDateTime = LocalDateTime.now().minusMonths(1),
        ikkeJobbetIDetSisteFraAnnetArbeidsforhold: Boolean = false,
        id: UUID = UUID.randomUUID(),
        merknaderFraSykmelding: List<Søknad.Merknad> = emptyList(),
        permittert: Boolean = false,
        korrigerer: UUID? = null,
        utenlandskSykmelding: Boolean = false,
        arbeidUtenforNorge: Boolean = false,
        sendTilGosys: Boolean = false,
        opprinneligSendt: LocalDate? = null,
        yrkesskade: Boolean = false,
        egenmeldinger: List<Periode> = emptyList(),
        registrert: LocalDateTime = LocalDateTime.now(),
        inntekterFraNyeArbeidsforhold: Boolean = false,
        pensjonsgivendeInntekter: List<PensjonsgivendeInntekt> = emptyList(),
        harOppgittAvvikling: Boolean? = null,
        harOppgittNyIArbeidslivet: Boolean? = null,
        harOppgittVarigEndring: Boolean? = null,
        harOppgittOpprettholdtInntekt: Boolean? = null,
        harOppgittOppholdIUtlandet: Boolean? = null,
        arbeidssituasjon: Søknad.Arbeidssituasjon,
    ): Søknad =
        Søknad(
            meldingsreferanseId = MeldingsreferanseId(id),
            behandlingsporing = behandlingsporing,
            perioder = listOf(*perioder),
            andreInntektskilder = andreInntektskilder,
            ikkeJobbetIDetSisteFraAnnetArbeidsforhold = ikkeJobbetIDetSisteFraAnnetArbeidsforhold,
            sendtTilNAVEllerArbeidsgiver = sendtTilNAVEllerArbeidsgiver,
            permittert = permittert,
            merknaderFraSykmelding = merknaderFraSykmelding,
            sykmeldingSkrevet = sykmeldingSkrevet,
            opprinneligSendt = opprinneligSendt?.atStartOfDay(),
            utenlandskSykmelding = utenlandskSykmelding,
            arbeidUtenforNorge = arbeidUtenforNorge,
            sendTilGosys = sendTilGosys,
            yrkesskade = yrkesskade,
            egenmeldinger = egenmeldinger,
            arbeidssituasjon = arbeidssituasjon,
            registrert = registrert,
            inntekterFraNyeArbeidsforhold = inntekterFraNyeArbeidsforhold,
            pensjonsgivendeInntekter = pensjonsgivendeInntekter,
            harOppgittAvvikling = harOppgittAvvikling,
            harOppgittNyIArbeidslivet = harOppgittNyIArbeidslivet,
            harOppgittVarigEndring = harOppgittVarigEndring,
            harOppgittOpprettholdtInntekt = harOppgittOpprettholdtInntekt,
            harOppgittOppholdIUtlandet = harOppgittOppholdIUtlandet,
        ).apply {
            søknader.add(this)
        }

    internal fun lagArbeidsgiveropplysninger(
        arbeidsgiverperioder: List<Periode>?,
        beregnetInntekt: Inntekt?,
        vedtaksperiodeId: UUID,
        refusjon: Inntektsmelding.Refusjon? = Inntektsmelding.Refusjon(beregnetInntekt, null, emptyList()),
        opphørAvNaturalytelser: List<Inntektsmelding.OpphørAvNaturalytelse> = emptyList(),
        begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
        id: UUID = UUID.randomUUID(),
        mottatt: LocalDateTime = LocalDateTime.now(),
        harFlereArbeidsforhold: Boolean = false,
        refusjonskravGyldigFra: LocalDate? = null,
    ) = Arbeidsgiveropplysninger(
        meldingsreferanseId = MeldingsreferanseId(id),
        innsendt = mottatt,
        registrert = mottatt.plusSeconds(1),
        behandlingsporing = behandlingsporing as Behandlingsporing.Yrkesaktivitet.Arbeidstaker,
        vedtaksperiodeId = vedtaksperiodeId,
        opplysninger =
            Arbeidsgiveropplysning.fraInntektsmelding(
                arbeidsgiverperioder = arbeidsgiverperioder,
                beregnetInntekt = beregnetInntekt,
                opphørAvNaturalytelser = opphørAvNaturalytelser,
                begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
                refusjon = refusjon,
                harFlereArbeidsforhold = harFlereArbeidsforhold,
                refusjonskravGyldigFra = refusjonskravGyldigFra,
            ),
    )

    internal fun lagKorrigerendeArbeidsgiveropplysninger(
        arbeidsgiverperioder: List<Periode>?,
        beregnetInntekt: Inntekt?,
        vedtaksperiodeId: UUID,
        refusjon: Inntektsmelding.Refusjon? = Inntektsmelding.Refusjon(beregnetInntekt, null, emptyList()),
        opphørAvNaturalytelser: List<Inntektsmelding.OpphørAvNaturalytelse> = emptyList(),
        begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
        id: UUID = UUID.randomUUID(),
        mottatt: LocalDateTime = LocalDateTime.now(),
        harFlereArbeidsforhold: Boolean = false,
        refusjonskravGyldigFra: LocalDate? = null,
    ) = KorrigerteArbeidsgiveropplysninger(
        meldingsreferanseId = MeldingsreferanseId(id),
        innsendt = mottatt,
        registrert = mottatt.plusSeconds(1),
        behandlingsporing = behandlingsporing as Behandlingsporing.Yrkesaktivitet.Arbeidstaker,
        vedtaksperiodeId = vedtaksperiodeId,
        opplysninger =
            Arbeidsgiveropplysning.fraInntektsmelding(
                arbeidsgiverperioder = arbeidsgiverperioder,
                beregnetInntekt = beregnetInntekt,
                opphørAvNaturalytelser = opphørAvNaturalytelser,
                begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
                refusjon = refusjon,
                harFlereArbeidsforhold = harFlereArbeidsforhold,
                refusjonskravGyldigFra = refusjonskravGyldigFra,
            ),
    )

    internal fun lagSelvbestemteArbeidsgiveropplysninger(
        arbeidsgiverperioder: List<Periode>?,
        beregnetInntekt: Inntekt?,
        vedtaksperiodeId: UUID,
        refusjon: Inntektsmelding.Refusjon? = Inntektsmelding.Refusjon(beregnetInntekt, null, emptyList()),
        opphørAvNaturalytelser: List<Inntektsmelding.OpphørAvNaturalytelse> = emptyList(),
        begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
        id: UUID = UUID.randomUUID(),
        mottatt: LocalDateTime = LocalDateTime.now(),
        harFlereArbeidsforhold: Boolean = false,
        refusjonskravGyldigFra: LocalDate? = null,
    ) = SelvbestemteArbeidsgiveropplysninger(
        meldingsreferanseId = MeldingsreferanseId(id),
        innsendt = mottatt,
        registrert = mottatt.plusSeconds(1),
        behandlingsporing = behandlingsporing as Behandlingsporing.Yrkesaktivitet.Arbeidstaker,
        vedtaksperiodeId = vedtaksperiodeId,
        opplysninger =
            Arbeidsgiveropplysning.fraInntektsmelding(
                arbeidsgiverperioder = arbeidsgiverperioder,
                beregnetInntekt = beregnetInntekt,
                opphørAvNaturalytelser = opphørAvNaturalytelser,
                begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
                refusjon = refusjon,
                harFlereArbeidsforhold = harFlereArbeidsforhold,
                refusjonskravGyldigFra = refusjonskravGyldigFra,
            ),
    )

    internal fun lagInntektsmeldingReplayUtført(vedtaksperiodeId: UUID) =
        InntektsmeldingerReplay(
            MeldingsreferanseId(UUID.randomUUID()),
            behandlingsporing as Behandlingsporing.Yrkesaktivitet.Arbeidstaker,
            vedtaksperiodeId,
            emptyList(),
        )

    internal fun lagUtbetalingshistorikk(
        vedtaksperiodeId: UUID,
        utbetalinger: List<Infotrygdperiode> = listOf(),
        besvart: LocalDateTime = LocalDateTime.now(),
    ) = Utbetalingshistorikk(
        meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
        behandlingsporing = behandlingsporing,
        vedtaksperiodeId = vedtaksperiodeId,
        element =
            InfotrygdhistorikkElement.opprett(
                oppdatert = besvart,
                hendelseId = MeldingsreferanseId(UUID.randomUUID()),
                perioder = utbetalinger,
            ),
        besvart = LocalDateTime.now(),
    )

    internal fun lagUtbetalingshistorikkEtterInfotrygdendring(
        utbetalinger: List<Infotrygdperiode> = listOf(),
        besvart: LocalDateTime = LocalDateTime.now(),
        id: UUID = UUID.randomUUID(),
    ) = UtbetalingshistorikkEtterInfotrygdendring(
        meldingsreferanseId = MeldingsreferanseId(id),
        element =
            InfotrygdhistorikkElement.opprett(
                oppdatert = besvart,
                hendelseId = MeldingsreferanseId(UUID.randomUUID()),
                perioder = utbetalinger,
            ),
        besvart = LocalDateTime.now(),
    )

    internal fun lagRettighetskategori(
        vedtaksperiodeId: UUID,
        skjæringstidspunkt: LocalDate,
        rettighetskategoriId: UUID = UUID.randomUUID(),
    ) = Rettighetskategori(
        meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
        vedtaksperiodeId = vedtaksperiodeId,
        skjæringstidspunkt = skjæringstidspunkt,
        behandlingsporing = behandlingsporing,
        rettighetskategoriId = rettighetskategoriId,
        hovedkategori =
            when (behandlingsporing) {
                Behandlingsporing.Yrkesaktivitet.Selvstendig -> Rettighetskategori.Hovedkategori.SELVSTENDIG_NÆRINGSDRIVENDE
                else -> Rettighetskategori.Hovedkategori.ARBEIDSTAKER
            },
    )

    internal fun lagSykepengegrunnlag(
        vedtaksperiodeId: UUID,
        skjæringstidspunkt: LocalDate,
    ) = Sykepengegrunnlag(
        meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
        vedtaksperiodeId = vedtaksperiodeId,
        skjæringstidspunkt = skjæringstidspunkt,
        behandlingsporing = behandlingsporing,
    )

    internal fun lagVilkårsgrunnlag(
        vedtaksperiodeId: UUID,
        skjæringstidspunkt: LocalDate,
        medlemskapstatus: Medlemskapsvurdering.Medlemskapstatus,
        arbeidsforhold: List<Vilkårsgrunnlag.Arbeidsforhold>,
        inntektsvurderingForSykepengegrunnlag: InntektForSykepengegrunnlag,
        inntekterForOpptjeningsvurdering: InntekterForOpptjeningsvurdering,
        forsikringsvurderingId: UUID?,
    ): Vilkårsgrunnlag =
        Vilkårsgrunnlag(
            meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
            vedtaksperiodeId = vedtaksperiodeId.toString(),
            skjæringstidspunkt = skjæringstidspunkt,
            behandlingsporing = behandlingsporing,
            medlemskapsvurdering = Medlemskapsvurdering(medlemskapstatus),
            inntektsvurderingForSykepengegrunnlag = inntektsvurderingForSykepengegrunnlag,
            inntekterForOpptjeningsvurdering = inntekterForOpptjeningsvurdering,
            arbeidsforhold = arbeidsforhold,
            forsikringsvurderingId = forsikringsvurderingId,
            opptjeningsvurderingId = null,
            medlemskapsvurderingId = null,
        )

    internal fun lagYtelser(
        vedtaksperiodeId: UUID,
        foreldrepenger: List<GradertPeriode> = emptyList(),
        svangerskapspenger: List<GradertPeriode> = emptyList(),
        pleiepenger: List<GradertPeriode> = emptyList(),
        omsorgspenger: List<GradertPeriode> = emptyList(),
        opplæringspenger: List<GradertPeriode> = emptyList(),
        institusjonsoppholdsperioder: List<Institusjonsopphold.Institusjonsoppholdsperiode> = emptyList(),
        arbeidsavklaringspengerV2: List<Periode> = emptyList(),
        inntekterForBeregning: List<Inntektsperiode> = emptyList(),
        dagpengerV2: List<Periode> = emptyList(),
        forsikringsvurderingResultat: ForsikringsvurderingResultat?,
        opptjeningsvurderingResultatOk: Boolean = true,
        medlemskapsvurderingResultat: Medlemskapsvurdering.Medlemskapstatus? = Medlemskapsvurdering.Medlemskapstatus.Ja,
        avslagsdager: Avslagsdager? = null,
        graderteAndreYtelser: List<GraderteAndreYtelserForBeregning> = emptyList(),
    ): Ytelser {
        val meldingsreferanseId = UUID.randomUUID()
        return Ytelser(
            meldingsreferanseId = MeldingsreferanseId(meldingsreferanseId),
            behandlingsporing = behandlingsporing,
            vedtaksperiodeId = vedtaksperiodeId.toString(),
            foreldrepenger =
                Foreldrepenger(
                    foreldrepengeytelse = foreldrepenger,
                ),
            svangerskapspenger =
                Svangerskapspenger(
                    svangerskapsytelse = svangerskapspenger,
                ),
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
            dagpenger = Dagpenger(dagpengerV2),
            forsikringsvurderingResultat = forsikringsvurderingResultat,
            opptjeningsvurderingResultatOk = opptjeningsvurderingResultatOk,
            medlemskapsvurderingResultat = medlemskapsvurderingResultat,
            avslagsdager = avslagsdager,
            graderteAndreYtelser = graderteAndreYtelser,
        )
    }

    internal fun lagSimulering(
        vedtaksperiodeId: UUID,
        utbetalingId: UUID,
        fagsystemId: String,
        fagområde: String,
        simuleringOK: Boolean,
        simuleringsresultat: SimuleringResultatDto?,
    ): Simulering =
        Simulering(
            meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
            vedtaksperiodeId = vedtaksperiodeId.toString(),
            behandlingsporing = behandlingsporing,
            fagsystemId = fagsystemId,
            fagområde = fagområde,
            simuleringOK = simuleringOK,
            melding = "",
            utbetalingId = utbetalingId,
            simuleringsResultat = simuleringsresultat,
        )

    internal fun lagUtbetalingsgodkjenning(
        vedtaksperiodeId: UUID,
        behandlingId: UUID,
        utbetalingGodkjent: Boolean,
        automatiskBehandling: Boolean,
        utbetalingId: UUID,
        godkjenttidspunkt: LocalDateTime = LocalDateTime.now(),
    ) = Utbetalingsgodkjenning(
        meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
        behandlingsporing = behandlingsporing,
        utbetalingId = utbetalingId,
        vedtaksperiodeId = vedtaksperiodeId,
        behandlingId = behandlingId,
        saksbehandler = "Ola Nordmann",
        saksbehandlerEpost = "ola.nordmann@nav.no",
        utbetalingGodkjent = utbetalingGodkjent,
        godkjenttidspunkt = godkjenttidspunkt,
        automatiskBehandling = automatiskBehandling,
    )

    internal fun lagVedtakFattet(
        vedtaksperiodeId: UUID,
        behandlingId: UUID,
        utbetalingId: UUID,
        automatisert: Boolean = true,
        vedtakFattetTidspunkt: LocalDateTime = LocalDateTime.now(),
    ) = VedtakFattet(
        meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
        behandlingsporing = behandlingsporing,
        utbetalingId = utbetalingId,
        vedtaksperiodeId = vedtaksperiodeId,
        behandlingId = behandlingId,
        saksbehandlerIdent = "Vedtak fattesen",
        saksbehandlerEpost = "vedtak.fattesen@nav.no",
        vedtakFattetTidspunkt = vedtakFattetTidspunkt,
        automatisert = automatisert,
    )

    internal fun lagKanIkkeBehandlesHer(
        vedtaksperiodeId: UUID,
        behandlingId: UUID,
        utbetalingId: UUID,
        automatisert: Boolean = true,
    ) = KanIkkeBehandlesHer(
        meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
        behandlingsporing = behandlingsporing,
        utbetalingId = utbetalingId,
        vedtaksperiodeId = vedtaksperiodeId,
        behandlingId = behandlingId,
        saksbehandlerIdent = "Info trygdesen",
        saksbehandlerEpost = "info.trygdesen@nav.no",
        opprettet = LocalDateTime.now(),
        automatisert = automatisert,
    )

    internal fun lagUtbetalinghendelse(
        vedtaksperiodeId: UUID,
        behandlingId: UUID,
        utbetalingId: UUID,
        fagsystemId: String,
        status: Oppdragstatus,
        meldingsreferanseId: UUID = UUID.randomUUID(),
    ) = UtbetalingHendelse(
        meldingsreferanseId = MeldingsreferanseId(meldingsreferanseId),
        behandlingsporing = behandlingsporing,
        vedtaksperiodeId = vedtaksperiodeId,
        behandlingId = behandlingId,
        fagsystemId = fagsystemId,
        utbetalingId = utbetalingId,
        status = status,
        melding = "hei",
        avstemmingsnøkkel = 123456L,
        overføringstidspunkt = LocalDateTime.now(),
    )

    internal fun lagAnnullering(vedtaksperiodeId: UUID) =
        AnnullerUtbetaling(
            meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
            behandlingsporing = behandlingsporing,
            vedtaksperiodeId = vedtaksperiodeId,
            saksbehandlerIdent = "Ola Nordmann",
            saksbehandlerEpost = "tbd@nav.no",
            opprettet = LocalDateTime.now(),
            årsaker = listOf("Annet"),
            begrunnelse = "",
        )

    internal fun lagIdentOpphørt() =
        IdentOpphørt(
            meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
        )

    internal fun lagPåminnelse(
        vedtaksperiodeId: UUID,
        tilstand: TilstandType,
        tilstandsendringstidspunkt: LocalDateTime,
        flagg: Set<String> = emptySet(),
    ) = Påminnelse(
        meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
        behandlingsporing = behandlingsporing,
        vedtaksperiodeId = vedtaksperiodeId.toString(),
        antallGangerPåminnet = 0,
        tilstand = tilstand,
        tilstandsendringstidspunkt = tilstandsendringstidspunkt,
        påminnelsestidspunkt = LocalDateTime.now(),
        nestePåminnelsestidspunkt = LocalDateTime.now(),
        opprettet = LocalDateTime.now(),
        flagg = flagg,
    )

    internal fun lagGrunnbeløpsregulering(skjæringstidspunkt: LocalDate) =
        Grunnbeløpsregulering(
            meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
            skjæringstidspunkt = skjæringstidspunkt,
            opprettet = LocalDateTime.now(),
        )

    internal fun lagHåndterForkastSykmeldingsperioder(periode: Periode) =
        ForkastSykmeldingsperioder(
            meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
            behandlingsporing = behandlingsporing,
            periode = periode,
        )

    internal fun lagAnmodningOmForkasting(
        vedtaksperiodeId: UUID,
        force: Boolean = false,
    ) = AnmodningOmForkasting(
        meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
        behandlingsporing = behandlingsporing,
        vedtaksperiodeId = vedtaksperiodeId,
        force = force,
    )

    internal fun lagHåndterOverstyrTidslinje(
        overstyringsdager: List<ManuellOverskrivingDag>,
        meldingsreferanseId: UUID = UUID.randomUUID(),
    ) = OverstyrTidslinje(
        meldingsreferanseId = MeldingsreferanseId(meldingsreferanseId),
        behandlingsporing = behandlingsporing,
        dager = overstyringsdager,
        opprettet = LocalDateTime.now(),
    )
}
