package no.nav.helse.spleis.speil

import no.nav.helse.Alder
import no.nav.helse.Personidentifikator
import no.nav.helse.etterlevelse.Regelverkslogg
import no.nav.helse.etterlevelse.Regelverkslogg.Companion.EmptyLog
import no.nav.helse.februar
import no.nav.helse.gjenopprettFraJSON
import no.nav.helse.hendelser.Avslagsdager
import no.nav.helse.hendelser.ArbeidsgiverInntekt
import no.nav.helse.hendelser.Behandlingsporing
import no.nav.helse.hendelser.ForsikringsvurderingResultat
import no.nav.helse.hendelser.GraderteAndreYtelserForBeregning
import no.nav.helse.hendelser.Hendelse
import no.nav.helse.hendelser.InntektForSykepengegrunnlag
import no.nav.helse.hendelser.InntekterForOpptjeningsvurdering
import no.nav.helse.hendelser.Inntektsmelding
import no.nav.helse.hendelser.ManuellOverskrivingDag
import no.nav.helse.hendelser.Medlemskapsvurdering
import no.nav.helse.hendelser.OverstyrArbeidsforhold
import no.nav.helse.hendelser.Periode
import no.nav.helse.hendelser.Sykmeldingsperiode
import no.nav.helse.hendelser.Søknad
import no.nav.helse.hendelser.Søknad.PensjonsgivendeInntekt
import no.nav.helse.hendelser.Vilkårsgrunnlag
import no.nav.helse.hendelser.Vilkårsgrunnlag.Arbeidsforhold.Arbeidsforholdtype
import no.nav.helse.hendelser.til
import no.nav.helse.januar
import no.nav.helse.person.EventBus
import no.nav.helse.person.EventSubscription
import no.nav.helse.person.Person
import no.nav.helse.person.aktivitetslogg.Aktivitetslogg
import no.nav.helse.person.aktivitetslogg.IAktivitetslogg
import no.nav.helse.person.tilstandsmaskin.TilstandType
import no.nav.helse.spleis.IdInnhenter
import no.nav.helse.spleis.lagrePerson
import no.nav.helse.spleis.testhelpers.Behovssamler
import no.nav.helse.spleis.testhelpers.Behovssamler.Companion.yrkesaktivitetstypeOgOrgnummer
import no.nav.helse.spleis.testhelpers.OverstyrtArbeidsgiveropplysning
import no.nav.helse.spleis.testhelpers.PersonHendelsefabrikk
import no.nav.helse.spleis.testhelpers.Spekemat
import no.nav.helse.spleis.testhelpers.TestObservatør
import no.nav.helse.spleis.testhelpers.YrkesaktivitetHendelsefabrikk
import no.nav.helse.utbetalingslinjer.Oppdragstatus
import no.nav.helse.yearMonth
import no.nav.helse.økonomi.Inntekt
import no.nav.helse.økonomi.Inntekt.Companion.INGEN
import no.nav.helse.økonomi.Inntekt.Companion.månedlig
import no.nav.helse.økonomi.Inntekt.Companion.årlig
import no.nav.helse.økonomi.Prosentdel
import no.nav.helse.økonomi.Prosentdel.Companion.prosent
import org.junit.jupiter.api.BeforeEach
import java.time.LocalDate
import java.time.LocalDate.EPOCH
import java.time.LocalDateTime
import java.time.Year
import java.time.YearMonth
import java.util.UUID
import javax.sql.DataSource

internal abstract class AbstractSpeilBuilderTest {
    protected companion object {
        private const val UNG_PERSON_FNR = "12029240045"
        private val UNG_PERSON_FØDSELSDATO = 12.februar(1992)
        const val a1 = "a1"
        const val a2 = "a2"
        const val a3 = "a3"
        const val selvstendig = "SELVSTENDIG"
        val INNTEKT = 48000.månedlig

        private val personfabrikk = PersonHendelsefabrikk()
        private val a1fabrikk = YrkesaktivitetHendelsefabrikk(Behandlingsporing.Yrkesaktivitet.Arbeidstaker(a1))
        private val a2fabrikk = YrkesaktivitetHendelsefabrikk(Behandlingsporing.Yrkesaktivitet.Arbeidstaker(a2))
        private val a3fabrikk = YrkesaktivitetHendelsefabrikk(Behandlingsporing.Yrkesaktivitet.Arbeidstaker(a3))
        private val selvstendigFabrikk = YrkesaktivitetHendelsefabrikk(Behandlingsporing.Yrkesaktivitet.Selvstendig)
        private val fabrikker =
            mapOf(
                a1 to a1fabrikk,
                a2 to a2fabrikk,
                a3 to a3fabrikk,
                "SELVSTENDIG" to selvstendigFabrikk,
            )
    }

    private lateinit var eventBus: EventBus
    private lateinit var person: Person
    private lateinit var observatør: TestObservatør
    private lateinit var spekemat: Spekemat
    private lateinit var hendelselogg: Aktivitetslogg
    private val behovssamler = Behovssamler()

    private fun createTestPerson(creator: (Regelverkslogg) -> Person) {
        observatør = TestObservatør()
        spekemat = Spekemat()
        person = creator(EmptyLog)
        eventBus =
            EventBus().apply {
                register(observatør)
                register(spekemat)
                register(behovssamler)
            }
    }

    protected fun createOvergangFraInfotrygdPerson() =
        createTestPerson { jurist ->
            gjenopprettFraJSON("/personer/infotrygdforlengelse.json", skjemaversjon = 312, regelverkslogg = jurist)
        }

    @BeforeEach
    fun setup() {
        createTestPerson {
            Person(Personidentifikator(UNG_PERSON_FNR), Alder(UNG_PERSON_FØDSELSDATO, null), it)
        }
        hendelselogg = Aktivitetslogg()
    }

    protected val Int.vedtaksperiode: IdInnhenter get() = IdInnhenter { orgnummer -> this.vedtaksperiode(orgnummer) }

    protected fun Int.vedtaksperiode(orgnummer: String) = observatør.vedtaksperiode(orgnummer, this - 1)

    protected val UUID.vedtaksperiode get() = IdInnhenter { _ -> this }

    protected fun dto() = person.dto()

    protected fun speilApi() = serializePersonForSpeil(person, spekemat.resultat())

    protected fun spekematresultat() = spekemat.resultat()

    protected fun lagrePerson(
        dataSource: DataSource,
        fødselsnummer: String,
    ) = dataSource.lagrePerson(fødselsnummer, person)

    protected fun <T : Hendelse> T.håndter(håndter: Person.(EventBus, T, IAktivitetslogg) -> Unit) =
        apply {
            hendelselogg = Aktivitetslogg()
            person.håndter(eventBus, this, hendelselogg)

            observatør.ventendeReplays().forEach { (orgnr, vedtaksperiodeId) ->
                hendelselogg = Aktivitetslogg()
                person.håndterInntektsmeldingerReplay(
                    eventBus,
                    fabrikker.getValue(orgnr).lagInntektsmeldingReplayUtført(vedtaksperiodeId),
                    hendelselogg,
                )
            }

            generateSequence { behovssamler.sisteEventuelle<EventSubscription.TrengerRettighetskategoriEvent>() }.forEach { behov ->
                hendelselogg = Aktivitetslogg()
                person.håndterRettighetskategori(
                    eventBus,
                    YrkesaktivitetHendelsefabrikk(behov.yrkesaktivitetssporing)
                        .lagRettighetskategori(behov.vedtaksperiodeId, behov.skjæringstidspunkt),
                    hendelselogg,
                )
            }

            generateSequence { behovssamler.sisteEventuelle<EventSubscription.TrengerSykepengegrunnlagEvent>() }.forEach { behov ->
                hendelselogg = Aktivitetslogg()
                person.håndterSykepengegrunnlag(
                    eventBus,
                    YrkesaktivitetHendelsefabrikk(behov.yrkesaktivitetssporing)
                        .lagSykepengegrunnlag(behov.vedtaksperiodeId, behov.skjæringstidspunkt),
                    hendelselogg,
                )
            }
        }

    protected fun håndterSykmelding(
        periode: Periode,
        orgnummer: String = a1,
    ) {
        val sykmelding = fabrikker.getValue(orgnummer).lagSykmelding(Sykmeldingsperiode(periode.start, periode.endInclusive))
        sykmelding.håndter(Person::håndterSykmelding)
    }

    protected fun håndterSøknad(
        periode: Periode,
        orgnummer: String = a1,
    ): UUID =
        håndterSøknad(
            Søknad.Søknadsperiode.Sykdom(periode.start, periode.endInclusive, 100.prosent),
            sykmeldingSkrevet = periode.start.atStartOfDay(),
            sendtTilNAV = periode.endInclusive.atStartOfDay(),
            orgnummer = orgnummer,
        )

    protected fun håndterSøknadSelvstendig(
        periode: Periode,
        ventetid: Periode,
        grad: Prosentdel = 100.prosent,
        arbeidssituasjon: Søknad.Arbeidssituasjon = Søknad.Arbeidssituasjon.SELVSTENDIG_NÆRINGSDRIVENDE,
        pensjonsgivendeInntekter: List<PensjonsgivendeInntekt> =
            listOf(
                PensjonsgivendeInntekt(
                    inntektsår = Year.of(2017),
                    næringsinntekt = 450000.årlig,
                    lønnsinntekt = INGEN,
                    lønnsinntektBarePensjonsdel = INGEN,
                    næringsinntektFraFiskeFangstEllerFamiliebarnehage = INGEN,
                    erFerdigLignet = true,
                ),
                PensjonsgivendeInntekt(
                    inntektsår = Year.of(2016),
                    næringsinntekt = 450000.årlig,
                    lønnsinntekt = INGEN,
                    lønnsinntektBarePensjonsdel = INGEN,
                    næringsinntektFraFiskeFangstEllerFamiliebarnehage = INGEN,
                    erFerdigLignet = true,
                ),
                PensjonsgivendeInntekt(
                    inntektsår = Year.of(2015),
                    næringsinntekt = 450000.årlig,
                    lønnsinntekt = INGEN,
                    lønnsinntektBarePensjonsdel = INGEN,
                    næringsinntektFraFiskeFangstEllerFamiliebarnehage = INGEN,
                    erFerdigLignet = true,
                ),
            ),
    ): UUID {
        val søknadId = UUID.randomUUID()
        val fabrikk =
            when (arbeidssituasjon) {
                Søknad.Arbeidssituasjon.SELVSTENDIG_NÆRINGSDRIVENDE,
                Søknad.Arbeidssituasjon.JORDBRUKER,
                -> selvstendigFabrikk

                Søknad.Arbeidssituasjon.ARBEIDSTAKER,
                Søknad.Arbeidssituasjon.ARBEIDSLEDIG,
                Søknad.Arbeidssituasjon.FRILANSER,
                Søknad.Arbeidssituasjon.BARNEPASSER,
                Søknad.Arbeidssituasjon.FISKER,
                Søknad.Arbeidssituasjon.ANNET,
                -> error("Ugyldig arbeidssituasjon $arbeidssituasjon for selvstendig søknad")
            }
        val søknad =
            fabrikk.lagSøknad(
                Søknad.Søknadsperiode.Sykdom(periode.start, periode.endInclusive, grad),
                sykmeldingSkrevet = 1.januar.atStartOfDay(),
                sendtTilNAVEllerArbeidsgiver = 1.januar.atStartOfDay(),
                id = søknadId,
                pensjonsgivendeInntekter = pensjonsgivendeInntekter,
                arbeidssituasjon = arbeidssituasjon,
            )

        håndterSøknad(søknad)

        return søknadId
    }

    protected fun håndterSøknad(
        vararg perioder: Søknad.Søknadsperiode,
        sykmeldingSkrevet: LocalDateTime = 1.januar.atStartOfDay(),
        sendtTilNAV: LocalDateTime = 1.januar.atStartOfDay(),
        orgnummer: String = a1,
        inntekterFraNyeArbeidsforhold: Boolean = false,
        arbeidssituasjon: Søknad.Arbeidssituasjon = Søknad.Arbeidssituasjon.ARBEIDSTAKER,
    ): UUID {
        val søknadId = UUID.randomUUID()
        val søknad =
            fabrikker.getValue(orgnummer).lagSøknad(
                *perioder,
                sykmeldingSkrevet = sykmeldingSkrevet,
                sendtTilNAVEllerArbeidsgiver = sendtTilNAV,
                id = søknadId,
                arbeidssituasjon = arbeidssituasjon,
                inntekterFraNyeArbeidsforhold = inntekterFraNyeArbeidsforhold,
            )

        håndterSøknad(søknad)

        return søknadId
    }

    private fun håndterSøknad(søknad: Søknad) {
        søknad.håndter(Person::håndterSøknad)

        val behov = infotrygdhistorikkbehov()
        if (behov != null) håndterUtbetalingshistorikk(behov.vedtaksperiodeId, orgnummer = behov.orgnummer)
    }

    protected fun håndterPåminnelse(
        orgnummer: String = a1,
        vedtaksperiode: Int = 1,
        tilstand: TilstandType,
        flagg: Set<String> = emptySet(),
        tilstandsendringstidspunkt: LocalDateTime = LocalDateTime.now(),
    ) {
        val påminnelse =
            fabrikker.getValue(orgnummer).lagPåminnelse(
                vedtaksperiodeId = vedtaksperiode.vedtaksperiode.id(orgnummer),
                tilstand = tilstand,
                tilstandsendringstidspunkt = tilstandsendringstidspunkt,
                flagg = flagg,
            )
        påminnelse.håndter(Person::håndterPåminnelse)
    }

    protected fun håndterUtbetalingshistorikk(
        vedtaksperiodeId: UUID,
        orgnummer: String,
    ) {
        (
            fabrikker.getValue(orgnummer).lagUtbetalingshistorikk(
                vedtaksperiodeId = vedtaksperiodeId,
            )
        ).håndter(Person::håndterUtbetalingshistorikk)
    }

    protected fun håndterArbeidsgiveropplysninger(
        fom: LocalDate,
        orgnummer: String = a1,
        vedtaksperiode: Int = 1,
        beregnetInntekt: Inntekt = INNTEKT,
        begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
        meldingsreferanseId: UUID = UUID.randomUUID(),
    ): UUID =
        håndterArbeidsgiveropplysninger(
            arbeidsgiverperioder = listOf(fom til fom.plusDays(15)),
            orgnummer = orgnummer,
            vedtaksperiode = vedtaksperiode,
            beregnetInntekt = beregnetInntekt,
            begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
            refusjon = Inntektsmelding.Refusjon(beregnetInntekt, null),
            meldingsreferanseId = meldingsreferanseId,
        )

    protected fun håndterKorrigerendeArbeidsgiveropplysninger(
        arbeidsgiverperioder: List<Periode>?,
        orgnummer: String = a1,
        vedtaksperiode: Int = 1,
        beregnetInntekt: Inntekt? = INNTEKT,
        begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
        refusjon: Inntektsmelding.Refusjon? = Inntektsmelding.Refusjon(beregnetInntekt, null),
        meldingsreferanseId: UUID = UUID.randomUUID(),
    ): UUID {
        val hendelse =
            fabrikker.getValue(orgnummer).lagKorrigerendeArbeidsgiveropplysninger(
                arbeidsgiverperioder = arbeidsgiverperioder,
                beregnetInntekt = beregnetInntekt,
                vedtaksperiodeId = vedtaksperiode.vedtaksperiode(orgnummer),
                refusjon = refusjon,
                begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
                id = meldingsreferanseId,
            )
        hendelse.håndter(Person::håndterKorrigerteArbeidsgiveropplysninger)
        return meldingsreferanseId
    }

    protected fun håndterArbeidsgiveropplysninger(
        arbeidsgiverperioder: List<Periode>,
        orgnummer: String = a1,
        vedtaksperiode: Int = 1,
        beregnetInntekt: Inntekt = INNTEKT,
        begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
        refusjon: Inntektsmelding.Refusjon = Inntektsmelding.Refusjon(beregnetInntekt, null),
        meldingsreferanseId: UUID = UUID.randomUUID(),
    ): UUID {
        val hendelse =
            fabrikker.getValue(orgnummer).lagArbeidsgiveropplysninger(
                arbeidsgiverperioder = arbeidsgiverperioder,
                beregnetInntekt = beregnetInntekt,
                vedtaksperiodeId = vedtaksperiode.vedtaksperiode(orgnummer),
                refusjon = refusjon,
                begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
                id = meldingsreferanseId,
            )
        hendelse.håndter(Person::håndterArbeidsgiveropplysninger)
        return meldingsreferanseId
    }

    protected fun håndterSelvbestemteArbeidsgiveropplysninger(
        arbeidsgiverperioder: List<Periode>,
        orgnummer: String = a1,
        beregnetInntekt: Inntekt = INNTEKT,
        begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
        refusjon: Inntektsmelding.Refusjon = Inntektsmelding.Refusjon(beregnetInntekt, null),
        meldingsreferanseId: UUID = UUID.randomUUID(),
        vedtaksperiode: Int = 1,
    ): UUID {
        val hendelse =
            fabrikker.getValue(orgnummer).lagSelvbestemteArbeidsgiveropplysninger(
                arbeidsgiverperioder = arbeidsgiverperioder,
                beregnetInntekt = beregnetInntekt,
                vedtaksperiodeId = vedtaksperiode.vedtaksperiode(orgnummer),
                refusjon = refusjon,
                opphørAvNaturalytelser = emptyList(),
                begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
                id = meldingsreferanseId,
                mottatt = LocalDateTime.now(),
                harFlereArbeidsforhold = false,
            )
        hendelse.håndter(Person::håndterSelvbestemtArbeidsgiveropplysninger)
        return meldingsreferanseId
    }

    protected fun håndterVilkårsgrunnlag(
        arbeidsgivere: List<Pair<String, Inntekt>> = listOf(a1 to INNTEKT),
        forsikringsvurderingId: UUID? = null,
    ) {
        håndterVilkårsgrunnlag(
            inntekter = arbeidsgivere,
            arbeidsforhold =
                arbeidsgivere.map { (orgnr, _) ->
                    orgnr to EPOCH
                },
            forsikringsvurderingId = forsikringsvurderingId,
        )
    }

    protected fun håndterVilkårsgrunnlag(
        inntekter: List<Pair<String, Inntekt>> = listOf(a1 to INNTEKT),
        arbeidsforhold: List<Pair<String, LocalDate>> = listOf(a1 to EPOCH),
        forsikringsvurderingId: UUID? = null,
    ) {
        val behov = vilkårsgrunnlagbehov() ?: error("Fant ikke vilkårsgrunnlagbehov")
        val inntekterForOpptjeningsvurdering =
            when (behov.yrkesaktivitetstype) {
                "SELVSTENDIG",
                "JORDBRUKER",
                -> InntekterForOpptjeningsvurdering(emptyList())

                "ARBEIDSTAKER" ->
                    InntekterForOpptjeningsvurdering(
                        inntekter =
                            inntekter.map { arbeidsgiverInntekt ->
                                val orgnummer = arbeidsgiverInntekt.first
                                val inntekt = arbeidsgiverInntekt.second
                                val måned = behov.skjæringstidspunkt.minusMonths(1L)
                                ArbeidsgiverInntekt(
                                    arbeidsgiver = orgnummer,
                                    inntekter =
                                        listOf(
                                            ArbeidsgiverInntekt.MånedligInntekt(
                                                YearMonth.from(måned),
                                                inntekt,
                                                ArbeidsgiverInntekt.MånedligInntekt.Inntekttype.LØNNSINNTEKT,
                                                "kontantytelse",
                                                "fastloenn",
                                            ),
                                        ),
                                )
                            },
                    )

                else -> error("støtter ikke ${behov.yrkesaktivitetstype}")
            }
        val inntektsvurderingForSykepengegrunnlag =
            when (behov.yrkesaktivitetstype) {
                "SELVSTENDIG",
                "JORDBRUKER",
                -> InntektForSykepengegrunnlag(emptyList())

                "ARBEIDSTAKER" ->
                    InntektForSykepengegrunnlag(
                        inntekter = inntekter.map { (orgnr, inntekt) -> grunnlag(orgnr, behov.skjæringstidspunkt, (1..3).map { inntekt }) },
                    )

                else -> error("støtter ikke ${behov.yrkesaktivitetstype}")
            }
        val arbeidsforhold =
            when (behov.yrkesaktivitetstype) {
                "SELVSTENDIG",
                "JORDBRUKER",
                -> emptyList()

                "ARBEIDSTAKER" ->
                    arbeidsforhold.map { (orgnr, oppstart) ->
                        Vilkårsgrunnlag.Arbeidsforhold(orgnr, oppstart, type = Arbeidsforholdtype.ORDINÆRT)
                    }

                else -> error("støtter ikke ${behov.yrkesaktivitetstype}")
            }
        val vilkårsgrunnlagbehov =
            fabrikker.getValue(behov.orgnummer).lagVilkårsgrunnlag(
                vedtaksperiodeId = behov.vedtaksperiodeId,
                skjæringstidspunkt = behov.skjæringstidspunkt,
                medlemskapstatus = Medlemskapsvurdering.Medlemskapstatus.Ja,
                arbeidsforhold = arbeidsforhold,
                inntektsvurderingForSykepengegrunnlag = inntektsvurderingForSykepengegrunnlag,
                inntekterForOpptjeningsvurdering = inntekterForOpptjeningsvurdering,
                forsikringsvurderingId = forsikringsvurderingId,
            )

        vilkårsgrunnlagbehov.håndter(Person::håndterVilkårsgrunnlag)
    }

    protected fun grunnlag(
        orgnr: String,
        skjæringstidspunkt: LocalDate,
        inntekter: List<Inntekt>,
    ) = ArbeidsgiverInntekt(
        arbeidsgiver = orgnr,
        inntekter =
            inntekter.mapIndexed { i, inntekt ->
                ArbeidsgiverInntekt.MånedligInntekt(
                    yearMonth = skjæringstidspunkt.minusMonths(i.toLong() + 1).yearMonth,
                    inntekt = inntekt,
                    type = ArbeidsgiverInntekt.MånedligInntekt.Inntekttype.LØNNSINNTEKT,
                    fordel = "",
                    beskrivelse = "",
                )
            },
    )

    protected fun håndterVilkårsgrunnlagTilGodkjenning() {
        håndterVilkårsgrunnlag()
        håndterYtelserTilGodkjenning()
    }

    protected fun håndterYtelser(
        forsikringsvurderingResultat: ForsikringsvurderingResultat? = null,
        avslagsdager: Avslagsdager? = null,
        graderteAndreYtelser: List<GraderteAndreYtelserForBeregning> = emptyList(),
    ) {
        val ytelsebehov = ytelserbehov() ?: error("Fant ikke ytelserbehov")
        val ytelser =
            fabrikker
                .getValue(
                    ytelsebehov.orgnummer,
                ).lagYtelser(
                    vedtaksperiodeId = ytelsebehov.vedtaksperiodeId,
                    forsikringsvurderingResultat = forsikringsvurderingResultat,
                    avslagsdager = avslagsdager,
                    graderteAndreYtelser = graderteAndreYtelser,
                )
        ytelser.håndter(Person::håndterYtelser)
    }

    protected fun håndterSimulering(behov: () -> Simuleringbehov = { simuleringbehov() ?: error("Fant ikke simuleringsbehov") }) {
        val behov = behov()
        behov.oppdrag.forEach {
            val simulering =
                fabrikker.getValue(behov.orgnummer).lagSimulering(
                    vedtaksperiodeId = behov.vedtaksperiodeId,
                    utbetalingId = behov.utbetalingId,
                    fagsystemId = it.fagsystemId,
                    fagområde = it.fagområde,
                    simuleringOK = true,
                    simuleringsresultat = null,
                )
            simulering.håndter(Person::håndterSimulering)
        }
    }

    protected fun håndterDødsmelding(dødsdato: LocalDate) {
        personfabrikk.lagDødsmelding(dødsdato).håndter(Person::håndterDødsmelding)
    }

    protected fun håndterMinimumSykdomsgradsvurderingMelding(
        perioderMedMinimumSykdomsgradVurdertOK: Set<Periode> = emptySet(),
        perioderMedMinimumSykdomsgradVurdertIkkeOK: Set<Periode> = emptySet(),
    ) {
        personfabrikk
            .lagMinimumSykdomsgradsvurderingMelding(
                perioderMedMinimumSykdomsgradVurdertOK,
                perioderMedMinimumSykdomsgradVurdertIkkeOK,
            ).håndter(Person::håndterMinimumSykdomsgradsvurderingMelding)
    }

    protected fun håndterYtelserTilGodkjenning() {
        håndterYtelser()
        simuleringbehov()?.let { simuleringsbehov -> håndterSimulering { simuleringsbehov } }
    }

    protected fun håndterOverstyrTidslinje(
        dager: List<ManuellOverskrivingDag>,
        meldingsreferanseId: UUID = UUID.randomUUID(),
        orgnummer: String = a1,
    ) {
        (
            fabrikker.getValue(orgnummer).lagHåndterOverstyrTidslinje(
                overstyringsdager = dager,
                meldingsreferanseId = meldingsreferanseId,
            )
        ).håndter(Person::håndterOverstyrTidslinje)
    }

    protected fun tilGodkjenning(
        fom: LocalDate,
        tom: LocalDate,
        orgnummer: String = a1,
        vedtaksperiode: Int = 1,
    ) {
        håndterSøknad(fom til tom, orgnummer)
        håndterArbeidsgiveropplysninger(fom, orgnummer = orgnummer, vedtaksperiode = vedtaksperiode)
        håndterVilkårsgrunnlag()
        håndterYtelserTilGodkjenning()
    }

    protected fun forlengTilGodkjenning(
        fom: LocalDate,
        tom: LocalDate,
        orgnummer: String = a1,
    ) {
        håndterSøknad(fom til tom, orgnummer)
        håndterYtelserTilGodkjenning()
    }

    protected fun tilYtelser(
        fom: LocalDate,
        tom: LocalDate,
        vararg orgnummerOgVedtaksperioder: Pair<String, Int>,
    ) {
        orgnummerOgVedtaksperioder.forEach { håndterSøknad(fom til tom, it.first) }
        orgnummerOgVedtaksperioder.forEach { håndterArbeidsgiveropplysninger(fom, orgnummer = it.first, vedtaksperiode = it.second) }
        håndterVilkårsgrunnlag()
    }

    protected fun tilGodkjenning(
        fom: LocalDate,
        tom: LocalDate,
        vararg orgnummerOgVedtaksperioder: Pair<String, Int>,
    ) {
        tilYtelser(fom, tom, *orgnummerOgVedtaksperioder)
        håndterYtelserTilGodkjenning()
    }

    protected fun nyeVedtak(
        fom: LocalDate,
        tom: LocalDate,
        vararg orgnummerOgVedtaksperioder: Pair<String, Int>,
    ) {
        tilYtelser(fom, tom, *orgnummerOgVedtaksperioder)
        orgnummerOgVedtaksperioder.forEach { _ ->
            håndterYtelserTilGodkjenning()
            håndterUtbetalingsgodkjenning()
            håndterUtbetalt()
        }
    }

    protected fun forlengVedtak(
        fom: LocalDate,
        tom: LocalDate,
        vararg orgnumre: String,
    ) {
        orgnumre.forEach { håndterSøknad(fom til tom, it) }
        orgnumre.forEach { _ ->
            håndterYtelserTilGodkjenning()
            håndterUtbetalingsgodkjenning()
            håndterUtbetalt()
        }
    }

    protected fun nyttVedtak(
        fom: LocalDate,
        tom: LocalDate,
        orgnummer: String = a1,
        vedtaksperiode: Int = 1,
    ): Utbetalingbehov {
        tilGodkjenning(fom, tom, orgnummer to vedtaksperiode)
        håndterUtbetalingsgodkjenning()
        return håndterUtbetalt()
    }

    protected fun forlengVedtak(
        fom: LocalDate,
        tom: LocalDate,
        orgnummer: String = a1,
    ): Utbetalingbehov {
        forlengTilGodkjenning(fom, tom, orgnummer)
        håndterUtbetalingsgodkjenning()
        return håndterUtbetalt()
    }

    protected fun håndterOverstyrArbeidsforhold(
        skjæringstidspunkt: LocalDate,
        opplysninger: List<OverstyrArbeidsforhold.ArbeidsforholdOverstyrt>,
    ) {
        personfabrikk
            .lagOverstyrArbeidsforhold(
                skjæringstidspunkt,
                *opplysninger.toTypedArray(),
            ).håndter(Person::håndterOverstyrArbeidsforhold)
    }

    protected fun håndterOverstyrArbeidsgiveropplysninger(
        skjæringstidspunkt: LocalDate,
        opplysninger: List<OverstyrtArbeidsgiveropplysning>,
        meldingsreferanseId: UUID = UUID.randomUUID(),
    ) {
        personfabrikk
            .lagOverstyrArbeidsgiveropplysninger(
                skjæringstidspunkt,
                opplysninger,
                meldingsreferanseId,
            ).håndter(Person::håndterOverstyrArbeidsgiveropplysninger)
    }

    protected fun håndterSkjønnsmessigFastsettelse(
        skjæringstidspunkt: LocalDate,
        opplysninger: List<OverstyrtArbeidsgiveropplysning>,
        meldingsreferanseId: UUID = UUID.randomUUID(),
    ) {
        personfabrikk
            .lagSkjønnsmessigFastsettelse(
                skjæringstidspunkt,
                opplysninger,
                meldingsreferanseId,
            ).håndter(Person::håndterSkjønnsmessigFastsettelse)
    }

    protected fun håndterUtbetalingsgodkjenning(utbetalingGodkjent: Boolean = true) {
        val behov = godkjenningbehov() ?: error("Fant ikke godkjenningsbehov")
        val utbetalingsgodkjenning =
            fabrikker.getValue(behov.orgnummer).lagUtbetalingsgodkjenning(
                vedtaksperiodeId = behov.vedtaksperiodeId,
                behandlingId = behov.behandlingId,
                utbetalingGodkjent = utbetalingGodkjent,
                automatiskBehandling = true,
                utbetalingId = behov.utbetalingId,
            )
        utbetalingsgodkjenning.håndter(Person::håndterUtbetalingsgodkjenning)
    }

    protected fun håndterUtbetalt(status: Oppdragstatus = Oppdragstatus.AKSEPTERT): Utbetalingbehov {
        val behov = utbetalingbehov() ?: error("Fant ikke utbetalingbehov")
        behov.oppdrag.forEach {
            val utbetaling =
                fabrikker.getValue(behov.orgnummer).lagUtbetalinghendelse(
                    vedtaksperiodeId = behov.vedtaksperiodeId,
                    behandlingId = behov.behandlingId,
                    utbetalingId = behov.utbetalingId,
                    fagsystemId = it.fagsystemId,
                    status = status,
                )
            utbetaling.håndter(Person::håndterUtbetalingHendelse)
        }
        return behov
    }

    protected fun håndterVilkårsgrunnlagTilUtbetalt(status: Oppdragstatus = Oppdragstatus.AKSEPTERT) {
        håndterVilkårsgrunnlagTilGodkjenning()
        håndterUtbetalingsgodkjenning()
        håndterUtbetalt(status)
    }

    protected fun håndterYtelserTilGodkjent() {
        håndterYtelserTilGodkjenning()
        håndterUtbetalingsgodkjenning()
    }

    protected fun håndterYtelserTilUtbetalt(status: Oppdragstatus = Oppdragstatus.AKSEPTERT): Utbetalingbehov {
        håndterYtelserTilGodkjent()
        return håndterUtbetalt(status)
    }

    protected fun håndterAnnullerUtbetaling(
        vedtaksperiodeId: Int = 1,
        orgnummer: String = a1,
    ) {
        fabrikker
            .getValue(orgnummer)
            .lagAnnullering(vedtaksperiodeId.vedtaksperiode(orgnummer))
            .håndter(Person::håndterAnnulerUtbetaling)
    }

    private fun infotrygdhistorikkbehov() =
        behovssamler.sisteEventuelle<EventSubscription.TrengerInitiellHistorikkFraInfotrygdEvent>()?.let {
            val (_, orgnummer) = it.yrkesaktivitetssporing.yrkesaktivitetstypeOgOrgnummer()
            Infotrygdhistorikkbehov(
                vedtaksperiodeId = it.vedtaksperiodeId,
                orgnummer = orgnummer,
            )
        }

    private fun vilkårsgrunnlagbehov() =
        behovssamler.sisteEventuelle<EventSubscription.TrengerInformasjonTilVilkårsprøvingEvent>()?.let {
            val (yrkesaktivitetstype, orgnummer) = it.yrkesaktivitetssporing.yrkesaktivitetstypeOgOrgnummer()
            Vilkårsgrunnlagbehov(
                vedtaksperiodeId = it.vedtaksperiodeId,
                yrkesaktivitetstype = yrkesaktivitetstype,
                orgnummer = orgnummer,
                skjæringstidspunkt = it.skjæringstidspunkt,
            )
        }

    private fun ytelserbehov() =
        behovssamler.sisteEventuelle<EventSubscription.TrengerInformasjonTilBeregningEvent>()?.let {
            val (yrkesaktivitetstype, orgnummer) = it.yrkesaktivitetssporing.yrkesaktivitetstypeOgOrgnummer()
            Ytelserbehov(
                vedtaksperiodeId = it.vedtaksperiodeId,
                yrkesaktivitetstype = yrkesaktivitetstype,
                orgnummer = orgnummer,
            )
        }

    private fun simuleringbehov(): Simuleringbehov? {
        val (behov1, behov2) = behovssamler.simuleringsbehov()
        if (behov1 == null) return null
        val (yrkesaktivitetstype, orgnummer) = behov1.yrkesaktivitetssporing.yrkesaktivitetstypeOgOrgnummer()

        return Simuleringbehov(
            vedtaksperiodeId = behov1.vedtaksperiodeId,
            yrkesaktivitetstype = yrkesaktivitetstype,
            orgnummer = orgnummer,
            utbetalingId = behov1.utbetalingId,
            oppdrag =
                listOfNotNull(behov1, behov2).map {
                    Oppdragbehov(
                        fagområde = it.oppdragsdetaljer.fagområde,
                        fagsystemId = it.oppdragsdetaljer.fagsystemId,
                    )
                },
        )
    }

    private fun godkjenningbehov() =
        behovssamler.sisteEventuelle<EventSubscription.GodkjenningEvent>()?.let {
            val (yrkesaktivitetstype, orgnummer) = it.yrkesaktivitetssporing.yrkesaktivitetstypeOgOrgnummer()
            Godkjenningbehov(
                vedtaksperiodeId = it.vedtaksperiodeId,
                yrkesaktivitetstype = yrkesaktivitetstype,
                orgnummer = orgnummer,
                behandlingId = it.behandlingId,
                utbetalingId = it.utbetalingId,
            )
        }

    private fun utbetalingbehov(): Utbetalingbehov? {
        val (behov1, behov2) = behovssamler.utbetalingsbehov()
        if (behov1 == null) return null
        val (yrkesaktivitetstype, orgnummer) = behov1.yrkesaktivitetssporing.yrkesaktivitetstypeOgOrgnummer()

        return Utbetalingbehov(
            vedtaksperiodeId = behov1.vedtaksperiodeId,
            behandlingId = behov1.behandlingId,
            yrkesaktivitetstype = yrkesaktivitetstype,
            orgnummer = orgnummer,
            utbetalingId = behov1.utbetalingId,
            oppdrag =
                listOfNotNull(behov1, behov2).map {
                    Oppdragbehov(
                        fagområde = it.oppdragsdetaljer.fagområde,
                        fagsystemId = it.oppdragsdetaljer.fagsystemId,
                    )
                },
        )
    }

    data class Infotrygdhistorikkbehov(
        val vedtaksperiodeId: UUID,
        val orgnummer: String,
    )

    data class Vilkårsgrunnlagbehov(
        val vedtaksperiodeId: UUID,
        val yrkesaktivitetstype: String,
        val orgnummer: String,
        val skjæringstidspunkt: LocalDate,
    )

    data class Ytelserbehov(
        val vedtaksperiodeId: UUID,
        val yrkesaktivitetstype: String,
        val orgnummer: String,
    )

    data class Simuleringbehov(
        val vedtaksperiodeId: UUID,
        val yrkesaktivitetstype: String,
        val orgnummer: String,
        val utbetalingId: UUID,
        val oppdrag: List<Oppdragbehov>,
    )

    data class Godkjenningbehov(
        val vedtaksperiodeId: UUID,
        val yrkesaktivitetstype: String,
        val orgnummer: String,
        val behandlingId: UUID,
        val utbetalingId: UUID,
    )

    data class Utbetalingbehov(
        val vedtaksperiodeId: UUID,
        val behandlingId: UUID,
        val yrkesaktivitetstype: String,
        val orgnummer: String,
        val utbetalingId: UUID,
        val oppdrag: List<Oppdragbehov>,
    )

    data class Oppdragbehov(
        val fagområde: String,
        val fagsystemId: String,
    )
}
