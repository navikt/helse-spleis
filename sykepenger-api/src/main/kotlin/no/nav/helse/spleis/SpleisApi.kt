package no.nav.helse.spleis

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.plugins.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import no.nav.helse.dto.SpannerPersonDto
import no.nav.helse.dto.tilSpannerPersonDto
import no.nav.helse.etterlevelse.Regelverkslogg.Companion.EmptyLog
import no.nav.helse.person.Person
import no.nav.helse.spleis.dao.HendelseDao
import no.nav.helse.spleis.dao.PersonDao
import no.nav.helse.spleis.dao.SendtDao
import no.nav.helse.spleis.dao.SendtDao.Companion.responseJson
import java.util.*

internal fun Application.spannerApi(
    hendelseDao: HendelseDao,
    personDao: PersonDao,
    sendtDao: SendtDao,
) {
    routing {
        authenticate {
            post("/api/person-json") {
                val request = call.receive<PersonRequest>()
                withContext(Dispatchers.IO) {
                    val serialisertPerson =
                        personDao.hentPersonFraFnr(request.fødselsnummer.toLong())
                            ?: throw NotFoundException("Kunne ikke finne person for fødselsnummer")
                    val dto = serialisertPerson.tilPersonDto()
                    val person = Person.gjenopprett(EmptyLog, dto)
                    call.respond(person.dto().tilSpannerPersonDto())
                }
            }

            post("/api/serialisert-person") {
                val request = call.receive<PersonRequest>()
                withContext(Dispatchers.IO) {
                    val serialisertPerson =
                        personDao.hentPersonFraFnr(request.fødselsnummer.toLong())
                            ?: throw NotFoundException("Kunne ikke finne person for fødselsnummer")
                    call.respondText(serialisertPerson.json, ContentType.Application.Json)
                }
            }

            post("/api/vedtaksperiode/{vedtaksperiodeId}") {
                val vedtaksperiodeId =
                    call.parameters["vedtaksperiodeId"] ?: throw IllegalArgumentException("Kall Mangler vedtaksperiodeId")

                val request = call.receive<PersonRequest>()
                withContext(Dispatchers.IO) {
                    val serialisertPerson =
                        personDao.hentPersonFraFnr(request.fødselsnummer.toLong())
                            ?: throw NotFoundException("Kunne ikke finne person for fødselsnummer")
                    val dto = serialisertPerson.tilPersonDto()
                    val person = Person.gjenopprett(EmptyLog, dto)
                    val personDto = person.dto().tilSpannerPersonDto()

                    val vedtaksperiode =
                        personDto.arbeidsgivere.firstNotNullOfOrNull { arbeidsgiver ->
                            arbeidsgiver.vedtaksperioder.find { it.id.toString() == vedtaksperiodeId }?.let { vedtaksperiode ->
                                VedtaksperiodeResponse(
                                    organisasjonsnummer = arbeidsgiver.organisasjonsnummer,
                                    yrkesaktivitetstype = arbeidsgiver.yrkesaktivitetstype,
                                    vedtaksperiode = vedtaksperiode,
                                    vilkårsgrunnlag = personDto.gjeldendeVilkårsgrunnlag(vedtaksperiode),
                                )
                            }
                        } ?: throw NotFoundException("Kunne ikke finne vedtaksperiode for vedtaksperiodeId = $vedtaksperiodeId")

                    call.respond(vedtaksperiode)
                }
            }

            get("/api/hendelse-json/{hendelse}") {
                withContext(Dispatchers.IO) {
                    val hendelseId = call.parameters["hendelse"] ?: throw IllegalArgumentException("Kall Mangler hendelse referanse")

                    val meldingsReferanse =
                        try {
                            UUID.fromString(hendelseId)
                        } catch (_: IllegalArgumentException) {
                            throw BadRequestException("meldingsreferanse bør/skal være en UUID")
                        }

                    val hendelse =
                        hendelseDao.hentHendelse(meldingsReferanse)
                            ?: throw NotFoundException("Kunne ikke finne hendelse for hendelsereferanse = $hendelseId")

                    call.respondText(hendelse, ContentType.Application.Json)
                }
            }

            get("/api/sendte-meldinger/{forarsaketAv}") {
                withContext(Dispatchers.IO) {
                    val hendelseId = call.parameters["forarsaketAv"] ?: throw IllegalArgumentException("Kall Mangler forarsaketAv")

                    val forarsaketAv =
                        try {
                            UUID.fromString(hendelseId)
                        } catch (_: IllegalArgumentException) {
                            throw BadRequestException("forarsaketAv skal være en UUID")
                        }

                    val sendteMeldinger = sendtDao.sendteMeldinger(forarsaketAv)

                    call.respondText(sendteMeldinger.responseJson(), ContentType.Application.Json)
                }
            }
        }
    }
}

private data class VedtaksperiodeResponse(
    val organisasjonsnummer: String,
    val yrkesaktivitetstype: SpannerPersonDto.ArbeidsgiverData.YrkesaktivitetstypeData,
    @get:JsonUnwrapped
    val vedtaksperiode: SpannerPersonDto.ArbeidsgiverData.VedtaksperiodeData,
    val vilkårsgrunnlag: SpannerPersonDto.VilkårsgrunnlagElementData?,
)

private fun SpannerPersonDto.gjeldendeVilkårsgrunnlag(
    vedtaksperiode: SpannerPersonDto.ArbeidsgiverData.VedtaksperiodeData,
): SpannerPersonDto.VilkårsgrunnlagElementData? {
    val vilkårsgrunnlagId =
        vedtaksperiode.behandlinger
            .last()
            .endringer
            .last()
            .vilkårsgrunnlagId ?: return null
    return vilkårsgrunnlagHistorikk
        .flatMap { it.vilkårsgrunnlag }
        .firstOrNull { it.vilkårsgrunnlagId == vilkårsgrunnlagId }
}

@JsonIgnoreProperties(ignoreUnknown = true)
private data class PersonRequest(
    val fødselsnummer: String,
)
