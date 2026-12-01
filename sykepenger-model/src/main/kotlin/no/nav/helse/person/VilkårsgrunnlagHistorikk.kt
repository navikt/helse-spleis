package no.nav.helse.person

import no.nav.helse.dto.MedlemskapsvurderingDto
import no.nav.helse.dto.deserialisering.VilkårsgrunnlagInnDto
import no.nav.helse.dto.deserialisering.VilkårsgrunnlagInnslagInnDto
import no.nav.helse.dto.deserialisering.VilkårsgrunnlaghistorikkInnDto
import no.nav.helse.dto.serialisering.VilkårsgrunnlagInnslagUtDto
import no.nav.helse.dto.serialisering.VilkårsgrunnlagUtDto
import no.nav.helse.dto.serialisering.VilkårsgrunnlaghistorikkUtDto
import no.nav.helse.etterlevelse.BehandlingSubsumsjonslogg
import no.nav.helse.etterlevelse.Subsumsjonslogg
import no.nav.helse.etterlevelse.`§ 8-2 ledd 1 - selvstendig næringsdrivende`
import no.nav.helse.forrigeDag
import no.nav.helse.hendelser.*
import no.nav.helse.person.aktivitetslogg.Aktivitetskontekst
import no.nav.helse.person.aktivitetslogg.IAktivitetslogg
import no.nav.helse.person.aktivitetslogg.SpesifikkKontekst
import no.nav.helse.person.builders.UtkastTilVedtakBuilder
import no.nav.helse.person.inntekt.ArbeidstakerFaktaavklartInntekt
import no.nav.helse.person.inntekt.Inntektsgrunnlag
import no.nav.helse.person.inntekt.Inntektsgrunnlag.Companion.harUlikeGrunnbeløp
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.*

internal class VilkårsgrunnlagHistorikk private constructor(
    private val historikk: MutableList<Innslag>,
) {
    internal constructor() : this(mutableListOf())

    internal fun historikk() = historikk.toList()

    private fun sisteInnlag() = historikk.firstOrNull()

    internal fun lagre(vilkårsgrunnlag: KomplettVilkårsgrunnlag) {
        leggTil(vilkårsgrunnlag)
    }

    internal fun lagre(
        aktivitetslogg: IAktivitetslogg,
        rettighetskategorigrunnlag: Rettighetskategorigrunnlag,
    ) {
        if (vilkårsgrunnlagFor(rettighetskategorigrunnlag.skjæringstidspunkt) != null) {
            return aktivitetslogg.info(
                "Lagrer ikke rettighetskategorigrunnlag fordi skjæringstidspunktet allerede har et komplett vilkårsgrunnlag",
            )
        }
        leggTil(rettighetskategorigrunnlag)
    }

    internal fun endreRettighetskategori(
        aktivitetslogg: IAktivitetslogg,
        rettighetskategoriEndret: RettighetskategoriEndret,
    ): Boolean {
        val skjæringstidspunkt = rettighetskategoriEndret.skjæringstidspunkt
        val nyRettighetskategoriId = rettighetskategoriEndret.rettighetskategoriId
        val eksisterende =
            sisteInnlag()?.vilkårsgrunnlag?.get(skjæringstidspunkt)
                ?: return false.also { aktivitetslogg.info("Fant ikke vilkårsgrunnlag på $skjæringstidspunkt") }
        if (eksisterende is InfotrygdVilkårsgrunnlag) {
            return false.also { aktivitetslogg.info("Kan ikke endre rettighetskategori på Infotrygdvilkårsgrunnlag") }
        }
        if (eksisterende.rettighetskategoriId == nyRettighetskategoriId) {
            return false.also { aktivitetslogg.info("Rettighetskategorien er allerede lagt til grunn") }
        }
        leggTil(Rettighetskategorigrunnlag(skjæringstidspunkt, nyRettighetskategoriId))
        return true
    }

    internal fun fjernRettighetskategorigrunnlag(
        aktivitetslogg: IAktivitetslogg,
        skjæringstidspunkter: Set<LocalDate>,
    ) {
        val siste = sisteInnlag() ?: return
        val skalFjernes = skjæringstidspunkter.filter { siste.rettighetskategorigrunnlagFor(it) != null }.toSet()
        if (skalFjernes.isEmpty()) return
        aktivitetslogg.info("Fjerner minimalt vilkårsgrunnlag på $skalFjernes slik at rettighetskategorien avklares på nytt")
        historikk.add(0, Innslag(siste.vilkårsgrunnlag - skalFjernes))
    }

    private fun leggTil(vilkårsgrunnlag: VilkårsgrunnlagElement) {
        val siste = sisteInnlag()
        val nytt = Innslag(siste, vilkårsgrunnlag)
        historikk.add(0, nytt)
    }

    internal fun oppdaterHistorikk(
        aktivitetslogg: IAktivitetslogg,
        sykefraværstilfeller: Set<LocalDate>,
    ) {
        val nyttInnslag = sisteInnlag()?.oppdaterHistorikk(aktivitetslogg, sykefraværstilfeller) ?: return
        historikk.add(0, nyttInnslag)
    }

    internal fun vilkårsgrunnlagFor(skjæringstidspunkt: LocalDate) = sisteInnlag()?.vilkårsgrunnlagFor(skjæringstidspunkt)

    internal fun rettighetskategorigrunnlagFor(skjæringstidspunkt: LocalDate) =
        sisteInnlag()?.rettighetskategorigrunnlagFor(skjæringstidspunkt)

    internal class Innslag private constructor(
        internal val id: UUID,
        private val opprettet: LocalDateTime,
        internal val vilkårsgrunnlag: Map<LocalDate, VilkårsgrunnlagElement>,
    ) {
        internal constructor(
            vilkårsgrunnlag: Map<LocalDate, VilkårsgrunnlagElement>,
        ) : this(UUID.randomUUID(), LocalDateTime.now(), vilkårsgrunnlag)

        internal constructor(other: Innslag?, nyttElement: VilkårsgrunnlagElement) : this(
            (other?.vilkårsgrunnlag ?: emptyMap()) + mapOf(nyttElement.skjæringstidspunkt to nyttElement),
        )

        internal fun vilkårsgrunnlagFor(skjæringstidspunkt: LocalDate) = vilkårsgrunnlag[skjæringstidspunkt] as? KomplettVilkårsgrunnlag

        internal fun rettighetskategorigrunnlagFor(skjæringstidspunkt: LocalDate) =
            vilkårsgrunnlag[skjæringstidspunkt] as? Rettighetskategorigrunnlag

        internal fun oppdaterHistorikk(
            aktivitetslogg: IAktivitetslogg,
            sykefraværstilfeller: Set<LocalDate>,
        ): Innslag? {
            val gyldigeVilkårsgrunnlag = beholdAktiveSkjæringstidspunkter(sykefraværstilfeller)
            val diff = this.vilkårsgrunnlag.size - gyldigeVilkårsgrunnlag.size
            if (diff == 0) return null
            aktivitetslogg.info("Fjernet $diff vilkårsgrunnlagselementer")
            return Innslag(gyldigeVilkårsgrunnlag)
        }

        private fun beholdAktiveSkjæringstidspunkter(sykefraværstilfeller: Set<LocalDate>): Map<LocalDate, VilkårsgrunnlagElement> =
            vilkårsgrunnlag.filter { (dato, _) ->
                dato in
                    sykefraværstilfeller
            }

        internal companion object {
            fun gjenopprett(
                id: UUID,
                opprettet: LocalDateTime,
                elementer: Map<LocalDate, VilkårsgrunnlagElement>,
            ): Innslag = Innslag(id, opprettet, elementer.toMutableMap())

            fun gjenopprett(
                dto: VilkårsgrunnlagInnslagInnDto,
                grunnlagsdata: MutableMap<UUID, VilkårsgrunnlagElement>,
            ): Innslag =
                Innslag(
                    id = dto.id,
                    opprettet = dto.opprettet,
                    vilkårsgrunnlag =
                        dto.vilkårsgrunnlag
                            .associate {
                                it.skjæringstidspunkt to
                                    grunnlagsdata.getOrPut(it.vilkårsgrunnlagId) {
                                        VilkårsgrunnlagElement.gjenopprett(it)
                                    }
                            }.toMutableMap(),
                )
        }

        internal fun dto() =
            VilkårsgrunnlagInnslagUtDto(
                id = this.id,
                opprettet = this.opprettet,
                vilkårsgrunnlag = this.vilkårsgrunnlag.map { it.value.dto() },
            )
    }

    internal sealed class VilkårsgrunnlagElement(
        val vilkårsgrunnlagId: UUID,
        val skjæringstidspunkt: LocalDate,
        val rettighetskategoriId: UUID,
    ) : Aktivitetskontekst {
        final override fun toSpesifikkKontekst() =
            SpesifikkKontekst(
                kontekstType = "vilkårsgrunnlag",
                kontekstMap =
                    mapOf(
                        "vilkårsgrunnlagId" to vilkårsgrunnlagId.toString(),
                        "skjæringstidspunkt" to skjæringstidspunkt.toString(),
                        "vilkårsgrunnlagtype" to vilkårsgrunnlagtype(),
                    ),
            )

        protected abstract fun vilkårsgrunnlagtype(): String

        internal abstract fun dto(): VilkårsgrunnlagUtDto

        internal companion object {
            internal fun deterministiskRettighetskategoriId(vilkårsgrunnlagId: UUID): UUID =
                UUID.nameUUIDFromBytes("$vilkårsgrunnlagId:Rettighetskategori".toByteArray())

            internal fun gjenopprett(dto: VilkårsgrunnlagInnDto): VilkårsgrunnlagElement =
                when (dto) {
                    is VilkårsgrunnlagInnDto.Infotrygd -> InfotrygdVilkårsgrunnlag.gjenopprett(dto)
                    is VilkårsgrunnlagInnDto.Spleis -> Grunnlagsdata.gjenopprett(dto)
                    is VilkårsgrunnlagInnDto.Rettighetskategori -> Rettighetskategorigrunnlag.gjenopprett(dto)
                }
        }
    }

    internal class Rettighetskategorigrunnlag(
        skjæringstidspunkt: LocalDate,
        rettighetskategoriId: UUID,
        vilkårsgrunnlagId: UUID = UUID.randomUUID(),
    ) : VilkårsgrunnlagElement(vilkårsgrunnlagId, skjæringstidspunkt, rettighetskategoriId) {
        override fun vilkårsgrunnlagtype() = "Rettighetskategori"

        override fun dto() =
            VilkårsgrunnlagUtDto.Rettighetskategori(
                vilkårsgrunnlagId = vilkårsgrunnlagId,
                skjæringstidspunkt = skjæringstidspunkt,
                rettighetskategoriId = rettighetskategoriId,
            )

        internal companion object {
            fun gjenopprett(dto: VilkårsgrunnlagInnDto.Rettighetskategori) =
                Rettighetskategorigrunnlag(
                    skjæringstidspunkt = dto.skjæringstidspunkt,
                    rettighetskategoriId = dto.rettighetskategoriId,
                    vilkårsgrunnlagId = dto.vilkårsgrunnlagId,
                )
        }
    }

    internal sealed class KomplettVilkårsgrunnlag(
        vilkårsgrunnlagId: UUID,
        skjæringstidspunkt: LocalDate,
        val inntektsgrunnlag: Inntektsgrunnlag,
        val opptjeningsvurderingId: UUID,
        val medlemskapsvurderingId: UUID,
        rettighetskategoriId: UUID,
        val sykepengegrunnlagId: UUID,
    ) : VilkårsgrunnlagElement(vilkårsgrunnlagId, skjæringstidspunkt, rettighetskategoriId) {
        internal open fun valider(
            aktivitetslogg: IAktivitetslogg,
            organisasjonsnummer: String,
        ) = true

        internal fun erArbeidsgiverRelevant(organisasjonsnummer: String) = inntektsgrunnlag.erArbeidsgiverRelevant(organisasjonsnummer)

        internal fun inneholderInntekterFor(yrkesaktivitet: Yrkesaktivitet) = inntektsgrunnlag.inneholderInntekterFor(yrkesaktivitet)

        internal fun overstyrArbeidsforhold(
            hendelse: OverstyrArbeidsforhold,
            subsumsjonslogg: Subsumsjonslogg,
        ): Grunnlagsdata? {
            if (this !is Grunnlagsdata) return null
            return medOverstyrArbeidsforhold(hendelse, subsumsjonslogg)
        }

        internal fun grunnbeløpsregulering(): Grunnlagsdata? {
            val nyttInntektsgrunnlag = inntektsgrunnlag.grunnbeløpsregulering() ?: return null
            if (this !is Grunnlagsdata) return null
            return medNyttInntektsgrunnlag(nyttInntektsgrunnlag)
        }

        internal fun skjønnsmessigFastsettelse(hendelse: SkjønnsmessigFastsettelse): Grunnlagsdata? {
            if (this !is Grunnlagsdata) return null
            val nyttInntektsgrunnlag = inntektsgrunnlag.skjønnsmessigFastsettelse(hendelse)
            return medNyttInntektsgrunnlag(nyttInntektsgrunnlag)
        }

        internal fun håndterArbeidstakerFaktaavklartInntekt(
            organisasjonsnummer: String,
            førsteFraværsdag: LocalDate,
            arbeidstakerFaktaavklartInntekt: ArbeidstakerFaktaavklartInntekt,
        ): Grunnlagsdata? {
            if (this !is Grunnlagsdata) return null
            return when (
                val utfall =
                    inntektsgrunnlag.håndterArbeidstakerFaktaavklartInntekt(
                        organisasjonsnummer,
                        førsteFraværsdag,
                        arbeidstakerFaktaavklartInntekt,
                    )
            ) {
                Inntektsgrunnlag.Utfall.Uendret -> null
                is Inntektsgrunnlag.Utfall.Endret -> medNyttInntektsgrunnlag(utfall.nyttInntektsgrunnlag)
            }
        }

        internal fun skalBytteUtInntekt(
            organisasjonsnummer: String,
            førsteFraværsdag: LocalDate,
            arbeidstakerFaktaavklartInntekt: ArbeidstakerFaktaavklartInntekt,
        ): Boolean {
            if (this !is Grunnlagsdata) return false
            return inntektsgrunnlag.skalBytteUtInntekt(organisasjonsnummer, førsteFraværsdag, arbeidstakerFaktaavklartInntekt)
        }

        internal fun håndterKorrigerteInntekter(
            hendelse: OverstyrArbeidsgiveropplysninger,
        ): Pair<Grunnlagsdata, List<EndretArbeidsgiver>>? {
            if (this !is Grunnlagsdata) return null
            return when (val utfall = inntektsgrunnlag.håndterKorrigerteInntekter(hendelse)) {
                Inntektsgrunnlag.Utfall.Uendret -> null
                is Inntektsgrunnlag.Utfall.Endret -> {
                    val nyttGrunnlag = medNyttInntektsgrunnlag(utfall.nyttInntektsgrunnlag)
                    val arbeidstakerOpptjening = nyttGrunnlag.opptjening as ArbeidstakerOpptjening
                    val endredeArbeidsgivere =
                        utfall.arbeidsgivereMedEndretBeløp.map { orgnr ->
                            EndretArbeidsgiver(
                                organisasjonsnummer = orgnr,
                                startdato = arbeidstakerOpptjening.startdatoFor(orgnr),
                            )
                        }
                    nyttGrunnlag to endredeArbeidsgivere
                }
            }
        }

        internal fun håndterEndretVurdering(
            hendelse: EndretVurderingPåSkjæringstidspunkt,
            aktivitetslogg: IAktivitetslogg,
        ): Grunnlagsdata? {
            if (this !is Grunnlagsdata) return null.also { aktivitetslogg.info("Kan ikke endre på Infotrygdvilkårsgrunnlag") }
            return when (val endretVurdering = hendelse.endretVurdering) {
                is Vurdering.Forsikringsvurdering -> medEndretForsikringsvurdering(endretVurdering, aktivitetslogg)
                is Vurdering.Opptjeningsvurdering -> medEndretOpptjeningsvurdering(endretVurdering, aktivitetslogg)
                is Vurdering.Medlemskapsvurdering -> medEndretMedlemskapsvurdering(endretVurdering, aktivitetslogg)
            }
        }

        internal fun berik(builder: UtkastTilVedtakBuilder) {
            builder.vilkårsgrunnlagId(vilkårsgrunnlagId)
            builder.opptjeningsvurderingId(opptjeningsvurderingId)
            builder.medlemskapsvurderingId(medlemskapsvurderingId)
            builder.forsikringsvurderingId((this as? Grunnlagsdata)?.forsikringsvurderingId)
            inntektsgrunnlag.berik(builder)
        }

        internal companion object {
            internal fun deterministiskSykepengegrunnlagId(vilkårsgrunnlagId: UUID): UUID =
                UUID.nameUUIDFromBytes("$vilkårsgrunnlagId:Sykepengegrunnlag".toByteArray())

            internal fun skjæringstidspunktperioder(elementer: Collection<KomplettVilkårsgrunnlag>): List<Periode> {
                val skjæringstidspunkter =
                    elementer
                        .map { it.skjæringstidspunkt }
                        .sorted()
                return skjæringstidspunkter
                    .mapIndexed { index, skjæringstidspunkt ->
                        val sisteDag = skjæringstidspunkter.elementAtOrNull(index + 1)?.forrigeDag ?: LocalDate.MAX
                        skjæringstidspunkt til sisteDag
                    }
            }

            internal fun List<KomplettVilkårsgrunnlag>.harUlikeGrunnbeløp(): Boolean = map { it.inntektsgrunnlag }.harUlikeGrunnbeløp()
        }
    }

    internal class Grunnlagsdata(
        skjæringstidspunkt: LocalDate,
        inntektsgrunnlag: Inntektsgrunnlag,
        val opptjening: ArbeidstakerOpptjening?,
        val medlemskapstatus: Medlemskapsvurdering.Medlemskapstatus,
        val meldingsreferanseId: MeldingsreferanseId?,
        vilkårsgrunnlagId: UUID,
        val forsikringsvurderingId: UUID?,
        opptjeningsvurderingId: UUID,
        medlemskapsvurderingId: UUID,
        rettighetskategoriId: UUID,
        sykepengegrunnlagId: UUID,
    ) : KomplettVilkårsgrunnlag(
            vilkårsgrunnlagId,
            skjæringstidspunkt,
            inntektsgrunnlag,
            opptjeningsvurderingId,
            medlemskapsvurderingId,
            rettighetskategoriId,
            sykepengegrunnlagId,
        ) {
        internal fun validerFørstegangsvurderingArbeidstaker(aktivitetslogg: IAktivitetslogg) {
            if (opptjening != null) inntektsgrunnlag.måHaRegistrertOpptjeningForArbeidsgivere(aktivitetslogg, opptjening)
        }

        internal fun validerFørstegangsvurderingSelvstendig(subsumsjonslogg: BehandlingSubsumsjonslogg) {
            // TODO: Denne subsumsjonen burde flyttes når #noen har over opptjening
            subsumsjonslogg.logg(`§ 8-2 ledd 1 - selvstendig næringsdrivende`(skjæringstidspunkt, true))
        }

        override fun valider(
            aktivitetslogg: IAktivitetslogg,
            organisasjonsnummer: String,
        ): Boolean {
            inntektsgrunnlag.vurderArbeidsgivere(aktivitetslogg, opptjening, organisasjonsnummer)
            return !aktivitetslogg.harFunksjonelleFeil()
        }

        override fun vilkårsgrunnlagtype() = "Spleis"

        internal fun medOverstyrArbeidsforhold(
            hendelse: OverstyrArbeidsforhold,
            subsumsjonslogg: Subsumsjonslogg,
        ) = kopierMed(
            nyttInntektsgrunnlag = inntektsgrunnlag.overstyrArbeidsforhold(hendelse, subsumsjonslogg),
        )

        internal fun medNyttInntektsgrunnlag(nyttInntektsgrunnlag: Inntektsgrunnlag) =
            kopierMed(nyttInntektsgrunnlag = nyttInntektsgrunnlag)

        internal fun medEndretForsikringsvurdering(
            forsikringsvurdering: Vurdering.Forsikringsvurdering,
            aktivitetslogg: IAktivitetslogg,
        ): Grunnlagsdata? {
            if (forsikringsvurderingId ==
                forsikringsvurdering.id
            ) {
                return null.also { aktivitetslogg.info("Forsikringsvurderingen er allerede lagt til grunn") }
            }
            return kopierMed(nyForsikringsvurderingId = forsikringsvurdering.id)
        }

        internal fun medEndretOpptjeningsvurdering(
            opptjeningsvurdering: Vurdering.Opptjeningsvurdering,
            aktivitetslogg: IAktivitetslogg,
        ): Grunnlagsdata? {
            if (opptjeningsvurderingId ==
                opptjeningsvurdering.id
            ) {
                return null.also { aktivitetslogg.info("Opptjeningsvurderingen er allerede lagt til grunn") }
            }
            return kopierMed(nyOpptjeningsvurderingId = opptjeningsvurdering.id)
        }

        internal fun medEndretMedlemskapsvurdering(
            medlemskapsvurdering: Vurdering.Medlemskapsvurdering,
            aktivitetslogg: IAktivitetslogg,
        ): Grunnlagsdata? {
            if (medlemskapsvurderingId == medlemskapsvurdering.id) {
                return null.also { aktivitetslogg.info("Medlemskapsvurderingen er allerede lagt til grunn") }
            }
            return kopierMed(nyMedlemskapsvurderingId = medlemskapsvurdering.id)
        }

        private fun kopierMed(
            nyttInntektsgrunnlag: Inntektsgrunnlag? = null,
            nyOpptjening: ArbeidstakerOpptjening? = null,
            nyttSkjæringstidspunkt: LocalDate? = null,
            nyOpptjeningsvurderingId: UUID? = null,
            nyForsikringsvurderingId: UUID? = null,
            nyMedlemskapsvurderingId: UUID? = null,
        ): Grunnlagsdata {
            require(
                listOfNotNull(
                    nyttInntektsgrunnlag,
                    nyOpptjening,
                    nyttSkjæringstidspunkt,
                    nyOpptjeningsvurderingId,
                    nyForsikringsvurderingId,
                    nyMedlemskapsvurderingId,
                ).isNotEmpty(),
            ) {
                "Må endre minst et felt for at det skal gi mening å lage et nytt grunnlag!"
            }
            val nyVilkårsgrunnlagId = UUID.randomUUID()
            return Grunnlagsdata(
                skjæringstidspunkt = nyttSkjæringstidspunkt ?: skjæringstidspunkt,
                inntektsgrunnlag = nyttInntektsgrunnlag ?: inntektsgrunnlag,
                opptjening = nyOpptjening ?: opptjening,
                medlemskapstatus = medlemskapstatus,
                meldingsreferanseId = meldingsreferanseId,
                vilkårsgrunnlagId = nyVilkårsgrunnlagId,
                forsikringsvurderingId = nyForsikringsvurderingId ?: forsikringsvurderingId,
                opptjeningsvurderingId = nyOpptjeningsvurderingId ?: opptjeningsvurderingId,
                medlemskapsvurderingId = nyMedlemskapsvurderingId ?: medlemskapsvurderingId,
                rettighetskategoriId = rettighetskategoriId,
                sykepengegrunnlagId = deterministiskSykepengegrunnlagId(nyVilkårsgrunnlagId),
            )
        }

        override fun dto() =
            VilkårsgrunnlagUtDto.Spleis(
                vilkårsgrunnlagId = vilkårsgrunnlagId,
                skjæringstidspunkt = skjæringstidspunkt,
                inntektsgrunnlag = inntektsgrunnlag.dto(),
                opptjening = this.opptjening?.dto(),
                medlemskapstatus =
                    when (medlemskapstatus) {
                        Medlemskapsvurdering.Medlemskapstatus.Ja -> MedlemskapsvurderingDto.Ja
                        Medlemskapsvurdering.Medlemskapstatus.Nei -> MedlemskapsvurderingDto.Nei
                        Medlemskapsvurdering.Medlemskapstatus.VetIkke -> MedlemskapsvurderingDto.VetIkke
                        Medlemskapsvurdering.Medlemskapstatus.UavklartMedBrukerspørsmål -> MedlemskapsvurderingDto.UavklartMedBrukerspørsmål
                    },
                meldingsreferanseId = meldingsreferanseId?.dto(),
                forsikringsvurderingId = forsikringsvurderingId,
                opptjeningsvurderingId = opptjeningsvurderingId,
                medlemskapsvurderingId = medlemskapsvurderingId,
                rettighetskategoriId = rettighetskategoriId,
                sykepengegrunnlagId = sykepengegrunnlagId,
            )

        internal companion object {
            fun gjenopprett(dto: VilkårsgrunnlagInnDto.Spleis): Grunnlagsdata =
                Grunnlagsdata(
                    skjæringstidspunkt = dto.skjæringstidspunkt,
                    inntektsgrunnlag = Inntektsgrunnlag.gjenopprett(dto.skjæringstidspunkt, dto.inntektsgrunnlag),
                    opptjening = dto.opptjening?.let { ArbeidstakerOpptjening.gjenopprett(dto.skjæringstidspunkt, it) },
                    vilkårsgrunnlagId = dto.vilkårsgrunnlagId,
                    medlemskapstatus =
                        when (dto.medlemskapstatus) {
                            MedlemskapsvurderingDto.Ja -> Medlemskapsvurdering.Medlemskapstatus.Ja
                            MedlemskapsvurderingDto.Nei -> Medlemskapsvurdering.Medlemskapstatus.Nei
                            MedlemskapsvurderingDto.UavklartMedBrukerspørsmål -> Medlemskapsvurdering.Medlemskapstatus.UavklartMedBrukerspørsmål
                            MedlemskapsvurderingDto.VetIkke -> Medlemskapsvurdering.Medlemskapstatus.VetIkke
                        },
                    meldingsreferanseId = dto.meldingsreferanseId?.let { MeldingsreferanseId.gjenopprett(it) },
                    forsikringsvurderingId = dto.forsikringsvurderingId,
                    opptjeningsvurderingId = dto.opptjeningsvurderingId,
                    medlemskapsvurderingId = dto.medlemskapsvurderingId,
                    rettighetskategoriId = dto.rettighetskategoriId,
                    sykepengegrunnlagId = dto.sykepengegrunnlagId,
                )
        }
    }

    internal class InfotrygdVilkårsgrunnlag(
        skjæringstidspunkt: LocalDate,
        inntektsgrunnlag: Inntektsgrunnlag,
        vilkårsgrunnlagId: UUID,
        opptjeningsvurderingId: UUID,
        medlemskapsvurderingId: UUID,
        rettighetskategoriId: UUID,
        sykepengegrunnlagId: UUID,
    ) : KomplettVilkårsgrunnlag(
            vilkårsgrunnlagId,
            skjæringstidspunkt,
            inntektsgrunnlag,
            opptjeningsvurderingId,
            medlemskapsvurderingId,
            rettighetskategoriId,
            sykepengegrunnlagId,
        ) {
        override fun vilkårsgrunnlagtype() = "Infotrygd"

        override fun dto() =
            VilkårsgrunnlagUtDto.Infotrygd(
                vilkårsgrunnlagId = vilkårsgrunnlagId,
                skjæringstidspunkt = skjæringstidspunkt,
                inntektsgrunnlag = inntektsgrunnlag.dto(),
                opptjeningsvurderingId = opptjeningsvurderingId,
                medlemskapsvurderingId = medlemskapsvurderingId,
                rettighetskategoriId = rettighetskategoriId,
                sykepengegrunnlagId = sykepengegrunnlagId,
            )

        internal companion object {
            fun gjenopprett(dto: VilkårsgrunnlagInnDto.Infotrygd): InfotrygdVilkårsgrunnlag =
                InfotrygdVilkårsgrunnlag(
                    skjæringstidspunkt = dto.skjæringstidspunkt,
                    inntektsgrunnlag = Inntektsgrunnlag.gjenopprett(dto.skjæringstidspunkt, dto.inntektsgrunnlag),
                    vilkårsgrunnlagId = dto.vilkårsgrunnlagId,
                    opptjeningsvurderingId = dto.opptjeningsvurderingId,
                    medlemskapsvurderingId = dto.medlemskapsvurderingId,
                    rettighetskategoriId = dto.rettighetskategoriId,
                    sykepengegrunnlagId = dto.sykepengegrunnlagId,
                )
        }
    }

    internal companion object {
        internal fun gjenopprett(
            dto: VilkårsgrunnlaghistorikkInnDto,
            grunnlagsdata: MutableMap<UUID, VilkårsgrunnlagElement>,
        ): VilkårsgrunnlagHistorikk =
            VilkårsgrunnlagHistorikk(
                historikk = dto.historikk.map { Innslag.gjenopprett(it, grunnlagsdata) }.toMutableList(),
            )
    }

    fun dto() =
        VilkårsgrunnlaghistorikkUtDto(
            historikk = this.historikk.map { it.dto() },
        )
}

internal data class EndretArbeidsgiver(
    val organisasjonsnummer: String,
    val startdato: LocalDate?,
)
