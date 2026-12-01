package no.nav.helse.dto.deserialisering

import no.nav.helse.dto.MedlemskapsvurderingDto
import no.nav.helse.dto.MeldingsreferanseDto
import java.time.LocalDate
import java.util.*

sealed class VilkårsgrunnlagInnDto {
    abstract val vilkårsgrunnlagId: UUID
    abstract val skjæringstidspunkt: LocalDate
    abstract val rettighetskategoriId: UUID

    sealed class Komplett : VilkårsgrunnlagInnDto() {
        abstract val inntektsgrunnlag: InntektsgrunnlagInnDto
        abstract val opptjeningsvurderingId: UUID
        abstract val medlemskapsvurderingId: UUID
        abstract val sykepengegrunnlagId: UUID
    }

    data class Rettighetskategori(
        override val vilkårsgrunnlagId: UUID,
        override val skjæringstidspunkt: LocalDate,
        override val rettighetskategoriId: UUID,
    ) : VilkårsgrunnlagInnDto()

    data class Spleis(
        override val vilkårsgrunnlagId: UUID,
        override val skjæringstidspunkt: LocalDate,
        override val inntektsgrunnlag: InntektsgrunnlagInnDto,
        val opptjening: OpptjeningInnDto?,
        val medlemskapstatus: MedlemskapsvurderingDto,
        val meldingsreferanseId: MeldingsreferanseDto?,
        val forsikringsvurderingId: UUID?,
        override val opptjeningsvurderingId: UUID,
        override val medlemskapsvurderingId: UUID,
        override val rettighetskategoriId: UUID,
        override val sykepengegrunnlagId: UUID,
    ) : Komplett()

    data class Infotrygd(
        override val vilkårsgrunnlagId: UUID,
        override val skjæringstidspunkt: LocalDate,
        override val inntektsgrunnlag: InntektsgrunnlagInnDto,
        override val opptjeningsvurderingId: UUID,
        override val medlemskapsvurderingId: UUID,
        override val rettighetskategoriId: UUID,
        override val sykepengegrunnlagId: UUID,
    ) : Komplett()
}
