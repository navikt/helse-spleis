package no.nav.helse.dsl

import no.nav.helse.Alder.Companion.alder
import no.nav.helse.Personidentifikator
import no.nav.helse.dto.SimuleringResultatDto
import no.nav.helse.dto.serialisering.PersonUtDto
import no.nav.helse.hendelser.*
import no.nav.helse.hendelser.ArbeidsgiverInntekt.MånedligInntekt
import no.nav.helse.hendelser.OverstyrArbeidsforhold.ArbeidsforholdOverstyrt
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Sykdom
import no.nav.helse.hendelser.Vilkårsgrunnlag.Arbeidsforhold.Arbeidsforholdtype
import no.nav.helse.inspectors.TestArbeidsgiverInspektør
import no.nav.helse.januar
import no.nav.helse.person.EventBus
import no.nav.helse.person.EventSubscription
import no.nav.helse.person.Person
import no.nav.helse.person.VilkårsgrunnlagHistorikk
import no.nav.helse.person.aktivitetslogg.Aktivitetslogg
import no.nav.helse.person.aktivitetslogg.IAktivitetslogg
import no.nav.helse.person.infotrygdhistorikk.Infotrygdperiode
import no.nav.helse.person.tilstandsmaskin.TilstandType
import no.nav.helse.spleis.e2e.TestObservatør
import no.nav.helse.testhelpers.inntektperioderForSykepengegrunnlag
import no.nav.helse.utbetalingslinjer.Oppdragstatus
import no.nav.helse.utbetalingstidslinje.MaksimumSykepengedagerregler
import no.nav.helse.utbetalingstidslinje.MaksimumSykepengedagerregler.Companion.NormalArbeidstaker
import no.nav.helse.økonomi.Inntekt
import no.nav.helse.økonomi.Inntekt.Companion.INGEN
import no.nav.helse.økonomi.Inntekt.Companion.månedlig
import no.nav.helse.økonomi.Inntekt.Companion.årlig
import no.nav.helse.økonomi.Prosentdel
import no.nav.helse.økonomi.Prosentdel.Companion.prosent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.fail
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Year
import java.time.YearMonth
import java.time.temporal.Temporal
import java.util.*
import kotlin.reflect.KClass

internal class TestPerson(
    private val observatør: TestObservatør,
    internal val person: Person,
    deferredLog: DeferredLog = DeferredLog(),
) {
    constructor(
        observatør: TestObservatør,
        personidentifikator: Personidentifikator = UNG_PERSON_FNR_2018,
        fødselsdato: LocalDate = UNG_PERSON_FØDSELSDATO,
        jurist: SubsumsjonsListLog,
        deferredLog: DeferredLog = DeferredLog(),
        regler: MaksimumSykepengedagerregler = NormalArbeidstaker,
    ) : this(observatør, Person(personidentifikator, fødselsdato.alder, jurist, regler), deferredLog)

    internal companion object {
        internal operator fun <R> String.invoke(
            testPerson: TestPerson,
            testblokk: TestArbeidsgiver.() -> R,
        ) = testPerson.arbeidsgiver(this, testblokk)
    }

    private lateinit var forrigeAktivitetslogg: Aktivitetslogg
    internal val personlogg = Aktivitetslogg()
    private val behovsoppsamler = Behovsoppsamler.FraEventBus(deferredLog)
    internal val behovshåndterer = Behovshåndterer(behovsoppsamler)
    private val varslersamler = Varslersamler()
    private val personHendelsefabrikk = PersonHendelsefabrikk()
    private val vedtaksperiodesamler = Vedtaksperiodesamler(person)
    private val ugyldigeSituasjoner = UgyldigeSituasjonerObservatør(person)
    private val eventBus =
        EventBus().apply {
            register(ugyldigeSituasjoner)
            register(vedtaksperiodesamler)
            register(behovsoppsamler)
            register(behovshåndterer)
            register(observatør)
        }

    private val arbeidsgivere = mutableMapOf<String, TestArbeidsgiver>()

    internal fun <INSPEKTØR> inspiser(inspektør: (Person) -> INSPEKTØR) = inspektør(person)

    internal fun arbeidsgiver(
        orgnummer: String,
        behandlingsporing: Behandlingsporing.Yrkesaktivitet = orgnummer.tilYrkesaktivitet(),
    ) = arbeidsgivere.getOrPut(orgnummer) { TestArbeidsgiver(orgnummer, behandlingsporing) }

    internal fun <R> arbeidsgiver(
        orgnummer: String,
        block: TestArbeidsgiver.() -> R,
    ) = arbeidsgiver(orgnummer)(block)

    internal operator fun <R> String.invoke(testblokk: TestArbeidsgiver.() -> R) = arbeidsgiver(this, testblokk)

    private fun String.tilYrkesaktivitet(): Behandlingsporing.Yrkesaktivitet =
        when (this) {
            selvstendig -> Behandlingsporing.Yrkesaktivitet.Selvstendig
            frilans -> Behandlingsporing.Yrkesaktivitet.Frilans
            arbeidsledig -> Behandlingsporing.Yrkesaktivitet.Arbeidsledig
            else -> Behandlingsporing.Yrkesaktivitet.Arbeidstaker(this)
        }

    private fun <T : Hendelse> T.håndter(håndter: Person.(EventBus, T, IAktivitetslogg) -> Unit): T {
        forrigeAktivitetslogg = Aktivitetslogg(personlogg)
        try {
            behovshåndterer.håndterBehovSomOppstårAutomatisk(
                operasjon = {
                    person.håndter(eventBus, this, forrigeAktivitetslogg)
                },
                håndterInntektsmeldingerReplay = { it.håndter(Person::håndterInntektsmeldingerReplay) },
                håndterInitiellHistorikkFraInfotrygd = { it.håndter(Person::håndterUtbetalingshistorikk) },
                håndterRettighetskategori = { it.håndter(Person::håndterRettighetskategori) },
                håndterSykepengegrunnlag = { it.håndter(Person::håndterSykepengegrunnlag) },
            )
        } finally {
            varslersamler.registrerVarsler(forrigeAktivitetslogg.varsel)
        }
        return this
    }

    internal fun validerState(assertetVarsler: Varslersamler.AssertetVarsler) {
        behovsoppsamler.loggUbesvarteBehov()
        varslersamler.bekreftVarslerAssertet(assertetVarsler)
        ugyldigeSituasjoner.bekreftVarselHarKnytningTilVedtaksperiode(personlogg.varsel)
    }

    internal fun håndterOverstyrArbeidsforhold(
        skjæringstidspunkt: LocalDate,
        vararg overstyrteArbeidsforhold: ArbeidsforholdOverstyrt,
    ) {
        personHendelsefabrikk
            .lagOverstyrArbeidsforhold(skjæringstidspunkt, *overstyrteArbeidsforhold)
            .håndter(Person::håndterOverstyrArbeidsforhold)
    }

    internal fun håndterSkjønnsmessigFastsettelse(
        skjæringstidspunkt: LocalDate,
        arbeidsgiveropplysninger: List<OverstyrtArbeidsgiveropplysning>,
        meldingsreferanseId: UUID,
        tidsstempel: LocalDateTime,
    ) {
        personHendelsefabrikk
            .lagSkjønnsmessigFastsettelse(skjæringstidspunkt, arbeidsgiveropplysninger, meldingsreferanseId, tidsstempel)
            .håndter(Person::håndterSkjønnsmessigFastsettelse)
    }

    internal fun håndterOverstyrArbeidsgiveropplysninger(
        skjæringstidspunkt: LocalDate,
        arbeidsgiveropplysninger: List<OverstyrtArbeidsgiveropplysning>,
        meldingsreferanseId: UUID,
        tidsstempel: LocalDateTime = LocalDateTime.now(),
    ) {
        personHendelsefabrikk
            .lagOverstyrArbeidsgiveropplysninger(skjæringstidspunkt, arbeidsgiveropplysninger, meldingsreferanseId, tidsstempel)
            .håndter(Person::håndterOverstyrArbeidsgiveropplysninger)
    }

    internal fun håndterDødsmelding(dødsdato: LocalDate) {
        personHendelsefabrikk.lagDødsmelding(dødsdato).håndter(Person::håndterDødsmelding)
    }

    internal fun håndterUtbetalingshistorikkForFeriepenger(
        opptjeningsår: Year,
        utbetalinger: List<UtbetalingshistorikkForFeriepenger.Utbetalingsperiode> = emptyList(),
        feriepengehistorikk: List<UtbetalingshistorikkForFeriepenger.Feriepenger> = emptyList(),
        datoForSisteFeriepengekjøringIInfotrygd: LocalDate,
        skalBeregnesManuelt: Boolean = false,
    ) = personHendelsefabrikk
        .lagUtbetalingshistorikkForFeriepenger(
            opptjeningsår,
            utbetalinger,
            feriepengehistorikk,
            datoForSisteFeriepengekjøringIInfotrygd,
            skalBeregnesManuelt,
        ).håndter(Person::håndterUtbetalingshistorikkForFeriepenger)

    internal fun håndterFeriepengerUtbetalt(
        fagsystemId: String,
        orgnummer: String,
        status: Oppdragstatus = Oppdragstatus.AKSEPTERT,
    ) {
        val (utbetalingId) = behovshåndterer.feriepengerutbetalingsdetaljer().last()

        FeriepengeutbetalingHendelse(
            meldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
            behandlingsporing = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer),
            fagsystemId = fagsystemId,
            utbetalingId = utbetalingId,
            status = status,
            melding = "hey",
            avstemmingsnøkkel = 654321L,
            overføringstidspunkt = LocalDateTime.now(),
        ).håndter(Person::håndterFeriepengeutbetalingHendelse)
    }

    operator fun <R> invoke(testblokk: TestPerson.() -> R): R = testblokk(this)

    fun dto(): PersonUtDto = person.dto()

    fun events(filter: EventFilter = { true }) =
        eventBus
            .events
            .filter(filter)

    fun behandlingevents() = events(behandlingerEventFilter)

    inner class TestArbeidsgiver(
        internal val orgnummer: String,
        internal val behandlingsporing: Behandlingsporing.Yrkesaktivitet,
    ) {
        private val arbeidsgiverHendelsefabrikk = ArbeidsgiverHendelsefabrikk(orgnummer, behandlingsporing)

        internal val inspektør get() = TestArbeidsgiverInspektør(person, orgnummer)

        internal val Int.vedtaksperiode get() = vedtaksperiodesamler.vedtaksperiodeId(orgnummer, this - 1)

        internal val sisteVedtaksperiode get() = vedtaksperiodesamler.sisteVedtaksperiode(orgnummer)

        internal fun håndterSykmelding(periode: Periode) = håndterSykmelding(Sykmeldingsperiode(periode.start, periode.endInclusive))

        internal fun håndterSykmelding(vararg sykmeldingsperiode: Sykmeldingsperiode) =
            arbeidsgiverHendelsefabrikk.lagSykmelding(*sykmeldingsperiode).håndter(Person::håndterSykmelding)

        internal fun håndterAvbruttSøknad(sykmeldingsperiode: Periode) =
            arbeidsgiverHendelsefabrikk.lagAvbruttSøknad(sykmeldingsperiode).håndter(Person::håndterAvbruttSøknad)

        internal fun håndterSøknad(
            periode: Periode,
            inntekterFraNyeArbeidsforhold: Boolean = false,
            sendTilGosys: Boolean = false,
            egenmeldinger: List<Periode> = emptyList(),
            pensjonsgivendeInntekter: List<Søknad.PensjonsgivendeInntekt>? = null,
            søknadId: UUID = UUID.randomUUID(),
        ) = håndterSøknad(
            Sykdom(periode.start, periode.endInclusive, 100.prosent),
            inntekterFraNyeArbeidsforhold = inntekterFraNyeArbeidsforhold,
            sendTilGosys = sendTilGosys,
            egenmeldinger = egenmeldinger,
            pensjonsgivendeInntekter = pensjonsgivendeInntekter,
            søknadId = søknadId,
        )

        /** <Arbeidsgiveropplysninger> **/

        internal fun håndterGammelInntektsmeldingForÅBliFangetOppAvReplay(
            arbeidsgiverperioder: List<Periode>,
            beregnetInntekt: Inntekt = INNTEKT,
            førsteFraværsdag: LocalDate = arbeidsgiverperioder.maxOf { it.start },
            refusjon: Inntektsmelding.Refusjon = Inntektsmelding.Refusjon(beregnetInntekt, null, emptyList()),
            opphørAvNaturalytelser: List<Inntektsmelding.OpphørAvNaturalytelse> = emptyList(),
            begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
            id: UUID = UUID.randomUUID(),
            mottatt: LocalDateTime = LocalDateTime.now(),
        ): UUID {
            val inntektsmelding =
                arbeidsgiverHendelsefabrikk.lagInntektsmelding(
                    arbeidsgiverperioder,
                    beregnetInntekt,
                    førsteFraværsdag,
                    refusjon,
                    opphørAvNaturalytelser,
                    begrunnelseForReduksjonEllerIkkeUtbetalt,
                    id,
                    mottatt = mottatt,
                )
            behovshåndterer.gammelInntektsmelding(inntektsmelding)
            return id
        }

        internal fun håndterArbeidsgiveropplysninger(
            arbeidsgiverperioder: List<Periode>,
            beregnetInntekt: Inntekt = INNTEKT,
            refusjon: Inntektsmelding.Refusjon = Inntektsmelding.Refusjon(beregnetInntekt, null, emptyList()),
            opphørAvNaturalytelser: List<Inntektsmelding.OpphørAvNaturalytelse> = emptyList(),
            begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
            id: UUID = UUID.randomUUID(),
            mottatt: LocalDateTime = LocalDateTime.now(),
            arbeidsforholdId: String? = null,
            vedtaksperiodeId: UUID = sisteVedtaksperiode,
            refusjonskravGyldigFra: LocalDate? = null,
        ): UUID {
            val opplysninger =
                Arbeidsgiveropplysning.fraInntektsmelding(
                    beregnetInntekt = beregnetInntekt,
                    refusjon = refusjon,
                    arbeidsgiverperioder = arbeidsgiverperioder,
                    begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
                    opphørAvNaturalytelser = opphørAvNaturalytelser,
                    harFlereArbeidsforhold = arbeidsforholdId != null,
                    refusjonskravGyldigFra = refusjonskravGyldigFra,
                )
            return håndterArbeidsgiveropplysninger(
                vedtaksperiodeId = vedtaksperiodeId,
                opplysninger = opplysninger.toTypedArray(),
                meldingsreferanseId = id,
                innsendt = mottatt,
            )
        }

        internal fun håndterKorrigerteArbeidsgiveropplysninger(
            arbeidsgiverperioder: List<Periode>,
            beregnetInntekt: Inntekt = INNTEKT,
            refusjon: Inntektsmelding.Refusjon = Inntektsmelding.Refusjon(beregnetInntekt, null, emptyList()),
            opphørAvNaturalytelser: List<Inntektsmelding.OpphørAvNaturalytelse> = emptyList(),
            begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
            id: UUID = UUID.randomUUID(),
            mottatt: LocalDateTime = LocalDateTime.now(),
            arbeidsforholdId: String? = null,
            vedtaksperiodeId: UUID = sisteVedtaksperiode,
            refusjonskravGyldigFra: LocalDate? = null,
        ): UUID {
            val opplysninger =
                Arbeidsgiveropplysning.fraInntektsmelding(
                    beregnetInntekt = beregnetInntekt,
                    refusjon = refusjon,
                    arbeidsgiverperioder = arbeidsgiverperioder,
                    begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
                    opphørAvNaturalytelser = opphørAvNaturalytelser,
                    harFlereArbeidsforhold = arbeidsforholdId != null,
                    refusjonskravGyldigFra = refusjonskravGyldigFra,
                )
            return håndterKorrigerteArbeidsgiveropplysninger(
                vedtaksperiodeId = vedtaksperiodeId,
                opplysninger = opplysninger.toTypedArray(),
                meldingsreferanseId = id,
                innsendt = mottatt,
            )
        }

        internal fun håndterSelvbestemtArbeidsgiveropplysninger(
            arbeidsgiverperioder: List<Periode>,
            beregnetInntekt: Inntekt = INNTEKT,
            refusjon: Inntektsmelding.Refusjon = Inntektsmelding.Refusjon(beregnetInntekt, null, emptyList()),
            opphørAvNaturalytelser: List<Inntektsmelding.OpphørAvNaturalytelse> = emptyList(),
            begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
            id: UUID = UUID.randomUUID(),
            mottatt: LocalDateTime = LocalDateTime.now(),
            arbeidsforholdId: String? = null,
            vedtaksperiodeId: UUID = sisteVedtaksperiode,
            refusjonskravGyldigFra: LocalDate? = null,
        ): UUID {
            val opplysninger =
                Arbeidsgiveropplysning.fraInntektsmelding(
                    beregnetInntekt = beregnetInntekt,
                    refusjon = refusjon,
                    arbeidsgiverperioder = arbeidsgiverperioder,
                    begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
                    opphørAvNaturalytelser = opphørAvNaturalytelser,
                    harFlereArbeidsforhold = arbeidsforholdId != null,
                    refusjonskravGyldigFra = refusjonskravGyldigFra,
                )
            return håndterSelvbestemtArbeidsgiveropplysninger(
                vedtaksperiodeId = vedtaksperiodeId,
                opplysninger = opplysninger.toTypedArray(),
                meldingsreferanseId = id,
                innsendt = mottatt,
            )
        }

        internal fun håndterArbeidsgiveropplysninger(
            vedtaksperiodeId: UUID,
            vararg opplysninger: Arbeidsgiveropplysning,
            meldingsreferanseId: UUID = UUID.randomUUID(),
            innsendt: LocalDateTime = LocalDateTime.now(),
        ): UUID {
            val hendelse =
                arbeidsgiverHendelsefabrikk.lagArbeidsgiveropplysninger(
                    vedtaksperiodeId = vedtaksperiodeId,
                    meldingsreferanseId = meldingsreferanseId,
                    innsendt = innsendt,
                    opplysninger = opplysninger,
                )
            observatør.forsikreForespurteArbeidsgiveropplysninger(vedtaksperiodeId, *hendelse.toTypedArray())
            hendelse.håndter(Person::håndterArbeidsgiveropplysninger)
            return hendelse.metadata.meldingsreferanseId.id
        }

        internal fun håndterArbeidsgiveropplysningerForForkastetPeriode(
            vedtaksperiodeId: UUID,
            vararg opplysninger: Arbeidsgiveropplysning,
            meldingsreferanseId: UUID = UUID.randomUUID(),
            innsendt: LocalDateTime = LocalDateTime.now(),
        ): UUID {
            val hendelse =
                arbeidsgiverHendelsefabrikk.lagArbeidsgiveropplysninger(
                    vedtaksperiodeId = vedtaksperiodeId,
                    meldingsreferanseId = meldingsreferanseId,
                    innsendt = innsendt,
                    opplysninger = opplysninger,
                )
            observatør.forsikreArbeidsgiveropplysningerForkastetVedtaksperiode(vedtaksperiodeId)
            hendelse.håndter(Person::håndterArbeidsgiveropplysninger)
            return hendelse.metadata.meldingsreferanseId.id
        }

        internal fun håndterKorrigerteArbeidsgiveropplysninger(
            vedtaksperiodeId: UUID,
            vararg opplysninger: Arbeidsgiveropplysning,
            meldingsreferanseId: UUID = UUID.randomUUID(),
            innsendt: LocalDateTime = LocalDateTime.now(),
        ): UUID {
            val hendelse =
                arbeidsgiverHendelsefabrikk.lagKorrigerteArbeidsgiveropplysninger(
                    vedtaksperiodeId = vedtaksperiodeId,
                    meldingsreferanseId = meldingsreferanseId,
                    innsendt = innsendt,
                    opplysninger = opplysninger,
                )
            observatør.forsikreKanKorrigereArbeidsgiveropplysninger(vedtaksperiodeId)
            hendelse.håndter(Person::håndterKorrigerteArbeidsgiveropplysninger)
            return hendelse.metadata.meldingsreferanseId.id
        }

        internal fun håndterSelvbestemtArbeidsgiveropplysninger(
            vedtaksperiodeId: UUID,
            vararg opplysninger: Arbeidsgiveropplysning,
            meldingsreferanseId: UUID = UUID.randomUUID(),
            innsendt: LocalDateTime = LocalDateTime.now(),
        ): UUID {
            val hendelse =
                arbeidsgiverHendelsefabrikk.lagSelvbestemteArbeidsgiveropplysninger(
                    vedtaksperiodeId = vedtaksperiodeId,
                    meldingsreferanseId = meldingsreferanseId,
                    innsendt = innsendt,
                    opplysninger = opplysninger,
                )
            hendelse.håndter(Person::håndterSelvbestemtArbeidsgiveropplysninger)
            return hendelse.metadata.meldingsreferanseId.id
        }

        /** </Arbeidsgiveropplysninger> **/

        internal fun håndterSøknad(
            vararg perioder: Søknad.Søknadsperiode,
            egenmeldinger: List<Periode> = emptyList(),
            andreInntektskilder: Boolean = false,
            arbeidUtenforNorge: Boolean = false,
            yrkesskade: Boolean = false,
            sendtTilNAVEllerArbeidsgiver: Temporal? = null,
            sykmeldingSkrevet: LocalDateTime? = null,
            søknadId: UUID = UUID.randomUUID(),
            korrigerer: UUID? = null,
            opprinneligSendt: LocalDate? = null,
            utenlandskSykmelding: Boolean = false,
            arbeidssituasjon: Søknad.Arbeidssituasjon = Søknad.Arbeidssituasjon.ARBEIDSTAKER,
            sendTilGosys: Boolean = false,
            registrert: LocalDateTime = LocalDateTime.now(),
            merknaderFraSykmelding: List<Søknad.Merknad> = emptyList(),
            inntekterFraNyeArbeidsforhold: Boolean = false,
            pensjonsgivendeInntekter: List<Søknad.PensjonsgivendeInntekt>? = null,
            harOppgittAvvikling: Boolean? = null,
            harOppgittVarigEndring: Boolean? = null,
            harOppgittNyIArbeidslivet: Boolean? = null,
            harOppgittOpprettholdtInntekt: Boolean? = null,
            harOppgittOppholdIUtlandet: Boolean? = null,
        ) = vedtaksperiodesamler.fangVedtaksperiode(this.orgnummer) {
            arbeidsgiverHendelsefabrikk
                .lagSøknad(
                    *perioder,
                    egenmeldinger = egenmeldinger,
                    andreInntektskilder = andreInntektskilder,
                    arbeidUtenforNorge = arbeidUtenforNorge,
                    sendtTilNAVEllerArbeidsgiver = sendtTilNAVEllerArbeidsgiver,
                    sykmeldingSkrevet = sykmeldingSkrevet,
                    id = søknadId,
                    korrigerer = korrigerer,
                    opprinneligSendt = opprinneligSendt,
                    yrkesskade = yrkesskade,
                    utenlandskSykmelding = utenlandskSykmelding,
                    arbeidssituasjon = arbeidssituasjon,
                    sendTilGosys = sendTilGosys,
                    registrert = registrert,
                    merknaderFraSykmelding = merknaderFraSykmelding,
                    inntekterFraNyeArbeidsforhold = inntekterFraNyeArbeidsforhold,
                    pensjonsgivendeInntekter = pensjonsgivendeInntekter,
                    harOppgittAvvikling = harOppgittAvvikling,
                    harOppgittVarigEndring = harOppgittVarigEndring,
                    harOppgittNyIArbeidslivet = harOppgittNyIArbeidslivet,
                    harOppgittOpprettholdtInntekt = harOppgittOpprettholdtInntekt,
                    harOppgittOppholdIUtlandet = harOppgittOppholdIUtlandet,
                ).håndter(Person::håndterSøknad)
        }

        internal fun håndterFørstegangssøknadSelvstendig(
            periode: Periode,
            sykdomsgrad: Prosentdel = 100.prosent,
            arbeidssituasjon: Søknad.Arbeidssituasjon = Søknad.Arbeidssituasjon.SELVSTENDIG_NÆRINGSDRIVENDE,
            pensjonsgivendeInntekter: List<Søknad.PensjonsgivendeInntekt> =
                listOf(
                    Søknad.PensjonsgivendeInntekt(Year.of(2017), 450000.årlig, INGEN, INGEN, INGEN, erFerdigLignet = true),
                    Søknad.PensjonsgivendeInntekt(Year.of(2016), 450000.årlig, INGEN, INGEN, INGEN, erFerdigLignet = true),
                    Søknad.PensjonsgivendeInntekt(Year.of(2015), 450000.årlig, INGEN, INGEN, INGEN, erFerdigLignet = true),
                ),
            sendtTilNAVEllerArbeidsgiver: Temporal? = null,
            harOppgittAvvikling: Boolean? = null,
            harOppgittVarigEndring: Boolean? = null,
            harOppgittNyIArbeidslivet: Boolean? = null,
            harOppgittOpprettholdtInntekt: Boolean? = null,
            harOppgittOppholdIUtlandet: Boolean? = null,
            søknadId: UUID = UUID.randomUUID(),
        ) = håndterSøknad(
            Sykdom(periode.start, periode.endInclusive, sykdomsgrad),
            arbeidssituasjon = arbeidssituasjon,
            pensjonsgivendeInntekter = pensjonsgivendeInntekter,
            sendtTilNAVEllerArbeidsgiver = sendtTilNAVEllerArbeidsgiver,
            harOppgittAvvikling = harOppgittAvvikling,
            harOppgittVarigEndring = harOppgittVarigEndring,
            harOppgittNyIArbeidslivet = harOppgittNyIArbeidslivet,
            harOppgittOpprettholdtInntekt = harOppgittOpprettholdtInntekt,
            harOppgittOppholdIUtlandet = harOppgittOppholdIUtlandet,
            søknadId = søknadId,
        )

        internal fun håndterFørstegangssøknadSelvstendig(
            vararg perioder: Søknad.Søknadsperiode,
            arbeidssituasjon: Søknad.Arbeidssituasjon = Søknad.Arbeidssituasjon.SELVSTENDIG_NÆRINGSDRIVENDE,
            pensjonsgivendeInntekter: List<Søknad.PensjonsgivendeInntekt> =
                listOf(
                    Søknad.PensjonsgivendeInntekt(Year.of(2017), 450000.årlig, INGEN, INGEN, INGEN, erFerdigLignet = true),
                    Søknad.PensjonsgivendeInntekt(Year.of(2016), 450000.årlig, INGEN, INGEN, INGEN, erFerdigLignet = true),
                    Søknad.PensjonsgivendeInntekt(Year.of(2015), 450000.årlig, INGEN, INGEN, INGEN, erFerdigLignet = true),
                ),
            sendtTilNAVEllerArbeidsgiver: Temporal? = null,
            harOppgittAvvikling: Boolean? = null,
            harOppgittVarigEndring: Boolean? = null,
            harOppgittNyIArbeidslivet: Boolean? = null,
            harOppgittOpprettholdtInntekt: Boolean? = null,
            harOppgittOppholdIUtlandet: Boolean? = null,
            søknadId: UUID = UUID.randomUUID(),
        ) = håndterSøknad(
            *perioder,
            arbeidssituasjon = arbeidssituasjon,
            pensjonsgivendeInntekter = pensjonsgivendeInntekter,
            sendtTilNAVEllerArbeidsgiver = sendtTilNAVEllerArbeidsgiver,
            harOppgittAvvikling = harOppgittAvvikling,
            harOppgittVarigEndring = harOppgittVarigEndring,
            harOppgittNyIArbeidslivet = harOppgittNyIArbeidslivet,
            harOppgittOpprettholdtInntekt = harOppgittOpprettholdtInntekt,
            harOppgittOppholdIUtlandet = harOppgittOppholdIUtlandet,
            søknadId = søknadId,
        )

        internal fun håndterForlengelsessøknadSelvstendig(
            periode: Periode,
            sykdomsgrad: Prosentdel = 100.prosent,
            arbeidssituasjon: Søknad.Arbeidssituasjon = Søknad.Arbeidssituasjon.SELVSTENDIG_NÆRINGSDRIVENDE,
            pensjonsgivendeInntekter: List<Søknad.PensjonsgivendeInntekt> =
                listOf(
                    Søknad.PensjonsgivendeInntekt(Year.of(2017), 450000.årlig, INGEN, INGEN, INGEN, erFerdigLignet = true),
                    Søknad.PensjonsgivendeInntekt(Year.of(2016), 450000.årlig, INGEN, INGEN, INGEN, erFerdigLignet = true),
                    Søknad.PensjonsgivendeInntekt(Year.of(2015), 450000.årlig, INGEN, INGEN, INGEN, erFerdigLignet = true),
                ),
            sendtTilNAVEllerArbeidsgiver: Temporal? = null,
            harOppgittAvvikling: Boolean? = null,
            harOppgittVarigEndring: Boolean? = null,
            harOppgittNyIArbeidslivet: Boolean? = null,
        ) = håndterSøknad(
            Sykdom(periode.start, periode.endInclusive, sykdomsgrad),
            arbeidssituasjon = arbeidssituasjon,
            pensjonsgivendeInntekter = pensjonsgivendeInntekter,
            sendtTilNAVEllerArbeidsgiver = sendtTilNAVEllerArbeidsgiver,
            harOppgittAvvikling = harOppgittAvvikling,
            harOppgittVarigEndring = harOppgittVarigEndring,
            harOppgittNyIArbeidslivet = harOppgittNyIArbeidslivet,
        )

        internal fun håndterInntektsopplysningerFraLagretInnteksmelding(
            meldingsreferanseId: MeldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
            inntektssmeldingMeldingsreferanseId: MeldingsreferanseId = MeldingsreferanseId(UUID.randomUUID()),
            inntektsmeldingMottatt: LocalDateTime = LocalDateTime.now(),
            vedtaksperiodeId: UUID,
            inntekt: Inntekt,
            refusjon: Inntekt,
        ): MeldingsreferanseId {
            arbeidsgiverHendelsefabrikk
                .lagInntektsopplysningerFraLagretInnteksmelding(
                    meldingsreferanseId = meldingsreferanseId,
                    inntektsmeldingMeldingsreferanseId = inntektssmeldingMeldingsreferanseId,
                    inntektsmeldingMottatt = inntektsmeldingMottatt,
                    vedtaksperiodeId = vedtaksperiodeId,
                    inntekt = inntekt,
                    refusjon = refusjon,
                ).håndter(Person::håndterInntektsopplysningerFraLagretInntektsmelding)
            return meldingsreferanseId
        }

        internal fun assertInntektshistorikkForDato(
            forventetInntekt: Inntekt?,
            dato: LocalDate,
            inspektør: TestArbeidsgiverInspektør,
        ) {
            assertEquals(forventetInntekt, inspektør.inntektInspektør.omregnetÅrsinntekt(dato)?.sykepengegrunnlag)
        }

        internal fun assertEtterspurteArbeidsgiveropplysninger(
            vedtaksperiode: UUID,
            vararg forventet: KClass<out EventSubscription.ForespurtOpplysning>,
        ) = observatør.assertEtterspurteArbeidsgiveropplysninger(vedtaksperiode, *forventet)

        internal fun håndterForkastSykmeldingsperioder(periode: Periode) =
            arbeidsgiverHendelsefabrikk.lagHåndterForkastSykmeldingsperioder(periode).håndter(Person::håndterForkastSykmeldingsperioder)

        internal fun håndterAnmodningOmForkasting(
            vedtaksperiodeId: UUID,
            force: Boolean = false,
        ) = arbeidsgiverHendelsefabrikk.lagAnmodningOmForkasting(vedtaksperiodeId, force).håndter(Person::håndterAnmodningOmForkasting)

        internal fun håndterVilkårsgrunnlag(
            vedtaksperiodeId: UUID = 1.vedtaksperiode,
            inntekterForOpptjeningsvurdering: List<Pair<String, Inntekt>>? = null,
            skatteinntekt: Inntekt? = INNTEKT,
            opptjeningsvurderingId: UUID? = null,
            medlemskapsvurderingId: UUID? = null,
        ) = håndterVilkårsgrunnlag(
            vedtaksperiodeId = vedtaksperiodeId,
            medlemskapstatus = Medlemskapsvurdering.Medlemskapstatus.Ja,
            inntekterForOpptjeningsvurdering = inntekterForOpptjeningsvurdering,
            skatteinntekt = skatteinntekt,
            opptjeningsvurderingId = opptjeningsvurderingId,
            medlemskapsvurderingId = medlemskapsvurderingId,
        )

        internal fun håndterVilkårsgrunnlag(
            vedtaksperiodeId: UUID = 1.vedtaksperiode,
            medlemskapstatus: Medlemskapsvurdering.Medlemskapstatus,
            inntekterForOpptjeningsvurdering: List<Pair<String, Inntekt>>? = null,
            skatteinntekt: Inntekt? = INNTEKT,
            opptjeningsvurderingId: UUID? = null,
            medlemskapsvurderingId: UUID? = null,
        ) = håndterVilkårsgrunnlag(
            vedtaksperiodeId = vedtaksperiodeId,
            medlemskapstatus = medlemskapstatus,
            skatteinntekter = skatteinntekt?.let { listOf(this.orgnummer to it) } ?: emptyList(),
            arbeidsforhold = arbeidsgivere.map { Triple(it.key, LocalDate.EPOCH, null) },
            inntekterForOpptjeningsvurdering = inntekterForOpptjeningsvurdering,
            opptjeningsvurderingId = opptjeningsvurderingId,
            medlemskapsvurderingId = medlemskapsvurderingId,
        )

        /**
         * lager et vilkårsgrunnlag med samme inntekt for de oppgitte arbeidsgiverne,
         * inkl. arbeidsforhold.
         *
         * snarvei for å få et vilkårsgrunnlag for flere arbeidsgivere uten noe fuzz
         */
        internal fun håndterVilkårsgrunnlagFlereArbeidsgivere(
            vedtaksperiodeId: UUID = 1.vedtaksperiode,
            vararg orgnumre: String,
            inntekt: Inntekt = INNTEKT,
        ) = håndterVilkårsgrunnlag(
            vedtaksperiodeId = vedtaksperiodeId,
            medlemskapstatus = Medlemskapsvurdering.Medlemskapstatus.Ja,
            skatteinntekter = orgnumre.map { it to inntekt },
        )

        /**
         * lager tre månedsinntekter for hver arbeidsgiver i skatteinntekter, med samme beløp hver måned.
         * arbeidsforhold-listen blir by default fylt ut med alle arbeidsgiverne i inntekt-listen
         */
        internal fun håndterVilkårsgrunnlag(
            vedtaksperiodeId: UUID = 1.vedtaksperiode,
            skatteinntekter: List<Pair<String, Inntekt>>,
            arbeidsforhold: List<Triple<String, LocalDate, LocalDate?>> =
                skatteinntekter.map { (orgnr, _) ->
                    Triple(orgnr, LocalDate.EPOCH, null)
                },
            medlemskapstatus: Medlemskapsvurdering.Medlemskapstatus = Medlemskapsvurdering.Medlemskapstatus.Ja,
            inntekterForOpptjeningsvurdering: List<Pair<String, Inntekt>>? = null,
            forsikringsvurderingId: UUID? = null,
            opptjeningsvurderingId: UUID? = null,
            medlemskapsvurderingId: UUID? = null,
        ) {
            val skjæringstidspunkt = inspektør.skjæringstidspunkt(vedtaksperiodeId)
            val opptjeningsinntekter =
                inntekterForOpptjeningsvurdering?.let {
                    lagStandardInntekterForOpptjeningsvurdering(it, skjæringstidspunkt)
                }
            håndterVilkårsgrunnlag(
                vedtaksperiodeId = vedtaksperiodeId,
                medlemskapstatus = medlemskapstatus,
                inntektsvurderingForSykepengegrunnlag = lagStandardSykepengegrunnlag(skatteinntekter, skjæringstidspunkt),
                inntekterForOpptjeningsvurdering = opptjeningsinntekter,
                arbeidsforhold =
                    arbeidsforhold.map { (orgnr, fom, tom) ->
                        Vilkårsgrunnlag.Arbeidsforhold(orgnr, fom, tom, type = Arbeidsforholdtype.ORDINÆRT)
                    },
                skjæringstidspunkt = skjæringstidspunkt,
                forsikringsvurderingId = forsikringsvurderingId,
                opptjeningsvurderingId = opptjeningsvurderingId,
                medlemskapsvurderingId = medlemskapsvurderingId,
            )
        }

        internal fun håndterVilkårsgrunnlagSelvstendig(
            vedtaksperiodeId: UUID = 1.vedtaksperiode,
            skatteInntekter: List<Pair<String, Inntekt>> = emptyList(),
            forsikringsvurderingId: UUID = UUID.randomUUID(),
        ) {
            håndterVilkårsgrunnlag(vedtaksperiodeId, skatteinntekter = skatteInntekter, forsikringsvurderingId = forsikringsvurderingId)
        }

        /**
         * lager månedsinntekter fra de oppgitte månedene; hver måned har en liste av orgnummer-til-inntekt
         * lager by default arbeidsforhold for alle oppgitte orgnumre i inntekt-listen
         */
        internal fun håndterVilkårsgrunnlag(
            vedtaksperiodeId: UUID = 1.vedtaksperiode,
            månedligeInntekter: Map<YearMonth, List<Pair<String, Inntekt>>>,
            arbeidsforhold: List<Triple<String, LocalDate, LocalDate?>> =
                månedligeInntekter
                    .flatMap { (_, inntekter) -> inntekter.map { (orgnr, _) -> orgnr } }
                    .toSet()
                    .map { orgnr -> Triple(orgnr, LocalDate.EPOCH, null) },
            medlemskapstatus: Medlemskapsvurdering.Medlemskapstatus = Medlemskapsvurdering.Medlemskapstatus.Ja,
            orgnummer: String = "",
        ) {
            val skjæringstidspunkt = inspektør.skjæringstidspunkt(vedtaksperiodeId)
            return håndterVilkårsgrunnlag(
                vedtaksperiodeId = vedtaksperiodeId,
                medlemskapstatus = medlemskapstatus,
                inntektsvurderingForSykepengegrunnlag =
                    InntektForSykepengegrunnlag(
                        inntekter =
                            månedligeInntekter
                                .flatMap { (måned, inntekter) -> inntekter.map { (orgnr, inntekt) -> Triple(måned, orgnr, inntekt) } }
                                .groupBy { (_, orgnr, _) -> orgnr }
                                .map { (orgnr, inntekter) ->
                                    ArbeidsgiverInntekt(
                                        arbeidsgiver = orgnr,
                                        inntekter =
                                            inntekter.map { (måned, _, inntekt) ->
                                                MånedligInntekt(
                                                    yearMonth = måned,
                                                    inntekt = inntekt,
                                                    type = MånedligInntekt.Inntekttype.LØNNSINNTEKT,
                                                    fordel = "",
                                                    beskrivelse = "",
                                                )
                                            },
                                    )
                                },
                    ),
                inntekterForOpptjeningsvurdering = lagStandardInntekterForOpptjeningsvurdering(orgnummer, INNTEKT, skjæringstidspunkt),
                arbeidsforhold =
                    arbeidsforhold.map { (orgnr, fom, tom) ->
                        Vilkårsgrunnlag.Arbeidsforhold(orgnr, fom, tom, type = Arbeidsforholdtype.ORDINÆRT)
                    },
                skjæringstidspunkt = skjæringstidspunkt,
            )
        }

        internal fun håndterVilkårsgrunnlag(
            vedtaksperiodeId: UUID = 1.vedtaksperiode,
            skatteinntekter: List<Pair<String, Inntekt>>,
            arbeidsforhold: List<Vilkårsgrunnlag.Arbeidsforhold>,
        ) {
            val skjæringstidspunkt = inspektør.skjæringstidspunkt(vedtaksperiodeId)
            håndterVilkårsgrunnlag(
                vedtaksperiodeId = vedtaksperiodeId,
                medlemskapstatus = Medlemskapsvurdering.Medlemskapstatus.Ja,
                inntektsvurderingForSykepengegrunnlag = lagStandardSykepengegrunnlag(skatteinntekter, skjæringstidspunkt),
                inntekterForOpptjeningsvurdering = lagStandardInntekterForOpptjeningsvurdering(skatteinntekter, skjæringstidspunkt),
                arbeidsforhold = arbeidsforhold,
                skjæringstidspunkt = skjæringstidspunkt,
            )
        }

        internal fun håndterVilkårsgrunnlag(
            vedtaksperiodeId: UUID = 1.vedtaksperiode,
            medlemskapstatus: Medlemskapsvurdering.Medlemskapstatus = Medlemskapsvurdering.Medlemskapstatus.Ja,
            inntektsvurderingForSykepengegrunnlag: InntektForSykepengegrunnlag,
            arbeidsforhold: List<Vilkårsgrunnlag.Arbeidsforhold>,
            inntekterForOpptjeningsvurdering: InntekterForOpptjeningsvurdering? = null,
            skjæringstidspunkt: LocalDate = inspektør.skjæringstidspunkt(vedtaksperiodeId),
            forsikringsvurderingId: UUID? = null,
            opptjeningsvurderingId: UUID? = null,
            medlemskapsvurderingId: UUID? = null,
        ) {
            val inntekterForOpptjeningsvurdering =
                inntekterForOpptjeningsvurdering ?: run {
                    when (behandlingsporing) {
                        Behandlingsporing.Yrkesaktivitet.Arbeidsledig,
                        is Behandlingsporing.Yrkesaktivitet.Arbeidstaker,
                        -> lagStandardInntekterForOpptjeningsvurdering(this.orgnummer, INNTEKT, skjæringstidspunkt)

                        Behandlingsporing.Yrkesaktivitet.Frilans,
                        Behandlingsporing.Yrkesaktivitet.Selvstendig,
                        -> lagStandardInntekterForOpptjeningsvurdering(this.orgnummer, 0.månedlig, skjæringstidspunkt)
                    }
                }

            behovshåndterer.bekreftForespurtVilkårsprøving(vedtaksperiodeId)
            arbeidsgiverHendelsefabrikk
                .lagVilkårsgrunnlag(
                    vedtaksperiodeId,
                    skjæringstidspunkt,
                    medlemskapstatus,
                    arbeidsforhold,
                    inntektsvurderingForSykepengegrunnlag,
                    inntekterForOpptjeningsvurdering,
                    forsikringsvurderingId,
                    opptjeningsvurderingId = opptjeningsvurderingId,
                    medlemskapsvurderingId = medlemskapsvurderingId,
                ).håndter(Person::håndterVilkårsgrunnlag)
        }

        internal fun håndterYtelserSelvstendig(
            vedtaksperiodeId: UUID,
            foreldrepenger: List<GradertPeriode> = emptyList(),
            svangerskapspenger: List<GradertPeriode> = emptyList(),
            pleiepenger: List<GradertPeriode> = emptyList(),
            omsorgspenger: List<GradertPeriode> = emptyList(),
            opplæringspenger: List<GradertPeriode> = emptyList(),
            institusjonsoppholdsperioder: List<no.nav.helse.hendelser.Institusjonsopphold.Institusjonsoppholdsperiode> = emptyList(),
            arbeidsavklaringspengerV2: List<Periode> = emptyList(),
            dagpenger: List<Periode> = emptyList(),
            inntekterForBeregning: List<InntekterForBeregning.Inntektsperiode> = emptyList(),
            forsikringsvurderingResultat: ForsikringsvurderingResultat? = null,
            graderteAndreYtelser: List<GraderteAndreYtelserForBeregning> = emptyList(),
            rettighetskategoriResultat: Rettighetskategori.Hovedkategori? = arbeidsgiverHendelsefabrikk.standardHovedkategori,
        ) {
            behovshåndterer.bekreftForespurtBeregningAvSelvstendig(vedtaksperiodeId)
            arbeidsgiverHendelsefabrikk
                .lagYtelser(
                    vedtaksperiodeId,
                    foreldrepenger,
                    svangerskapspenger,
                    pleiepenger,
                    omsorgspenger,
                    opplæringspenger,
                    institusjonsoppholdsperioder,
                    arbeidsavklaringspengerV2,
                    dagpenger,
                    inntekterForBeregning,
                    graderteAndreYtelser,
                    forsikringsvurderingResultat,
                    opptjeningsvurderingResultatOk = true,
                    rettighetskategoriResultat = rettighetskategoriResultat,
                ).håndter(Person::håndterYtelser)
        }

        internal fun håndterYtelser(
            vedtaksperiodeId: UUID,
            foreldrepenger: List<GradertPeriode> = emptyList(),
            svangerskapspenger: List<GradertPeriode> = emptyList(),
            pleiepenger: List<GradertPeriode> = emptyList(),
            omsorgspenger: List<GradertPeriode> = emptyList(),
            opplæringspenger: List<GradertPeriode> = emptyList(),
            institusjonsoppholdsperioder: List<no.nav.helse.hendelser.Institusjonsopphold.Institusjonsoppholdsperiode> = emptyList(),
            arbeidsavklaringspengerV2: List<Periode> = emptyList(),
            dagpenger: List<Periode> = emptyList(),
            inntekterForBeregning: List<InntekterForBeregning.Inntektsperiode> = emptyList(),
            graderteAndreYtelser: List<GraderteAndreYtelserForBeregning> = emptyList(),
            opptjeningsvurderingResultatOk: Boolean? = null,
            medlemskapsvurderingResultat: Medlemskapsvurdering.Medlemskapstatus? = null,
            rettighetskategoriResultat: Rettighetskategori.Hovedkategori? = arbeidsgiverHendelsefabrikk.standardHovedkategori,
            avslagsdager: Avslagsdager? = null,
        ) {
            val opptjeningsvurderingResultatOk =
                opptjeningsvurderingResultatOk ?: if (inspektør.orgnummer == "SELVSTENDIG") {
                    true
                } else {
                    (inspektør.vilkårsgrunnlag(vedtaksperiodeId) ?: return).let {
                        when (it) {
                            is VilkårsgrunnlagHistorikk.InfotrygdVilkårsgrunnlag -> true
                            is VilkårsgrunnlagHistorikk.Grunnlagsdata -> it.opptjening!!.erOppfylt()
                        }
                    }
                }

            behovshåndterer.bekreftForespurtBeregningAvArbeidstaker(vedtaksperiodeId)
            if (medlemskapsvurderingResultat != null) behovshåndterer.bekreftForespurtMedlemskapsvurderingResultat(vedtaksperiodeId)
            arbeidsgiverHendelsefabrikk
                .lagYtelser(
                    vedtaksperiodeId,
                    foreldrepenger,
                    svangerskapspenger,
                    pleiepenger,
                    omsorgspenger,
                    opplæringspenger,
                    institusjonsoppholdsperioder,
                    arbeidsavklaringspengerV2,
                    dagpenger,
                    inntekterForBeregning,
                    graderteAndreYtelser,
                    null,
                    opptjeningsvurderingResultatOk = opptjeningsvurderingResultatOk,
                    medlemskapsvurderingResultat = medlemskapsvurderingResultat,
                    rettighetskategoriResultat = rettighetskategoriResultat,
                    avslagsdager = avslagsdager,
                ).håndter(Person::håndterYtelser)
        }

        internal fun håndterInntektsendringer(inntektsendringFom: LocalDate) {
            personHendelsefabrikk.lagInntektsendringer(inntektsendringFom).håndter(Person::håndterEndretGrunnlagForBeregning)
        }

        internal fun håndterGraderteAndreYtelserEndret(graderteAndreYtelserEndretFom: LocalDate) {
            personHendelsefabrikk
                .lagGraderteAndreYtelserEndret(
                    graderteAndreYtelserEndretFom,
                ).håndter(Person::håndterEndretGrunnlagForBeregning)
        }

        internal fun håndterAvslagsdagerEndret(avslagsdagerEndretFom: LocalDate) {
            personHendelsefabrikk.lagAvslagsdagerEndret(avslagsdagerEndretFom).håndter(Person::håndterEndretGrunnlagForBeregning)
        }

        internal fun rettighetskategoribehov(vedtaksperiodeId: UUID) =
            behovsoppsamler
                .behovsdetaljer<Behovsoppsamler.Behovsdetaljer.Rettighetskategori>()
                .filter { it.vedtaksperiodeId == vedtaksperiodeId }

        internal fun rettighetskategoriIdIBeregningsbehov(vedtaksperiodeId: UUID) =
            behovsoppsamler
                .behovsdetaljer<Behovsoppsamler.Behovsdetaljer>()
                .filter { it.vedtaksperiodeId == vedtaksperiodeId }
                .mapNotNull {
                    when (it) {
                        is Behovsoppsamler.Behovsdetaljer.InformasjonTilBeregningAvArbeidstaker -> it.rettighetskategoriId
                        is Behovsoppsamler.Behovsdetaljer.InformasjonTilBeregningAvSelvstendig -> it.rettighetskategoriId
                        else -> null
                    }
                }.last()

        internal fun håndterRettighetskategori(
            vedtaksperiodeId: UUID = 1.vedtaksperiode,
            rettighetskategoriId: UUID = UUID.randomUUID(),
            hovedkategori: Rettighetskategori.Hovedkategori = Rettighetskategori.Hovedkategori.ARBEIDSTAKER,
            skjæringstidspunkt: LocalDate? = null,
        ) {
            behovshåndterer.bekreftForespurtRettighetskategori(vedtaksperiodeId)
            val skjæringstidspunkt = skjæringstidspunkt ?: inspektør.skjæringstidspunkt(vedtaksperiodeId)
            arbeidsgiverHendelsefabrikk
                .lagRettighetskategori(vedtaksperiodeId, skjæringstidspunkt, rettighetskategoriId, hovedkategori)
                .håndter(Person::håndterRettighetskategori)
        }

        internal fun sykepengegrunnlagbehov(vedtaksperiodeId: UUID) =
            behovsoppsamler
                .behovsdetaljer<Behovsoppsamler.Behovsdetaljer.Sykepengegrunnlag>()
                .filter { it.vedtaksperiodeId == vedtaksperiodeId }
                .map { it.event }

        internal fun håndterSykepengegrunnlag(
            vedtaksperiodeId: UUID = 1.vedtaksperiode,
            skjæringstidspunkt: LocalDate? = null,
        ) {
            behovshåndterer.bekreftForespurtSykepengegrunnlag(vedtaksperiodeId)
            val skjæringstidspunkt = skjæringstidspunkt ?: inspektør.skjæringstidspunkt(vedtaksperiodeId)
            arbeidsgiverHendelsefabrikk
                .lagSykepengegrunnlag(vedtaksperiodeId, skjæringstidspunkt)
                .håndter(Person::håndterSykepengegrunnlag)
        }

        internal fun håndterSimulering(
            vedtaksperiodeId: UUID,
            simuleringOK: Boolean = true,
            simuleringsresultat: SimuleringResultatDto? = standardSimuleringsresultat(orgnummer),
        ) {
            behovshåndterer.simuleringsdetaljer(vedtaksperiodeId).forEach { (vedtaksperiodeId, utbetalingId, fagsystemId, fagområde) ->
                arbeidsgiverHendelsefabrikk
                    .lagSimulering(vedtaksperiodeId, utbetalingId, fagsystemId, fagområde, simuleringOK, simuleringsresultat)
                    .håndter(Person::håndterSimulering)
            }
        }

        internal fun håndterUtbetalingsgodkjenning(
            vedtaksperiodeId: UUID,
            godkjent: Boolean = true,
            automatiskBehandling: Boolean = true,
            godkjenttidspunkt: LocalDateTime = LocalDateTime.now(),
            utbetalingIdILøsning: UUID? = null,
        ) {
            val (behandlingId, utbetalingId) = behovshåndterer.godkjenningsdetaljer(vedtaksperiodeId)
            arbeidsgiverHendelsefabrikk
                .lagUtbetalingsgodkjenning(
                    vedtaksperiodeId,
                    behandlingId,
                    godkjent,
                    automatiskBehandling,
                    utbetalingIdILøsning ?: utbetalingId,
                    godkjenttidspunkt,
                ).håndter(Person::håndterUtbetalingsgodkjenning)
        }

        internal fun håndterInfotrygdendring() =
            Infotrygdendring(MeldingsreferanseId(UUID.randomUUID()))
                .håndter(Person::håndterInfotrygdendringer)

        internal fun håndterUtbetalingshistorikkEtterInfotrygdendring(vararg utbetalinger: Infotrygdperiode) =
            arbeidsgiverHendelsefabrikk
                .lagUtbetalingshistorikkEtterInfotrygdendring(utbetalinger.toList())
                .håndter(Person::håndterUtbetalingshistorikkEtterInfotrygdendring)

        internal fun håndterVedtakFattet(
            vedtaksperiodeId: UUID,
            automatisert: Boolean = true,
            vedtakFattetTidspunkt: LocalDateTime = LocalDateTime.now(),
        ) {
            val (behandlingId, utbetalingId) = behovshåndterer.godkjenningsdetaljer(vedtaksperiodeId)
            arbeidsgiverHendelsefabrikk
                .lagVedtakFattet(vedtaksperiodeId, behandlingId, utbetalingId, automatisert, vedtakFattetTidspunkt)
                .håndter(Person::håndterVedtakFattet)
        }

        internal fun håndterKanIkkeBehandlesHer(
            vedtaksperiodeId: UUID,
            automatisert: Boolean = true,
        ) {
            val (behandlingId, utbetalingId) = behovshåndterer.godkjenningsdetaljer(vedtaksperiodeId)
            arbeidsgiverHendelsefabrikk
                .lagKanIkkeBehandlesHer(vedtaksperiodeId, behandlingId, utbetalingId, automatisert)
                .håndter(Person::håndterKanIkkeBehandlesHer)
        }

        internal fun håndterVedtakFattet(
            vedtaksperiodeId: UUID,
            behandlingId: UUID,
            utbetalingId: UUID,
            automatisert: Boolean = true,
            vedtakFattetTidspunkt: LocalDateTime = LocalDateTime.now(),
        ) {
            arbeidsgiverHendelsefabrikk
                .lagVedtakFattet(vedtaksperiodeId, behandlingId, utbetalingId, automatisert, vedtakFattetTidspunkt)
                .håndter(Person::håndterVedtakFattet)
        }

        internal fun håndterKanIkkeBehandlesHer(
            vedtaksperiodeId: UUID,
            behandlingId: UUID,
            utbetalingId: UUID,
            automatisert: Boolean = true,
        ) {
            arbeidsgiverHendelsefabrikk
                .lagKanIkkeBehandlesHer(vedtaksperiodeId, behandlingId, utbetalingId, automatisert)
                .håndter(Person::håndterKanIkkeBehandlesHer)
        }

        internal fun håndterUtbetalt(
            status: Oppdragstatus,
            fagsystemId: String,
        ) {
            behovshåndterer.utbetalingsdetaljer(orgnummer).lastOrNull { it.fagsystemId == fagsystemId }?.also { (vedtaksperiodeId, behandlingId, _, utbetalingId) ->
                arbeidsgiverHendelsefabrikk
                    .lagUtbetalinghendelse(vedtaksperiodeId, behandlingId, utbetalingId, fagsystemId, status)
                    .håndter(Person::håndterUtbetalingHendelse)
            }
        }

        internal fun håndterUtbetalt(status: Oppdragstatus = Oppdragstatus.AKSEPTERT) {
            behovshåndterer.utbetalingsdetaljer(orgnummer).forEach { utbetalingsdetaljer ->
                arbeidsgiverHendelsefabrikk
                    .lagUtbetalinghendelse(
                        utbetalingsdetaljer.vedtaksperiodeId,
                        utbetalingsdetaljer.behandlingId,
                        utbetalingsdetaljer.utbetalingId,
                        utbetalingsdetaljer.fagsystemId,
                        status,
                    ).håndter(Person::håndterUtbetalingHendelse)
            }
        }

        internal fun håndterAnnullering(vedtaksperiodeId: UUID) {
            arbeidsgiverHendelsefabrikk.lagAnnullering(vedtaksperiodeId).håndter(Person::håndterAnnulerUtbetaling)
        }

        internal fun håndterIdentOpphørt(nyttFnr: Personidentifikator) {
            arbeidsgiverHendelsefabrikk.lagIdentOpphørt().håndter { bus, it, aktivitetslogg ->
                håndterIdentOpphørt(bus, it, aktivitetslogg, nyttFnr)
            }
        }

        internal fun håndterPåminnelse(
            vedtaksperiodeId: UUID,
            tilstand: TilstandType,
            tilstandsendringstidspunkt: LocalDateTime = LocalDateTime.now(),
            nåtidspunkt: LocalDateTime = LocalDateTime.now(),
            flagg: Set<String> = emptySet(),
        ) {
            arbeidsgiverHendelsefabrikk
                .lagPåminnelse(vedtaksperiodeId, tilstand, tilstandsendringstidspunkt, nåtidspunkt, flagg = flagg)
                .håndter(Person::håndterPåminnelse)
        }

        internal fun håndterGrunnbeløpsregulering(skjæringstidspunkt: LocalDate) {
            arbeidsgiverHendelsefabrikk
                .lagGrunnbeløpsregulering(skjæringstidspunkt)
                .håndter(Person::håndterGrunnbeløpsregulering)
        }

        internal fun håndterPersonPåminnelse() {
            personHendelsefabrikk
                .lagPåminnelse()
                .håndter(Person::håndterPersonPåminnelse)
        }

        internal fun håndterOverstyrArbeidsforhold(
            skjæringstidspunkt: LocalDate,
            vararg overstyrteArbeidsforhold: ArbeidsforholdOverstyrt,
        ) {
            personHendelsefabrikk
                .lagOverstyrArbeidsforhold(skjæringstidspunkt, *overstyrteArbeidsforhold)
                .håndter(Person::håndterOverstyrArbeidsforhold)
        }

        internal fun håndterEndretOpptjeningsvurdering(
            skjæringstidspunkt: LocalDate,
            opptjeningsvurderingId: UUID,
        ) {
            personHendelsefabrikk
                .lagEndretOpptjeningsvurdering(skjæringstidspunkt, opptjeningsvurderingId)
                .håndter(Person::håndterEndretVurderingPåSkjæringstidspunkt)
        }

        internal fun håndterEndretMedlemskapsvurdering(
            skjæringstidspunkt: LocalDate,
            medlemskapsvurderingId: UUID,
        ) {
            personHendelsefabrikk
                .lagEndretMedlemskapsvurdering(skjæringstidspunkt, medlemskapsvurderingId)
                .håndter(Person::håndterEndretVurderingPåSkjæringstidspunkt)
        }

        internal fun håndterEndretForsikringsvurdering(
            skjæringstidspunkt: LocalDate,
            forsikringsvurderingId: UUID,
        ) {
            personHendelsefabrikk
                .lagEndretForsikrsingsvurdering(skjæringstidspunkt, forsikringsvurderingId)
                .håndter(Person::håndterEndretVurderingPåSkjæringstidspunkt)
        }

        internal fun håndterRettighetskategoriEndret(
            skjæringstidspunkt: LocalDate,
            rettighetskategoriId: UUID,
            hovedkategori: Rettighetskategori.Hovedkategori = Rettighetskategori.Hovedkategori.ARBEIDSTAKER,
        ) {
            personHendelsefabrikk
                .lagRettighetskategoriEndret(skjæringstidspunkt, rettighetskategoriId, hovedkategori)
                .håndter(Person::håndterRettighetskategoriEndret)
        }

        internal fun håndterMinimumSykdomsgradVurdert(
            perioderMedMinimumSykdomsgradVurdertOK: List<Periode>,
            perioderMedMinimumSykdomsgradVurdertIkkeOK: List<Periode> = emptyList(),
        ) = personHendelsefabrikk
            .lagMinimumSykdomsgradsvurderingMelding(
                perioderMedMinimumSykdomsgradVurdertOK.toSet(),
                perioderMedMinimumSykdomsgradVurdertIkkeOK.toSet(),
            ).håndter(Person::håndterMinimumSykdomsgradsvurderingMelding)

        internal fun håndterOverstyrTidslinje(
            overstyringsdager: List<ManuellOverskrivingDag>,
            meldingsreferanseId: UUID = UUID.randomUUID(),
        ) = arbeidsgiverHendelsefabrikk
            .lagHåndterOverstyrTidslinje(overstyringsdager, meldingsreferanseId)
            .håndter(Person::håndterOverstyrTidslinje)

        internal fun manuellPermisjonsdag(dato: LocalDate) = ManuellOverskrivingDag(dato, Dagtype.Permisjonsdag)

        internal fun manuellFeriedag(dato: LocalDate) = ManuellOverskrivingDag(dato, Dagtype.Feriedag)

        internal fun manuellForeldrepengedag(dato: LocalDate) = ManuellOverskrivingDag(dato, Dagtype.Foreldrepengerdag)

        internal fun manuellSykedag(
            dato: LocalDate,
            grad: Int = 100,
        ) = ManuellOverskrivingDag(dato, Dagtype.Sykedag, grad)

        internal fun manuellArbeidsdag(dato: LocalDate) = ManuellOverskrivingDag(dato, Dagtype.Arbeidsdag)

        internal fun håndterOverstyrInntekt(
            skjæringstidspunkt: LocalDate,
            inntekt: Inntekt,
            hendelseId: UUID = UUID.randomUUID(),
            organisasjonsnummer: String = orgnummer,
        ) = personHendelsefabrikk
            .lagOverstyrArbeidsgiveropplysninger(
                skjæringstidspunkt = skjæringstidspunkt,
                arbeidsgiveropplysninger =
                    listOf(
                        OverstyrtArbeidsgiveropplysning(
                            orgnummer = organisasjonsnummer,
                            inntekt = inntekt,
                            refusjonsopplysninger = emptyList(),
                        ),
                    ),
                meldingsreferanseId = hendelseId,
                tidsstempel = LocalDateTime.now(),
            ).håndter(Person::håndterOverstyrArbeidsgiveropplysninger)

        internal fun håndterOverstyrArbeidsgiveropplysninger(
            skjæringstidspunkt: LocalDate,
            overstyringer: List<OverstyrtArbeidsgiveropplysning>,
            hendelseId: UUID = UUID.randomUUID(),
            tidsstempel: LocalDateTime = LocalDateTime.now(),
        ) = personHendelsefabrikk
            .lagOverstyrArbeidsgiveropplysninger(skjæringstidspunkt, overstyringer, hendelseId, tidsstempel)
            .håndter(Person::håndterOverstyrArbeidsgiveropplysninger)

        internal fun håndterUtbetalingshistorikkEtterInfotrygdendring(
            utbetalinger: List<Infotrygdperiode> = listOf(),
            besvart: LocalDateTime = LocalDateTime.now(),
            id: UUID = UUID.randomUUID(),
        ) = arbeidsgiverHendelsefabrikk
            .lagUtbetalingshistorikkEtterInfotrygdendring(utbetalinger, besvart, id)
            .håndter(Person::håndterUtbetalingshistorikkEtterInfotrygdendring)

        internal fun håndterUtbetalingshistorikkForFeriepenger(opptjeningsår: Year) =
            personHendelsefabrikk
                .lagUtbetalingshistorikkForFeriepenger(opptjeningsår)
                .håndter(Person::håndterUtbetalingshistorikkForFeriepenger)

        operator fun <R> invoke(testblokk: TestArbeidsgiver.() -> R): R = testblokk(this)
    }
}

internal fun lagStandardSykepengegrunnlag(
    orgnummer: String,
    inntekt: Inntekt,
    skjæringstidspunkt: LocalDate,
) = lagStandardSykepengegrunnlag(listOf(orgnummer to inntekt), skjæringstidspunkt)

internal fun lagStandardSykepengegrunnlag(
    arbeidsgivere: List<Pair<String, Inntekt>>,
    skjæringstidspunkt: LocalDate,
) = InntektForSykepengegrunnlag(
    inntekter =
        inntektperioderForSykepengegrunnlag {
            val måned = YearMonth.from(skjæringstidspunkt)
            val periode = måned.minusMonths(3L).atDay(1) til måned.minusMonths(1).atDay(1)
            periode inntekter {
                arbeidsgivere.forEach { (orgnummer, inntekt) -> orgnummer inntekt inntekt }
            }
        },
)

internal fun lagStandardInntekterForOpptjeningsvurdering(
    orgnummer: String,
    inntekt: Inntekt,
    skjæringstidspunkt: LocalDate,
) = lagStandardInntekterForOpptjeningsvurdering(listOf(orgnummer to inntekt), skjæringstidspunkt)

internal fun lagStandardInntekterForOpptjeningsvurdering(
    arbeidsgivere: List<Pair<String, Inntekt>>,
    skjæringstidspunkt: LocalDate,
) = InntekterForOpptjeningsvurdering(
    inntekter =
        arbeidsgivere.map { arbeidsgiver ->
            val orgnummer = arbeidsgiver.first
            val inntekt = arbeidsgiver.second
            val måned = skjæringstidspunkt.minusMonths(1L)
            ArbeidsgiverInntekt(
                arbeidsgiver = orgnummer,
                inntekter =
                    listOf(
                        MånedligInntekt(
                            YearMonth.from(måned),
                            inntekt,
                            MånedligInntekt.Inntekttype.LØNNSINNTEKT,
                            "kontantytelse",
                            "fastloenn",
                        ),
                    ),
            )
        },
)

internal fun standardSimuleringsresultat(orgnummer: String) =
    SimuleringResultatDto(
        totalbeløp = 2000,
        perioder =
            listOf(
                SimuleringResultatDto.SimulertPeriode(
                    fom = 17.januar,
                    tom = 20.januar,
                    utbetalinger =
                        listOf(
                            SimuleringResultatDto.SimulertUtbetaling(
                                forfallsdato = 21.januar,
                                utbetalesTil =
                                    SimuleringResultatDto.Mottaker(
                                        id = orgnummer,
                                        navn = "Org Orgesen AS",
                                    ),
                                feilkonto = false,
                                detaljer =
                                    listOf(
                                        SimuleringResultatDto.Detaljer(
                                            fom = 17.januar,
                                            tom = 20.januar,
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
                                                    sats = 1000.toDouble(),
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
    )

internal fun TestPerson.TestArbeidsgiver.tilGodkjenning(
    periode: Periode,
    grad: Prosentdel = 100.prosent,
    beregnetInntekt: Inntekt = INNTEKT,
    refusjon: Inntektsmelding.Refusjon = Inntektsmelding.Refusjon(beregnetInntekt, null, emptyList()),
    arbeidsgiverperiode: List<Periode> = emptyList(),
    ghosts: List<String> = emptyList(),
): UUID {
    val arbeidsgivere = listOf(this.orgnummer) + ghosts
    val vedtaksperiode = nyPeriode(periode, grad)
    håndterArbeidsgiveropplysninger(arbeidsgiverperiode, beregnetInntekt, refusjon)
    håndterVilkårsgrunnlagFlereArbeidsgivere(vedtaksperiode, *arbeidsgivere.toTypedArray())
    håndterYtelser(vedtaksperiode)
    håndterSimulering(vedtaksperiode)
    return vedtaksperiode
}

internal fun TestPerson.TestArbeidsgiver.forlengelseTilGodkjenning(
    periode: Periode,
    grad: Prosentdel = 100.prosent,
): UUID {
    val vedtaksperiode = nyPeriode(periode, grad)
    håndterYtelser(vedtaksperiode, medlemskapsvurderingResultat = Medlemskapsvurdering.Medlemskapstatus.Ja)
    håndterSimulering(vedtaksperiode)
    return vedtaksperiode
}

internal fun TestPerson.TestArbeidsgiver.nyttVedtak(
    periode: Periode,
    grad: Prosentdel = 100.prosent,
    beregnetInntekt: Inntekt = INNTEKT,
    refusjon: Inntektsmelding.Refusjon = Inntektsmelding.Refusjon(beregnetInntekt, null, emptyList()),
    arbeidsgiverperiode: List<Periode> = emptyList(),
    status: Oppdragstatus = Oppdragstatus.AKSEPTERT,
    ghosts: List<String> = emptyList(),
) {
    val vedtaksperiode = tilGodkjenning(periode, grad, beregnetInntekt, refusjon, arbeidsgiverperiode, ghosts)
    håndterUtbetalingsgodkjenning(vedtaksperiode)
    håndterUtbetalt(status)
}

internal fun TestPerson.TestArbeidsgiver.nyttSelvstendigVedtak(periode: Periode) {
    val vedtaksperiode = håndterFørstegangssøknadSelvstendig(periode)!!
    håndterVilkårsgrunnlagSelvstendig(vedtaksperiode)
    håndterYtelserSelvstendig(vedtaksperiode)
    håndterSimulering(vedtaksperiode)
    håndterUtbetalingsgodkjenning(vedtaksperiode)
    håndterUtbetalt()
}

internal fun TestPerson.TestArbeidsgiver.forlengVedtak(
    periode: Periode,
    grad: Prosentdel = 100.prosent,
    status: Oppdragstatus = Oppdragstatus.AKSEPTERT,
): UUID {
    val vedtaksperiode = nyPeriode(periode, grad)
    håndterYtelser(vedtaksperiode, medlemskapsvurderingResultat = Medlemskapsvurdering.Medlemskapstatus.Ja)
    håndterSimulering(vedtaksperiode)
    håndterUtbetalingsgodkjenning(vedtaksperiode)
    håndterUtbetalt(status)
    return vedtaksperiode
}

internal fun TestPerson.TestArbeidsgiver.nyPeriode(
    periode: Periode,
    grad: Prosentdel = 100.prosent,
    søknadId: UUID = UUID.randomUUID(),
): UUID {
    håndterSykmelding(Sykmeldingsperiode(periode.start, periode.endInclusive))
    return håndterSøknad(Sykdom(periode.start, periode.endInclusive, grad), søknadId = søknadId)
        ?: fail { "Det ble ikke opprettet noen vedtaksperiode." }
}

internal fun TestPerson.nyPeriode(
    periode: Periode,
    vararg orgnummer: String,
    grad: Prosentdel = 100.prosent,
) {
    orgnummer.forEach { it { håndterSykmelding(Sykmeldingsperiode(periode.start, periode.endInclusive)) } }
    orgnummer.forEach { it { håndterSøknad(Sykdom(periode.start, periode.endInclusive, grad)) } }
}

typealias EventFilter = (EventSubscription.Event) -> Boolean

val behandlingerEventFilter: EventFilter = { it: EventSubscription.Event ->
    it is EventSubscription.VedtaksperiodeOpprettet ||
        it is EventSubscription.VedtaksperiodeAnnullertEvent ||
        it is EventSubscription.VedtaksperiodeForkastetEvent ||
        it is EventSubscription.BehandlingOpprettetEvent ||
        it is EventSubscription.BehandlingLukketEvent ||
        it is EventSubscription.BehandlingForkastetEvent ||
        it is EventSubscription.AvsluttetMedVedtakEvent
}
