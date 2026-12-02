package no.nav.helse.spleis.sykepengegrunnlag

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import no.nav.helse.dto.InntektDto
import no.nav.helse.dto.InntekttypeDto
import no.nav.helse.dto.SkatteopplysningDto
import no.nav.helse.dto.serialisering.ArbeidsgiverInntektsopplysningUtDto
import no.nav.helse.dto.serialisering.ArbeidstakerinntektskildeUtDto
import no.nav.helse.dto.serialisering.InntektsdataUtDto
import no.nav.helse.dto.serialisering.PersonUtDto
import no.nav.helse.dto.serialisering.SelvstendigInntektsopplysningUtDto
import no.nav.helse.dto.serialisering.VilkårsgrunnlagUtDto
import no.nav.helse.etterlevelse.Regelverkslogg.Companion.EmptyLog
import no.nav.helse.person.Person
import no.nav.helse.spleis.dao.PersonDao
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.util.UUID

@JsonIgnoreProperties(ignoreUnknown = true)
private data class PersonRequest(
    val fødselsnummer: String,
)

private data class SykepengegrunnlagResponse(
    val sykepengegrunnlag: List<SykepengegrunnlagDto>,
)

private data class SykepengegrunnlagDto(
    val vilkårsgrunnlagId: UUID,
    val sykepengegrunnlagId: UUID,
    val skjæringstidspunkt: LocalDate,
    val opprettet: LocalDateTime,
    val opphav: Opphav,
    val rettighetskategoriId: UUID,
    val vurdertInfotrygd: Boolean,
    val beregningsgrunnlag: BigDecimal,
    val totalOmregnetÅrsinntekt: BigDecimal,
    val sykepengegrunnlag: BigDecimal,
    val seksG: BigDecimal,
    val er6GBegrenset: Boolean,
    val grunnbeløp: BigDecimal?,
    val arbeidsgivere: List<ArbeidsgiverDto>,
    val selvstendig: SelvstendigDto?,
) {
    enum class Opphav { BACKFILL_SPLEIS, BACKFILL_INFOTRYGD }
}

private data class ArbeidsgiverDto(
    val orgnummer: String,
    val deaktivert: Boolean,
    val årsak: Årsak?,
    val inntektskilde: Inntektskilde,
    val faktaavklartInntekt: InntektsdataDto,
    val omregnetÅrsinntekt: BigDecimal,
    val korrigertInntekt: InntektsdataDto?,
    val skjønnsmessigFastsatt: InntektsdataDto?,
    val skatteopplysninger: List<SkatteopplysningResponseDto>,
) {
    enum class Årsak { SØKNAD, GHOST }

    enum class Inntektskilde { INNTEKTSMELDING, A_ORDNINGEN, INFOTRYGD }
}

private data class SelvstendigDto(
    val faktaavklartInntekt: InntektsdataDto,
    val pensjonsgivendeInntekter: List<PensjonsgivendeInntektDto>,
    val anvendtGrunnbeløp: BigDecimal,
    val beregningsgrunnlag: BigDecimal,
    val skjønnsmessigFastsatt: InntektsdataDto?,
)

private data class PensjonsgivendeInntektDto(
    val år: Int,
    val beløp: BigDecimal,
)

private data class SkatteopplysningResponseDto(
    val hendelseId: UUID,
    val måned: YearMonth,
    val beløp: BigDecimal,
    val type: Inntekttype,
    val fordel: String,
    val beskrivelse: String,
    val tidsstempel: LocalDateTime,
) {
    enum class Inntekttype { LØNNSINNTEKT, NÆRINGSINNTEKT, PENSJON_ELLER_TRYGD, YTELSE_FRA_OFFENTLIGE }
}

private data class InntektsdataDto(
    val hendelseId: UUID,
    val dato: LocalDate,
    val beløp: BigDecimal,
    val tidsstempel: LocalDateTime,
)

private val ANTALL_G_I_6G = 6.toBigDecimal()

private fun sykepengegrunnlag(person: PersonUtDto): List<SykepengegrunnlagDto> {
    val historikk = person.vilkårsgrunnlagHistorikk.historikk

    fun tidligstOpprettet(vilkårsgrunnlag: VilkårsgrunnlagUtDto.Komplett) =
        historikk
            .filter { innslag -> innslag.vilkårsgrunnlag.any { it is VilkårsgrunnlagUtDto.Komplett && it.vilkårsgrunnlagId == vilkårsgrunnlag.vilkårsgrunnlagId } }
            .minOf { it.opprettet }

    fun arbeidsgivereMedSøknad(skjæringstidspunkt: LocalDate) =
        person.arbeidsgivere
            .filter { arbeidsgiver ->
                val vedtaksperioder = arbeidsgiver.vedtaksperioder + arbeidsgiver.forkastede.map { it.vedtaksperiode }
                vedtaksperioder.any { it.skjæringstidspunkt == skjæringstidspunkt }
            }.map { it.organisasjonsnummer }
            .toSet()

    return historikk
        .flatMap { it.vilkårsgrunnlag }
        .filterIsInstance<VilkårsgrunnlagUtDto.Komplett>()
        .distinctBy { it.vilkårsgrunnlagId }
        .map { it.tilDto(tidligstOpprettet(it), arbeidsgivereMedSøknad(it.skjæringstidspunkt)) }
}

private fun VilkårsgrunnlagUtDto.Komplett.tilDto(
    opprettet: LocalDateTime,
    arbeidsgivereMedSøknad: Set<String>,
): SykepengegrunnlagDto {
    val fraInfotrygd = this is VilkårsgrunnlagUtDto.Infotrygd

    fun årsak(orgnummer: String) =
        when {
            fraInfotrygd -> null
            orgnummer in arbeidsgivereMedSøknad -> ArbeidsgiverDto.Årsak.SØKNAD
            else -> ArbeidsgiverDto.Årsak.GHOST
        }

    return SykepengegrunnlagDto(
        vilkårsgrunnlagId = vilkårsgrunnlagId,
        sykepengegrunnlagId = sykepengegrunnlagId,
        skjæringstidspunkt = skjæringstidspunkt,
        opprettet = opprettet,
        opphav = if (fraInfotrygd) SykepengegrunnlagDto.Opphav.BACKFILL_INFOTRYGD else SykepengegrunnlagDto.Opphav.BACKFILL_SPLEIS,
        rettighetskategoriId = rettighetskategoriId,
        vurdertInfotrygd = inntektsgrunnlag.vurdertInfotrygd,
        beregningsgrunnlag = inntektsgrunnlag.beregningsgrunnlag.årlig(),
        totalOmregnetÅrsinntekt = inntektsgrunnlag.totalOmregnetÅrsinntekt.årlig(),
        sykepengegrunnlag = inntektsgrunnlag.sykepengegrunnlag.årlig(),
        seksG = inntektsgrunnlag.`6G`.årlig(),
        er6GBegrenset = inntektsgrunnlag.er6GBegrenset,
        grunnbeløp = if (fraInfotrygd) null else inntektsgrunnlag.`6G`.årlig().divide(ANTALL_G_I_6G, 2, RoundingMode.HALF_UP),
        arbeidsgivere =
            inntektsgrunnlag.arbeidsgiverInntektsopplysninger.map { it.tilDto(deaktivert = false, årsak = årsak(it.orgnummer)) } +
                inntektsgrunnlag.deaktiverteArbeidsforhold.map { it.tilDto(deaktivert = true, årsak = årsak(it.orgnummer)) },
        selvstendig = inntektsgrunnlag.selvstendigInntektsopplysning?.tilDto(beregningsgrunnlag = inntektsgrunnlag.beregningsgrunnlag),
    )
}

private fun ArbeidsgiverInntektsopplysningUtDto.tilDto(
    deaktivert: Boolean,
    årsak: ArbeidsgiverDto.Årsak?,
): ArbeidsgiverDto {
    val kilde = faktaavklartInntekt.inntektsopplysningskilde
    return ArbeidsgiverDto(
        orgnummer = orgnummer,
        deaktivert = deaktivert,
        årsak = årsak,
        inntektskilde =
            when (kilde) {
                ArbeidstakerinntektskildeUtDto.ArbeidsgiverDto -> ArbeidsgiverDto.Inntektskilde.INNTEKTSMELDING
                is ArbeidstakerinntektskildeUtDto.AOrdningenDto -> ArbeidsgiverDto.Inntektskilde.A_ORDNINGEN
                ArbeidstakerinntektskildeUtDto.InfotrygdDto -> ArbeidsgiverDto.Inntektskilde.INFOTRYGD
            },
        faktaavklartInntekt = faktaavklartInntekt.inntektsdata.tilDto(),
        omregnetÅrsinntekt = (korrigertInntekt?.inntektsdata ?: faktaavklartInntekt.inntektsdata).beløp.årlig(),
        korrigertInntekt = korrigertInntekt?.inntektsdata?.tilDto(),
        skjønnsmessigFastsatt = skjønnsmessigFastsatt?.inntektsdata?.tilDto(),
        skatteopplysninger = (kilde as? ArbeidstakerinntektskildeUtDto.AOrdningenDto)?.inntektsopplysninger.orEmpty().map { it.tilDto() },
    )
}

// Inntektsgrunnlaget bruker beregningsgrunnlaget til selvstendig når det finnes, og det er ikke med i SelvstendigInntektsopplysningUtDto.
private fun SelvstendigInntektsopplysningUtDto.tilDto(beregningsgrunnlag: InntektDto) =
    SelvstendigDto(
        faktaavklartInntekt = faktaavklartInntekt.inntektsdata.tilDto(),
        pensjonsgivendeInntekter = faktaavklartInntekt.pensjonsgivendeInntekter.map { PensjonsgivendeInntektDto(it.årstall.value, it.beløp.årlig()) },
        anvendtGrunnbeløp = faktaavklartInntekt.anvendtGrunnbeløp.årlig(),
        beregningsgrunnlag = beregningsgrunnlag.årlig(),
        skjønnsmessigFastsatt = skjønnsmessigFastsatt?.inntektsdata?.tilDto(),
    )

private fun SkatteopplysningDto.tilDto() =
    SkatteopplysningResponseDto(
        hendelseId = hendelseId.id,
        måned = måned,
        beløp = beløp.beløp.toBigDecimal(),
        type =
            when (type) {
                InntekttypeDto.LØNNSINNTEKT -> SkatteopplysningResponseDto.Inntekttype.LØNNSINNTEKT
                InntekttypeDto.NÆRINGSINNTEKT -> SkatteopplysningResponseDto.Inntekttype.NÆRINGSINNTEKT
                InntekttypeDto.PENSJON_ELLER_TRYGD -> SkatteopplysningResponseDto.Inntekttype.PENSJON_ELLER_TRYGD
                InntekttypeDto.YTELSE_FRA_OFFENTLIGE -> SkatteopplysningResponseDto.Inntekttype.YTELSE_FRA_OFFENTLIGE
            },
        fordel = fordel,
        beskrivelse = beskrivelse,
        tidsstempel = tidsstempel,
    )

private fun InntektsdataUtDto.tilDto() = InntektsdataDto(hendelseId.id, dato, beløp.årlig(), tidsstempel)

private fun InntektDto.årlig() = årlig.beløp.toBigDecimal()

internal fun Application.sykepengegrunnlagApi(personDao: PersonDao) {
    fun person(fødselsnummer: String): PersonUtDto? {
        val serialisertPerson = personDao.hentPersonFraFnr(fødselsnummer.toLong()) ?: return null
        return Person.gjenopprett(EmptyLog, serialisertPerson.tilPersonDto()).dto()
    }

    routing {
        authenticate {
            post("/api/sykepengegrunnlag") {
                val request = call.receive<PersonRequest>()

                withContext(Dispatchers.IO) {
                    val sykepengegrunnlag = person(request.fødselsnummer)?.let(::sykepengegrunnlag).orEmpty()
                    call.respond(SykepengegrunnlagResponse(sykepengegrunnlag))
                }
            }
        }
    }
}
