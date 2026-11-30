package no.nav.helse.person

import no.nav.helse.dto.BehandlingkildeDto
import no.nav.helse.dto.BehandlingtilstandDto
import no.nav.helse.dto.deserialisering.*
import no.nav.helse.dto.serialisering.BehandlingUtDto
import no.nav.helse.dto.serialisering.BehandlingendringUtDto
import no.nav.helse.dto.serialisering.BehandlingerUtDto
import no.nav.helse.erHelg
import no.nav.helse.etterlevelse.BehandlingSubsumsjonslogg
import no.nav.helse.etterlevelse.Regelverkslogg
import no.nav.helse.forrigeDag
import no.nav.helse.førsteArbeidsdagEtter
import no.nav.helse.hendelser.*
import no.nav.helse.hendelser.Behandlingsporing.Yrkesaktivitet.Arbeidstaker
import no.nav.helse.hendelser.Periode.Companion.grupperSammenhengendePerioder
import no.nav.helse.nyUuidv7
import no.nav.helse.person.Behandlinger.Behandling.Companion.berik
import no.nav.helse.person.Behandlinger.Behandling.Companion.dokumentsporing
import no.nav.helse.person.Behandlinger.Behandling.Companion.grunnbeløpsregulert
import no.nav.helse.person.Behandlinger.Behandling.Companion.vurderbarArbeidstakerFaktaavklartInntekt
import no.nav.helse.person.Behandlinger.Behandling.Endring.Companion.IKKE_FASTSATT_SKJÆRINGSTIDSPUNKT
import no.nav.helse.person.Behandlinger.Behandling.Endring.Companion.bestemDagerUtenNavAnsvar
import no.nav.helse.person.Behandlinger.Behandling.Endring.Companion.bestemSkjæringstidspunkt
import no.nav.helse.person.Behandlinger.Behandling.Endring.Companion.dokumentsporing
import no.nav.helse.person.Dokumentsporing.Companion.eksterneIder
import no.nav.helse.person.Dokumentsporing.Companion.inntektsmeldingIder
import no.nav.helse.person.Dokumentsporing.Companion.søknadIder
import no.nav.helse.person.EventSubscription.AnalytiskDatapakkeEvent
import no.nav.helse.person.VilkårsgrunnlagHistorikk.KomplettVilkårsgrunnlag
import no.nav.helse.person.VilkårsgrunnlagHistorikk.KomplettVilkårsgrunnlag.Companion.harUlikeGrunnbeløp
import no.nav.helse.person.VilkårsgrunnlagHistorikk.VilkårsgrunnlagElement
import no.nav.helse.person.aktivitetslogg.Aktivitetskontekst
import no.nav.helse.person.aktivitetslogg.IAktivitetslogg
import no.nav.helse.person.aktivitetslogg.SpesifikkKontekst
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_UT_24
import no.nav.helse.person.beløp.Beløpstidslinje
import no.nav.helse.person.builders.UtbetalingsdagerBuilder
import no.nav.helse.person.builders.UtkastTilVedtakBuilder
import no.nav.helse.person.inntekt.*
import no.nav.helse.person.inntekt.Saksbehandler
import no.nav.helse.sykdomstidslinje.Dag
import no.nav.helse.sykdomstidslinje.Dag.*
import no.nav.helse.sykdomstidslinje.Skjæringstidspunkter
import no.nav.helse.sykdomstidslinje.Sykdomstidslinje
import no.nav.helse.utbetalingslinjer.*
import no.nav.helse.utbetalingstidslinje.*
import no.nav.helse.utbetalingstidslinje.PeriodeUtenNavAnsvar.Companion.finn
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.*

internal class Behandlinger private constructor(
    behandlinger: List<Behandling>,
) : Aktivitetskontekst {
    internal constructor() : this(emptyList())

    companion object {
        internal fun Map<UUID, Pair<Yrkesaktivitet, Behandlinger>>.berik(builder: UtkastTilVedtakBuilder) =
            mapValues { (_, yrkesaktivitetOgBehandlinger) ->
                yrkesaktivitetOgBehandlinger.first to
                    yrkesaktivitetOgBehandlinger.second.sisteBehandling
            }.berik(builder)

        fun gjenopprett(
            dto: BehandlingerInnDto,
            grunnlagsdata: Map<UUID, VilkårsgrunnlagElement>,
            utbetalinger: Map<UUID, Utbetaling>,
        ) = Behandlinger(
            behandlinger = dto.behandlinger.map { Behandling.gjenopprett(it, grunnlagsdata, utbetalinger) },
        )
    }

    // alle behandlinger for vedtaksperioden
    private val behandlinger = behandlinger.toMutableList()

    internal fun behandlinger() = behandlinger.toList()

    // den siste behandlingen uavhengig er tilstand
    private val sisteBehandling get() = behandlinger.last()

    // den siste behandlingen, hvis den er åpen for endring. dvs. ikke fattet vedtak eller annullert
    private val åpenBehandling get() = sisteBehandling.takeIf { it.erÅpenForEndring() }

    // alle tidligere behandlinger der en beslutning er tatt
    private val tidligereBehandlinger get() = åpenBehandling?.let { behandlinger.dropLast(1) } ?: behandlinger
    val forrigeBehandling get() = tidligereBehandlinger.last()

    val sisteBehandlingId get() = sisteBehandling.id
    val sisteBehandlingOpprettTidspunkt get() = sisteBehandling.behandlingOpprettetTidspunkt

    internal val maksdato get() = sisteBehandling.maksdato
    internal val dagerNavOvertarAnsvar get() = sisteBehandling.dagerNavOvertarAnsvar
    internal val dagerUtenNavAnsvar get() = sisteBehandling.dagerUtenNavAnsvar
    internal val forsikringsvurderingId get() = sisteBehandling.forsikringsvurderingId
    internal val faktaavklartInntekt get() = sisteBehandling.faktaavklartInntekt
    internal val korrigertInntekt get() = sisteBehandling.korrigertInntekt
    internal val utbetaling get() = sisteBehandling.utbetaling()

    internal val avslagstidslinje get() = sisteBehandling.avslagstidslinje
    internal val vurderingerAvLøpendeVilkår get() = sisteBehandling.vurderingerAvLøpendeVilkår

    internal fun harFattetVedtak() = tidligereBehandlinger.lastOrNull()?.erFattetVedtak() == true

    internal fun harFattetVedtakMedMedlemskapsvurdering(medlemskapsvurderingId: UUID) =
        behandlinger.any { it.erFattetVedtak() && it.medlemskapsvurderingId == medlemskapsvurderingId }

    internal fun erTidligereVilkårsprøvd() =
        åpenBehandling?.erTidligereVilkårsprøvd() == true || tidligereBehandlinger.any { it.erTidligereVilkårsprøvd() }

    internal fun åpenForEndring() = åpenBehandling != null

    internal fun initiellBehandling(
        behandlingEventBus: BehandlingEventBus,
        sykmeldingsperiode: Periode,
        sykdomstidslinje: Sykdomstidslinje,
        egenmeldingsdager: List<Periode>,
        faktaavklartInntekt: SelvstendigFaktaavklartInntekt?,
        dokumentsporing: Dokumentsporing,
        behandlingkilde: Behandlingkilde,
    ) {
        check(behandlinger.isEmpty())
        val behandling =
            Behandling.initiellBehandling(
                sykdomstidslinje = sykdomstidslinje,
                egenmeldingsdager = egenmeldingsdager,
                faktaavklartInntekt = faktaavklartInntekt,
                dokumentsporing = dokumentsporing,
                sykmeldingsperiode = sykmeldingsperiode,
                behandlingkilde = behandlingkilde,
            )
        leggTilNyBehandling(behandlingEventBus, behandling)
    }

    internal fun ventedager() =
        VentedagerForVedtaksperiode(
            vedtaksperiode = periode(),
            dagerUtenNavAnsvar = sisteBehandling.dagerUtenNavAnsvar,
            dagerNavOvertarAnsvar = sisteBehandling.dagerNavOvertarAnsvar,
        )

    internal fun utbetalingstidslinjeBuilderForArbeidstaker(
        avslagstidslinje: Avslagstidslinje? = null,
    ): ArbeidstakerUtbetalingstidslinjeBuilderVedtaksperiode =
        ArbeidstakerUtbetalingstidslinjeBuilderVedtaksperiode(
            arbeidsgiverperiode = sisteBehandling.dagerUtenNavAnsvar.dager,
            dagerNavOvertarAnsvar = sisteBehandling.dagerNavOvertarAnsvar,
            refusjonstidslinje = sisteBehandling.refusjonstidslinje,
            avslagstidslinje = avslagstidslinje ?: sisteBehandling.avslagstidslinje,
        )

    internal fun utbetalingstidslinjeBuilderForSelvstendig(
        forsikringsvurderingResultat: ForsikringsvurderingResultat?,
        avslagstidslinje: Avslagstidslinje? = null,
    ): SelvstendigUtbetalingstidslinjeBuilderVedtaksperiode =
        SelvstendigUtbetalingstidslinjeBuilderVedtaksperiode(
            forsikringsvurderingResultat = forsikringsvurderingResultat,
            dagerUtenNavAnsvar = sisteBehandling.dagerUtenNavAnsvar,
            avslagstidslinje = avslagstidslinje ?: this.avslagstidslinje,
        )

    internal fun nyBehandling(
        behandlingEventBus: BehandlingEventBus,
        yrkesaktivitet: Yrkesaktivitet,
        behandlingkilde: Behandlingkilde,
    ): Behandling {
        check(åpenBehandling == null) { "Kan ikke opprette ny behandling når det finnes en åpen behandling" }
        val nyBehandling = tidligereBehandlinger.last().nyBehandling(yrkesaktivitet, behandlingkilde)
        leggTilNyBehandling(behandlingEventBus, nyBehandling)
        return nyBehandling
    }

    internal fun nyAnnulleringBehandling(
        behandlingEventBus: BehandlingEventBus,
        yrkesaktivitet: Yrkesaktivitet,
        behandlingkilde: Behandlingkilde,
    ): Behandling {
        check(åpenBehandling == null) { "Kan ikke opprette ny behandling når det finnes en åpen behandling" }
        val nyBehandling = tidligereBehandlinger.last().nyAnnulleringBehandling(yrkesaktivitet, behandlingkilde)
        leggTilNyBehandling(behandlingEventBus, nyBehandling)
        return nyBehandling
    }

    internal fun nyForkastetBehandling(
        behandlingEventBus: BehandlingEventBus,
        yrkesaktivitet: Yrkesaktivitet,
        behandlingkilde: Behandlingkilde,
        automatiskBehandling: Boolean,
    ): Behandling {
        check(åpenBehandling == null) { "Kan ikke opprette ny behandling når det finnes en åpen behandling" }
        val nyBehandling = tidligereBehandlinger.last().nyForkastetBehandling(yrkesaktivitet, behandlingkilde)
        leggTilNyBehandling(behandlingEventBus, nyBehandling)
        behandlingEventBus.behandlingForkastet(nyBehandling.id, automatiskBehandling)
        return nyBehandling
    }

    internal fun analytiskDatapakke(
        yrkesaktivitetssporing: Behandlingsporing.Yrkesaktivitet,
        vedtaksperiodeId: UUID,
    ): AnalytiskDatapakkeEvent {
        // Sender analytisk datapakke for siste avsluttet behandling, da det er den vi nødvendigvis må ha fått utbetalingshendelse for.
        val sisteAvsluttetBehandling =
            behandlinger.lastOrNull { it.erAvsluttet() }
                ?: error("Kan ikke lage analytisk datapakke uten at det er fattet vedtak på noen behandling")
        val forrigeAvsluttetBehandling = behandlinger.filter { it.erAvsluttet() }.dropLast(1).lastOrNull()
        return sisteAvsluttetBehandling.analytiskDatapakke(forrigeAvsluttetBehandling, yrkesaktivitetssporing, vedtaksperiodeId)
    }

    internal fun utbetalingstidslinjeFraForrigeVedtak() = forrigeVedtak()?.utbetalingstidslinje()

    internal fun forrigeVedtak() = behandlinger.lastOrNull { it.erFattetVedtak() }

    internal fun utbetalingstidslinje() = sisteBehandling.utbetalingstidslinje()

    internal fun skjæringstidspunkt() = sisteBehandling.skjæringstidspunkt

    internal fun skjæringstidspunkter() = sisteBehandling.skjæringstidspunkter

    internal fun egenmeldingsdager() = sisteBehandling.egenmeldingsdager

    internal fun sykdomstidslinje() = sisteBehandling.sykdomstidslinje

    internal fun refusjonstidslinje() = sisteBehandling.refusjonstidslinje

    internal fun utbetales() = behandlinger.any { it.erInFlight() }

    internal fun erAvsluttet() = sisteBehandling.erAvsluttet()

    internal fun skalAnnulleres() = sisteBehandling.skalAnnulleres()

    internal fun erAnnullert() = sisteBehandling.erAnnullert()

    internal fun erAvvist() = sisteBehandling.erAvvist()

    internal fun harUtbetalinger() = sisteBehandling.harOppdragMedUtbetalinger()

    internal fun kanForkastes(andreBehandlinger: List<Behandlinger>) =
        sisteBehandling.kanForkastes(
            andreBehandlinger.map {
                it.sisteBehandling
            },
        )

    internal fun forventerUtbetaling(
        periodeSomBeregner: Periode,
        skjæringstidspunkt: LocalDate,
        skalBehandlesISpeil: Boolean,
    ) = sisteBehandling.forventerUtbetaling(periodeSomBeregner, skjæringstidspunkt, skalBehandlesISpeil)

    internal fun harFlereSkjæringstidspunkt() = sisteBehandling.harFlereSkjæringstidspunkt()

    internal fun validerFerdigBehandlet(
        meldingsreferanseId: MeldingsreferanseId,
        aktivitetslogg: IAktivitetslogg,
    ) = sisteBehandling.validerFerdigBehandlet(meldingsreferanseId, aktivitetslogg)

    internal fun validerIkkeFerdigBehandlet(
        meldingsreferanseId: MeldingsreferanseId,
        aktivitetslogg: IAktivitetslogg,
    ) = sisteBehandling.validerIkkeFerdigBehandlet(meldingsreferanseId, aktivitetslogg)

    override fun toSpesifikkKontekst(): SpesifikkKontekst = sisteBehandling.toSpesifikkKontekst()

    internal fun byggUtkastTilVedtak(
        builder: UtkastTilVedtakBuilder,
        behandling: Behandling?,
    ): UtkastTilVedtakBuilder {
        if (behandlinger.grunnbeløpsregulert()) builder.grunnbeløpsregulert()
        builder.relevanteSøknader(søknadIder())
        builder.relevanteInntektsmeldinger(inntektsmeldingIder())
        (behandling ?: sisteBehandling).byggUtkastTilVedtak(builder)
        return builder
    }

    internal fun håndterAnnullering(
        behandlingEventBus: BehandlingEventBus,
        aktivitetslogg: IAktivitetslogg,
    ) {
        checkNotNull(åpenBehandling).håndterAnnullering(behandlingEventBus, aktivitetslogg)
    }

    internal fun leggTilAnnullering(
        behandlingEventBus: BehandlingEventBus,
        annullering: Utbetaling,
        vurdering: Utbetaling.Vurdering,
        aktivitetslogg: IAktivitetslogg,
    ) {
        val forrigeVedtak = tidligereBehandlinger.last()
        checkNotNull(åpenBehandling).leggTilAnnullering(behandlingEventBus, annullering, vurdering, forrigeVedtak, aktivitetslogg)
    }

    internal fun beregnetBehandling(
        beregning: BeregnetBehandling,
        yrkesaktivitet: Behandlingsporing.Yrkesaktivitet,
    ) {
        checkNotNull(åpenBehandling).utbetaling(beregning, yrkesaktivitet)
    }

    internal fun lagUtbetaling(
        aktivitetslogg: IAktivitetslogg,
        utbetalinger: List<Utbetaling>,
        mottakerRefusjon: String,
        mottakerBruker: String,
        yrkesaktivitet: Behandlingsporing.Yrkesaktivitet,
    ) = checkNotNull(åpenBehandling).lagUtbetaling(aktivitetslogg, utbetalinger, mottakerRefusjon, mottakerBruker, yrkesaktivitet)

    internal fun forkastÅpenBehandling(
        eventBus: EventBus,
        behandlingEventBus: BehandlingEventBus,
        yrkesaktivitet: Yrkesaktivitet,
        behandlingkilde: Behandlingkilde,
        automatiskBehandling: Boolean,
        aktivitetslogg: IAktivitetslogg,
    ) {
        checkNotNull(
            åpenBehandling,
        ).forkastBehandling(eventBus, behandlingEventBus, yrkesaktivitet, behandlingkilde, aktivitetslogg, automatiskBehandling)
    }

    internal fun forkastBeregning(
        behandlingEventBus: BehandlingEventBus,
        aktivitetslogg: IAktivitetslogg,
    ) {
        åpenBehandling?.forkastBeregning(behandlingEventBus, aktivitetslogg)
    }

    internal fun harIkkeUtbetaling() = sisteBehandling.harIkkeUtbetaling()

    fun vedtakFattet(
        behandlingEventBus: BehandlingEventBus,
        yrkesaktivitet: Yrkesaktivitet,
        utbetalingsavgjørelse: Behandlingsavgjørelse,
        aktivitetslogg: IAktivitetslogg,
    ): Behandling =
        checkNotNull(åpenBehandling).also {
            it.vedtakFattet(behandlingEventBus, yrkesaktivitet, utbetalingsavgjørelse, aktivitetslogg)
        }

    fun vedtakAvvist(
        behandlingEventBus: BehandlingEventBus,
        yrkesaktivitet: Yrkesaktivitet,
        utbetalingsavgjørelse: Behandlingsavgjørelse,
        aktivitetslogg: IAktivitetslogg,
    ): Boolean = checkNotNull(åpenBehandling).vedtakAvvist(behandlingEventBus, yrkesaktivitet, utbetalingsavgjørelse, aktivitetslogg)

    fun bekreftAvsluttetBehandlingMedVedtak(yrkesaktivitet: Yrkesaktivitet) {
        bekreftAvsluttetBehandling(yrkesaktivitet)
        check(erFattetVedtak()) {
            "forventer at behandlingen skal ha fattet vedtak"
        }
    }

    private fun erFattetVedtak(): Boolean = sisteBehandling.erFattetVedtak()

    private fun bekreftAvsluttetBehandling(yrkesaktivitet: Yrkesaktivitet) {
        yrkesaktivitet.bekreftErLåst(periode())
        check(erAvsluttet()) {
            "forventer at utbetaling skal være avsluttet"
        }
    }

    fun avsluttUtenVedtak(
        behandlingEventBus: BehandlingEventBus,
        yrkesaktivitet: Yrkesaktivitet,
        utbetalingstidslinje: Utbetalingstidslinje,
        inntekterForBeregning: Map<Inntektskilde, Beløpstidslinje>,
    ): Behandling {
        val behandlingen = checkNotNull(åpenBehandling)
        check(behandlingen.utbetaling() == null) {
            "Forventet ikke at perioden har fått utbetaling: kun perioder innenfor arbeidsgiverperioden skal sendes hit. "
        }
        return behandlingen.also {
            it.avsluttUtenVedtak(behandlingEventBus, yrkesaktivitet, utbetalingstidslinje, inntekterForBeregning)
            bekreftAvsluttetBehandling(yrkesaktivitet)
        }
    }

    internal fun sykmeldingsperiode() = this.behandlinger.first().sykmeldingsperiode()

    internal fun periode() = this.sisteBehandling.periode()

    private fun leggTilNyBehandling(
        behandlingEventBus: BehandlingEventBus,
        behandling: Behandling,
    ) {
        check(behandlinger.isEmpty() || åpenBehandling == null) { "Kan ikke opprette ny behandling når det finnes en åpen behandling" }
        this.behandlinger.add(behandling)
        behandling.behandlingOpprettet(behandlingEventBus)
    }

    fun bekreftÅpenBehandling(yrkesaktivitet: Yrkesaktivitet) {
        yrkesaktivitet.bekreftErÅpen(periode())
        check(sisteBehandling.harÅpenBehandling()) {
            "forventer at vedtaksperioden er uberegnet når den går ut av Avsluttet/AvsluttetUtenUtbetaling"
        }
    }

    internal fun subsumsjonslogg(
        regelverkslogg: Regelverkslogg,
        vedtaksperiodeId: UUID,
        fødselsnummer: String,
        organisasjonsnummer: String,
    ) = BehandlingSubsumsjonslogg(
        regelverkslogg = regelverkslogg,
        fødselsnummer = fødselsnummer,
        organisasjonsnummer = organisasjonsnummer,
        vedtaksperiodeId = vedtaksperiodeId,
        behandlingId = sisteBehandling.id,
    )

    internal fun hendelseIder() = behandlinger.dokumentsporing

    internal fun eksterneIderUUID() =
        behandlinger.dokumentsporing
            .eksterneIder()
            .map { it.id }
            .toSet()

    internal fun søknadIder() = behandlinger.dokumentsporing.søknadIder()

    internal fun inntektsmeldingIder() =
        behandlinger.dokumentsporing
            .inntektsmeldingIder()
            .map { it.id }
            .toSet()

    fun dokumentHåndtert(dokumentsporing: Dokumentsporing) = behandlinger.any { it.dokumentHåndtert(dokumentsporing) }

    internal fun vurderbarArbeidstakerFaktaavklartInntekt(): VurderbarArbeidstakerFaktaavklartInntekt? {
        val inntekten = (faktaavklartInntekt as? ArbeidstakerFaktaavklartInntekt) ?: return null
        return behandlinger.vurderbarArbeidstakerFaktaavklartInntekt(
            faktaavklartInntekt = inntekten,
            skjæringstidspunkt = sisteBehandling.skjæringstidspunkt,
            periode = sisteBehandling.periode(),
            dagerUtenNavAnsvar = sisteBehandling.dagerUtenNavAnsvar,
            skalFattesVedtakPåPerioden = ventedager().skalFatteVedtak,
        )
    }

    internal fun endretRefusjonstidslinje(refusjonstidslinje: Beløpstidslinje) =
        sisteBehandling.endretRefusjonstidslinje(refusjonstidslinje)

    internal fun håndterRefusjonstidslinje(
        behandlingEventBus: BehandlingEventBus,
        dokumentsporing: Dokumentsporing?,
        aktivitetslogg: IAktivitetslogg,
        benyttetRefusjonsopplysninger: Beløpstidslinje,
    ) {
        checkNotNull(
            åpenBehandling,
        ).håndterRefusjonsopplysninger(behandlingEventBus, dokumentsporing, aktivitetslogg, benyttetRefusjonsopplysninger)
    }

    internal fun håndterFaktaavklartInntekt(
        behandlingEventBus: BehandlingEventBus,
        arbeidstakerFaktaavklartInntekt: ArbeidstakerFaktaavklartInntekt,
        dokumentsporing: Dokumentsporing,
        aktivitetslogg: IAktivitetslogg,
    ) {
        check(arbeidstakerFaktaavklartInntekt.inntektsopplysningskilde is Arbeidstakerinntektskilde.Arbeidsgiver) {
            "Inntekt med kilde ${arbeidstakerFaktaavklartInntekt.inntektsopplysningskilde::class.simpleName} skal ikke lagres på behandlingen!"
        }
        checkNotNull(
            åpenBehandling,
        ).håndterFaktaavklartInntekt(behandlingEventBus, arbeidstakerFaktaavklartInntekt, dokumentsporing, aktivitetslogg)
    }

    internal fun håndterKorrigertInntekt(
        behandlingEventBus: BehandlingEventBus,
        korrigertInntekt: Saksbehandler,
        aktivitetslogg: IAktivitetslogg,
    ) {
        checkNotNull(åpenBehandling).håndterKorrigertInntekt(behandlingEventBus, korrigertInntekt, aktivitetslogg)
    }

    internal fun håndterSykdomstidslinje(
        behandlingEventBus: BehandlingEventBus,
        yrkesaktivitet: Yrkesaktivitet,
        dokumentsporing: Dokumentsporing,
        hendelseSykdomstidslinje: Sykdomstidslinje,
        egenmeldingsdagerAndrePerioder: List<Periode>,
        dagerNavOvertarAnsvar: List<Periode>?,
        avslagstidslinje: Avslagstidslinje?,
        aktivitetslogg: IAktivitetslogg,
        validering: () -> Unit,
    ) {
        checkNotNull(åpenBehandling).håndterSykdomstidslinje(
            behandlingEventBus = behandlingEventBus,
            yrkesaktivitet = yrkesaktivitet,
            dokumentsporing = dokumentsporing,
            hendelseSykdomstidslinje = hendelseSykdomstidslinje,
            egenmeldingsdagerAndrePerioder = egenmeldingsdagerAndrePerioder,
            dagerNavOvertarAnsvar = dagerNavOvertarAnsvar,
            avslagstidslinje = avslagstidslinje,
            aktivitetslogg = aktivitetslogg,
        )
        validering()
    }

    internal fun nullstillEgenmeldingsdager(
        behandlingEventBus: BehandlingEventBus,
        yrkesaktivitet: Yrkesaktivitet,
        dokumentsporing: Dokumentsporing?,
        aktivitetslogg: IAktivitetslogg,
    ) {
        checkNotNull(åpenBehandling).nullstillEgenmeldingsdager(
            behandlingEventBus = behandlingEventBus,
            yrkesaktivitet = yrkesaktivitet,
            dokumentsporing = dokumentsporing,
            aktivitetslogg = aktivitetslogg,
        )
    }

    fun oppdaterSkjæringstidspunkt(
        beregnetSkjæringstidspunkter: Skjæringstidspunkter,
        beregnetPerioderUtenNavAnsvar: List<PeriodeUtenNavAnsvar>,
    ) {
        checkNotNull(åpenBehandling).oppdaterSkjæringstidspunkt(beregnetSkjæringstidspunkter, beregnetPerioderUtenNavAnsvar)
    }

    internal class Behandlingkilde(
        val meldingsreferanseId: MeldingsreferanseId,
        val innsendt: LocalDateTime,
        val registert: LocalDateTime,
        val avsender: Avsender,
    ) {
        internal fun dto() =
            BehandlingkildeDto(
                meldingsreferanseId = this.meldingsreferanseId.dto(),
                innsendt = this.innsendt,
                registert = this.registert,
                avsender = avsender.dto(),
            )

        internal companion object {
            fun gjenopprett(dto: BehandlingkildeDto): Behandlingkilde =
                Behandlingkilde(
                    meldingsreferanseId = MeldingsreferanseId.gjenopprett(dto.meldingsreferanseId),
                    innsendt = dto.innsendt,
                    registert = dto.registert,
                    avsender = Avsender.gjenopprett(dto.avsender),
                )
        }
    }

    internal class Behandling private constructor(
        val id: UUID,
        tilstand: Tilstand,
        private val endringer: MutableList<Endring>,
        vedtakFattet: LocalDateTime?,
        avsluttet: LocalDateTime?,
        internal val kilde: Behandlingkilde,
    ) : Aktivitetskontekst {
        var avsluttet: LocalDateTime? = avsluttet
            private set
        internal var tilstand: Tilstand = tilstand
            private set
        internal var vedtakFattet: LocalDateTime? = vedtakFattet
            private set

        internal fun endringer() = endringer.toList()

        private val gjeldende get() = endringer.last()
        internal val periode: Periode get() = gjeldende.periode
        private val dokumentsporing get() = endringer.dokumentsporing
        val dagerUtenNavAnsvar get() = gjeldende.dagerUtenNavAnsvar
        val skjæringstidspunkt get() = gjeldende.skjæringstidspunkt
        val egenmeldingsdager get() = gjeldende.egenmeldingsdager
        val skjæringstidspunkter get() = gjeldende.skjæringstidspunkter
        val maksdato get() = gjeldende.maksdatoresultat
        val dagerNavOvertarAnsvar get() = gjeldende.dagerNavOvertarAnsvar
        val forsikringsvurderingId get() = (gjeldende.grunnlagsdata as? VilkårsgrunnlagHistorikk.Grunnlagsdata)?.forsikringsvurderingId
        val medlemskapsvurderingId get() = gjeldende.grunnlagsdata?.medlemskapsvurderingId
        val sykdomstidslinje get() = gjeldende.sykdomstidslinje
        val refusjonstidslinje get() = gjeldende.refusjonstidslinje
        val utbetalingstidslinje get() = gjeldende.utbetalingstidslinje
        val faktaavklartInntekt get() = gjeldende.faktaavklartInntekt
        val korrigertInntekt get() = gjeldende.korrigertInntekt
        val inntektsjusteringer get() = gjeldende.inntektjusteringer
        val behandlingOpprettetTidspunkt: LocalDateTime get() = endringer.first().tidsstempel
        val avslagstidslinje get() = gjeldende.avslagstidslinje
        val vurderingerAvLøpendeVilkår get() = gjeldende.vurderingerAvLøpendeVilkår

        constructor(tilstand: Tilstand, endringer: List<Endring>, avsluttet: LocalDateTime?, kilde: Behandlingkilde) : this(
            UUID.randomUUID(),
            tilstand,
            endringer.toMutableList(),
            null,
            avsluttet,
            kilde,
        )

        init {
            check(endringer.isNotEmpty()) {
                "Må ha endringer for at det skal være vits med en behandling"
            }
        }

        override fun toSpesifikkKontekst(): SpesifikkKontekst = SpesifikkKontekst("Behandling", mapOf("behandlingId" to this.id.toString()))

        fun behandlingOpprettet(behandlingEventBus: BehandlingEventBus) {
            val type =
                when (tilstand) {
                    Tilstand.AnnullertPeriode -> EventSubscription.BehandlingOpprettetEvent.Type.Revurdering
                    Tilstand.TilInfotrygd -> EventSubscription.BehandlingOpprettetEvent.Type.Omgjøring
                    Tilstand.Uberegnet -> EventSubscription.BehandlingOpprettetEvent.Type.Søknad
                    Tilstand.UberegnetAnnullering -> EventSubscription.BehandlingOpprettetEvent.Type.Revurdering
                    Tilstand.UberegnetOmgjøring -> EventSubscription.BehandlingOpprettetEvent.Type.Omgjøring
                    Tilstand.UberegnetRevurdering -> EventSubscription.BehandlingOpprettetEvent.Type.Revurdering
                    Tilstand.AvsluttetUtenVedtak,
                    Tilstand.Beregnet,
                    Tilstand.BeregnetOmgjøring,
                    Tilstand.BeregnetRevurdering,
                    Tilstand.OverførtAnnullering,
                    Tilstand.RevurdertVedtakAvvist,
                    Tilstand.VedtakFattet,
                    Tilstand.VedtakIverksatt,
                    -> error("Kan ikke opprette ny behandling i tilstand $tilstand")
                }

            val søknadIder =
                when (kilde.avsender) {
                    Avsender.SYKMELDT -> endringer.dokumentsporing.søknadIder() + kilde.meldingsreferanseId
                    Avsender.ARBEIDSGIVER,
                    Avsender.SAKSBEHANDLER,
                    Avsender.SYSTEM,
                    -> endringer.dokumentsporing.søknadIder()
                }

            behandlingEventBus.nyBehandling(
                id,
                periode,
                kilde.meldingsreferanseId,
                kilde.innsendt,
                kilde.registert,
                kilde.avsender,
                type,
                søknadIder,
            )
        }

        override fun toString() = "$periode - $tilstand"

        fun sykmeldingsperiode() = endringer.first().sykmeldingsperiode

        fun periode() = periode

        fun nettobeløpTilBruker(forrigeBehandling: Behandling?): Double =
            this.utbetalingstidslinje.totalbeløpPerson.daglig - (forrigeBehandling?.utbetalingstidslinje?.totalbeløpPerson?.daglig ?: 0.0)

        fun nettobeløpTilArbeidsgiver(forrigeBehandling: Behandling?): Double =
            this.utbetalingstidslinje.totalbeløpRefusjon.daglig -
                (forrigeBehandling?.utbetalingstidslinje?.totalbeløpRefusjon?.daglig ?: 0.0)

        fun analytiskDatapakke(
            forrigeBehandling: Behandling?,
            yrkesaktivitetssporing: Behandlingsporing.Yrkesaktivitet,
            vedtaksperiodeId: UUID,
        ): AnalytiskDatapakkeEvent =
            AnalytiskDatapakkeEvent(
                yrkesaktivitetssporing = yrkesaktivitetssporing,
                vedtaksperiodeId = vedtaksperiodeId,
                behandlingId = this.id,
                skjæringstidspunkt = this.skjæringstidspunkt,
                beløpTilBruker =
                    AnalytiskDatapakkeEvent.Pengeinformasjon(
                        totalBeløp = this.utbetalingstidslinje.totalbeløpPerson.daglig,
                        nettoBeløp = this.nettobeløpTilBruker(forrigeBehandling),
                    ),
                beløpTilArbeidsgiver =
                    AnalytiskDatapakkeEvent.Pengeinformasjon(
                        totalBeløp = this.utbetalingstidslinje.totalbeløpRefusjon.daglig,
                        nettoBeløp = this.nettobeløpTilArbeidsgiver(forrigeBehandling),
                    ),
                fom = this.periode.start,
                tom = this.periode.endInclusive,
                antallForbrukteSykedagerEtterPeriode =
                    AnalytiskDatapakkeEvent.Daginformasjon(
                        antallDager = this.maksdato.antallForbrukteDager,
                        nettoDager = this.maksdato.antallForbrukteDager - (forrigeBehandling?.maksdato?.antallForbrukteDager ?: 0),
                    ),
                antallGjenståendeSykedagerEtterPeriode =
                    AnalytiskDatapakkeEvent.Daginformasjon(
                        antallDager = this.maksdato.gjenståendeDager,
                        nettoDager = this.maksdato.gjenståendeDager - (forrigeBehandling?.maksdato?.gjenståendeDager ?: 0),
                    ),
                harAndreInntekterIBeregning = this.inntektsjusteringer.isNotEmpty(),
            )

        fun utbetalingstidslinje() = gjeldende.utbetalingstidslinje

        fun lagUtbetaling(
            aktivitetslogg: IAktivitetslogg,
            utbetalinger: List<Utbetaling>,
            mottakerRefusjon: String,
            mottakerBruker: String,
            yrkesaktivitet: Behandlingsporing.Yrkesaktivitet,
        ) = when (tilstand) {
            Tilstand.Beregnet,
            Tilstand.BeregnetOmgjøring,
            Tilstand.BeregnetRevurdering,
            -> {
                val utbetalingen =
                    BeregnetBehandling(
                        maksdatoresultat = gjeldende.maksdatoresultat,
                        utbetalingstidslinje = gjeldende.utbetalingstidslinje,
                        grunnlagsdata = gjeldende.grunnlagsdata!!,
                        alleInntektjusteringer = gjeldende.inntektjusteringer,
                    ).lagUtbetaling(
                        aktivitetslogg,
                        gjeldende.periode,
                        utbetalinger,
                        mottakerRefusjon,
                        mottakerBruker,
                        tilstand is Tilstand.BeregnetRevurdering,
                        yrkesaktivitet,
                    )

                this.nyEndring(gjeldende.kopierMedUtbetaling(utbetalingen))
                utbetalingen
            }

            Tilstand.AnnullertPeriode,
            Tilstand.AvsluttetUtenVedtak,
            Tilstand.OverførtAnnullering,
            Tilstand.RevurdertVedtakAvvist,
            Tilstand.TilInfotrygd,
            Tilstand.Uberegnet,
            Tilstand.UberegnetAnnullering,
            Tilstand.UberegnetOmgjøring,
            Tilstand.UberegnetRevurdering,
            Tilstand.VedtakFattet,
            Tilstand.VedtakIverksatt,
            -> error("Forventer ikke å lage utbetaling i tilstand $tilstand")
        }

        internal fun håndterSykdomstidslinje(
            behandlingEventBus: BehandlingEventBus,
            yrkesaktivitet: Yrkesaktivitet,
            dokumentsporing: Dokumentsporing,
            hendelseSykdomstidslinje: Sykdomstidslinje,
            egenmeldingsdagerAndrePerioder: List<Periode>,
            dagerNavOvertarAnsvar: List<Periode>?,
            avslagstidslinje: Avslagstidslinje?,
            aktivitetslogg: IAktivitetslogg,
        ) {
            val hendelseSykdomstidslinjeFremTilOgMed = hendelseSykdomstidslinje.fremTilOgMed(periode.endInclusive)
            val hendelseperiode = hendelseSykdomstidslinjeFremTilOgMed.periode()

            val nyEndring =
                if (hendelseperiode == null) {
                    gjeldende
                        .copy(
                            dokumentsporing = dokumentsporing,
                            dagerNavOvertarAnsvar = dagerNavOvertarAnsvar ?: gjeldende.dagerNavOvertarAnsvar,
                            avslagstidslinje = avslagstidslinje ?: gjeldende.avslagstidslinje,
                        )
                } else {
                    val oppdatertPeriode = periode.oppdaterFom(hendelseperiode)
                    val (nySykdomstidslinje, nyeSkjæringstidspunkter, nyePerioderUtenNavAnsvar) =
                        yrkesaktivitet.oppdaterSykdom(
                            meldingsreferanseId = dokumentsporing.id,
                            sykdomstidslinje = hendelseSykdomstidslinjeFremTilOgMed,
                            egenmeldingsperioder = egenmeldingsdagerAndrePerioder + gjeldende.egenmeldingsdager,
                        )
                    val sykdomstidslinje = nySykdomstidslinje.subset(oppdatertPeriode)

                    val (nyttSkjæringstidspunkt, alleSkjæringstidspunkter) =
                        bestemSkjæringstidspunkt(
                            nyeSkjæringstidspunkter,
                            sykdomstidslinje,
                            oppdatertPeriode,
                        )
                    val dagerUtenNavAnsvar = bestemDagerUtenNavAnsvar(oppdatertPeriode, nyePerioderUtenNavAnsvar)

                    gjeldende
                        .copy(
                            dokumentsporing = dokumentsporing,
                            skjæringstidspunkt = nyttSkjæringstidspunkt,
                            skjæringstidspunkter = alleSkjæringstidspunkter,
                            dagerUtenNavAnsvar = dagerUtenNavAnsvar,
                            dagerNavOvertarAnsvar = dagerNavOvertarAnsvar ?: gjeldende.dagerNavOvertarAnsvar,
                            avslagstidslinje = avslagstidslinje ?: gjeldende.avslagstidslinje,
                            sykdomstidslinje = sykdomstidslinje,
                            periode = oppdatertPeriode,
                            refusjonstidslinje = gjeldende.refusjonstidslinje.fyll(oppdatertPeriode),
                        )
                }

            håndterNyFakta(
                behandlingEventBus = behandlingEventBus,
                nyEndring = nyEndring,
                aktivitetslogg = aktivitetslogg,
            )
        }

        internal fun nullstillEgenmeldingsdager(
            behandlingEventBus: BehandlingEventBus,
            yrkesaktivitet: Yrkesaktivitet,
            dokumentsporing: Dokumentsporing?,
            aktivitetslogg: IAktivitetslogg,
        ) {
            // vi må oppdatere uansett om sykdomstidslinjen er tom, fordi egenmeldingsdager kan ha endret seg og dette påvirker agp
            val nyePerioderUtenNavAnsvar = yrkesaktivitet.beregnPerioderUtenNavAnsvar(egenmeldingsperioder = emptyList())
            val dagerUtenNavAnsvar = bestemDagerUtenNavAnsvar(periode, nyePerioderUtenNavAnsvar)

            val nyEndring =
                gjeldende
                    .copy(
                        dokumentsporing = dokumentsporing ?: gjeldende.dokumentsporing,
                        dagerUtenNavAnsvar = dagerUtenNavAnsvar,
                        egenmeldingsdager = emptyList(),
                    )
            håndterNyFakta(
                behandlingEventBus = behandlingEventBus,
                nyEndring = nyEndring,
                aktivitetslogg = aktivitetslogg,
            )
        }

        internal fun endretRefusjonstidslinje(nyRefusjonstidslinje: Beløpstidslinje): Beløpstidslinje? {
            val nyeRefusjonsopplysningerForPerioden = nyRefusjonstidslinje.subset(periode)
            val benyttetRefusjonsopplysninger = (gjeldende.refusjonstidslinje + nyeRefusjonsopplysningerForPerioden).fyll(periode)
            if (benyttetRefusjonsopplysninger == gjeldende.refusjonstidslinje) return null
            return benyttetRefusjonsopplysninger
        }

        internal fun håndterRefusjonsopplysninger(
            behandlingEventBus: BehandlingEventBus,
            dokumentsporing: Dokumentsporing?,
            aktivitetslogg: IAktivitetslogg,
            benyttetRefusjonsopplysninger: Beløpstidslinje,
        ) {
            val nyEndring =
                gjeldende
                    .copy(
                        dokumentsporing = dokumentsporing ?: gjeldende.dokumentsporing,
                        refusjonstidslinje = benyttetRefusjonsopplysninger,
                    )
            håndterNyFakta(
                behandlingEventBus = behandlingEventBus,
                nyEndring = nyEndring,
                aktivitetslogg = aktivitetslogg,
            )
        }

        fun håndterFaktaavklartInntekt(
            behandlingEventBus: BehandlingEventBus,
            arbeidstakerFaktaavklartInntekt: ArbeidstakerFaktaavklartInntekt,
            dokumentsporing: Dokumentsporing,
            aktivitetslogg: IAktivitetslogg,
        ) {
            håndterNyFakta(
                behandlingEventBus = behandlingEventBus,
                nyEndring = gjeldende.copy(faktaavklartInntekt = arbeidstakerFaktaavklartInntekt, dokumentsporing = dokumentsporing),
                aktivitetslogg = aktivitetslogg,
            )
        }

        fun håndterKorrigertInntekt(
            behandlingEventBus: BehandlingEventBus,
            korrigertInntekt: Saksbehandler,
            aktivitetslogg: IAktivitetslogg,
        ) {
            håndterNyFakta(
                behandlingEventBus = behandlingEventBus,
                nyEndring = gjeldende.copy(korrigertInntekt = korrigertInntekt),
                aktivitetslogg = aktivitetslogg,
            )
        }

        private fun håndterNyFakta(
            behandlingEventBus: BehandlingEventBus,
            nyEndring: Endring,
            aktivitetslogg: IAktivitetslogg,
        ) {
            // Forsikrer oss at ny endring er Uberegnet og får ny ID og tidsstempel
            val endringMedNyFakta = nyEndring.kopierUtenBeregning()

            val beregnetBehandling = { uberegnetTilstand: Tilstand ->
                gjeldende.forkastUtbetaling(behandlingEventBus, aktivitetslogg)
                nyEndring(endringMedNyFakta, uberegnetTilstand)
            }

            when (this.tilstand) {
                Tilstand.Uberegnet,
                Tilstand.UberegnetOmgjøring,
                Tilstand.UberegnetRevurdering,
                -> nyEndring(endringMedNyFakta)

                Tilstand.Beregnet -> beregnetBehandling(Tilstand.Uberegnet)
                Tilstand.BeregnetRevurdering -> beregnetBehandling(Tilstand.UberegnetRevurdering)
                Tilstand.BeregnetOmgjøring -> beregnetBehandling(Tilstand.UberegnetOmgjøring)

                Tilstand.AvsluttetUtenVedtak,
                Tilstand.VedtakFattet,
                Tilstand.VedtakIverksatt,
                Tilstand.UberegnetAnnullering,
                Tilstand.OverførtAnnullering,
                Tilstand.RevurdertVedtakAvvist,
                Tilstand.AnnullertPeriode,
                Tilstand.TilInfotrygd,
                -> error("Forventet ikke å håndtere ny fakta i tilstand ${tilstand::class.simpleName}")
            }
        }

        data class Endring(
            val id: UUID,
            val tidsstempel: LocalDateTime,
            val sykmeldingsperiode: Periode,
            val periode: Periode,
            val grunnlagsdata: KomplettVilkårsgrunnlag?,
            val utbetaling: Utbetaling?,
            val dokumentsporing: Dokumentsporing,
            val sykdomstidslinje: Sykdomstidslinje,
            val utbetalingstidslinje: Utbetalingstidslinje,
            val refusjonstidslinje: Beløpstidslinje,
            val skjæringstidspunkt: LocalDate,
            val skjæringstidspunkter: List<LocalDate>,
            val egenmeldingsdager: List<Periode>,
            val dagerUtenNavAnsvar: DagerUtenNavAnsvaravklaring,
            val dagerNavOvertarAnsvar: List<Periode>,
            val avslagstidslinje: Avslagstidslinje,
            val maksdatoresultat: Maksdatoresultat,
            val inntektjusteringer: Map<Inntektskilde, Beløpstidslinje>,
            val faktaavklartInntekt: FaktaavklartInntekt?,
            val korrigertInntekt: Saksbehandler?,
            val beregningId: UUID,
            val graderteAndreYtelserId: UUID?,
            val grunnlagForLøpendeVilkårId: GrunnlagForLøpendeVilkårId?,
            val vurderingerAvLøpendeVilkår: VurderingerAvLøpendeVilkår,
        ) {
            companion object {
                val IKKE_FASTSATT_SKJÆRINGSTIDSPUNKT = LocalDate.MIN
                val List<Endring>.dokumentsporing get() = map { it.dokumentsporing }.toSet()

                fun bestemDagerUtenNavAnsvar(
                    periode: Periode,
                    beregnetPerioderUtenNavAnsvar: List<PeriodeUtenNavAnsvar>,
                ): DagerUtenNavAnsvaravklaring =
                    beregnetPerioderUtenNavAnsvar.finn(periode)?.let {
                        DagerUtenNavAnsvaravklaring(
                            ferdigAvklart = it.ferdigAvklart,
                            dager = it.dagerUtenAnsvar.grupperSammenhengendePerioder(),
                        )
                    } ?: DagerUtenNavAnsvaravklaring(false, emptyList())

                fun bestemSkjæringstidspunkt(
                    beregnetSkjæringstidspunkter: Skjæringstidspunkter,
                    sykdomstidslinje: Sykdomstidslinje,
                    periode: Periode,
                ): Pair<LocalDate, List<LocalDate>> {
                    val sisteSykedag =
                        sykdomstidslinje
                            .lastOrNull {
                                // uttømmende when-blokk (uten else) med hensikt, fordi om nye det lages nye
                                // dagtyper så vil det bli compile error og vi blir tvunget til å måtte ta stilling til den
                                when (it) {
                                    is ArbeidsgiverHelgedag,
                                    is Arbeidsgiverdag,
                                    is Dag.MeldingTilNavDag,
                                    is Dag.MeldingTilNavHelgedag,
                                    is ForeldetSykedag,
                                    is SykHelgedag,
                                    is Sykedag,
                                    is Dag.SykUtenforEØS,
                                    -> true

                                    is AndreYtelser,
                                    is ArbeidIkkeGjenopptattDag,
                                    is Arbeidsdag,
                                    is Feriedag,
                                    is FriskHelgedag,
                                    is Permisjonsdag,
                                    is ProblemDag,
                                    is UkjentDag,
                                    -> false
                                }
                            }?.dato

                    // trimmer friskmelding/ferie i halen bort
                    val søkeperiode = sisteSykedag?.let { periode.start til sisteSykedag } ?: periode
                    val skjæringstidspunkter =
                        beregnetSkjæringstidspunkter
                            .alle(søkeperiode)
                    val fastsattSkjæringstidspunkt = skjæringstidspunkter.maxOrNull() ?: periode.start
                    return fastsattSkjæringstidspunkt to skjæringstidspunkter
                }

                fun gjenopprett(
                    dto: BehandlingendringInnDto,
                    grunnlagsdata: Map<UUID, VilkårsgrunnlagElement>,
                    utbetalinger: Map<UUID, Utbetaling>,
                ): Endring {
                    val periode = Periode.gjenopprett(dto.periode)
                    val utbetaling = dto.utbetalingId?.let { utbetalinger.getValue(it) }
                    return Endring(
                        id = dto.id,
                        tidsstempel = dto.tidsstempel,
                        sykmeldingsperiode = Periode.gjenopprett(dto.sykmeldingsperiode),
                        periode = periode,
                        grunnlagsdata = dto.vilkårsgrunnlagId?.let { grunnlagsdata.getValue(it) as KomplettVilkårsgrunnlag },
                        utbetaling = utbetaling,
                        dokumentsporing = Dokumentsporing.gjenopprett(dto.dokumentsporing),
                        sykdomstidslinje = Sykdomstidslinje.gjenopprett(dto.sykdomstidslinje),
                        utbetalingstidslinje = Utbetalingstidslinje.gjenopprett(dto.utbetalingstidslinje),
                        refusjonstidslinje = Beløpstidslinje.gjenopprett(dto.refusjonstidslinje),
                        skjæringstidspunkt = dto.skjæringstidspunkt,
                        skjæringstidspunkter = dto.skjæringstidspunkter,
                        dagerUtenNavAnsvar = DagerUtenNavAnsvaravklaring.gjenopprett(dto.dagerUtenNavAnsvar),
                        avslagstidslinje = Avslagstidslinje.gjenopprett(dto.avslagstidslinje),
                        egenmeldingsdager = dto.egenmeldingsdager.map { Periode.gjenopprett(it) },
                        dagerNavOvertarAnsvar = dto.dagerNavOvertarAnsvar.map { Periode.gjenopprett(it) },
                        maksdatoresultat = dto.maksdatoresultat.let { Maksdatoresultat.gjenopprett(it) },
                        inntektjusteringer =
                            dto.inntektjusteringer
                                .map { (inntektskildeDto, beløpstidslinjeDto) ->
                                    Inntektskilde.gjenopprett(inntektskildeDto) to Beløpstidslinje.gjenopprett(beløpstidslinjeDto)
                                }.toMap(),
                        faktaavklartInntekt =
                            dto.faktaavklartInntekt?.let {
                                when (it) {
                                    is SelvstendigFaktaavklartInntektInnDto -> SelvstendigFaktaavklartInntekt.gjenopprett(it)
                                    is ArbeidstakerFaktaavklartInntektInnDto -> ArbeidstakerFaktaavklartInntekt.gjenopprett(it)
                                }
                            },
                        korrigertInntekt = dto.korrigertInntekt?.let { Saksbehandler.gjenopprett(it) },
                        beregningId = dto.beregningId,
                        graderteAndreYtelserId = dto.graderteAndreYtelserId,
                        grunnlagForLøpendeVilkårId = dto.grunnlagForLøpendeVilkårId?.let(::GrunnlagForLøpendeVilkårId),
                        vurderingerAvLøpendeVilkår = VurderingerAvLøpendeVilkår.gjenopprett(dto.vurderingerAvLøpendeVilkår),
                    )
                }
            }

            override fun toString() =
                "$periode - $dokumentsporing - ${sykdomstidslinje.toShortString()}${utbetaling?.let { " - $it" } ?: ""}"

            // kopierer dataklassen og lager ny, men sørger for at den nye endringen får ny id og tidsstempel (!!)
            private fun kopierMed(
                sykmeldingsperiode: Periode = this.sykmeldingsperiode,
                periode: Periode = this.periode,
                grunnlagsdata: KomplettVilkårsgrunnlag? = this.grunnlagsdata,
                utbetaling: Utbetaling? = this.utbetaling,
                dokumentsporing: Dokumentsporing = this.dokumentsporing,
                sykdomstidslinje: Sykdomstidslinje = this.sykdomstidslinje,
                utbetalingstidslinje: Utbetalingstidslinje = this.utbetalingstidslinje,
                refusjonstidslinje: Beløpstidslinje = this.refusjonstidslinje,
                skjæringstidspunkt: LocalDate = this.skjæringstidspunkt,
                skjæringstidspunkter: List<LocalDate> = this.skjæringstidspunkter,
                dagerUtenNavAnsvar: DagerUtenNavAnsvaravklaring = this.dagerUtenNavAnsvar,
                dagerNavOvertarAnsvar: List<Periode> = this.dagerNavOvertarAnsvar,
                egenmeldingsdager: List<Periode> = this.egenmeldingsdager,
                maksdatoresultat: Maksdatoresultat = this.maksdatoresultat,
                inntektjusteringer: Map<Inntektskilde, Beløpstidslinje> = this.inntektjusteringer,
                faktaavklartInntekt: FaktaavklartInntekt? = this.faktaavklartInntekt,
                korrigertInntekt: Saksbehandler? = this.korrigertInntekt,
                graderteAndreYtelserId: UUID? = this.graderteAndreYtelserId,
                grunnlagForLøpendeVilkårId: GrunnlagForLøpendeVilkårId? = this.grunnlagForLøpendeVilkårId,
                avslagstidslinje: Avslagstidslinje = this.avslagstidslinje,
                vurderingerAvLøpendeVilkår: VurderingerAvLøpendeVilkår = this.vurderingerAvLøpendeVilkår,
            ) = copy(
                id = UUID.randomUUID(),
                tidsstempel = LocalDateTime.now(),
                sykmeldingsperiode = sykmeldingsperiode,
                periode = periode,
                grunnlagsdata = grunnlagsdata,
                utbetaling = utbetaling,
                dokumentsporing = dokumentsporing,
                sykdomstidslinje = sykdomstidslinje,
                utbetalingstidslinje = utbetalingstidslinje,
                refusjonstidslinje = refusjonstidslinje,
                skjæringstidspunkt = skjæringstidspunkt,
                skjæringstidspunkter = skjæringstidspunkter,
                dagerUtenNavAnsvar = dagerUtenNavAnsvar,
                dagerNavOvertarAnsvar = dagerNavOvertarAnsvar,
                egenmeldingsdager = egenmeldingsdager,
                maksdatoresultat = maksdatoresultat,
                inntektjusteringer = inntektjusteringer,
                faktaavklartInntekt = faktaavklartInntekt,
                korrigertInntekt = korrigertInntekt,
                graderteAndreYtelserId = graderteAndreYtelserId,
                grunnlagForLøpendeVilkårId = grunnlagForLøpendeVilkårId,
                avslagstidslinje = avslagstidslinje,
                vurderingerAvLøpendeVilkår = vurderingerAvLøpendeVilkår,
            )

            internal fun kopierMedNyttSkjæringstidspunkt(
                beregnetSkjæringstidspunkter: Skjæringstidspunkter,
                beregnetPerioderUtenNavAnsvar: List<PeriodeUtenNavAnsvar>,
            ): Endring? {
                val (nyttSkjæringstidspunkt, alleSkjæringstidspunkter) =
                    bestemSkjæringstidspunkt(
                        beregnetSkjæringstidspunkter,
                        sykdomstidslinje,
                        periode,
                    )
                val dagerUtenNavAnsvar = bestemDagerUtenNavAnsvar(periode, beregnetPerioderUtenNavAnsvar)
                if (nyttSkjæringstidspunkt == this.skjæringstidspunkt && dagerUtenNavAnsvar == this.dagerUtenNavAnsvar) return null
                return kopierMed(
                    skjæringstidspunkt = nyttSkjæringstidspunkt,
                    skjæringstidspunkter = alleSkjæringstidspunkter,
                    dagerUtenNavAnsvar = dagerUtenNavAnsvar,
                )
            }

            internal fun kopierUtenBeregning(): Endring =
                kopierMed(
                    grunnlagsdata = null,
                    utbetaling = null,
                    utbetalingstidslinje = Utbetalingstidslinje(),
                    maksdatoresultat = Maksdatoresultat.IkkeVurdert,
                    inntektjusteringer = emptyMap(),
                    graderteAndreYtelserId = null,
                )

            internal fun kopierMedBeregning(
                beregning: BeregnetBehandling,
                dagerNavOvertarAnsvar: List<Periode>,
                faktaavklartInntekt: FaktaavklartInntekt?,
            ) = kopierMed(
                grunnlagsdata = beregning.grunnlagsdata,
                utbetalingstidslinje = beregning.utbetalingstidslinje.subset(this.periode),
                maksdatoresultat = beregning.maksdatoresultat,
                inntektjusteringer = beregning.alleInntektjusteringer,
                dagerNavOvertarAnsvar = dagerNavOvertarAnsvar,
                faktaavklartInntekt = faktaavklartInntekt,
                graderteAndreYtelserId = beregning.graderteAndreYtelserId,
                grunnlagForLøpendeVilkårId = beregning.avslagsdager?.grunnlagForLøpendeVilkårId ?: this.grunnlagForLøpendeVilkårId,
                avslagstidslinje = beregning.avslagsdager?.avslagstidslinje ?: this.avslagstidslinje,
                vurderingerAvLøpendeVilkår = beregning.avslagsdager?.vurderinger ?: this.vurderingerAvLøpendeVilkår,
            )

            internal fun kopierMedUtbetaling(utbetaling: Utbetaling) = kopierMed(utbetaling = utbetaling)

            internal fun kopierMedAnnullering(
                grunnlagsdata: KomplettVilkårsgrunnlag,
                annullering: Utbetaling,
            ) = kopierMed(
                grunnlagsdata = grunnlagsdata,
                utbetaling = annullering,
                utbetalingstidslinje = Utbetalingstidslinje(),
                maksdatoresultat = Maksdatoresultat.IkkeVurdert,
                inntektjusteringer = emptyMap(),
                graderteAndreYtelserId = null,
            )

            internal fun kopierMedUtbetalingstidslinje(
                utbetalingstidslinje: Utbetalingstidslinje,
                inntekterForBeregning: Map<Inntektskilde, Beløpstidslinje>,
            ) = kopierMed(
                utbetalingstidslinje = utbetalingstidslinje.subset(this.periode),
                inntektjusteringer = inntekterForBeregning,
            )

            fun forkastUtbetaling(
                behandlingEventBus: BehandlingEventBus,
                aktivitetslogg: IAktivitetslogg,
            ) {
                utbetaling?.forkast(behandlingEventBus, aktivitetslogg)
            }

            fun byggUtkastTilVedtak(utkastTilVedtakBuilder: UtkastTilVedtakBuilder) {
                checkNotNull(utbetaling) { "Forventet ikke manglende utbetaling ved godkjenningsbehov" }
                checkNotNull(grunnlagsdata) { "Forventet ikke manglende vilkårsgrunnlag ved godkjenningsbehov" }
                utkastTilVedtakBuilder
                    .periode(dagerUtenNavAnsvar.dager, dagerUtenNavAnsvar.ferdigAvklart, periode)
                    .skjæringstidspunkt(skjæringstidspunkt)
                    .utbetalingsinformasjon(utbetaling, utbetalingstidslinje, sykdomstidslinje, refusjonstidslinje)
                    .grunnlagForLøpendeVilkårId(grunnlagForLøpendeVilkårId)
                    .sykepengerettighet(maksdatoresultat.antallForbrukteDager, maksdatoresultat.gjenståendeDager, maksdatoresultat.maksdato)
                    .apply {
                        grunnlagsdata.inntektsgrunnlag.selvstendigInntektsopplysning?.faktaavklartInntekt?.also {
                            pensjonsgivendeInntekter(it.pensjonsgivendeInntekter)
                        }
                    }
                grunnlagsdata.berik(utkastTilVedtakBuilder)
            }

            internal fun dto(): BehandlingendringUtDto {
                val vilkårsgrunnlagUtDto = this.grunnlagsdata?.dto()
                val utbetalingUtDto = this.utbetaling?.dto()
                return BehandlingendringUtDto(
                    id = this.id,
                    tidsstempel = this.tidsstempel,
                    sykmeldingsperiode = this.sykmeldingsperiode.dto(),
                    periode = this.periode.dto(),
                    vilkårsgrunnlagId = vilkårsgrunnlagUtDto?.vilkårsgrunnlagId,
                    skjæringstidspunkt = this.skjæringstidspunkt,
                    skjæringstidspunkter = this.skjæringstidspunkter,
                    utbetalingId = utbetalingUtDto?.id,
                    utbetalingstatus = utbetalingUtDto?.tilstand,
                    dokumentsporing = this.dokumentsporing.dto(),
                    sykdomstidslinje = this.sykdomstidslinje.dto(),
                    utbetalingstidslinje = this.utbetalingstidslinje.dto(),
                    refusjonstidslinje = this.refusjonstidslinje.dto(),
                    dagerUtenNavAnsvar = this.dagerUtenNavAnsvar.dto(),
                    dagerNavOvertarAnsvar = this.dagerNavOvertarAnsvar.map { it.dto() },
                    avslagstidslinje = this.avslagstidslinje.dto(),
                    egenmeldingsdager = this.egenmeldingsdager.map { it.dto() },
                    maksdatoresultat = this.maksdatoresultat.dto(),
                    inntektjusteringer =
                        this.inntektjusteringer
                            .map { (inntektskilde, beløpstidslinje) ->
                                inntektskilde.dto() to beløpstidslinje.dto()
                            }.toMap(),
                    faktaavklartInntekt =
                        when (val fi = faktaavklartInntekt) {
                            is SelvstendigFaktaavklartInntekt -> fi.dto()
                            is ArbeidstakerFaktaavklartInntekt -> fi.dto()
                            null -> null
                        },
                    korrigertInntekt = korrigertInntekt?.dto(),
                    beregningId = beregningId,
                    graderteAndreYtelserId = graderteAndreYtelserId,
                    grunnlagForLøpendeVilkårId = grunnlagForLøpendeVilkårId?.id,
                    vurderingerAvLøpendeVilkår = vurderingerAvLøpendeVilkår.dto(),
                )
            }
        }

        override fun equals(other: Any?): Boolean {
            if (other === this) return true
            if (other !is Behandling) return false
            return this.tilstand == other.tilstand && this.dokumentsporing == other.dokumentsporing
        }

        override fun hashCode(): Int = this.dokumentsporing.hashCode()

        internal fun forventerUtbetaling(
            periodeSomBeregner: Periode,
            skjæringstidspunktSomBeregner: LocalDate,
            skalBehandlesISpeil: Boolean,
        ): Boolean {
            if (this.skjæringstidspunkt != skjæringstidspunktSomBeregner) return false
            if (!this.periode.overlapperMed(periodeSomBeregner)) return false

            check(this.periode.start >= periodeSomBeregner.start) {
                """
                Hva i huleste heita har skjedd her??
                Perioden som beregner er $periodeSomBeregner,
                og hen skal beregne utbetaling for ${this.periode}??
                At vi kun beregner utbetalinger fra og med ${periodeSomBeregner.start}
                er et premiss for at resten skal henge sammen
            """
            }

            return when (this.tilstand) {
                Tilstand.UberegnetRevurdering -> true

                Tilstand.Uberegnet,
                Tilstand.UberegnetOmgjøring,
                -> skalBehandlesISpeil

                Tilstand.AnnullertPeriode,
                Tilstand.UberegnetAnnullering,
                Tilstand.AvsluttetUtenVedtak,
                Tilstand.Beregnet,
                Tilstand.BeregnetOmgjøring,
                Tilstand.BeregnetRevurdering,
                Tilstand.OverførtAnnullering,
                Tilstand.RevurdertVedtakAvvist,
                Tilstand.TilInfotrygd,
                Tilstand.VedtakFattet,
                Tilstand.VedtakIverksatt,
                -> false
            }
        }

        internal fun erÅpenForEndring() =
            when (tilstand) {
                Tilstand.Beregnet,
                Tilstand.BeregnetOmgjøring,
                Tilstand.BeregnetRevurdering,
                Tilstand.Uberegnet,
                Tilstand.UberegnetOmgjøring,
                Tilstand.UberegnetRevurdering,
                Tilstand.UberegnetAnnullering,
                -> true

                Tilstand.AnnullertPeriode,
                Tilstand.AvsluttetUtenVedtak,
                Tilstand.OverførtAnnullering,
                Tilstand.RevurdertVedtakAvvist,
                Tilstand.TilInfotrygd,
                Tilstand.VedtakFattet,
                Tilstand.VedtakIverksatt,
                -> false
            }

        internal fun erFattetVedtak() = vedtakFattet != null

        internal fun erTidligereVilkårsprøvd() = endringer.any { it.grunnlagsdata != null }

        internal fun erInFlight() = erFattetVedtak() && !erAvsluttet()

        internal fun erAvsluttet() = avsluttet != null

        internal fun erAnnullert() = tilstand == Tilstand.AnnullertPeriode

        internal fun skalAnnulleres() = tilstand == Tilstand.UberegnetAnnullering

        internal fun erAvvist() = tilstand == Tilstand.RevurdertVedtakAvvist

        internal fun harÅpenBehandling() =
            this.tilstand in
                setOf(Tilstand.UberegnetRevurdering, Tilstand.UberegnetOmgjøring, Tilstand.TilInfotrygd, Tilstand.UberegnetAnnullering)

        internal fun harIkkeUtbetaling() =
            this.tilstand in setOf(Tilstand.Uberegnet, Tilstand.UberegnetOmgjøring, Tilstand.TilInfotrygd, Tilstand.UberegnetAnnullering)

        internal fun harOppdragMedUtbetalinger() = gjeldende.utbetaling?.harOppdragMedUtbetalinger() == true

        internal fun vedtakFattet(
            behandlingEventBus: BehandlingEventBus,
            yrkesaktivitet: Yrkesaktivitet,
            utbetalingsavgjørelse: Behandlingsavgjørelse,
            aktivitetslogg: IAktivitetslogg,
        ) {
            when (tilstand) {
                Tilstand.Beregnet,
                Tilstand.BeregnetOmgjøring,
                Tilstand.BeregnetRevurdering,
                -> tilstand.vedtakFattet(this@Behandling, behandlingEventBus, yrkesaktivitet, utbetalingsavgjørelse, aktivitetslogg)

                Tilstand.AnnullertPeriode,
                Tilstand.AvsluttetUtenVedtak,
                Tilstand.OverførtAnnullering,
                Tilstand.RevurdertVedtakAvvist,
                Tilstand.TilInfotrygd,
                Tilstand.Uberegnet,
                Tilstand.UberegnetAnnullering,
                Tilstand.UberegnetOmgjøring,
                Tilstand.UberegnetRevurdering,
                Tilstand.VedtakFattet,
                Tilstand.VedtakIverksatt,
                -> error("Forventer ikke å få utbetalingsavgjørelse i tilstand $tilstand")
            }
        }

        internal fun vedtakAvvist(
            behandlingEventBus: BehandlingEventBus,
            yrkesaktivitet: Yrkesaktivitet,
            utbetalingsavgjørelse: Behandlingsavgjørelse,
            aktivitetslogg: IAktivitetslogg,
        ): Boolean {
            gjeldende.utbetaling?.ikkeGodkjent(behandlingEventBus, aktivitetslogg, utbetalingsavgjørelse.vurdering)
            when (tilstand) {
                Tilstand.Beregnet,
                Tilstand.BeregnetOmgjøring,
                -> {
                    tilstand.vedtakAvvist(this@Behandling, behandlingEventBus, yrkesaktivitet, utbetalingsavgjørelse, aktivitetslogg)
                    return true
                }

                Tilstand.BeregnetRevurdering -> {
                    aktivitetslogg.varsel(RV_UT_24)
                    tilstand.vedtakAvvist(this@Behandling, behandlingEventBus, yrkesaktivitet, utbetalingsavgjørelse, aktivitetslogg)
                    return false
                }

                Tilstand.AnnullertPeriode,
                Tilstand.AvsluttetUtenVedtak,
                Tilstand.OverførtAnnullering,
                Tilstand.RevurdertVedtakAvvist,
                Tilstand.TilInfotrygd,
                Tilstand.Uberegnet,
                Tilstand.UberegnetAnnullering,
                Tilstand.UberegnetOmgjøring,
                Tilstand.UberegnetRevurdering,
                Tilstand.VedtakFattet,
                Tilstand.VedtakIverksatt,
                -> error("Forventer ikke å få utbetalingsavgjørelse i tilstand $tilstand")
            }
        }

        internal fun avsluttUtenVedtak(
            behandlingEventBus: BehandlingEventBus,
            yrkesaktivitet: Yrkesaktivitet,
            utbetalingstidslinje: Utbetalingstidslinje,
            inntekterForBeregning: Map<Inntektskilde, Beløpstidslinje>,
        ) {
            tilstand.avsluttUtenVedtak(this, behandlingEventBus, yrkesaktivitet, utbetalingstidslinje, inntekterForBeregning)
        }

        internal fun forkastBehandling(
            eventBus: EventBus,
            behandlingEventBus: BehandlingEventBus,
            yrkesaktivitet: Yrkesaktivitet,
            behandlingkilde: Behandlingkilde,
            aktivitetslogg: IAktivitetslogg,
            automatiskBehandling: Boolean,
        ) {
            tilstand.forkastBehandling(
                this,
                eventBus,
                behandlingEventBus,
                yrkesaktivitet,
                behandlingkilde,
                aktivitetslogg,
                automatiskBehandling,
            )
        }

        private fun tilstand(nyTilstand: Tilstand) {
            tilstand.leaving(this)
            tilstand = nyTilstand
            tilstand.entering(this)
        }

        fun forkastBeregning(
            behandlingEventBus: BehandlingEventBus,
            aktivitetslogg: IAktivitetslogg,
        ) {
            tilstand.utenBeregning(this, behandlingEventBus, aktivitetslogg)
        }

        fun utbetaling() = gjeldende.utbetaling

        fun utbetaling(
            beregning: BeregnetBehandling,
            yrkesaktivitet: Behandlingsporing.Yrkesaktivitet,
        ) = tilstand.beregning(this, beregning, yrkesaktivitet)

        internal fun håndterAnnullering(
            behandlingEventBus: BehandlingEventBus,
            aktivitetslogg: IAktivitetslogg,
        ): Behandling? = this.tilstand.håndterAnnullering(this, behandlingEventBus, aktivitetslogg)

        internal fun leggTilAnnullering(
            behandlingEventBus: BehandlingEventBus,
            annullering: Utbetaling,
            vurdering: Utbetaling.Vurdering,
            forrigeVedtak: Behandling,
            aktivitetslogg: IAktivitetslogg,
        ) {
            tilstand.leggTilAnnullering(
                this,
                behandlingEventBus,
                annullering,
                vurdering,
                forrigeVedtak.gjeldende.grunnlagsdata!!,
                aktivitetslogg,
            )
        }

        fun dokumentHåndtert(dokumentsporing: Dokumentsporing) = dokumentsporing in this.dokumentsporing

        private fun medBeregning(
            nesteTilstand: Tilstand,
            beregning: BeregnetBehandling,
            yrkesaktivitet: Behandlingsporing.Yrkesaktivitet,
        ) {
            nyEndring(
                endring =
                    gjeldende.kopierMedBeregning(
                        beregning = beregning,
                        dagerNavOvertarAnsvar =
                            if (yrkesaktivitet == Behandlingsporing.Yrkesaktivitet.Selvstendig) {
                                beregnDagerNavOvertarAnsvarForSelvstendig(beregning.forsikringsvurderingResultat)
                            } else {
                                gjeldende.dagerNavOvertarAnsvar
                            },
                        faktaavklartInntekt =
                            if (yrkesaktivitet is Arbeidstaker) {
                                beregning.grunnlagsdata.inntektsgrunnlag.arbeidsgiverInntektsopplysninger
                                    .firstOrNull { it.orgnummer == yrkesaktivitet.organisasjonsnummer }
                                    ?.faktaavklartInntekt
                                    ?.takeIf { it.inntektsopplysningskilde is Arbeidstakerinntektskilde.Arbeidsgiver }
                            } else {
                                null
                            } ?: gjeldende.faktaavklartInntekt,
                    ),
                nesteTilstand = nesteTilstand,
            )
        }

        fun beregnDagerNavOvertarAnsvarForSelvstendig(forsikringsvurderingResultat: ForsikringsvurderingResultat?): List<Periode> =
            if (forsikringsvurderingResultat?.dekning?.iVentetid == true) {
                dagerUtenNavAnsvar.dager.flatMap { periode ->
                    periode
                        .filterNot { dato ->
                            gjeldende.sykdomstidslinje[dato] is Dag.MeldingTilNavDag ||
                                gjeldende.sykdomstidslinje[dato] is Dag.MeldingTilNavHelgedag
                        }.grupperSammenhengendePerioder()
                        .mapNotNull { filteredPeriode ->
                            if (forsikringsvurderingResultat.opphørsdato == null) {
                                filteredPeriode
                            } else {
                                filteredPeriode.beholdDagerTil(forsikringsvurderingResultat.opphørsdato)
                            }
                        }
                }
            } else {
                emptyList()
            }

        private fun utenBeregning(
            behandlingEventBus: BehandlingEventBus,
            aktivitetslogg: IAktivitetslogg,
            nesteTilstand: Tilstand,
        ) {
            gjeldende.utbetaling!!.forkast(behandlingEventBus, aktivitetslogg)
            nyEndring(gjeldende.kopierUtenBeregning(), nesteTilstand)
        }

        private fun nyEndring(
            endring: Endring?,
            nesteTilstand: Tilstand = this.tilstand,
        ) {
            if (endring == null) return
            check(endringer.none { it.id == endring.id }) { "Endringer må ha unik ID" }
            check(endringer.none { it.tidsstempel == endring.tidsstempel }) { "Endringer må ha unik tidsstempel" }
            check(endringer.none { it.tidsstempel > endring.tidsstempel }) { "Endringer må ha nyere tidsstempel" }
            check(endring.beregningId == gjeldende.beregningId) {
                "Den nye endringen har annen beregningId enn forrige, som ikke burde skje på utsiden av inneværende funksjon"
            }

            // det skal være ny beregningId når vi går fra Beregnet til en Uberegnet tilstand
            if (this.tilstand.erBeregnet() && !nesteTilstand.erBeregnet()) {
                endringer.add(endring.copy(beregningId = nyUuidv7()))
            } else {
                endringer.add(endring)
            }

            if (tilstand::class == nesteTilstand::class) return
            tilstand(nesteTilstand)
        }

        private fun Tilstand.erBeregnet() =
            when (this) {
                Tilstand.Beregnet,
                Tilstand.BeregnetOmgjøring,
                Tilstand.BeregnetRevurdering,
                -> true

                Tilstand.Uberegnet,
                Tilstand.UberegnetAnnullering,
                Tilstand.UberegnetOmgjøring,
                Tilstand.UberegnetRevurdering,
                -> false

                Tilstand.AnnullertPeriode,
                Tilstand.AvsluttetUtenVedtak,
                Tilstand.OverførtAnnullering,
                Tilstand.RevurdertVedtakAvvist,
                Tilstand.TilInfotrygd,
                Tilstand.VedtakIverksatt,
                Tilstand.VedtakFattet,
                -> error("Forventer ikke å legge til en endring, når vi går hverken inn eller ut av ${this::class.simpleName})")
            }

        fun oppdaterSkjæringstidspunkt(
            beregnetSkjæringstidspunkter: Skjæringstidspunkter,
            beregnetPerioderUtenNavAnsvar: List<PeriodeUtenNavAnsvar>,
        ) {
            tilstand.oppdaterSkjæringstidspunkt(this, beregnetSkjæringstidspunkter, beregnetPerioderUtenNavAnsvar)
        }

        private fun oppdaterMedNyttSkjæringstidspunkt(
            beregnetSkjæringstidspunkter: Skjæringstidspunkter,
            beregnetPerioderUtenNavAnsvar: List<PeriodeUtenNavAnsvar>,
        ) {
            val endring = gjeldende.kopierMedNyttSkjæringstidspunkt(beregnetSkjæringstidspunkter, beregnetPerioderUtenNavAnsvar) ?: return
            nyEndring(endring)
        }

        internal fun nyAnnulleringBehandling(
            yrkesaktivitet: Yrkesaktivitet,
            behandlingkilde: Behandlingkilde,
        ): Behandling = nyBehandling(yrkesaktivitet, behandlingkilde, Tilstand.UberegnetAnnullering)

        internal fun nyForkastetBehandling(
            yrkesaktivitet: Yrkesaktivitet,
            behandlingkilde: Behandlingkilde,
        ): Behandling = nyBehandling(yrkesaktivitet, behandlingkilde, Tilstand.TilInfotrygd, LocalDateTime.now())

        internal fun nyBehandling(
            yrkesaktivitet: Yrkesaktivitet,
            behandlingkilde: Behandlingkilde,
        ): Behandling {
            val starttilstand =
                when (tilstand) {
                    Tilstand.AvsluttetUtenVedtak -> Tilstand.UberegnetOmgjøring
                    Tilstand.VedtakFattet,
                    Tilstand.VedtakIverksatt,
                    Tilstand.RevurdertVedtakAvvist,
                    -> Tilstand.UberegnetRevurdering

                    Tilstand.AnnullertPeriode,
                    Tilstand.Beregnet,
                    Tilstand.BeregnetOmgjøring,
                    Tilstand.BeregnetRevurdering,
                    Tilstand.OverførtAnnullering,
                    Tilstand.TilInfotrygd,
                    Tilstand.Uberegnet,
                    Tilstand.UberegnetAnnullering,
                    Tilstand.UberegnetOmgjøring,
                    Tilstand.UberegnetRevurdering,
                    -> error("Forventer ikke ny behandling fra tilstand $tilstand")
                }
            return nyBehandling(yrkesaktivitet, behandlingkilde, starttilstand)
        }

        private fun nyBehandling(
            yrkesaktivitet: Yrkesaktivitet,
            behandlingkilde: Behandlingkilde,
            starttilstand: Tilstand,
            avsluttet: LocalDateTime? = null,
        ): Behandling {
            yrkesaktivitet.låsOpp(periode)
            return Behandling(
                tilstand = starttilstand,
                endringer = listOf(gjeldende.kopierUtenBeregning()),
                avsluttet = avsluttet,
                kilde = behandlingkilde,
            )
        }

        fun håndterUtbetalinghendelse(
            behandlingEventBus: BehandlingEventBus,
            hendelse: UtbetalingHendelse,
            aktivitetslogg: IAktivitetslogg,
        ) {
            tilstand.håndterUtbetalinghendelse(this, behandlingEventBus, hendelse, aktivitetslogg)
        }

        fun kanForkastes(andreBehandlinger: List<Behandling>): Boolean =
            kanForkastesBasertPåTilstand {
                kanForkastingAvKortPeriodeTillates(andreBehandlinger)
            }

        private fun kanForkastesBasertPåTilstand(hvisAUU: () -> Boolean = { true }): Boolean =
            when (tilstand) {
                Tilstand.TilInfotrygd,
                Tilstand.AnnullertPeriode,
                Tilstand.Beregnet,
                Tilstand.Uberegnet,
                -> true

                Tilstand.RevurdertVedtakAvvist,
                Tilstand.BeregnetRevurdering,
                Tilstand.VedtakFattet,
                Tilstand.VedtakIverksatt,
                Tilstand.UberegnetRevurdering,
                Tilstand.OverførtAnnullering,
                Tilstand.UberegnetAnnullering,
                -> false

                Tilstand.AvsluttetUtenVedtak,
                Tilstand.BeregnetOmgjøring,
                Tilstand.UberegnetOmgjøring,
                -> hvisAUU()
            }

        fun harFlereSkjæringstidspunkt(): Boolean {
            if (skjæringstidspunkter.size <= 1) return false // ett eller færre skjæringstidspunkter er ok

            val dagenFørSisteSkjæringstidspunkt = skjæringstidspunkter.max().forrigeDag

            // Første dag vi potensielt skal utbetale er den første dagen Nav overtar ansvar,
            // .. eller første arbeidsdag etter AGP/Ventetid
            val førstePotensielleUtbetalingsdag =
                listOfNotNull(
                    dagerNavOvertarAnsvar.flatten().filterNot { it.erHelg() }.minOrNull(),
                    dagerUtenNavAnsvar.dager
                        .flatten()
                        .maxOrNull()
                        ?.førsteArbeidsdagEtter,
                ).minOrNull() ?: return false

            return sykdomstidslinje
                .fremTilOgMed(dagenFørSisteSkjæringstidspunkt) // Ser kun på dager i denne behandlingen frem til og med dagen før siste skjæringstidspunkt
                .fraOgMed(førstePotensielleUtbetalingsdag) // .. og kun fra og med første potensielle utbetalingsdag
                .any {
                    it is Sykedag || (it is Dag.SykUtenforEØS && !it.erHelg())
                } // .. sitter vi nå igjen med noen sykedager så bør det flagges til saksbehandler
        }

        private fun behandlingLukket(
            behandlingEventBus: BehandlingEventBus,
            yrkesaktivitet: Yrkesaktivitet,
        ) {
            yrkesaktivitet.lås(periode)
            behandlingEventBus.behandlingLukket(id)
        }

        internal fun byggUtkastTilVedtak(builder: UtkastTilVedtakBuilder): UtkastTilVedtakBuilder {
            builder
                .behandlingId(id)
                .apply { vedtakFattet?.also { vedtakFattet(it) } }
            gjeldende.byggUtkastTilVedtak(builder)
            return builder
        }

        // hvorvidt en AUU- (eller har vært-auu)-periode kan forkastes
        private fun kanForkastingAvKortPeriodeTillates(andreBehandlinger: List<Behandling>): Boolean {
            val overlappendeBehandlinger = andreBehandlinger.filter { it.dagerUtenNavAnsvar.dager.any { it.overlapperMed(this.periode) } }
            return overlappendeBehandlinger.all { it.kanForkastesBasertPåTilstand() }
        }

        internal fun validerFerdigBehandlet(
            meldingsreferanseId: MeldingsreferanseId,
            aktivitetslogg: IAktivitetslogg,
        ) = tilstand.validerFerdigBehandlet(this, meldingsreferanseId, aktivitetslogg)

        internal fun validerIkkeFerdigBehandlet(
            meldingsreferanseId: MeldingsreferanseId,
            aktivitetslogg: IAktivitetslogg,
        ) = tilstand.validerIkkeFerdigBehandlet(this, meldingsreferanseId, aktivitetslogg)

        private fun valideringFeilet(
            meldingsreferanseId: MeldingsreferanseId,
            aktivitetslogg: IAktivitetslogg,
            feil: String,
        ) {
            // Om de er hendelsen vi håndterer nå som har skapt situasjonen feiler vi fremfor å gå videre.
            if (kilde.meldingsreferanseId == meldingsreferanseId) {
                error(feil)
            } // Om det er krøll fra tidligere logger vi bare
            else {
                aktivitetslogg.info("Eksisterende ugyldig behandling på en ferdig behandlet vedtaksperiode: $feil")
            }
        }

        internal companion object {
            val List<Behandling>.sykmeldingsperiode get() = first().periode
            val List<Behandling>.dokumentsporing get() =
                map { it.dokumentsporing }.takeUnless { it.isEmpty() }?.reduce(Set<Dokumentsporing>::plus)
                    ?: emptySet()

            fun initiellBehandling(
                sykdomstidslinje: Sykdomstidslinje,
                egenmeldingsdager: List<Periode>,
                faktaavklartInntekt: SelvstendigFaktaavklartInntekt?,
                dokumentsporing: Dokumentsporing,
                sykmeldingsperiode: Periode,
                behandlingkilde: Behandlingkilde,
            ) = Behandling(
                tilstand = Tilstand.Uberegnet,
                endringer =
                    listOf(
                        Endring(
                            id = UUID.randomUUID(),
                            tidsstempel = LocalDateTime.now(),
                            grunnlagsdata = null,
                            utbetaling = null,
                            dokumentsporing = dokumentsporing,
                            sykdomstidslinje = sykdomstidslinje,
                            sykmeldingsperiode = sykmeldingsperiode,
                            utbetalingstidslinje = Utbetalingstidslinje(),
                            refusjonstidslinje = Beløpstidslinje(),
                            periode = checkNotNull(sykdomstidslinje.periode()) { "kan ikke opprette behandling på tom sykdomstidslinje" },
                            skjæringstidspunkt = IKKE_FASTSATT_SKJÆRINGSTIDSPUNKT,
                            skjæringstidspunkter = emptyList(),
                            dagerUtenNavAnsvar = DagerUtenNavAnsvaravklaring(false, emptyList()),
                            egenmeldingsdager = egenmeldingsdager,
                            dagerNavOvertarAnsvar = emptyList(),
                            avslagstidslinje = Avslagstidslinje(),
                            maksdatoresultat = Maksdatoresultat.IkkeVurdert,
                            inntektjusteringer = emptyMap(),
                            faktaavklartInntekt = faktaavklartInntekt,
                            korrigertInntekt = null,
                            beregningId = nyUuidv7(),
                            graderteAndreYtelserId = null,
                            grunnlagForLøpendeVilkårId = null,
                            vurderingerAvLøpendeVilkår = VurderingerAvLøpendeVilkår(),
                        ),
                    ),
                avsluttet = null,
                kilde = behandlingkilde,
            )

            internal fun List<Behandling>.vurderbarArbeidstakerFaktaavklartInntekt(
                skjæringstidspunkt: LocalDate,
                periode: Periode,
                dagerUtenNavAnsvar: DagerUtenNavAnsvaravklaring,
                faktaavklartInntekt: ArbeidstakerFaktaavklartInntekt,
                skalFattesVedtakPåPerioden: Boolean,
            ): VurderbarArbeidstakerFaktaavklartInntekt {
                val førsteEndringMedInntekten =
                    firstNotNullOf { behandling ->
                        behandling.endringer.firstOrNull { endring ->
                            endring.faktaavklartInntekt ==
                                faktaavklartInntekt
                        }
                    }

                return VurderbarArbeidstakerFaktaavklartInntekt(
                    faktaavklartInntekt = faktaavklartInntekt,
                    skjæringstidspunkt = skjæringstidspunkt,
                    tidligereSkjæringstidspunkt = førsteEndringMedInntekten.skjæringstidspunkt,
                    periode = periode,
                    endretArbeidsgiverperiode = !dagerUtenNavAnsvar.samme(førsteEndringMedInntekten.dagerUtenNavAnsvar),
                    skalFattesVedtakPåPerioden = skalFattesVedtakPåPerioden,
                )
            }

            private fun List<Behandling>.gjeldendeEndring() = this.last().gjeldende

            private fun List<Behandling>.forrigeEndringMed(predikat: (endring: Endring) -> Boolean) =
                this.asReversed().firstNotNullOfOrNull { behandling ->
                    behandling.endringer.asReversed().firstNotNullOfOrNull { endring ->
                        endring.takeIf { predikat(it) }
                    }
                }

            internal fun List<Behandling>.grunnbeløpsregulert(): Boolean {
                val gjeldende = gjeldendeEndring().takeIf { it.grunnlagsdata != null } ?: return false
                val forrige =
                    forrigeEndringMed { it.tidsstempel < gjeldende.tidsstempel && it.grunnlagsdata != null && it.utbetaling != null }
                        ?: return false
                if (forrige.skjæringstidspunkt != gjeldende.skjæringstidspunkt) return false
                return listOf(forrige.grunnlagsdata!!, gjeldende.grunnlagsdata!!).harUlikeGrunnbeløp()
            }

            internal fun Map<UUID, Pair<Yrkesaktivitet, Behandling>>.berik(builder: UtkastTilVedtakBuilder) =
                forEach { (vedtaksperiodeId, yrkesaktivitetOgBehandling) ->
                    val yrkesaktivitet = yrkesaktivitetOgBehandling.first.yrkesaktivitetstype
                    val behandling = yrkesaktivitetOgBehandling.second
                    builder.relevantPeriode(
                        vedtaksperiodeId,
                        behandling.id,
                        behandling.skjæringstidspunkt,
                        behandling.periode,
                        yrkesaktivitet,
                    )
                }

            internal fun gjenopprett(
                dto: BehandlingInnDto,
                grunnlagsdata: Map<UUID, VilkårsgrunnlagElement>,
                utbetalinger: Map<UUID, Utbetaling>,
            ): Behandling =
                Behandling(
                    id = dto.id,
                    tilstand =
                        when (dto.tilstand) {
                            BehandlingtilstandDto.ANNULLERT_PERIODE -> Tilstand.AnnullertPeriode
                            BehandlingtilstandDto.AVSLUTTET_UTEN_VEDTAK -> Tilstand.AvsluttetUtenVedtak
                            BehandlingtilstandDto.BEREGNET -> Tilstand.Beregnet
                            BehandlingtilstandDto.BEREGNET_OMGJØRING -> Tilstand.BeregnetOmgjøring
                            BehandlingtilstandDto.BEREGNET_REVURDERING -> Tilstand.BeregnetRevurdering
                            BehandlingtilstandDto.REVURDERT_VEDTAK_AVVIST -> Tilstand.RevurdertVedtakAvvist
                            BehandlingtilstandDto.TIL_INFOTRYGD -> Tilstand.TilInfotrygd
                            BehandlingtilstandDto.UBEREGNET -> Tilstand.Uberegnet
                            BehandlingtilstandDto.UBEREGNET_OMGJØRING -> Tilstand.UberegnetOmgjøring
                            BehandlingtilstandDto.UBEREGNET_REVURDERING -> Tilstand.UberegnetRevurdering
                            BehandlingtilstandDto.VEDTAK_FATTET -> Tilstand.VedtakFattet
                            BehandlingtilstandDto.VEDTAK_IVERKSATT -> Tilstand.VedtakIverksatt
                            BehandlingtilstandDto.UBEREGNET_ANNULLERING -> Tilstand.UberegnetAnnullering
                            BehandlingtilstandDto.OVERFØRT_ANNULLERING -> Tilstand.OverførtAnnullering
                        },
                    endringer = dto.endringer.map { Endring.gjenopprett(it, grunnlagsdata, utbetalinger) }.toMutableList(),
                    vedtakFattet = dto.vedtakFattet,
                    avsluttet = dto.avsluttet,
                    kilde = Behandlingkilde.gjenopprett(dto.kilde),
                )
        }

        internal sealed interface Tilstand {
            fun entering(behandling: Behandling) {}

            fun leaving(behandling: Behandling) {}

            fun forkastBehandling(
                behandling: Behandling,
                eventBus: EventBus,
                behandlingEventBus: BehandlingEventBus,
                yrkesaktivitet: Yrkesaktivitet,
                behandlingkilde: Behandlingkilde,
                aktivitetslogg: IAktivitetslogg,
                automatiskBehandling: Boolean,
            ) {
                error("Kan ikke forkaste i tilstand ${this.javaClass.simpleName}")
            }

            fun oppdaterSkjæringstidspunkt(
                behandling: Behandling,
                beregnetSkjæringstidspunkter: Skjæringstidspunkter,
                beregnetPerioderUtenNavAnsvar: List<PeriodeUtenNavAnsvar>,
            ) {}

            fun håndterAnnullering(
                behandling: Behandling,
                behandlingEventBus: BehandlingEventBus,
                aktivitetslogg: IAktivitetslogg,
            ): Behandling? {
                error("Har ikke implementert håndtering av annullering i $this")
            }

            fun leggTilAnnullering(
                behandling: Behandling,
                behandlingEventBus: BehandlingEventBus,
                annullering: Utbetaling,
                vurdering: Utbetaling.Vurdering,
                grunnlagsdata: KomplettVilkårsgrunnlag,
                aktivitetslogg: IAktivitetslogg,
            ) {
                error("Kan ikke legge til annullering i $this")
            }

            fun vedtakAvvist(
                behandling: Behandling,
                behandlingEventBus: BehandlingEventBus,
                yrkesaktivitet: Yrkesaktivitet,
                utbetalingsavgjørelse: Behandlingsavgjørelse,
                aktivitetslogg: IAktivitetslogg,
            ) {
                error("Kan ikke avvise vedtak for behandling i $this")
            }

            fun vedtakFattet(
                behandling: Behandling,
                behandlingEventBus: BehandlingEventBus,
                yrkesaktivitet: Yrkesaktivitet,
                utbetalingsavgjørelse: Behandlingsavgjørelse,
                aktivitetslogg: IAktivitetslogg,
            ) {
                error("Kan ikke fatte vedtak for behandling i $this")
            }

            fun avsluttUtenVedtak(
                behandling: Behandling,
                behandlingEventBus: BehandlingEventBus,
                yrkesaktivitet: Yrkesaktivitet,
                utbetalingstidslinje: Utbetalingstidslinje,
                inntekterForBeregning: Map<Inntektskilde, Beløpstidslinje>,
            ) {
                error("Kan ikke avslutte uten vedtak for behandling i $this")
            }

            fun utenBeregning(
                behandling: Behandling,
                behandlingEventBus: BehandlingEventBus,
                aktivitetslogg: IAktivitetslogg,
            ) {
                error("Støtter ikke å forkaste utbetaling utbetaling i $this")
            }

            fun beregning(
                behandling: Behandling,
                beregning: BeregnetBehandling,
                yrkesaktivitet: Behandlingsporing.Yrkesaktivitet,
            ) {
                error("Støtter ikke å beregne behandlingen i $this")
            }

            fun håndterUtbetalinghendelse(
                behandling: Behandling,
                behandlingEventBus: BehandlingEventBus,
                hendelse: UtbetalingHendelse,
                aktivitetslogg: IAktivitetslogg,
            ) {
                error("forventer ikke å håndtere utbetalinghendelse i tilstand ${this.javaClass.simpleName}")
            }

            fun validerFerdigBehandlet(
                behandling: Behandling,
                meldingsreferanseId: MeldingsreferanseId,
                aktivitetslogg: IAktivitetslogg,
            ) {
                behandling.valideringFeilet(
                    meldingsreferanseId,
                    aktivitetslogg,
                    "Behandling ${behandling.id} burde vært ferdig behandlet, men står i tilstand ${behandling.tilstand::class.simpleName}",
                )
            }

            fun validerIkkeFerdigBehandlet(
                behandling: Behandling,
                meldingsreferanseId: MeldingsreferanseId,
                aktivitetslogg: IAktivitetslogg,
            ) {
                if (behandling.avsluttet == null) return
                behandling.valideringFeilet(
                    meldingsreferanseId,
                    aktivitetslogg,
                    "Behandling ${behandling.id} burde ikke ha avsluttet tidspunkt, fordi den ikke er ferdig behandlet",
                )
            }

            data object Uberegnet : Tilstand {
                override fun entering(behandling: Behandling) {
                    check(behandling.utbetaling() == null) { "skal ikke ha utbetaling og være uberegnet samtidig" }
                }

                override fun forkastBehandling(
                    behandling: Behandling,
                    eventBus: EventBus,
                    behandlingEventBus: BehandlingEventBus,
                    yrkesaktivitet: Yrkesaktivitet,
                    behandlingkilde: Behandlingkilde,
                    aktivitetslogg: IAktivitetslogg,
                    automatiskBehandling: Boolean,
                ) {
                    behandling.tilstand(TilInfotrygd)
                    behandlingEventBus.behandlingForkastet(behandling.id, automatiskBehandling)
                }

                override fun oppdaterSkjæringstidspunkt(
                    behandling: Behandling,
                    beregnetSkjæringstidspunkter: Skjæringstidspunkter,
                    beregnetPerioderUtenNavAnsvar: List<PeriodeUtenNavAnsvar>,
                ) {
                    behandling.oppdaterMedNyttSkjæringstidspunkt(beregnetSkjæringstidspunkter, beregnetPerioderUtenNavAnsvar)
                }

                override fun utenBeregning(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    aktivitetslogg: IAktivitetslogg,
                ) {}

                override fun beregning(
                    behandling: Behandling,
                    beregning: BeregnetBehandling,
                    yrkesaktivitet: Behandlingsporing.Yrkesaktivitet,
                ) {
                    behandling.medBeregning(Beregnet, beregning, yrkesaktivitet)
                }

                override fun avsluttUtenVedtak(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    yrkesaktivitet: Yrkesaktivitet,
                    utbetalingstidslinje: Utbetalingstidslinje,
                    inntekterForBeregning: Map<Inntektskilde, Beløpstidslinje>,
                ) {
                    behandling.behandlingLukket(behandlingEventBus, yrkesaktivitet)
                    behandling.nyEndring(
                        behandling.gjeldende.kopierMedUtbetalingstidslinje(utbetalingstidslinje, inntekterForBeregning),
                        AvsluttetUtenVedtak,
                    )
                }
            }

            data object UberegnetOmgjøring : Tilstand by (Uberegnet) {
                override fun beregning(
                    behandling: Behandling,
                    beregning: BeregnetBehandling,
                    yrkesaktivitet: Behandlingsporing.Yrkesaktivitet,
                ) {
                    behandling.medBeregning(BeregnetOmgjøring, beregning, yrkesaktivitet)
                }
            }

            data object UberegnetRevurdering : Tilstand by (Uberegnet) {
                override fun forkastBehandling(
                    behandling: Behandling,
                    eventBus: EventBus,
                    behandlingEventBus: BehandlingEventBus,
                    yrkesaktivitet: Yrkesaktivitet,
                    behandlingkilde: Behandlingkilde,
                    aktivitetslogg: IAktivitetslogg,
                    automatiskBehandling: Boolean,
                ) {
                    error("Kan ikke forkaste i tilstand ${this.javaClass.simpleName}")
                }

                override fun beregning(
                    behandling: Behandling,
                    beregning: BeregnetBehandling,
                    yrkesaktivitet: Behandlingsporing.Yrkesaktivitet,
                ) {
                    behandling.medBeregning(BeregnetRevurdering, beregning, yrkesaktivitet)
                }

                override fun håndterAnnullering(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    aktivitetslogg: IAktivitetslogg,
                ): Behandling? {
                    behandling.nyEndring(behandling.gjeldende.kopierUtenBeregning(), UberegnetAnnullering)
                    return null
                }
            }

            data object Beregnet : Tilstand {
                override fun entering(behandling: Behandling) {
                    checkNotNull(behandling.gjeldende.grunnlagsdata)
                }

                override fun forkastBehandling(
                    behandling: Behandling,
                    eventBus: EventBus,
                    behandlingEventBus: BehandlingEventBus,
                    yrkesaktivitet: Yrkesaktivitet,
                    behandlingkilde: Behandlingkilde,
                    aktivitetslogg: IAktivitetslogg,
                    automatiskBehandling: Boolean,
                ) {
                    behandling.gjeldende.forkastUtbetaling(behandlingEventBus, aktivitetslogg)
                    behandling.tilstand(TilInfotrygd)
                    behandlingEventBus.behandlingForkastet(behandling.id, automatiskBehandling)
                }

                override fun oppdaterSkjæringstidspunkt(
                    behandling: Behandling,
                    beregnetSkjæringstidspunkter: Skjæringstidspunkter,
                    beregnetPerioderUtenNavAnsvar: List<PeriodeUtenNavAnsvar>,
                ) {
                    behandling.oppdaterMedNyttSkjæringstidspunkt(beregnetSkjæringstidspunkter, beregnetPerioderUtenNavAnsvar)
                }

                override fun utenBeregning(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    aktivitetslogg: IAktivitetslogg,
                ) {
                    behandling.utenBeregning(behandlingEventBus, aktivitetslogg, Uberegnet)
                }

                override fun vedtakAvvist(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    yrkesaktivitet: Yrkesaktivitet,
                    utbetalingsavgjørelse: Behandlingsavgjørelse,
                    aktivitetslogg: IAktivitetslogg,
                ) {
                    // perioden kommer til å bli kastet til infotrygd, gjør ikke tilstandsendring her
                }

                override fun vedtakFattet(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    yrkesaktivitet: Yrkesaktivitet,
                    utbetalingsavgjørelse: Behandlingsavgjørelse,
                    aktivitetslogg: IAktivitetslogg,
                ) {
                    val utbetaling = checkNotNull(behandling.gjeldende.utbetaling) { "forventer en utbetaling her" }
                    utbetaling.godkjent(behandlingEventBus, aktivitetslogg, utbetalingsavgjørelse.vurdering)
                    behandling.vedtakFattet = utbetalingsavgjørelse.avgjørelsestidspunkt
                    behandling.behandlingLukket(behandlingEventBus, yrkesaktivitet)

                    // todo: bare endre tilstand til VedtakFattet
                    // tilstanden VedtakIverksatt burde være signal fra Vedtaksperiode
                    if (utbetaling.harOppdragMedUtbetalinger()) {
                        behandling.tilstand(VedtakFattet)
                    } else {
                        behandling.tilstand(VedtakIverksatt)

                        val builder = UtbetalingsdagerBuilder(behandling.sykdomstidslinje)
                        val saksbehandler = utbetalingsavgjørelse.saksbehandler()
                        behandlingEventBus.utbetalingUtenUtbetaling(
                            id = utbetaling.id,
                            korrelasjonsId = utbetaling.korrelasjonsId,
                            type = utbetaling.type,
                            periode = behandling.periode,
                            maksdato = behandling.maksdato.maksdato,
                            forbrukteSykedager = behandling.maksdato.antallForbrukteDager,
                            gjenståendeSykedager = behandling.maksdato.gjenståendeDager,
                            stønadsdager = utbetaling.stønadsdager,
                            personOppdrag = utbetaling.personOppdrag,
                            ident = saksbehandler.ident,
                            arbeidsgiverOppdrag = utbetaling.arbeidsgiverOppdrag,
                            tidspunkt = behandling.vedtakFattet!!,
                            automatiskBehandling = utbetalingsavgjørelse.automatisert,
                            utbetalingstidslinje = builder.result(behandling.utbetalingstidslinje),
                            epost = saksbehandler.epost,
                        )
                    }
                }
            }

            data object BeregnetOmgjøring : Tilstand by (Beregnet) {
                override fun utenBeregning(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    aktivitetslogg: IAktivitetslogg,
                ) {
                    behandling.utenBeregning(behandlingEventBus, aktivitetslogg, UberegnetOmgjøring)
                }
            }

            data object BeregnetRevurdering : Tilstand by (Beregnet) {
                override fun forkastBehandling(
                    behandling: Behandling,
                    eventBus: EventBus,
                    behandlingEventBus: BehandlingEventBus,
                    yrkesaktivitet: Yrkesaktivitet,
                    behandlingkilde: Behandlingkilde,
                    aktivitetslogg: IAktivitetslogg,
                    automatiskBehandling: Boolean,
                ) {
                    error("Kan ikke forkaste i tilstand ${this.javaClass.simpleName}")
                }

                override fun utenBeregning(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    aktivitetslogg: IAktivitetslogg,
                ) {
                    behandling.utenBeregning(behandlingEventBus, aktivitetslogg, UberegnetRevurdering)
                }

                override fun vedtakAvvist(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    yrkesaktivitet: Yrkesaktivitet,
                    utbetalingsavgjørelse: Behandlingsavgjørelse,
                    aktivitetslogg: IAktivitetslogg,
                ) {
                    behandling.behandlingLukket(behandlingEventBus, yrkesaktivitet)
                    behandling.tilstand(RevurdertVedtakAvvist)
                }

                override fun håndterAnnullering(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    aktivitetslogg: IAktivitetslogg,
                ): Behandling? {
                    behandling.gjeldende.forkastUtbetaling(behandlingEventBus, aktivitetslogg)
                    behandling.nyEndring(behandling.gjeldende.kopierUtenBeregning(), UberegnetAnnullering)
                    return null
                }
            }

            data object RevurdertVedtakAvvist : Tilstand

            data object VedtakFattet : Tilstand {
                override fun entering(behandling: Behandling) {
                    checkNotNull(behandling.gjeldende.utbetaling)
                    checkNotNull(behandling.gjeldende.grunnlagsdata)
                }

                override fun håndterUtbetalinghendelse(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    hendelse: UtbetalingHendelse,
                    aktivitetslogg: IAktivitetslogg,
                ) {
                    val utbetaling = checkNotNull(behandling.gjeldende.utbetaling) { "forventer utbetaling" }
                    check(hendelse.behandlingId == behandling.id) { "Utbetalinghendelse gjelder ikke for behandlingen" }
                    check(hendelse.utbetalingId == utbetaling.id) { "Utbetalinghendelse gjelder ikke for utbetalingen til behandlingen" }
                    utbetaling.håndterUtbetalingmodulHendelse(behandlingEventBus, hendelse, aktivitetslogg)
                    if (!utbetaling.erAvsluttet()) return
                    behandling.tilstand(VedtakIverksatt)

                    val builder = UtbetalingsdagerBuilder(behandling.sykdomstidslinje)
                    val vurdering = checkNotNull(utbetaling.vurdering) { "forventer en vurdering" }
                    behandlingEventBus.utbetalingUtbetalt(
                        id = utbetaling.id,
                        korrelasjonsId = utbetaling.korrelasjonsId,
                        type = utbetaling.type,
                        periode = behandling.periode,
                        maksdato = behandling.maksdato.maksdato,
                        forbrukteSykedager = behandling.maksdato.antallForbrukteDager,
                        gjenståendeSykedager = behandling.maksdato.gjenståendeDager,
                        stønadsdager = utbetaling.stønadsdager,
                        arbeidsgiverOppdrag = utbetaling.arbeidsgiverOppdrag,
                        personOppdrag = utbetaling.personOppdrag,
                        epost = vurdering.epost,
                        tidspunkt = behandling.vedtakFattet!!,
                        automatiskBehandling = vurdering.automatiskBehandling,
                        utbetalingstidslinje = builder.result(behandling.utbetalingstidslinje),
                        ident = vurdering.ident,
                    )
                }

                override fun utenBeregning(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    aktivitetslogg: IAktivitetslogg,
                ) {}

                override fun validerIkkeFerdigBehandlet(
                    behandling: Behandling,
                    meldingsreferanseId: MeldingsreferanseId,
                    aktivitetslogg: IAktivitetslogg,
                ) {}
            }

            data object AvsluttetUtenVedtak : Tilstand {
                override fun entering(behandling: Behandling) {
                    behandling.vedtakFattet = null // det fattes ikke vedtak i AUU
                    behandling.avsluttet = LocalDateTime.now()
                }

                override fun validerIkkeFerdigBehandlet(
                    behandling: Behandling,
                    meldingsreferanseId: MeldingsreferanseId,
                    aktivitetslogg: IAktivitetslogg,
                ) {}

                override fun validerFerdigBehandlet(
                    behandling: Behandling,
                    meldingsreferanseId: MeldingsreferanseId,
                    aktivitetslogg: IAktivitetslogg,
                ) {
                    if (behandling.avsluttet != null && behandling.vedtakFattet == null) return
                    behandling.valideringFeilet(
                        meldingsreferanseId,
                        aktivitetslogg,
                        "Behandling ${behandling.id} er ferdig behandlet i tilstand AvsluttetUtenVedtak, men med uventede tidsstempler.",
                    )
                }
            }

            data object VedtakIverksatt : Tilstand {
                override fun entering(behandling: Behandling) {
                    behandling.avsluttet = LocalDateTime.now()
                }

                override fun validerIkkeFerdigBehandlet(
                    behandling: Behandling,
                    meldingsreferanseId: MeldingsreferanseId,
                    aktivitetslogg: IAktivitetslogg,
                ) {}

                override fun validerFerdigBehandlet(
                    behandling: Behandling,
                    meldingsreferanseId: MeldingsreferanseId,
                    aktivitetslogg: IAktivitetslogg,
                ) {
                    if (behandling.avsluttet != null && behandling.vedtakFattet != null) return
                    behandling.valideringFeilet(
                        meldingsreferanseId,
                        aktivitetslogg,
                        "Behandling ${behandling.id} er ferdig behandlet i tilstand VedtakIverksatt, men med uventede tidsstempler.",
                    )
                }
            }

            data object AnnullertPeriode : Tilstand {
                override fun entering(behandling: Behandling) {
                    behandling.avsluttet = LocalDateTime.now()
                }

                override fun validerIkkeFerdigBehandlet(
                    behandling: Behandling,
                    meldingsreferanseId: MeldingsreferanseId,
                    aktivitetslogg: IAktivitetslogg,
                ) {}
            }

            data object UberegnetAnnullering : Tilstand {
                override fun leggTilAnnullering(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    annullering: Utbetaling,
                    vurdering: Utbetaling.Vurdering,
                    grunnlagsdata: KomplettVilkårsgrunnlag,
                    aktivitetslogg: IAktivitetslogg,
                ) {
                    annullering.godkjent(behandlingEventBus, aktivitetslogg, vurdering)

                    val nesteTilstand =
                        when {
                            annullering.erAvsluttet() -> AnnullertPeriode
                            else -> OverførtAnnullering
                        }

                    if (nesteTilstand is AnnullertPeriode) {
                        behandlingEventBus.behandlingForkastet(behandling.id, false)
                    }

                    behandling.nyEndring(behandling.gjeldende.kopierMedAnnullering(grunnlagsdata, annullering), nesteTilstand)
                }

                override fun utenBeregning(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    aktivitetslogg: IAktivitetslogg,
                ) {}
            }

            data object OverførtAnnullering : Tilstand {
                override fun håndterUtbetalinghendelse(
                    behandling: Behandling,
                    behandlingEventBus: BehandlingEventBus,
                    hendelse: UtbetalingHendelse,
                    aktivitetslogg: IAktivitetslogg,
                ) {
                    val utbetaling = checkNotNull(behandling.gjeldende.utbetaling) { "forventer utbetaling" }
                    check(hendelse.behandlingId == behandling.id) { "Utbetalinghendelse gjelder ikke for behandlingen" }
                    check(hendelse.utbetalingId == utbetaling.id) { "Utbetalinghendelse gjelder ikke for utbetalingen til behandlingen" }
                    utbetaling.håndterUtbetalingmodulHendelse(behandlingEventBus, hendelse, aktivitetslogg)
                    if (!utbetaling.erAvsluttet()) return
                    behandling.tilstand(AnnullertPeriode)
                    behandlingEventBus.behandlingForkastet(behandling.id, false)

                    val vurdering = checkNotNull(utbetaling.vurdering) { "forventer en vurdering" }

                    behandlingEventBus.utbetalingAnnullert(
                        id = utbetaling.id,
                        korrelasjonsId = utbetaling.korrelasjonsId,
                        periode = behandling.periode,
                        personFagsystemId = utbetaling.personOppdrag.fagsystemId,
                        godkjenttidspunkt = behandling.endringer.first().tidsstempel,
                        saksbehandlerEpost = vurdering.epost,
                        saksbehandlerIdent = vurdering.ident,
                        arbeidsgiverFagsystemId = utbetaling.arbeidsgiverOppdrag.fagsystemId,
                    )
                }
            }

            data object TilInfotrygd : Tilstand {
                override fun entering(behandling: Behandling) {
                    behandling.avsluttet = LocalDateTime.now()
                }

                override fun validerFerdigBehandlet(
                    behandling: Behandling,
                    meldingsreferanseId: MeldingsreferanseId,
                    aktivitetslogg: IAktivitetslogg,
                ) {
                    if (behandling.avsluttet != null && behandling.vedtakFattet == null) return
                    behandling.valideringFeilet(
                        meldingsreferanseId,
                        aktivitetslogg,
                        "Behandling ${behandling.id} er ferdig behandlet i tiltand TilInfotrygd, men med uventede tidsstempler.",
                    )
                }
            }
        }

        internal fun dto() =
            BehandlingUtDto(
                id = this.id,
                tilstand =
                    when (tilstand) {
                        Tilstand.AnnullertPeriode -> BehandlingtilstandDto.ANNULLERT_PERIODE
                        Tilstand.AvsluttetUtenVedtak -> BehandlingtilstandDto.AVSLUTTET_UTEN_VEDTAK
                        Tilstand.Beregnet -> BehandlingtilstandDto.BEREGNET
                        Tilstand.BeregnetOmgjøring -> BehandlingtilstandDto.BEREGNET_OMGJØRING
                        Tilstand.BeregnetRevurdering -> BehandlingtilstandDto.BEREGNET_REVURDERING
                        Tilstand.RevurdertVedtakAvvist -> BehandlingtilstandDto.REVURDERT_VEDTAK_AVVIST
                        Tilstand.TilInfotrygd -> BehandlingtilstandDto.TIL_INFOTRYGD
                        Tilstand.Uberegnet -> BehandlingtilstandDto.UBEREGNET
                        Tilstand.UberegnetOmgjøring -> BehandlingtilstandDto.UBEREGNET_OMGJØRING
                        Tilstand.UberegnetRevurdering -> BehandlingtilstandDto.UBEREGNET_REVURDERING
                        Tilstand.VedtakFattet -> BehandlingtilstandDto.VEDTAK_FATTET
                        Tilstand.VedtakIverksatt -> BehandlingtilstandDto.VEDTAK_IVERKSATT
                        Tilstand.UberegnetAnnullering -> BehandlingtilstandDto.UBEREGNET_ANNULLERING
                        Tilstand.OverførtAnnullering -> BehandlingtilstandDto.OVERFØRT_ANNULLERING
                    },
                endringer = this.endringer.map { it.dto() },
                vedtakFattet = this.vedtakFattet,
                avsluttet = this.avsluttet,
                kilde = this.kilde.dto(),
            )
    }

    internal fun dto() = BehandlingerUtDto(behandlinger = this.behandlinger.map { it.dto() })

    internal fun harSammeUtbetalingSom(annenVedtaksperiode: Vedtaksperiode): Boolean {
        val sisteVedtak = behandlinger.lastOrNull { it.erFattetVedtak() } ?: return false
        return annenVedtaksperiode.behandlinger.utbetaling?.let { sisteVedtak.utbetaling()?.hørerSammen(it) } ?: false
    }
}

internal data class BeregnetBehandling(
    val maksdatoresultat: Maksdatoresultat,
    val utbetalingstidslinje: Utbetalingstidslinje,
    val grunnlagsdata: KomplettVilkårsgrunnlag,
    val alleInntektjusteringer: Map<Inntektskilde, Beløpstidslinje>,
    val forsikringsvurderingResultat: ForsikringsvurderingResultat? = null,
    val graderteAndreYtelserId: UUID? = null,
    val avslagsdager: AvslagsdagerFraLøsning? = null,
) {
    fun lagUtbetaling(
        aktivitetslogg: IAktivitetslogg,
        periode: Periode,
        utbetalinger: List<Utbetaling>,
        mottakerRefusjon: String,
        mottakerBruker: String,
        harFattetVedtak: Boolean,
        yrkesaktivitet: Behandlingsporing.Yrkesaktivitet,
    ): Utbetaling {
        val utbetalingtype =
            if (harFattetVedtak) {
                Utbetalingtype.REVURDERING
            } else {
                Utbetalingtype.UTBETALING
            }

        val klassekodeBruker =
            when (yrkesaktivitet) {
                Behandlingsporing.Yrkesaktivitet.Arbeidsledig,
                is Behandlingsporing.Yrkesaktivitet.Arbeidstaker,
                -> Klassekode.SykepengerArbeidstakerOrdinær

                Behandlingsporing.Yrkesaktivitet.Selvstendig -> Klassekode.SelvstendigNæringsdrivendeOppgavepliktig
                Behandlingsporing.Yrkesaktivitet.Frilans -> TODO("har ikke klassekode for $yrkesaktivitet")
            }

        val utbetalingen =
            Utbetaling.lagUtbetaling(
                utbetalinger = utbetalinger,
                vedtaksperiodekladd = lagUtbetalingkladd(utbetalingstidslinje, mottakerRefusjon, mottakerBruker, klassekodeBruker),
                utbetalingstidslinje = utbetalingstidslinje,
                periode = periode,
                aktivitetslogg = aktivitetslogg,
                maksdato = maksdatoresultat.maksdato,
                forbrukteSykedager = maksdatoresultat.antallForbrukteDager,
                gjenståendeSykedager = maksdatoresultat.gjenståendeDager,
                type = utbetalingtype,
            )

        return utbetalingen
    }

    private fun lagUtbetalingkladd(
        utbetalingstidslinje: Utbetalingstidslinje,
        mottakerRefusjon: String,
        mottakerBruker: String,
        klassekodeBruker: Klassekode,
    ): Utbetalingkladd =
        UtbetalingkladdBuilder(
            tidslinje = utbetalingstidslinje,
            mottakerRefusjon = mottakerRefusjon,
            mottakerBruker = mottakerBruker,
            klassekodeBruker = klassekodeBruker,
        ).build()
}

/** Avslagstidslinjen og vurderingene per dag fra løsningen på behovet `Avslagsdager`. */
internal data class AvslagsdagerFraLøsning(
    val avslagstidslinje: Avslagstidslinje,
    val vurderinger: VurderingerAvLøpendeVilkår,
    val grunnlagForLøpendeVilkårId: GrunnlagForLøpendeVilkårId,
)
