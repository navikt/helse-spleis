package no.nav.helse.spleis.refusjon

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.openapi.jsonSchema
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.openapi.describe
import io.ktor.utils.io.ExperimentalKtorApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import no.nav.helse.spleis.ApiMetrikker
import no.nav.helse.spleis.ApiProblemDetails
import no.nav.helse.spleis.Operasjon
import no.nav.helse.spleis.dao.PersonDao
import no.nav.helse.spleis.hentOgGjenopprettPerson
import no.nav.helse.spleis.respondMålt
import no.nav.helse.spleis.respondProblem
import no.nav.helse.spleis.speil.builders.IArbeidsgiverrefusjon
import no.nav.helse.spleis.speil.builders.SpeilGenerasjonerBuilder
import no.nav.helse.spleis.tilgang.fødselsnummer
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID

/**
 * De gjeldende refusjonsopplysningene for et sykefraværstilfelle, slik Speil viser dem i dag. Refusjonen er ikke en del
 * av vilkårsgrunnlaget i Spleis, men ligger på behandlingene, så svaret kan endre seg uten at vilkårsgrunnlaget gjør det.
 */
@OptIn(ExperimentalKtorApi::class)
internal fun Route.refusjonApi(
    personDao: PersonDao,
    metrikker: ApiMetrikker,
) {
    get("/sykefravaerstilfeller/{skjaeringstidspunkt}/refusjoner") {
        val skjæringstidspunkt =
            call.parameters["skjaeringstidspunkt"]?.let(::datoOrNull)
                ?: return@get call.respondProblem(
                    HttpStatusCode.BadRequest,
                    "Ugyldig forespørsel",
                    "skjaeringstidspunkt må være en dato (ÅÅÅÅ-MM-DD)",
                )
        val fødselsnummer = call.fødselsnummer.value
        val refusjoner =
            withContext(Dispatchers.IO) {
                hentRefusjoner(personDao, fødselsnummer, metrikker)[skjæringstidspunkt]
            } ?: return@get call.respondProblem(HttpStatusCode.NotFound, "Ikke funnet", "Fant ikke sykefraværstilfellet")
        withContext(Dispatchers.IO) {
            val svar = metrikker.mål(Operasjon.MAP_TIL_API) { refusjoner.map { it.tilApi() } }
            call.respondMålt(metrikker, svar)
        }
    }.describe {
        tag("refusjon")
        operationId = "hentRefusjoner"
        summary = "Henter refusjonsopplysningene for et sykefraværstilfelle"
        description =
            "De gjeldende refusjonsopplysningene per arbeidsgiver. Refusjonen er ikke en del av vilkårsgrunnlaget, så svaret kan endre seg etter en overstyring."
        parameters {
            path("personPseudoId") { schema = jsonSchema<UUID>() }
            path("skjaeringstidspunkt") { schema = jsonSchema<LocalDate>() }
        }
        responses {
            HttpStatusCode.OK { schema = jsonSchema<List<ApiArbeidsgiverrefusjon>>() }
            listOf(HttpStatusCode.BadRequest, HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden, HttpStatusCode.NotFound).forEach { status ->
                status { ContentType.Application.ProblemJson { schema = jsonSchema<ApiProblemDetails>() } }
            }
        }
    }
}

private fun hentRefusjoner(
    personDao: PersonDao,
    fødselsnummer: String,
    metrikker: ApiMetrikker,
): Map<LocalDate, List<IArbeidsgiverrefusjon>> {
    val person = hentOgGjenopprettPerson(personDao, fødselsnummer, metrikker) ?: return emptyMap()
    return metrikker.mål(Operasjon.BYGG_SNAPSHOT) {
        person
            .dto()
            .arbeidsgivere
            .flatMap { SpeilGenerasjonerBuilder.gjeldendeRefusjonsopplysninger(it).entries }
            .groupBy({ it.key }, { it.value })
    }
}

private fun datoOrNull(verdi: String): LocalDate? =
    try {
        LocalDate.parse(verdi)
    } catch (_: DateTimeParseException) {
        null
    }

private fun IArbeidsgiverrefusjon.tilApi() =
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
