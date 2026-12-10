package no.nav.helse.person

import net.logstash.logback.argument.StructuredArguments.value
import no.nav.helse.Personidentifikator
import no.nav.helse.Toggle
import no.nav.helse.dto.deserialisering.ArbeidsgiverInnDto
import no.nav.helse.dto.deserialisering.YrkesaktivitetstypeDto
import no.nav.helse.dto.serialisering.ArbeidsgiverUtDto
import no.nav.helse.dto.serialisering.FeriepengeUtDto
import no.nav.helse.dto.serialisering.GjeldendeRefusjonUtDto
import no.nav.helse.dto.serialisering.UbrukteRefusjonsopplysningerUtDto
import no.nav.helse.erHelg
import no.nav.helse.etterlevelse.Regelverkslogg
import no.nav.helse.feriepenger.Feriepengeberegner
import no.nav.helse.feriepenger.Feriepengegrunnlagsdag
import no.nav.helse.feriepenger.Feriepengegrunnlagsdag.Mottaker
import no.nav.helse.feriepenger.Feriepengegrunnlagstidslinje
import no.nav.helse.feriepenger.Feriepengeutbetaling
import no.nav.helse.hendelser.*
import no.nav.helse.hendelser.Arbeidsgiveropplysning.OppgittArbeidgiverperiode
import no.nav.helse.hendelser.Behandlingsporing.Yrkesaktivitet.*
import no.nav.helse.hendelser.Periode.Companion.mursteinsperioder
import no.nav.helse.hendelser.Revurderingseventyr.Companion.tidligsteEventyr
import no.nav.helse.person.Dokumentsporing.Companion.inntektsmeldingRefusjon
import no.nav.helse.person.Dokumentsporing.Companion.overstyrArbeidsgiveropplysninger
import no.nav.helse.person.ForkastetVedtaksperiode.Companion.blokkererBehandlingAv
import no.nav.helse.person.ForkastetVedtaksperiode.Companion.perioder
import no.nav.helse.person.ForkastetVedtaksperiode.Companion.trengerArbeidsgiveropplysninger
import no.nav.helse.person.Vedtaksperiode.Companion.AUU_SOM_VIL_UTBETALES
import no.nav.helse.person.Vedtaksperiode.Companion.HAR_PÅGÅENDE_UTBETALING
import no.nav.helse.person.Vedtaksperiode.Companion.IKKE_FERDIG_BEHANDLET
import no.nav.helse.person.Vedtaksperiode.Companion.MED_SKJÆRINGSTIDSPUNKT
import no.nav.helse.person.Vedtaksperiode.Companion.SAMME_ARBEIDSGIVERPERIODE
import no.nav.helse.person.Vedtaksperiode.Companion.aktiv
import no.nav.helse.person.Vedtaksperiode.Companion.aktiveSkjæringstidspunkter
import no.nav.helse.person.Vedtaksperiode.Companion.arbeidstakerFaktaavklarteInntekter
import no.nav.helse.person.Vedtaksperiode.Companion.checkBareEnPeriodeTilGodkjenningSamtidig
import no.nav.helse.person.Vedtaksperiode.Companion.egenmeldingsperioder
import no.nav.helse.person.Vedtaksperiode.Companion.førstePeriode
import no.nav.helse.person.Vedtaksperiode.Companion.igangsettOverstyring
import no.nav.helse.person.Vedtaksperiode.Companion.medSammeUtbetaling
import no.nav.helse.person.Vedtaksperiode.Companion.nåværendeVedtaksperiode
import no.nav.helse.person.Vedtaksperiode.Companion.refusjonstidslinje
import no.nav.helse.person.Vedtaksperiode.Companion.startdatoerPåSammenhengendeVedtaksperioder
import no.nav.helse.person.Vedtaksperiode.Companion.validerTilstand
import no.nav.helse.person.Vedtaksperiode.Companion.venter
import no.nav.helse.person.Vedtaksperiode.VedtaksperiodeForkastetEventBuilder
import no.nav.helse.person.aktivitetslogg.Aktivitetskontekst
import no.nav.helse.person.aktivitetslogg.IAktivitetslogg
import no.nav.helse.person.aktivitetslogg.SpesifikkKontekst
import no.nav.helse.person.aktivitetslogg.Varselkode
import no.nav.helse.person.aktivitetslogg.Varselkode.Companion.`Arbeidsgiveropplysninger for forkastet periode`
import no.nav.helse.person.aktivitetslogg.Varselkode.Companion.`Arbeidsgiveropplysninger for periode som allerede har opplysninger`
import no.nav.helse.person.beløp.Beløpstidslinje
import no.nav.helse.person.infotrygdhistorikk.Infotrygdhistorikk
import no.nav.helse.person.inntekt.Inntektshistorikk
import no.nav.helse.person.inntekt.Saksbehandler
import no.nav.helse.person.refusjon.Refusjonsservitør
import no.nav.helse.sykdomstidslinje.*
import no.nav.helse.sykdomstidslinje.Dag.Companion.bareNyeDager
import no.nav.helse.utbetalingslinjer.Oppdrag
import no.nav.helse.utbetalingslinjer.Utbetaling
import no.nav.helse.utbetalingslinjer.Utbetaling.Companion.aktive
import no.nav.helse.utbetalingslinjer.Utbetaling.Companion.kunEnIkkeUtbetalt
import no.nav.helse.utbetalingslinjer.Utbetaling.Companion.tillaterOpprettelseAvUtbetaling
import no.nav.helse.utbetalingslinjer.Utbetaling.Companion.validerNyUtbetaling
import no.nav.helse.utbetalingstidslinje.Arbeidsgiverperiodeberegner
import no.nav.helse.utbetalingstidslinje.Arbeidsgiverperiodeteller
import no.nav.helse.utbetalingstidslinje.PeriodeUtenNavAnsvar
import no.nav.helse.utbetalingstidslinje.Ventetidberegner
import no.nav.helse.økonomi.Prosentdel.Companion.HundreProsent
import org.slf4j.LoggerFactory
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.*
import kotlin.math.absoluteValue

internal class Yrkesaktivitet private constructor(
    private val person: Person,
    private val id: UUID,
    val yrkesaktivitetstype: Behandlingsporing.Yrkesaktivitet,
    internal val inntektshistorikk: Inntektshistorikk,
    internal val sykdomshistorikk: Sykdomshistorikk,
    internal val sykmeldingsperioder: Sykmeldingsperioder,
    perioderUtenNavAnsvar: List<PeriodeUtenNavAnsvar>,
    private val vedtaksperioder: MutableList<Vedtaksperiode>,
    private val forkastede: MutableList<ForkastetVedtaksperiode>,
    private val _utbetalinger: MutableList<Utbetaling>,
    private val feriepengeutbetalinger: MutableList<Feriepengeutbetaling>,
    internal val ubrukteRefusjonsopplysninger: Refusjonsservitør,
    private val regelverkslogg: Regelverkslogg,
) : Aktivitetskontekst {
    internal constructor(person: Person, yrkesaktivitetssporing: Behandlingsporing.Yrkesaktivitet, regelverkslogg: Regelverkslogg) : this(
        person = person,
        id = UUID.randomUUID(),
        yrkesaktivitetstype = yrkesaktivitetssporing,
        inntektshistorikk = Inntektshistorikk(),
        sykdomshistorikk = Sykdomshistorikk(),
        sykmeldingsperioder = Sykmeldingsperioder(),
        perioderUtenNavAnsvar = emptyList(),
        vedtaksperioder = mutableListOf(),
        forkastede = mutableListOf(),
        _utbetalinger = mutableListOf(),
        feriepengeutbetalinger = mutableListOf(),
        ubrukteRefusjonsopplysninger = Refusjonsservitør(),
        regelverkslogg = regelverkslogg,
    )

    val organisasjonsnummer =
        when (yrkesaktivitetstype) {
            Arbeidsledig -> "ARBEIDSLEDIG"
            is Arbeidstaker -> yrkesaktivitetstype.organisasjonsnummer
            Frilans -> "FRILANS"
            Selvstendig -> "SELVSTENDIG"
        }

    internal var perioderUtenNavAnsvar: List<PeriodeUtenNavAnsvar> = perioderUtenNavAnsvar
        private set

    internal val utbetalinger get() = _utbetalinger.toList()

    internal fun vedtaksperioder() = vedtaksperioder.toList()

    internal fun forkastede() = forkastede.toList()

    internal fun feriepengeutbetalinger() = feriepengeutbetalinger.toList()

    internal companion object {
        private val sikkerLogg = LoggerFactory.getLogger("tjenestekall")

        internal fun List<Yrkesaktivitet>.finn(behandlingsporing: Behandlingsporing) =
            find { it.yrkesaktivitetstype.erLik(behandlingsporing) }

        internal fun List<Yrkesaktivitet>.tidligsteDato(): LocalDate =
            mapNotNull { it.sykdomstidslinje().periode()?.start }.minOrNull() ?: LocalDate.now()

        internal fun List<Yrkesaktivitet>.igangsettOverstyring(
            eventBus: EventBus,
            revurdering: Revurderingseventyr,
            aktivitetslogg: IAktivitetslogg,
        ) {
            flatMap { it.vedtaksperioder }.igangsettOverstyring(eventBus, revurdering, aktivitetslogg)
        }

        internal fun List<Yrkesaktivitet>.perioder() =
            flatMap { yrkesaktivitet -> yrkesaktivitet.vedtaksperioder.map { it.periode } }

        internal fun List<Yrkesaktivitet>.venter() = flatMap { yrkesaktivitet -> yrkesaktivitet.vedtaksperioder.venter() }

        internal fun List<Yrkesaktivitet>.beregnSkjæringstidspunkt(infotrygdhistorikk: Infotrygdhistorikk): Skjæringstidspunkter =
            infotrygdhistorikk.skjæringstidspunkt(map(Yrkesaktivitet::sykdomstidslinje))

        internal fun List<Yrkesaktivitet>.aktiveSkjæringstidspunkter(): Set<LocalDate> =
            flatMap { it.vedtaksperioder }.aktiveSkjæringstidspunkter()

        internal fun List<Yrkesaktivitet>.håndterOverstyrInntektsgrunnlag(
            overstyrInntektsgrunnlag: OverstyrInntektsgrunnlag,
            aktivitetslogg: IAktivitetslogg,
        ) = firstNotNullOfOrNull { it.håndterOverstyrInntektsgrunnlag(overstyrInntektsgrunnlag, aktivitetslogg) }

        internal fun List<Yrkesaktivitet>.håndterOverstyringAvInntekt(
            eventBus: EventBus,
            overstyrArbeidsgiveropplysninger: OverstyrArbeidsgiveropplysninger,
            aktivitetslogg: IAktivitetslogg,
        ): Revurderingseventyr? {
            val vilkårsgrunnlageventyr =
                firstNotNullOfOrNull { it.håndterOverstyrArbeidsgiveropplysninger(overstyrArbeidsgiveropplysninger, aktivitetslogg) }

            if (vilkårsgrunnlageventyr != null) {
                overstyrArbeidsgiveropplysninger.arbeidsgiveropplysninger.mapNotNull { korrigering ->
                    finn(
                        Arbeidstaker(korrigering.organisasjonsnummer),
                    )?.håndterKorrigertInntekt(eventBus, overstyrArbeidsgiveropplysninger, korrigering.korrigertInntekt, aktivitetslogg)
                }
            }

            return vilkårsgrunnlageventyr
        }

        internal fun List<Yrkesaktivitet>.håndterOverstyringAvRefusjon(
            eventBus: EventBus,
            hendelse: OverstyrArbeidsgiveropplysninger,
            aktivitetslogg: IAktivitetslogg,
        ): Revurderingseventyr? {
            val revurderingseventyr =
                mapNotNull { arbeidsgiver ->
                    val vedtaksperioderPåSkjæringstidspunkt =
                        arbeidsgiver.vedtaksperioder.filter(
                            MED_SKJÆRINGSTIDSPUNKT(hendelse.skjæringstidspunkt),
                        )
                    val startdatoer = vedtaksperioderPåSkjæringstidspunkt.startdatoerPåSammenhengendeVedtaksperioder()

                    val periodendesRefusjonstidslinje = vedtaksperioderPåSkjæringstidspunkt.refusjonstidslinje()
                    val ubruktRefusjonstidslinjeEtterPeriodene =
                        vedtaksperioderPåSkjæringstidspunkt
                            .lastOrNull()
                            ?.ubrukteRefusjonsopplysningerEtter(arbeidsgiver.ubrukteRefusjonsopplysninger)
                            ?: Beløpstidslinje()
                    val eksisterendeRefusjonstidslinje = periodendesRefusjonstidslinje + ubruktRefusjonstidslinjeEtterPeriodene

                    val servitør =
                        hendelse.refusjonsservitør(startdatoer, arbeidsgiver.organisasjonsnummer, eksisterendeRefusjonstidslinje)
                            ?: return@mapNotNull null
                    arbeidsgiver.håndterRefusjonsopplysninger(
                        eventBus,
                        hendelse,
                        overstyrArbeidsgiveropplysninger(hendelse.metadata.meldingsreferanseId),
                        aktivitetslogg,
                        servitør,
                    )
                }
            return revurderingseventyr.tidligsteEventyr()
        }

        internal fun Iterable<Yrkesaktivitet>.nåværendeVedtaksperioder(filter: VedtaksperiodeFilter) =
            mapNotNull {
                it.vedtaksperioder.nåværendeVedtaksperiode(filter)
            }

        internal fun Iterable<Yrkesaktivitet>.vedtaksperioder(filter: VedtaksperiodeFilter) =
            map { it.vedtaksperioder.filter(filter) }.flatten()

        internal fun Iterable<Yrkesaktivitet>.mursteinsperioder(utgangspunkt: Vedtaksperiode) =
            this
                .flatMap { it.vedtaksperioder }
                .mursteinsperioder(utgangspunkt.periode, Vedtaksperiode::periode)

        internal fun List<Yrkesaktivitet>.validerTilstand(
            hendelse: Hendelse,
            aktivitetslogg: IAktivitetslogg,
        ) {
            checkBareEnPeriodeTilGodkjenningSamtidig()
            forEach { it.sjekkForUgyldigeSituasjoner(hendelse, aktivitetslogg) }
        }

        internal fun Iterable<Yrkesaktivitet>.beregnFeriepengerForAlleArbeidsgivere(
            personidentifikator: Personidentifikator,
            feriepengeberegner: Feriepengeberegner,
            utbetalingshistorikkForFeriepenger: UtbetalingshistorikkForFeriepenger,
            aktivitetslogg: IAktivitetslogg,
            eventBus: EventBus,
        ) {
            val dtos =
                filter { it.yrkesaktivitetstype is Arbeidstaker }.map {
                    it.utbetalFeriepenger(
                        personidentifikator = personidentifikator,
                        feriepengeberegner = feriepengeberegner,
                        utbetalingshistorikkForFeriepenger = utbetalingshistorikkForFeriepenger,
                        aktivitetslogg = aktivitetslogg,
                        eventBus = eventBus,
                    )
                }
            debugLoggFeriepenger(dtos, personidentifikator)
        }

        private fun debugLoggFeriepenger(
            dtos: List<FeriepengeUtDto>,
            personidentifikator: Personidentifikator,
        ) {
            val totaltTilArbeidsgiver = dtos.sumOf { it.oppdrag.totalbeløp }
            val totaltTilPerson = dtos.sumOf { it.personoppdrag.totalbeløp }
            val quadruppeltRettsgebyr = 5380
            sikkerLogg.debug(
                buildString {
                    append("Feriepenger totalt for person: $totaltTilPerson")
                    if (totaltTilPerson < 0) append(" (minusbeløp for personen, potensielt tilbakekreving av feriepenger)")
                    if (totaltTilArbeidsgiver == 0 &&
                        totaltTilPerson < 0
                    ) {
                        append("\nDet trekkes tilbake penger for person, ingen endring for arbeidsgiver")
                    }
                    if (totaltTilArbeidsgiver == 0 &&
                        totaltTilPerson < 0 &&
                        totaltTilPerson.absoluteValue > quadruppeltRettsgebyr
                    ) {
                        append(
                            "\nTilbakekreving aktuelt, $totaltTilPerson er større enn $quadruppeltRettsgebyr (fire ganger rettsgebyret)",
                        )
                    }
                },
                value("fødselsnummer", personidentifikator),
            )
        }

        internal fun Iterable<Yrkesaktivitet>.avventerSøknad(periode: Periode) =
            this
                .any { it.sykmeldingsperioder.avventerSøknad(periode) }

        internal fun Iterable<Yrkesaktivitet>.fjernSykmeldingsperiode(periode: Periode) =
            this
                .forEach { it.sykmeldingsperioder.fjern(periode) }

        private fun Iterable<Yrkesaktivitet>.harPågåeneAnnullering() =
            any {
                it._utbetalinger.any { utbetaling -> utbetaling.erAnnulleringInFlight() }
            }

        private fun Iterable<Yrkesaktivitet>.førsteAuuSomVilUtbetales() = nåværendeVedtaksperioder(AUU_SOM_VIL_UTBETALES).minOrNull()

        internal fun Iterable<Yrkesaktivitet>.gjenopptaBehandling(
            eventBus: EventBus,
            hendelse: Hendelse,
            aktivitetslogg: IAktivitetslogg,
        ) {
            if (harPågåeneAnnullering()) return aktivitetslogg.info("Stopper gjenoppta behandling pga. pågående annullering")
            val periodeSomSkalGjenopptas = periodeSomSkalGjenopptas() ?: return
            periodeSomSkalGjenopptas.gjenopptaBehandling(eventBus, hendelse, aktivitetslogg)
        }

        internal fun Iterable<Yrkesaktivitet>.nestemann() = periodeSomSkalGjenopptas() ?: førsteAuuSomVilUtbetales()

        private fun Iterable<Yrkesaktivitet>.periodeSomSkalGjenopptas() =
            flatMap { it.vedtaksperioder }.firstOrNull(HAR_PÅGÅENDE_UTBETALING)
                ?: nåværendeVedtaksperioder(IKKE_FERDIG_BEHANDLET).førstePeriode()

        private fun Iterable<Yrkesaktivitet>.checkBareEnPeriodeTilGodkjenningSamtidig() =
            flatMap {
                it.vedtaksperioder
            }.checkBareEnPeriodeTilGodkjenningSamtidig()

        internal fun søppelbøtte(
            eventBus: EventBus,
            yrkesaktiviteter: List<Yrkesaktivitet>,
            hendelse: Hendelse,
            aktivitetslogg: IAktivitetslogg,
            vedtaksperioderSomSkalForkastes: List<Vedtaksperiode>,
        ) {
            yrkesaktiviteter
                .flatMap {
                    it.søppelbøtte(eventBus, hendelse, aktivitetslogg, vedtaksperioderSomSkalForkastes)
                }.forEach { it.buildAndEmit(eventBus) }
        }

        internal fun gjenopprett(
            person: Person,
            dto: ArbeidsgiverInnDto,
            regelverkslogg: Regelverkslogg,
            grunnlagsdata: Map<UUID, VilkårsgrunnlagHistorikk.VilkårsgrunnlagElement>,
        ): Yrkesaktivitet {
            val vedtaksperioder = mutableListOf<Vedtaksperiode>()
            val forkastede = mutableListOf<ForkastetVedtaksperiode>()
            val utbetalinger =
                dto.utbetalinger.fold(emptyList<Utbetaling>()) { result, utbetaling ->
                    result.plusElement(Utbetaling.gjenopprett(utbetaling, result))
                }
            val yrkesaktivitetType =
                Yrkesaktivitet(
                    person = person,
                    id = dto.id,
                    yrkesaktivitetstype =
                        when (dto.yrkesaktivitetstype) {
                            YrkesaktivitetstypeDto.ARBEIDSLEDIG -> Arbeidsledig
                            YrkesaktivitetstypeDto.ARBEIDSTAKER -> Arbeidstaker(dto.organisasjonsnummer)
                            YrkesaktivitetstypeDto.FRILANS -> Frilans
                            YrkesaktivitetstypeDto.SELVSTENDIG -> Selvstendig
                        },
                    inntektshistorikk = Inntektshistorikk.gjenopprett(dto.inntektshistorikk),
                    sykdomshistorikk = Sykdomshistorikk.gjenopprett(dto.sykdomshistorikk),
                    sykmeldingsperioder = Sykmeldingsperioder.gjenopprett(dto.sykmeldingsperioder),
                    perioderUtenNavAnsvar = dto.perioderUtenNavAnsvar.map { PeriodeUtenNavAnsvar.gjenopprett(it) },
                    vedtaksperioder = vedtaksperioder,
                    forkastede = forkastede,
                    _utbetalinger = utbetalinger.toMutableList(),
                    feriepengeutbetalinger =
                        dto.feriepengeutbetalinger
                            .map { Feriepengeutbetaling.gjenopprett(it) }
                            .toMutableList(),
                    ubrukteRefusjonsopplysninger = Refusjonsservitør.gjenopprett(dto.ubrukteRefusjonsopplysninger),
                    regelverkslogg = regelverkslogg,
                )
            val utbetalingerMap = utbetalinger.associateBy(Utbetaling::id)
            vedtaksperioder.addAll(
                dto.vedtaksperioder.map {
                    Vedtaksperiode.gjenopprett(
                        person,
                        yrkesaktivitetType,
                        it,
                        regelverkslogg,
                        grunnlagsdata,
                        utbetalingerMap,
                    )
                },
            )
            forkastede.addAll(
                dto.forkastede.map {
                    ForkastetVedtaksperiode.gjenopprett(
                        person,
                        yrkesaktivitetType,
                        it,
                        regelverkslogg,
                        grunnlagsdata,
                        utbetalingerMap,
                    )
                },
            )
            return yrkesaktivitetType
        }
    }

    internal fun organisasjonsnummer() = organisasjonsnummer

    internal fun grunnlagForFeriepenger(): Feriepengegrunnlagstidslinje {
        val feriepengetidslinje = fun(
            oppdrag: Oppdrag,
            mottaker: Mottaker,
        ): Feriepengegrunnlagstidslinje =
            Feriepengegrunnlagstidslinje
                .Builder()
                .apply {
                    oppdrag
                        .linjerUtenOpphør()
                        .forEach { linje ->
                            linje
                                .filterNot { it.erHelg() }
                                .forEach {
                                    leggTilUtbetaling(it, organisasjonsnummer, mottaker, Feriepengegrunnlagsdag.Kilde.SPLEIS, linje.beløp)
                                }
                        }
                }.build()
        return utbetalinger
            .aktive()
            .map {
                feriepengetidslinje(it.arbeidsgiverOppdrag, Mottaker.ARBEIDSGIVER) +
                    feriepengetidslinje(it.personOppdrag, Mottaker.PERSON)
            }.fold(Feriepengegrunnlagstidslinje(emptyList()), Feriepengegrunnlagstidslinje::plus)
    }

    internal fun leggTilNyUtbetaling(utbetaling: Utbetaling) {
        _utbetalinger.validerNyUtbetaling(utbetaling)
        check(_utbetalinger.tillaterOpprettelseAvUtbetaling(utbetaling)) { "Har laget en overlappende utbetaling" }
        _utbetalinger.add(utbetaling)
    }

    internal fun utbetalFeriepenger(
        personidentifikator: Personidentifikator,
        feriepengeberegner: Feriepengeberegner,
        utbetalingshistorikkForFeriepenger: UtbetalingshistorikkForFeriepenger,
        aktivitetslogg: IAktivitetslogg,
        eventBus: EventBus,
    ): FeriepengeUtDto {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)

        val feriepengeutbetaling =
            Feriepengeutbetaling
                .Builder(
                    personidentifikator,
                    organisasjonsnummer,
                    feriepengeberegner,
                    utbetalingshistorikkForFeriepenger,
                    feriepengeutbetalinger,
                ).build(aktivitetsloggMedArbeidsgiverkontekst)

        if (Toggle.SendFeriepengeOppdrag.enabled) {
            feriepengeutbetalinger.add(feriepengeutbetaling)
            feriepengeutbetaling.overfør(
                aktivitetsloggMedArbeidsgiverkontekst,
                eventBus,
                checkNotNull(yrkesaktivitetstype as? Arbeidstaker),
            )
        }
        return feriepengeutbetaling.dto()
    }

    internal fun håndterSykmelding(
        sykmelding: Sykmelding,
        aktivitetslogg: IAktivitetslogg,
    ) {
        val aktivitetsloggMedYrkesaktivitetkontekst = aktivitetslogg.kontekst(this)
        håndter { it.håndterSykmelding(sykmelding) }

        when (yrkesaktivitetstype) {
            Arbeidsledig ->
                aktivitetsloggMedYrkesaktivitetkontekst.info(
                    "Lagrer _ikke_ sykmeldingsperiode ${sykmelding.periode()} ettersom det er en sykmelding som arbeidsledig.",
                )
            is Arbeidstaker,
            Frilans,
            Selvstendig,
            -> sykmeldingsperioder.lagre(sykmelding, aktivitetsloggMedYrkesaktivitetkontekst)
        }
    }

    internal fun håndterAvbruttSøknad(
        avbruttSøknad: AvbruttSøknad,
        aktivitetslogg: IAktivitetslogg,
    ) {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        avbruttSøknad.avbryt(sykmeldingsperioder)
    }

    internal fun håndterForkastSykmeldingsperioder(
        forkastSykmeldingsperioder: ForkastSykmeldingsperioder,
        aktivitetslogg: IAktivitetslogg,
    ) {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        forkastSykmeldingsperioder.forkast(sykmeldingsperioder)
    }

    internal fun håndterAnmodningOmForkasting(
        eventBus: EventBus,
        anmodningOmForkasting: AnmodningOmForkasting,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedYrkesaktivitetkontekst = aktivitetslogg.kontekst(this)
        return énHåndtert(anmodningOmForkasting) {
            håndterAnmodningOmForkasting(eventBus, anmodningOmForkasting, aktivitetsloggMedYrkesaktivitetkontekst)
        }
    }

    private fun erPeriodeKantIKantEllerOverlapper(
        perioder: List<Vedtaksperiode>,
        nyPeriode: Periode,
    ): Boolean {
        if (perioder.any { it.periode.erRettFør(nyPeriode) }) return true

        if (perioder.any { it.periode.overlapperMed(nyPeriode) }) return true

        if (perioder.any { nyPeriode.erRettFør(it.periode) }) return true

        return false
    }

    internal fun vurderOmSøknadIkkeKanHåndteres(
        aktivitetslogg: IAktivitetslogg,
        nyPeriode: Periode,
        yrkesaktiviteter: List<Yrkesaktivitet>,
    ) {
        // Sjekker først egen arbeidsgiver
        when (yrkesaktivitetstype) {
            is Arbeidstaker,
            Selvstendig,
            -> {} // :)

            Arbeidsledig,
            Frilans,
            -> return aktivitetslogg.funksjonellFeil(Varselkode.RV_SØ_39)
        }
        if (forkastede.blokkererBehandlingAv(nyPeriode, organisasjonsnummer, aktivitetslogg)) return
        // Også alle etterpå
        yrkesaktiviteter.any { arbeidsgiver ->
            arbeidsgiver.forkastede.blokkererBehandlingAv(nyPeriode, organisasjonsnummer, aktivitetslogg)
        }

        val opptjeningsdager = 90

        val harPotensiellSelvstendigGhost =
            yrkesaktiviteter.any {
                this.yrkesaktivitetstype is Arbeidstaker &&
                    it.yrkesaktivitetstype is Selvstendig &&
                    it.vedtaksperioder.any { vedtaksperiode ->
                        vedtaksperiode.periode.endInclusive.isBefore(nyPeriode.start) &&
                            (ChronoUnit.DAYS.between(vedtaksperiode.periode.endInclusive, nyPeriode.start)) < opptjeningsdager
                    }
            }

        if (harPotensiellSelvstendigGhost) {
            aktivitetslogg.varsel(Varselkode.RV_SØ_54)
        }
    }

    internal fun perioderMedAnnenYrkesaktivitetstype(
        nyPeriode: Periode,
        yrkesaktiviteter: List<Yrkesaktivitet>,
    ): List<Vedtaksperiode> =
        yrkesaktiviteter
            .filterNot { it.yrkesaktivitetstype.erSammeYrkesaktivtetstype(this.yrkesaktivitetstype) }
            .flatMap { it.vedtaksperioder }
            .filter { erPeriodeKantIKantEllerOverlapper(listOf(it), nyPeriode) }

    internal fun harForkastetPeriodeMedAnnenYrkesaktivitetstypeInntil(
        periode: Periode,
        yrkesaktiviteter: List<Yrkesaktivitet>,
    ) = yrkesaktiviteter
        .filterNot { it.yrkesaktivitetstype.erSammeYrkesaktivtetstype(this.yrkesaktivitetstype) }
        .flatMap { it.forkastede.perioder() }
        .any { it.overlapperMed(periode) || it.erRettFør(periode) || periode.erRettFør(it) }

    internal fun håndterSøknad(
        eventBus: EventBus,
        søknad: Søknad,
        aktivitetslogg: IAktivitetslogg,
        yrkesaktiviteter: List<Yrkesaktivitet>,
        infotrygdhistorikk: Infotrygdhistorikk,
    ): Revurderingseventyr {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        søknad.slettSykmeldingsperioderSomDekkes(sykmeldingsperioder)
        return behandleSøknad(eventBus, søknad, aktivitetsloggMedArbeidsgiverkontekst, yrkesaktiviteter, infotrygdhistorikk)
    }

    private fun behandleSøknad(
        eventBus: EventBus,
        søknad: Søknad,
        aktivitetslogg: IAktivitetslogg,
        yrkesaktiviteter: List<Yrkesaktivitet>,
        infotrygdhistorikk: Infotrygdhistorikk,
    ): Revurderingseventyr =
        behandleSøknadSomKorrigering(eventBus, søknad, aktivitetslogg)
            ?: behandleSøknadSomFørstegangs(eventBus, søknad, aktivitetslogg, yrkesaktiviteter, infotrygdhistorikk)

    private fun behandleSøknadSomKorrigering(
        eventBus: EventBus,
        søknad: Søknad,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val noenHarHåndtert = énHåndtert(søknad) { håndterKorrigertSøknad(eventBus, søknad, aktivitetslogg) } ?: return null
        if (!søknad.delvisOverlappende) return noenHarHåndtert
        // oppretter en forkastet vedtaksperiode hvis det er delvis overlapp
        opprettForkastetVedtaksperiode(eventBus, søknad, aktivitetslogg)
        return noenHarHåndtert
    }

    private fun opprettForkastetVedtaksperiode(
        eventBus: EventBus,
        søknad: Søknad,
        aktivitetslogg: IAktivitetslogg,
    ) {
        val vedtaksperiode = søknad.lagVedtaksperiode(eventBus, person, this, regelverkslogg)
        registrerForkastetVedtaksperiode(eventBus, vedtaksperiode, søknad, aktivitetslogg)
    }

    private fun behandleSøknadSomFørstegangs(
        eventBus: EventBus,
        søknad: Søknad,
        aktivitetslogg: IAktivitetslogg,
        yrkesaktiviteter: List<Yrkesaktivitet>,
        infotrygdhistorikk: Infotrygdhistorikk,
    ): Revurderingseventyr {
        val vedtaksperiode = søknad.lagVedtaksperiode(eventBus, person, this, regelverkslogg)
        registrerNyVedtaksperiode(vedtaksperiode)
        return vedtaksperiode.håndterSøknadFørsteGang(eventBus, søknad, aktivitetslogg, yrkesaktiviteter, infotrygdhistorikk)
    }

    internal fun håndterInntektsmeldingerReplay(
        eventBus: EventBus,
        replays: InntektsmeldingerReplay,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        aktivitetsloggMedArbeidsgiverkontekst.info(
            "Replayer inntektsmeldinger for vedtaksperiode ${replays.vedtaksperiodeId} og påfølgende som overlapper",
        )
        val revurderingseventyr =
            håndterReplayAvInntektsmelding(
                eventBus,
                replays.inntektsmeldinger,
                aktivitetsloggMedArbeidsgiverkontekst,
                replays.vedtaksperiodeId,
            )
        håndter { it.håndterInntektsmeldingerReplay(eventBus, replays, aktivitetsloggMedArbeidsgiverkontekst) }
        return revurderingseventyr
    }

    internal fun validerArbeidsgiverperiode(
        opplysninger: Collection<Arbeidsgiveropplysning>,
        vedtaksperiodeId: UUID,
        aktivitetslogg: IAktivitetslogg,
    ) {
        val oppgittArbeidsgiverperiode = opplysninger.filterIsInstance<OppgittArbeidgiverperiode>().singleOrNull() ?: return
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        vedtaksperioder
            .singleOrNull {
                it.id == vedtaksperiodeId
            }?.validerArbeidsgiverperiode(oppgittArbeidsgiverperiode, aktivitetsloggMedArbeidsgiverkontekst)
    }

    internal fun håndterArbeidsgiveropplysninger(
        eventBus: EventBus,
        arbeidsgiveropplysninger: Arbeidsgiveropplysninger,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        val overstyring =
            énHåndtert(arbeidsgiveropplysninger) {
                håndterArbeidsgiveropplysninger(
                    eventBus,
                    arbeidsgiveropplysninger,
                    aktivitetsloggMedArbeidsgiverkontekst,
                    vedtaksperioder.toList(),
                    inntektshistorikk,
                    ubrukteRefusjonsopplysninger,
                )
            }
        if (overstyring != null) return overstyring

        eventBus.emitArbeidsgiveropplysningerIkkeHåndtert(arbeidsgiveropplysninger.metadata.meldingsreferanseId, organisasjonsnummer)

        val funksjonellFeil =
            when (vedtaksperioder.aktiv(arbeidsgiveropplysninger.vedtaksperiodeId)) {
                true -> `Arbeidsgiveropplysninger for periode som allerede har opplysninger`
                false -> `Arbeidsgiveropplysninger for forkastet periode`
            }
        aktivitetsloggMedArbeidsgiverkontekst.funksjonellFeil(funksjonellFeil)
        return null
    }

    internal fun håndterKorrigerteArbeidsgiveropplysninger(
        eventBus: EventBus,
        arbeidsgiveropplysninger: KorrigerteArbeidsgiveropplysninger,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        val overstyring =
            énHåndtert(arbeidsgiveropplysninger) {
                håndterKorrigerteArbeidsgiveropplysninger(
                    eventBus,
                    arbeidsgiveropplysninger,
                    aktivitetsloggMedArbeidsgiverkontekst,
                    vedtaksperioder.toList(),
                    inntektshistorikk,
                    ubrukteRefusjonsopplysninger,
                )
            }
        if (overstyring != null) return overstyring
        eventBus.emitArbeidsgiveropplysningerIkkeHåndtert(arbeidsgiveropplysninger.metadata.meldingsreferanseId, organisasjonsnummer)
        return null
    }

    internal fun håndterSelvbestemteArbeidsgiveropplysninger(
        eventBus: EventBus,
        arbeidsgiveropplysninger: SelvbestemteArbeidsgiveropplysninger,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        val overstyring =
            énHåndtert(arbeidsgiveropplysninger) {
                håndterSelvbestemteArbeidsgiveropplysninger(
                    eventBus,
                    arbeidsgiveropplysninger,
                    aktivitetsloggMedArbeidsgiverkontekst,
                    vedtaksperioder.toList(),
                    inntektshistorikk,
                    ubrukteRefusjonsopplysninger,
                )
            }
        if (overstyring != null) return overstyring
        eventBus.emitArbeidsgiveropplysningerIkkeHåndtert(arbeidsgiveropplysninger.metadata.meldingsreferanseId, organisasjonsnummer)
        return null
    }

    internal fun håndterInntektsmelding(
        eventBus: EventBus,
        inntektsmelding: Inntektsmelding,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        val dager = inntektsmelding.dager()

        // 1. nullstille egenmeldingsdager fra søknader som tilhører samme arbeidsgiverperid
        val egenmeldingsoverstyring =
            dager
                .førsteOverlappendeVedtaksperiode(
                    vedtaksperioder,
                )?.nullstillEgenmeldingsdagerIArbeidsgiverperiode(eventBus, inntektsmelding, aktivitetslogg, null)
                ?.tidligsteEventyr()

        // 2. starter håndtering av inntektsmelding på vegne av alle mulige perioder
        val dagoverstyring = håndterDagerFraInntektsmelding(eventBus, dager, aktivitetsloggMedArbeidsgiverkontekst)

        // 3. starter håndtering av refusjonsopplysninger på vegne av alle mulige perioder
        val refusjonsoverstyring =
            håndterRefusjonsopplysninger(
                eventBus,
                inntektsmelding,
                inntektsmeldingRefusjon(inntektsmelding.metadata.meldingsreferanseId),
                aktivitetsloggMedArbeidsgiverkontekst,
                inntektsmelding.refusjonsservitør,
            )

        // 4. håndterer inntekten fra inntektsmeldingen
        val inntektsoverstyring = håndterInntektFraInntektsmelding(eventBus, inntektsmelding, aktivitetsloggMedArbeidsgiverkontekst)

        // 5. ferdigstiller håndtering av inntektsmelding
        inntektsmelding.ferdigstill(eventBus, aktivitetsloggMedArbeidsgiverkontekst, person, forkastede.perioder(), sykmeldingsperioder)

        // 6. igangsetter
        val tidligsteOverstyring =
            listOfNotNull(
                egenmeldingsoverstyring,
                inntektsoverstyring,
                refusjonsoverstyring,
                dagoverstyring,
            ).tidligsteEventyr()
        // hvis tidligsteOverstyring er null så er verken egenmeldingsdager, dager, refusjon eller inntekt håndtert
        return tidligsteOverstyring
    }

    private fun periodeSomInneholderInntektsdato(inntektsmelding: Inntektsmelding) =
        vedtaksperioder.firstOrNull {
            inntektsmelding.faktaavklartInntekt.inntektsdata.dato in
                it.periode
        }

    private fun håndterInntektFraInntektsmelding(
        eventBus: EventBus,
        inntektsmelding: Inntektsmelding,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        // 4.1. Lagrer det i historikken enn så lenge (men bruker det jo aldri..)
        inntektshistorikk.leggTil(inntektsmelding.faktaavklartInntekt)

        // 4.2 Finner den ene perioden som skal håndtere inntekten (om det er noen)
        val periodeSomErTruffet = periodeSomInneholderInntektsdato(inntektsmelding) ?: return null
        val periodeSomSkalHåndtereInntektFraInntektsmelding =
            when (periodeSomErTruffet.skalArbeidstakerBehandlesISpeil()) {
                true -> periodeSomErTruffet
                false -> vedtaksperioderMedSammeFørsteFraværsdag(periodeSomErTruffet).firstOrNull { it.skalArbeidstakerBehandlesISpeil() }
            } ?: return null

        return periodeSomSkalHåndtereInntektFraInntektsmelding.håndterInntektFraInntektsmelding(eventBus, inntektsmelding, aktivitetslogg)
    }

    internal fun håndterInntektsopplysningerFraLagretInntektsmelding(
        eventBus: EventBus,
        inntektsopplysningerFraLagretInnteksmelding: InntektsopplysningerFraLagretInnteksmelding,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        return vedtaksperioder
            .firstOrNull {
                it.id == inntektsopplysningerFraLagretInnteksmelding.vedtaksperiodeId
            }?.håndterInntektsopplysningerFraLagretInntektsmelding(
                eventBus,
                inntektsopplysningerFraLagretInnteksmelding,
                aktivitetsloggMedArbeidsgiverkontekst,
            )
    }

    private fun håndterReplayAvInntektsmelding(
        eventBus: EventBus,
        inntektsmeldinger: List<Inntektsmelding>,
        aktivitetslogg: IAktivitetslogg,
        vedtaksperiodeIdForReplay: UUID,
    ): Revurderingseventyr? =
        vedtaksperioder.firstNotNullOfOrNull {
            it.håndterReplayAvInntektsmelding(eventBus, vedtaksperiodeIdForReplay, inntektsmeldinger, aktivitetslogg)
        }

    private fun håndterDagerFraInntektsmelding(
        eventBus: EventBus,
        dager: DagerFraInntektsmelding,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        håndter { it.håndterDagerFraInntektsmelding(eventBus, dager, aktivitetslogg) }
        return dager.revurderingseventyr()
    }

    internal fun refusjonstidslinje(vedtaksperiode: Vedtaksperiode): Beløpstidslinje {
        val startdatoPåSammenhengendeVedtaksperioder = startdatoPåSammenhengendeVedtaksperioder(vedtaksperiode)
        return ubrukteRefusjonsopplysninger.servér(startdatoPåSammenhengendeVedtaksperioder, vedtaksperiode.periode)
    }

    internal fun håndterHistorikkFraInfotrygd(
        eventBus: EventBus,
        hendelse: Utbetalingshistorikk,
        aktivitetslogg: IAktivitetslogg,
    ) {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        håndter { it.håndterHistorikkFraInfotrygd(eventBus, hendelse, aktivitetsloggMedArbeidsgiverkontekst) }
    }

    internal fun håndterYtelser(
        eventBus: EventBus,
        ytelser: Ytelser,
        aktivitetslogg: IAktivitetslogg,
        infotrygdhistorikk: Infotrygdhistorikk,
    ) {
        val aktivitetsloggMedYrkesaktivitetkontekst = aktivitetslogg.kontekst(this)
        håndter { it.håndter(eventBus, ytelser, aktivitetsloggMedYrkesaktivitetkontekst, infotrygdhistorikk) }
    }

    internal fun håndterBehandlingsavgjørelse(
        eventBus: EventBus,
        utbetalingsavgjørelse: Behandlingsavgjørelse,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        return énHåndtert(utbetalingsavgjørelse) {
            håndterUtbetalingsavgjørelse(eventBus, utbetalingsavgjørelse, aktivitetsloggMedArbeidsgiverkontekst)
        }
    }

    internal fun håndterVilkårsgrunnlag(
        eventBus: EventBus,
        vilkårsgrunnlag: Vilkårsgrunnlag,
        aktivitetslogg: IAktivitetslogg,
    ) {
        val aktivitetsloggMedYrkesaktivitetkontekst = aktivitetslogg.kontekst(this)
        håndter {
            it.håndterVilkårsgrunnlag(eventBus, vilkårsgrunnlag, aktivitetsloggMedYrkesaktivitetkontekst)
        }
    }

    internal fun håndterRettighetskategori(
        eventBus: EventBus,
        rettighetskategori: Rettighetskategori,
        aktivitetslogg: IAktivitetslogg,
    ) {
        val aktivitetsloggMedYrkesaktivitetkontekst = aktivitetslogg.kontekst(this)
        håndter {
            it.håndterRettighetskategori(eventBus, rettighetskategori, aktivitetsloggMedYrkesaktivitetkontekst)
        }
    }

    internal fun håndterSykepengegrunnlag(
        eventBus: EventBus,
        sykepengegrunnlag: Sykepengegrunnlag,
        aktivitetslogg: IAktivitetslogg,
    ) {
        val aktivitetsloggMedYrkesaktivitetkontekst = aktivitetslogg.kontekst(this)
        håndter {
            it.håndterSykepengegrunnlag(eventBus, sykepengegrunnlag, aktivitetsloggMedYrkesaktivitetkontekst)
        }
    }

    internal fun håndterSimulering(
        eventBus: EventBus,
        simulering: Simulering,
        aktivitetslogg: IAktivitetslogg,
    ) {
        val aktivitetsloggMedYrkesaktivitetkontekst = aktivitetslogg.kontekst(this)
        utbetalinger.forEach { it.håndterSimuleringHendelse(simulering) }
        håndter {
            it.håndterSimulering(eventBus, simulering, aktivitetsloggMedYrkesaktivitetkontekst)
        }
    }

    internal fun håndterFeriepengeutbetalingHendelse(
        eventBus: EventBus,
        utbetalingHendelse: FeriepengeutbetalingHendelse,
        aktivitetslogg: IAktivitetslogg,
    ) {
        check(yrkesaktivitetstype is Arbeidstaker) { "Feriepenger for ${yrkesaktivitetstype::class.simpleName}??" }
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        feriepengeutbetalinger.forEach {
            it.håndter(
                eventBus,
                utbetalingHendelse,
                aktivitetsloggMedArbeidsgiverkontekst,
                organisasjonsnummer,
            )
        }
    }

    internal fun håndterUtbetalingHendelse(
        eventBus: EventBus,
        utbetalingHendelse: UtbetalingHendelse,
        aktivitetslogg: IAktivitetslogg,
    ) {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        håndter {
            it.håndterUtbetalingHendelse(eventBus, utbetalingHendelse, aktivitetsloggMedArbeidsgiverkontekst)
        }
        person.gjenopptaBehandling(aktivitetsloggMedArbeidsgiverkontekst)
    }

    internal fun aktiveUtbetalingerForPeriode(vedtaksperiode: Periode) = utbetalinger.aktive(vedtaksperiode)

    internal fun finnAnnulleringskandidater(vedtaksperiodeIdSomForsøkesAnnullert: UUID): Set<Vedtaksperiode> {
        val vedtaksperiodeSomForsøkesAnnullert =
            vedtaksperioder.firstOrNull { it.id == vedtaksperiodeIdSomForsøkesAnnullert } ?: return emptySet()
        // senereVedtaksperioderMedSammeAgp() burde funnet alle vedtaksperioder uavhengig av utbetalingsrigg
        // MEN vi føler oss litt usikre på om denne klarer å finne alle perioder som ville linket seg på en annen utbetaling på tidligere utbetalingsrigg
        return senereVedtaksperioderMedFattetVedtakMedSammeAgp(vedtaksperiodeSomForsøkesAnnullert) +
            senereVedtaksperioderMedSammeUtbetaling(vedtaksperiodeSomForsøkesAnnullert)
    }

    // Utbetalinger gjort på "gammel rigg" (gruppert på samme agp)
    private fun senereVedtaksperioderMedSammeUtbetaling(vedtaksperiodeSomForsøkesAnnullert: Vedtaksperiode): Set<Vedtaksperiode> =
        vedtaksperioder
            .medSammeUtbetaling(vedtaksperiodeSomForsøkesAnnullert)
            .filter {
                it.periode.start >=
                    vedtaksperiodeSomForsøkesAnnullert.periode.start
            }.toSet()

    // Utbetalinger gjort på "ny rigg" (én utbetaling per vedtaksperiode)
    private fun senereVedtaksperioderMedFattetVedtakMedSammeAgp(vedtaksperiodeSomForsøkesAnnullert: Vedtaksperiode): Set<Vedtaksperiode> {
        val arbeidsgiverperiode =
            vedtaksperiodeSomForsøkesAnnullert.behandlinger
                .ventedager()
                .dagerUtenNavAnsvar.periode
        val vedtaksperioder =
            arbeidsgiverperiode
                ?.let { agp ->
                    vedtaksperioderKnyttetTilArbeidsgiverperiode(agp).filter {
                        it.periode.start >=
                            vedtaksperiodeSomForsøkesAnnullert.periode.start
                    }
                }
                ?: listOf(vedtaksperiodeSomForsøkesAnnullert)
        return vedtaksperioder.filter { it.behandlinger.harFattetVedtak() }.toSet()
    }

    internal fun finnSisteVedtaksperiodeFørMedSammenhengendeUtbetaling(vedtaksperiode: Vedtaksperiode): Vedtaksperiode? =
        vedtaksperioder
            .medSammeUtbetaling(vedtaksperiode)
            .filterNot {
                it.periode.start >=
                    vedtaksperiode.periode.start
            }.maxByOrNull { it.periode.start }

    internal fun håndterAnnullerUtbetaling(
        eventBus: EventBus,
        hendelse: AnnullerUtbetaling,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        aktivitetsloggMedArbeidsgiverkontekst.info("Håndterer annullering")

        val vedtaksperiodeSomForsøkesAnnullert = vedtaksperioder.firstOrNull { it.id == hendelse.vedtaksperiodeId } ?: return null
        val annulleringskandidater = finnAnnulleringskandidater(hendelse.vedtaksperiodeId)
        check(annulleringskandidater.isNotEmpty()) {
            "Fant ingen annulleringskandidater for vedtaksperiode ${vedtaksperiodeSomForsøkesAnnullert.id} i tilstand ${vedtaksperiodeSomForsøkesAnnullert.tilstand.type}"
        }

        val planlagtAnnullering =
            EventSubscription.PlanlagtAnnulleringEvent(
                yrkesaktivitetssporing = hendelse.behandlingsporing,
                vedtaksperioder = annulleringskandidater.map { it.id },
                fom = annulleringskandidater.minOf { it.periode.start },
                tom = annulleringskandidater.maxOf { it.periode.endInclusive },
                saksbehandlerIdent = hendelse.saksbehandlerIdent,
                årsaker = hendelse.årsaker,
                begrunnelse = hendelse.begrunnelse,
            )
        eventBus.planlagtAnnullering(planlagtAnnullering)
        return håndter {
            it.håndterAnnullerUtbetaling(eventBus, hendelse, aktivitetsloggMedArbeidsgiverkontekst, annulleringskandidater.toList())
        }.tidligsteEventyr()
    }

    internal fun håndterPåminnelse(
        eventBus: EventBus,
        påminnelse: Påminnelse,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        return énHåndtert(påminnelse) { håndterPåminnelse(eventBus, it, aktivitetsloggMedArbeidsgiverkontekst) }
    }

    internal fun håndterOverstyrTidslinje(
        eventBus: EventBus,
        hendelse: OverstyrTidslinje,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        // Et avslag fra sp-avslagsdager må gjøres om der, ikke overstyres i Spleis. Sjekkes før noe endres.
        val avslagsdagerFraSpAvslagsdager =
            vedtaksperioder
                .flatMap { hendelse.overstyrteDagerMedAvslagFra(Avslagsdager.KILDE, it.behandlinger.avslagstidslinje) }
                .distinct()
                .sorted()
        check(avslagsdagerFraSpAvslagsdager.isEmpty()) {
            "Kan ikke overstyre dager som er avslått for løpende vilkår i sp-avslagsdager: $avslagsdagerFraSpAvslagsdager"
        }
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        return håndter {
            it.håndterOverstyrTidslinje(eventBus, hendelse, aktivitetsloggMedArbeidsgiverkontekst)
        }.tidligsteEventyr()
    }

    internal fun håndterKorrigertInntekt(
        eventBus: EventBus,
        hendelse: OverstyrArbeidsgiveropplysninger,
        korrigertInntekt: Saksbehandler,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        return håndter {
            it.håndterKorrigertInntekt(eventBus, hendelse, korrigertInntekt, aktivitetsloggMedArbeidsgiverkontekst)
        }.tidligsteEventyr()
    }

    private fun håndterOverstyrInntektsgrunnlag(
        overstyrInntektsgrunnlag: OverstyrInntektsgrunnlag,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        return vedtaksperioder.firstNotNullOfOrNull {
            it.håndterOverstyrInntektsgrunnlag(overstyrInntektsgrunnlag, aktivitetsloggMedArbeidsgiverkontekst)
        }
    }

    private fun håndterOverstyrArbeidsgiveropplysninger(
        overstyrArbeidsgiveropplysninger: OverstyrArbeidsgiveropplysninger,
        aktivitetslogg: IAktivitetslogg,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        var revurderingseventyr: Revurderingseventyr? = null
        énHarHåndtert(overstyrArbeidsgiveropplysninger) {
            revurderingseventyr = håndterOverstyrArbeidsgiveropplysninger(it, aktivitetsloggMedArbeidsgiverkontekst)
            revurderingseventyr != null
        }
        return revurderingseventyr
    }

    internal fun håndterRefusjonsopplysninger(
        eventBus: EventBus,
        hendelse: Hendelse,
        dokumentsporing: Dokumentsporing,
        aktivitetslogg: IAktivitetslogg,
        servitør: Refusjonsservitør,
    ): Revurderingseventyr? {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        val revurderingseventyr =
            håndter {
                it.håndterRefusjonLPSEllerOverstyring(eventBus, hendelse, dokumentsporing, aktivitetsloggMedArbeidsgiverkontekst, servitør)
            }.tidligsteEventyr()
        servitør.servér(ubrukteRefusjonsopplysninger, aktivitetsloggMedArbeidsgiverkontekst)
        return revurderingseventyr
    }

    internal fun beregnPerioderUtenNavAnsvar(
        egenmeldingsperioder: List<Periode> = vedtaksperioder.egenmeldingsperioder(),
    ): List<PeriodeUtenNavAnsvar> {
        when (yrkesaktivitetstype) {
            is Arbeidstaker -> {
                perioderUtenNavAnsvar = arbeidsgiverperiodeFor(egenmeldingsperioder)
            }

            Selvstendig -> {
                val beregner = Ventetidberegner()
                perioderUtenNavAnsvar = beregner.result(sykdomstidslinje())
            }

            Arbeidsledig,
            Frilans,
            -> {}
        }
        return perioderUtenNavAnsvar
    }

    internal fun oppdaterSykdom(
        meldingsreferanseId: MeldingsreferanseId,
        sykdomstidslinje: Sykdomstidslinje?,
        egenmeldingsperioder: List<Periode>,
    ): Triple<Sykdomstidslinje, Skjæringstidspunkter, List<PeriodeUtenNavAnsvar>> {
        val nyTidslinje = sykdomstidslinje?.let { sykdomshistorikk.håndter(meldingsreferanseId, sykdomstidslinje) } ?: sykdomstidslinje()
        val nyeArbeidsgiverperioder = beregnPerioderUtenNavAnsvar(egenmeldingsperioder)
        val nyeSkjæringstidspunkter = person.beregnSkjæringstidspunkter()
        return Triple(nyTidslinje, nyeSkjæringstidspunkter, nyeArbeidsgiverperioder)
    }

    private fun sykdomstidslinje(): Sykdomstidslinje {
        if (!sykdomshistorikk.harSykdom()) return Sykdomstidslinje()
        return sykdomshistorikk.sykdomstidslinje()
    }

    private fun arbeidsgiverperiodeFor(egenmeldingsperioder: List<Periode>): List<PeriodeUtenNavAnsvar> {
        val teller = Arbeidsgiverperiodeteller.NormalArbeidstaker
        val arbeidsgiverperiodeberegner = Arbeidsgiverperiodeberegner(teller)
        return arbeidsgiverperiodeberegner.resultat(
            sykdomstidslinje = sykdomstidslinjeHensyntattEgenmeldinger(egenmeldingsperioder),
            infotrygdBetalteDager = person.infotrygdhistorikk.betaltePerioder(organisasjonsnummer),
            infotrygdFerieperioder = person.infotrygdhistorikk.friperioder(),
        )
    }

    internal fun egenmeldingsperioderUnntatt(unntatt: Vedtaksperiode) = vedtaksperioder.filterNot { it === unntatt }.egenmeldingsperioder()

    private fun sykdomstidslinjeHensyntattEgenmeldinger(egenmeldingsperioder: List<Periode>): Sykdomstidslinje {
        if (egenmeldingsperioder.isEmpty()) return sykdomstidslinje()

        val tøyseteKilde = Hendelseskilde(Søknad::class, MeldingsreferanseId(UUID.randomUUID()), LocalDateTime.now())
        val egenmeldingstidslinje =
            egenmeldingsperioder
                .map { Sykdomstidslinje.arbeidsgiverdager(it.start, it.endInclusive, HundreProsent, tøyseteKilde) }
                .merge()

        return sykdomstidslinje().merge(egenmeldingstidslinje, bareNyeDager)
    }

    private fun søppelbøtte(
        eventBus: EventBus,
        hendelse: Hendelse,
        aktivitetslogg: IAktivitetslogg,
        vedtaksperioderSomSkalForkastes: List<Vedtaksperiode>,
    ): List<VedtaksperiodeForkastetEventBuilder> {
        val aktivitetsloggMedArbeidsgiverkontekst = aktivitetslogg.kontekst(this)
        val perioder: List<Pair<Vedtaksperiode, VedtaksperiodeForkastetEventBuilder>> =
            vedtaksperioderSomSkalForkastes
                .filter { it.yrkesaktivitet === this }
                .map { vedtaksperiode ->
                    vedtaksperiode to vedtaksperiode.utførForkasting(eventBus, hendelse, aktivitetsloggMedArbeidsgiverkontekst)
                }

        vedtaksperioder.removeAll(perioder.map { it.first })
        forkastede.addAll(perioder.map { ForkastetVedtaksperiode(it.first, organisasjonsnummer, it.first.periode) })
        sykdomshistorikk.fjernDager(perioder.map { it.first.periode })
        beregnPerioderUtenNavAnsvar()
        return perioder.map { it.second }
    }

    private fun registrerNyVedtaksperiode(vedtaksperiode: Vedtaksperiode) {
        vedtaksperioder.add(vedtaksperiode)
        vedtaksperioder.sort()
    }

    private fun registrerForkastetVedtaksperiode(
        eventBus: EventBus,
        vedtaksperiode: Vedtaksperiode,
        hendelse: Søknad,
        aktivitetslogg: IAktivitetslogg,
    ) {
        aktivitetslogg.info("Oppretter forkastet vedtaksperiode ettersom Søknad inneholder errors")
        val vedtaksperiodeForkastetEventBuilder = vedtaksperiode.utførForkasting(eventBus, hendelse, aktivitetslogg)
        vedtaksperiodeForkastetEventBuilder.buildAndEmit(eventBus)
        forkastede.add(ForkastetVedtaksperiode(vedtaksperiode, organisasjonsnummer, vedtaksperiode.periode))
    }

    override fun toSpesifikkKontekst(): SpesifikkKontekst =
        SpesifikkKontekst(
            kontekstType = "Arbeidsgiver",
            kontekstMap =
                mapOf(
                    "organisasjonsnummer" to organisasjonsnummer,
                    "yrkesaktivitetstype" to
                        when (yrkesaktivitetstype) {
                            Arbeidsledig -> "ARBEIDSLEDIG"
                            is Arbeidstaker -> "ARBEIDSTAKER"
                            Frilans -> "FRILANS"
                            Selvstendig -> "SELVSTENDIG"
                        },
                ),
        )

    internal fun lås(periode: Periode) {
        sykdomshistorikk.sykdomstidslinje().lås(periode)
    }

    internal fun låsOpp(periode: Periode) {
        sykdomshistorikk.sykdomstidslinje().låsOpp(periode)
    }

    internal fun bekreftErLåst(periode: Periode) {
        sykdomshistorikk.sykdomstidslinje().bekreftErLåst(periode)
    }

    internal fun bekreftErÅpen(periode: Periode) {
        sykdomshistorikk.sykdomstidslinje().bekreftErÅpen(periode)
    }

    private fun sjekkForUgyldigeSituasjoner(
        hendelse: Hendelse,
        aktivitetslogg: IAktivitetslogg,
    ) {
        utbetalinger.kunEnIkkeUtbetalt()
        vedtaksperioder.validerTilstand(hendelse, aktivitetslogg)
    }

    internal fun finnFørsteFraværsdag(vedtaksperiode: Periode): LocalDate? =
        Skjæringstidspunkt(sykdomstidslinje()).alle().sisteOrNull(vedtaksperiode)

    private fun <R> håndter(håndterer: (Vedtaksperiode) -> R?): List<R> = looper { håndterer(it) }

    private fun <Hendelsetype : Hendelse> énHarHåndtert(
        hendelse: Hendelsetype,
        håndterer: Vedtaksperiode.(Hendelsetype) -> Boolean,
    ): Boolean {
        var håndtert = false
        looper { håndtert = håndtert || håndterer(it, hendelse) }
        return håndtert
    }

    private fun <R, Hendelsetype : Hendelse> énHåndtert(
        hendelse: Hendelsetype,
        håndterer: Vedtaksperiode.(Hendelsetype) -> R?,
    ): R? {
        var result: R? = null
        looper {
            if (result == null) result = håndterer(it, hendelse)
        }
        return result
    }

    // støtter å loope over vedtaksperioder som modifiseres pga. forkasting.
    // dvs. vi stopper å iterere så snart listen har endret seg
    private fun <R> looper(handler: (Vedtaksperiode) -> R?) =
        buildList<R> {
            val size = vedtaksperioder.size
            var neste = 0
            while (size == vedtaksperioder.size && neste < size) {
                handler(vedtaksperioder[neste])?.also {
                    add(it)
                }
                neste += 1
            }
        }

    internal fun kanForkastes(vedtaksperiode: Vedtaksperiode) = vedtaksperiode.tillaterBehandlingForkasting(vedtaksperioder.toList())

    fun vedtaksperioderKnyttetTilArbeidsgiverperiode(arbeidsgiverperiode: Periode): List<Vedtaksperiode> =
        vedtaksperioder.filter(SAMME_ARBEIDSGIVERPERIODE(this, arbeidsgiverperiode))

    internal fun vedtaksperioderEtter(dato: LocalDate) = vedtaksperioder.filter { it.slutterEtter(dato) }

    internal fun gjeldendeRefusjonDto() =
        GjeldendeRefusjonUtDto(
            organisasjonsnummer = organisasjonsnummer,
            vedtaksperioder =
                vedtaksperioder.map { vedtaksperiode ->
                    val refusjonstidslinje =
                        if (vedtaksperiode === vedtaksperioder.last()) {
                            vedtaksperiode.hensyntattUbrukteRefusjonsopplysninger(ubrukteRefusjonsopplysninger)
                        } else {
                            vedtaksperiode.refusjonstidslinje
                        }
                    GjeldendeRefusjonUtDto.Vedtaksperiode(vedtaksperiode.skjæringstidspunkt, refusjonstidslinje.dto())
                },
        )

    internal fun dto(nestemann: Vedtaksperiode?): ArbeidsgiverUtDto {
        val vedtaksperioderDto = vedtaksperioder.map { it.dto(nestemann) }
        val refusjonsopplysningerPåSisteBehandling =
            vedtaksperioder.lastOrNull()?.let { sisteVedtaksperiode ->
                val sisteBehandlingId =
                    vedtaksperioderDto
                        .last()
                        .behandlinger.behandlinger
                        .last()
                        .id
                val sisteRefusjonstidslinje =
                    sisteVedtaksperiode.hensyntattUbrukteRefusjonsopplysninger(ubrukteRefusjonsopplysninger)
                sisteBehandlingId to sisteRefusjonstidslinje
            }
        return ArbeidsgiverUtDto(
            id = id,
            organisasjonsnummer = organisasjonsnummer,
            yrkesaktivitetstype =
                when (yrkesaktivitetstype) {
                    Arbeidsledig -> YrkesaktivitetstypeDto.ARBEIDSLEDIG
                    is Arbeidstaker -> YrkesaktivitetstypeDto.ARBEIDSTAKER
                    Frilans -> YrkesaktivitetstypeDto.FRILANS
                    Selvstendig -> YrkesaktivitetstypeDto.SELVSTENDIG
                },
            inntektshistorikk = inntektshistorikk.dto(),
            sykdomshistorikk = sykdomshistorikk.dto(),
            sykmeldingsperioder = sykmeldingsperioder.dto(),
            perioderUtenNavAnsvar = perioderUtenNavAnsvar.map { it.dto() },
            vedtaksperioder = vedtaksperioderDto,
            forkastede = forkastede.map { it.dto() },
            utbetalinger = _utbetalinger.map { it.dto() },
            feriepengeutbetalinger = feriepengeutbetalinger.map { it.dto() },
            ubrukteRefusjonsopplysninger =
                UbrukteRefusjonsopplysningerUtDto(
                    ubrukteRefusjonsopplysninger = ubrukteRefusjonsopplysninger.dto(),
                    sisteRefusjonstidslinje = refusjonsopplysningerPåSisteBehandling?.second?.dto(),
                    sisteBehandlingId = refusjonsopplysningerPåSisteBehandling?.first,
                ),
        )
    }

    internal fun trengerArbeidsgiveropplysninger(periode: Periode): List<Periode> =
        forkastede.trengerArbeidsgiveropplysninger(
            periode,
            vedtaksperioder.map {
                it.periode
            },
        )

    internal fun refusjonsopplysningerFraNabolaget(vedtaksperiode: Vedtaksperiode): Beløpstidslinje {
        val (før, _, etter) = vedtaksperioderMedSammeFørsteFraværsdag(vedtaksperiode)
        return (
            før.lastOrNull { it.refusjonstidslinje.isNotEmpty() }?.refusjonstidslinje
                ?: etter.firstOrNull { it.refusjonstidslinje.isNotEmpty() }?.refusjonstidslinje
        )
            ?: Beløpstidslinje()
    }

    internal fun arbeidstakerFaktaavklarteInntekter(skjæringstidspunkt: LocalDate) =
        vedtaksperioder
            .filter {
                it.skjæringstidspunkt ==
                    skjæringstidspunkt
            }.arbeidstakerFaktaavklarteInntekter()

    internal fun vedtaksperioderMedSammeFørsteFraværsdag(vedtaksperiode: Vedtaksperiode) =
        VedtaksperioderMedSammeFørsteFraværsdag.finn(vedtaksperiode, vedtaksperioder)

    internal fun startdatoPåSammenhengendeVedtaksperioder(vedtaksperiode: Vedtaksperiode) =
        vedtaksperioderMedSammeFørsteFraværsdag(vedtaksperiode).first().periode.start
}
