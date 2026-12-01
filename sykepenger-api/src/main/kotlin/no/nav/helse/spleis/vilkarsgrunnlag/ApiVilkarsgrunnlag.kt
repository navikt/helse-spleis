package no.nav.helse.spleis.vilkarsgrunnlag

import io.ktor.openapi.JsonSchema
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * `SPLEIS` eller `INFOTRYGD`, skilt på `type`. Grensesnittet er ikke sealed, fordi Ktor da bruker klassenavnene som
 * diskriminatorverdier i OpenAPI-specen. Annotasjonene beskriver diskriminatoren i stedet.
 */
@JsonSchema.OneOf(ApiSpleisVilkarsgrunnlag::class, ApiInfotrygdVilkarsgrunnlag::class)
@JsonSchema.Discriminator(
    property = "type",
    JsonSchema.Discriminator.Mapping("SPLEIS", ApiSpleisVilkarsgrunnlag::class),
    JsonSchema.Discriminator.Mapping("INFOTRYGD", ApiInfotrygdVilkarsgrunnlag::class),
)
internal interface ApiVilkarsgrunnlag

internal data class ApiSpleisVilkarsgrunnlag(
    val id: UUID,
    val skjaeringstidspunkt: LocalDate,
    val sykepengegrunnlag: BigDecimal,
    val inntekter: List<ApiInntektIGrunnlaget>,
    val arbeidsgiverrefusjoner: List<ApiArbeidsgiverrefusjon>,
    val opptjeningsvurderingId: UUID,
    val medlemskapsvurderingId: UUID,
    // Desimaltall som streng, slik Speil får det fra Spesialist i dag
    val beregningsgrunnlag: String,
    val skjonnsmessigFastsattAarlig: BigDecimal?,
    val grunnbelop: Int,
    val sykepengegrunnlagsgrense: ApiSykepengegrunnlagsgrense,
    val antallOpptjeningsdagerErMinst: Int,
    val oppfyllerKravOmMinstelonn: Boolean,
    val oppfyllerKravOmOpptjening: Boolean,
    val opptjeningFra: LocalDate,
    val vurderingAvKravOmMedlemskap: ApiVurdering,
    val forsikringsvurderingId: UUID?,
) : ApiVilkarsgrunnlag {
    @JsonSchema.Enum("SPLEIS")
    val type = "SPLEIS"
}

internal data class ApiInfotrygdVilkarsgrunnlag(
    val id: UUID,
    val skjaeringstidspunkt: LocalDate,
    val sykepengegrunnlag: BigDecimal,
    val inntekter: List<ApiInntektIGrunnlaget>,
    val arbeidsgiverrefusjoner: List<ApiArbeidsgiverrefusjon>,
    val opptjeningsvurderingId: UUID,
    val medlemskapsvurderingId: UUID,
    val omregnetArsinntekt: BigDecimal,
) : ApiVilkarsgrunnlag {
    @JsonSchema.Enum("INFOTRYGD")
    val type = "INFOTRYGD"
}

internal data class ApiSykepengegrunnlagsgrense(
    val grunnbelop: Int,
    val grense: Int,
    val virkningstidspunkt: LocalDate,
)

internal enum class ApiVurdering {
    OPPFYLT,
    IKKE_OPPFYLT,
    IKKE_VURDERT,
}

internal data class ApiInntektIGrunnlaget(
    val arbeidsgiver: String,
    val omregnetArsinntekt: ApiInntekt?,
    val skjonnsmessigFastsatt: ApiInntekt?,
    val deaktivert: Boolean,
    val fom: LocalDate?,
    val tom: LocalDate?,
)

internal data class ApiInntekt(
    val belop: BigDecimal,
    val manedsbelop: BigDecimal,
    val kilde: ApiInntektskilde,
    val inntektFraAOrdningen: List<ApiInntektFraAOrdningen>?,
)

internal enum class ApiInntektskilde {
    AORDNINGEN,
    INFOTRYGD,
    INNTEKTSMELDING,
    SAKSBEHANDLER,
    IKKE_RAPPORTERT,
    SKJONNSMESSIG_FASTSATT,
}

internal data class ApiInntektFraAOrdningen(
    val maned: YearMonth,
    val sum: BigDecimal,
)

internal data class ApiArbeidsgiverrefusjon(
    val arbeidsgiver: String,
    val refusjonsopplysninger: List<ApiRefusjonsopplysning>,
)

internal data class ApiRefusjonsopplysning(
    val fom: LocalDate,
    val tom: LocalDate?,
    val belop: BigDecimal,
    val meldingsreferanseId: UUID,
)
