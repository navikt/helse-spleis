package no.nav.helse.spleis.inntektsmeldinger

import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import no.nav.helse.spleis.dao.HendelseDao
import no.nav.helse.spleis.dao.HendelseDao.LagretInntektsmelding
import no.nav.helse.spleis.respondProblem
import no.nav.helse.spleis.tilgang.fødselsnummer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException
import java.util.UUID

private data class InntektsmeldingResponse(
    val meldingsreferanseId: UUID,
    val mottattDato: LocalDateTime,
    val førsteFraværsdag: LocalDate?,
    val arbeidsgiverperioder: List<PeriodeResponse>,
    val inntektsdato: LocalDate?,
    val beregnetInntekt: Double?,
)

private data class PeriodeResponse(
    val fom: LocalDate,
    val tom: LocalDate,
)

private val organisasjonsnummer = Regex("\\d{9}")

/**
 * Inntektsmeldingene fra arbeidsgiveren som Spleis kan knytte til en periode. En inntektsmelding er med når en
 * arbeidsgiverperiode overlapper perioden, eller når første fraværsdag eller inntektsdato ligger i perioden.
 * Må ligge under `personressurser`, som gir tilgangssjekk og auditlogging.
 */
internal fun Route.inntektsmeldingerApi(hendelseDao: HendelseDao) {
    get("/inntektsmeldinger") {
        val fom = call.queryParameters["fom"]?.let(::datoOrNull)
        val tom = call.queryParameters["tom"]?.let(::datoOrNull)
        val orgnr = call.queryParameters["organisasjonsnummer"]?.takeIf { it.matches(organisasjonsnummer) }
        if (fom == null || tom == null || orgnr == null || fom > tom) {
            return@get call.respondProblem(
                HttpStatusCode.BadRequest,
                "Ugyldig forespørsel",
                "fom og tom må være datoer på formen ÅÅÅÅ-MM-DD der fom ikke er etter tom, og organisasjonsnummer må ha ni sifre",
            )
        }

        val inntektsmeldinger =
            withContext(Dispatchers.IO) { hendelseDao.hentInntektsmeldinger(call.fødselsnummer.value.toLong()) }
                .filter { it.virksomhetsnummer == orgnr && it.overlapper(fom..tom) }
                .sortedByDescending { it.mottattDato }
                .map { it.tilResponse() }

        call.respond(inntektsmeldinger)
    }
}

private fun LagretInntektsmelding.overlapper(periode: ClosedRange<LocalDate>) =
    arbeidsgiverperioder.any { it.fom <= periode.endInclusive && it.tom >= periode.start } ||
        førsteFraværsdag?.let { it in periode } == true ||
        inntektsdato?.let { it in periode } == true

private fun LagretInntektsmelding.tilResponse() =
    InntektsmeldingResponse(
        meldingsreferanseId = meldingsreferanseId,
        mottattDato = mottattDato,
        førsteFraværsdag = førsteFraværsdag,
        arbeidsgiverperioder = arbeidsgiverperioder.map { PeriodeResponse(it.fom, it.tom) },
        inntektsdato = inntektsdato,
        beregnetInntekt = beregnetInntekt,
    )

private fun datoOrNull(verdi: String) =
    try {
        LocalDate.parse(verdi)
    } catch (_: DateTimeParseException) {
        null
    }
