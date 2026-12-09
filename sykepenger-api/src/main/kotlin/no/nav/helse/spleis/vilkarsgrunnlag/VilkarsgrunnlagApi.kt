package no.nav.helse.spleis.vilkarsgrunnlag

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.openapi.jsonSchema
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.openapi.describe
import io.ktor.utils.io.ExperimentalKtorApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import no.nav.helse.person.Person
import no.nav.helse.spleis.ApiMetrikker
import no.nav.helse.spleis.ApiProblemDetails
import no.nav.helse.spleis.Operasjon
import no.nav.helse.spleis.dao.PersonDao
import no.nav.helse.spleis.hentOgGjenopprettPerson
import no.nav.helse.spleis.respondMålt
import no.nav.helse.spleis.respondProblem
import no.nav.helse.spleis.speil.builders.VilkårsgrunnlagBuilder
import no.nav.helse.spleis.speil.dto.AlderDTO
import no.nav.helse.spleis.speil.dto.Arbeidsgiverinntekt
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
    personDao: PersonDao,
    metrikker: ApiMetrikker,
) {
    get("/vilkarsgrunnlag/{vilkarsgrunnlagId}") {
        val vilkårsgrunnlagId =
            call.parameters["vilkarsgrunnlagId"]?.let(::uuidOrNull)
                ?: return@get call.respondProblem(HttpStatusCode.BadRequest, "Ugyldig forespørsel", "vilkarsgrunnlagId må være en UUID")
        val fødselsnummer = call.fødselsnummer.value
        val vilkårsgrunnlag =
            withContext(Dispatchers.IO) {
                val person = hentOgGjenopprettPerson(personDao, fødselsnummer, metrikker) ?: return@withContext null
                metrikker.mål(Operasjon.MAP_TIL_API) { person.vilkårsgrunnlag(vilkårsgrunnlagId)?.tilApi(vilkårsgrunnlagId) }
            } ?: return@get call.respondProblem(HttpStatusCode.NotFound, "Ikke funnet", "Fant ikke vilkårsgrunnlaget")
        withContext(Dispatchers.IO) {
            call.respondMålt(metrikker, vilkårsgrunnlag)
        }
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

/** Slår opp i hele vilkårsgrunnlagshistorikken, også grunnlag som ingen periode i Speil bruker. */
private fun Person.vilkårsgrunnlag(vilkårsgrunnlagId: UUID): Vilkårsgrunnlag? {
    val alder = alderDto()
    return VilkårsgrunnlagBuilder(vilkårsgrunnlagHistorikkDto(), AlderDTO(alder.fødselsdato, alder.dødsdato))
        .build()
        .finn(vilkårsgrunnlagId)
        ?.toDTO(refusjonsopplysningerFraBehandlinger = emptyList())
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
