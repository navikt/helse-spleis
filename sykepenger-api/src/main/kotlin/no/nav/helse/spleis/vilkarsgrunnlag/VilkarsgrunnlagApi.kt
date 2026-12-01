package no.nav.helse.spleis.vilkarsgrunnlag

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.openapi.jsonSchema
import io.ktor.server.plugins.callid.callId
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.openapi.describe
import io.ktor.utils.io.ExperimentalKtorApi
import io.micrometer.core.instrument.MeterRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import no.nav.helse.spleis.ApiProblemDetails
import no.nav.helse.spleis.Spekematoppslag
import no.nav.helse.spleis.dao.PersonDao
import no.nav.helse.spleis.hentSpeilperson
import no.nav.helse.spleis.respondProblem
import no.nav.helse.spleis.speil.dto.Arbeidsgiverinntekt
import no.nav.helse.spleis.speil.dto.Arbeidsgiverrefusjon
import no.nav.helse.spleis.speil.dto.InfotrygdVilkårsgrunnlag
import no.nav.helse.spleis.speil.dto.Inntekt
import no.nav.helse.spleis.speil.dto.Inntektkilde
import no.nav.helse.spleis.speil.dto.SpleisVilkårsgrunnlag
import no.nav.helse.spleis.speil.dto.Vilkårsgrunnlag
import no.nav.helse.spleis.tilgang.fødselsnummer
import java.time.LocalDate
import java.util.UUID

/** Vilkårsgrunnlaget slik Speil ser det. Et vilkårsgrunnlag endres aldri, så samme id gir alltid samme svar. */
@OptIn(ExperimentalKtorApi::class)
internal fun Route.vilkarsgrunnlagApi(
    spekematClient: Spekematoppslag,
    personDao: PersonDao,
    meterRegistry: MeterRegistry,
) {
    get("/vilkarsgrunnlag/{vilkarsgrunnlagId}") {
        val vilkårsgrunnlagId =
            call.parameters["vilkarsgrunnlagId"]?.let(::uuidOrNull)
                ?: return@get call.respondProblem(HttpStatusCode.BadRequest, "Ugyldig forespørsel", "vilkarsgrunnlagId må være en UUID")
        val fødselsnummer = call.fødselsnummer.value
        val callId = call.callId ?: UUID.randomUUID().toString()
        val vilkårsgrunnlag =
            withContext(Dispatchers.IO) {
                hentSpeilperson(spekematClient, personDao, fødselsnummer, callId, meterRegistry)?.vilkårsgrunnlag?.get(vilkårsgrunnlagId)
            } ?: return@get call.respondProblem(HttpStatusCode.NotFound, "Ikke funnet", "Fant ikke vilkårsgrunnlaget")
        call.respond(vilkårsgrunnlag.tilApi(vilkårsgrunnlagId))
    }.describe {
        tag("vilkarsgrunnlag")
        operationId = "hentVilkarsgrunnlag"
        summary = "Henter et vilkårsgrunnlag"
        description = "Et vilkårsgrunnlag endres aldri. En overstyring eller ny vilkårsprøving lager et nytt grunnlag med ny id."
        parameters {
            path("personPseudoId") { schema = jsonSchema<UUID>() }
            path("vilkarsgrunnlagId") { schema = jsonSchema<UUID>() }
        }
        responses {
            HttpStatusCode.OK { schema = jsonSchema<ApiVilkarsgrunnlag>() }
            listOf(HttpStatusCode.BadRequest, HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden, HttpStatusCode.NotFound).forEach { status ->
                status { ContentType.Application.ProblemJson { schema = jsonSchema<ApiProblemDetails>() } }
            }
        }
    }
}

private fun uuidOrNull(verdi: String): UUID? =
    try {
        UUID.fromString(verdi)
    } catch (_: IllegalArgumentException) {
        null
    }

internal fun Vilkårsgrunnlag.tilApi(id: UUID): ApiVilkarsgrunnlag =
    when (this) {
        is SpleisVilkårsgrunnlag -> {
            val inntekter = inntekter.map { it.tilApi(fom = skjæringstidspunkt) }
            ApiSpleisVilkarsgrunnlag(
                id = id,
                skjaeringstidspunkt = skjæringstidspunkt,
                sykepengegrunnlag = sykepengegrunnlag.toBigDecimal(),
                inntekter = inntekter,
                arbeidsgiverrefusjoner = arbeidsgiverrefusjoner.map { it.tilApi() },
                opptjeningsvurderingId = opptjeningsvurderingId,
                medlemskapsvurderingId = medlemskapsvurderingId,
                beregningsgrunnlag = beregningsgrunnlag.toBigDecimal().toString(),
                skjonnsmessigFastsattAarlig =
                    inntekter
                        .filterNot { it.deaktivert }
                        .mapNotNull { it.skjonnsmessigFastsatt }
                        .takeIf { it.isNotEmpty() }
                        ?.sumOf { it.belop },
                grunnbelop = grunnbeløp,
                sykepengegrunnlagsgrense =
                    ApiSykepengegrunnlagsgrense(
                        grunnbelop = sykepengegrunnlagsgrense.grunnbeløp,
                        grense = sykepengegrunnlagsgrense.grense,
                        virkningstidspunkt = sykepengegrunnlagsgrense.virkningstidspunkt,
                    ),
                antallOpptjeningsdagerErMinst = antallOpptjeningsdagerErMinst,
                oppfyllerKravOmMinstelonn = oppfyllerKravOmMinstelønn,
                oppfyllerKravOmOpptjening = oppfyllerKravOmOpptjening,
                opptjeningFra = opptjeningFra,
                vurderingAvKravOmMedlemskap =
                    when (oppfyllerKravOmMedlemskap) {
                        true -> ApiVurdering.OPPFYLT
                        false -> ApiVurdering.IKKE_OPPFYLT
                        null -> ApiVurdering.IKKE_VURDERT
                    },
                forsikringsvurderingId = forsikringsvurderingId,
            )
        }

        is InfotrygdVilkårsgrunnlag ->
            ApiInfotrygdVilkarsgrunnlag(
                id = id,
                skjaeringstidspunkt = skjæringstidspunkt,
                sykepengegrunnlag = sykepengegrunnlag.toBigDecimal(),
                // Som i dagens visning fra Spesialist: grunnlag fra Infotrygd har verken skjønnsfastsettelse, fom eller tom.
                inntekter = inntekter.map { it.tilApi(fom = null, medSkjønnsmessigFastsatt = false) },
                arbeidsgiverrefusjoner = arbeidsgiverrefusjoner.map { it.tilApi() },
                opptjeningsvurderingId = opptjeningsvurderingId,
                medlemskapsvurderingId = medlemskapsvurderingId,
                omregnetArsinntekt = beregningsgrunnlag.toBigDecimal(),
            )

        else -> error("Har ikke mapping for vilkårsgrunnlag ${this::class.simpleName}")
    }

private fun Arbeidsgiverinntekt.tilApi(
    fom: LocalDate?,
    medSkjønnsmessigFastsatt: Boolean = true,
) = ApiInntektIGrunnlaget(
    arbeidsgiver = organisasjonsnummer,
    omregnetArsinntekt = omregnetÅrsinntekt.tilApi(),
    skjonnsmessigFastsatt =
        skjønnsmessigFastsatt?.takeIf { medSkjønnsmessigFastsatt }?.let {
            ApiInntekt(
                belop = it.årlig.toBigDecimal(),
                manedsbelop = it.månedlig.toBigDecimal(),
                kilde = ApiInntektskilde.SKJONNSMESSIG_FASTSATT,
                inntektFraAOrdningen = null,
            )
        },
    deaktivert = deaktivert,
    fom = fom,
    tom = null,
)

private fun Inntekt.tilApi() =
    ApiInntekt(
        belop = beløp.toBigDecimal(),
        manedsbelop = månedsbeløp.toBigDecimal(),
        kilde =
            when (kilde) {
                Inntektkilde.Saksbehandler -> ApiInntektskilde.SAKSBEHANDLER
                Inntektkilde.Inntektsmelding -> ApiInntektskilde.INNTEKTSMELDING
                Inntektkilde.Infotrygd -> ApiInntektskilde.INFOTRYGD
                Inntektkilde.AOrdningen -> ApiInntektskilde.AORDNINGEN
                Inntektkilde.IkkeRapportert -> ApiInntektskilde.IKKE_RAPPORTERT
            },
        inntektFraAOrdningen = inntekterFraAOrdningen?.map { ApiInntektFraAOrdningen(maned = it.måned, sum = it.sum.toBigDecimal()) },
    )

private fun Arbeidsgiverrefusjon.tilApi() =
    ApiArbeidsgiverrefusjon(
        arbeidsgiver = arbeidsgiver,
        refusjonsopplysninger =
            refusjonsopplysninger.map {
                ApiRefusjonsopplysning(
                    fom = it.fom,
                    tom = it.tom,
                    belop = it.beløp.toBigDecimal(),
                    meldingsreferanseId = it.meldingsreferanseId,
                )
            },
    )
