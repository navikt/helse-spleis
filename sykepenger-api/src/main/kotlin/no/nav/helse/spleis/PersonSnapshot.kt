package no.nav.helse.spleis

import io.ktor.http.ContentType
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respondBytes
import io.micrometer.core.instrument.DistributionSummary
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import no.nav.helse.etterlevelse.Regelverkslogg.Companion.EmptyLog
import no.nav.helse.person.Person
import no.nav.helse.serde.SerialisertPerson
import no.nav.helse.spleis.dao.HendelseDao
import no.nav.helse.spleis.dao.PersonDao
import no.nav.helse.spleis.dto.HendelseDTO
import no.nav.helse.spleis.speil.dto.PersonDTO
import no.nav.helse.spleis.speil.serializePersonForSpeil
import java.lang.management.ManagementFactory
import com.sun.management.ThreadMXBean as AllokeringsMXBean

/** Ressursen et kall gjelder, slik den står i taggen `ressurs`. Ressurser uten egen verdi bruker [ANNEN]. */
internal enum class Ressurs(
    val tag: String,
) {
    PERSON("person"),
    VILKARSGRUNNLAG("vilkarsgrunnlag"),
    REFUSJONER("refusjoner"),
    ANNEN("annen"),
}

/** Steget i et kall, slik det står i taggen `operasjon`. */
internal enum class Operasjon(
    val tag: String,
) {
    HENT_PERSON("hent_person"),
    HENT_SPEKEMAT("hent_spekemat"),
    DESERIALISER_PERSON("deserialiser_person"),
    BYGG_SNAPSHOT("bygg_snapshot"),
    HENT_HENDELSER("hent_hendelser"),
    MAP_TIL_API("map_til_api"),
    SERIALISER_SVAR("serialiser_svar"),
}

/**
 * Måler tid (`person_snapshot_api_seconds`) og allokerte byte (`spleis_api_allokert_bytes`) for hvert steg i et kall.
 * Allokeringen leses fra trådens allokeringsteller før og etter steget. Steget er en vanlig, ikke-suspenderende funksjon,
 * så det kjører synkront på samme tråd, og tellerne hører til samme tråd.
 */
internal class ApiMetrikker(
    private val meterRegistry: MeterRegistry,
    private val ressurs: Ressurs,
) {
    fun <R> mål(
        operasjon: Operasjon,
        block: () -> R,
    ): R {
        val allokertFør = allokertAvTråden()
        val timer = Timer.start(meterRegistry)
        return block().also {
            timer.stop(
                Timer
                    .builder("person_snapshot_api")
                    .description("Tid per steg i ressursene som gjenoppretter en person")
                    .tag("ressurs", ressurs.tag)
                    .tag("operasjon", operasjon.tag)
                    .register(meterRegistry),
            )
            val allokertEtter = allokertAvTråden()
            if (allokertFør != null && allokertEtter != null) {
                DistributionSummary
                    .builder("spleis_api_allokert_bytes")
                    .description("Byte tråden allokerte per steg i ressursene som gjenoppretter en person")
                    .baseUnit("bytes")
                    .tag("ressurs", ressurs.tag)
                    .tag("operasjon", operasjon.tag)
                    .register(meterRegistry)
                    .record((allokertEtter - allokertFør).toDouble())
            }
        }
    }

    private companion object {
        private val allokeringsteller =
            (ManagementFactory.getThreadMXBean() as? AllokeringsMXBean)
                ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }

        private fun allokertAvTråden(): Long? = allokeringsteller?.currentThreadAllocatedBytes?.takeIf { it >= 0 }
    }
}

/** Serialiserer svaret som en del av målingen, slik at `serialiser_svar` kan måles på samme tråd. */
internal suspend fun ApplicationCall.respondMålt(
    metrikker: ApiMetrikker,
    svar: Any,
) {
    val bytes = metrikker.mål(Operasjon.SERIALISER_SVAR) { objectMapper.writeValueAsBytes(svar) }
    respondBytes(bytes, ContentType.Application.Json.withCharset(Charsets.UTF_8))
}

internal fun hentSerialisertPerson(
    personDao: PersonDao,
    fødselsnummer: String,
    metrikker: ApiMetrikker,
): SerialisertPerson? = metrikker.mål(Operasjon.HENT_PERSON) { personDao.hentPersonFraFnr(fødselsnummer.toLong()) }

/** Henter person-JSON-en og gjenoppretter [Person]. Gir `null` når personen ikke finnes. */
internal fun hentOgGjenopprettPerson(
    personDao: PersonDao,
    fødselsnummer: String,
    metrikker: ApiMetrikker,
): Person? {
    val serialisertPerson = hentSerialisertPerson(personDao, fødselsnummer, metrikker) ?: return null
    return metrikker.mål(Operasjon.DESERIALISER_PERSON) { Person.gjenopprett(EmptyLog, serialisertPerson.tilPersonDto()) }
}

internal data class PersonSnapshot(
    val person: PersonDTO,
    val hendelser: List<HendelseDTO>,
)

/**
 * Henter og bygger speil-snapshotet for en person.
 */
internal fun hentPersonSnapshot(
    spekematClient: Spekematoppslag,
    personDao: PersonDao,
    hendelseDao: HendelseDao,
    fnr: String,
    callId: String,
    metrikker: ApiMetrikker,
): PersonSnapshot? {
    val personDto = hentSpeilperson(spekematClient, personDao, fnr, callId, metrikker) ?: return null
    val hendelser = metrikker.mål(Operasjon.HENT_HENDELSER) { hendelseDao.hentHendelser(fnr.toLong()) }
    return PersonSnapshot(personDto, hendelser)
}

/**
 * Bygger personen slik Speil ser den, uten hendelsene. Gir `null` når personen ikke finnes.
 */
internal fun hentSpeilperson(
    spekematClient: Spekematoppslag,
    personDao: PersonDao,
    fnr: String,
    callId: String,
    metrikker: ApiMetrikker,
): PersonDTO? {
    val serialisertPerson = hentSerialisertPerson(personDao, fnr, metrikker) ?: return null
    val spekemat = metrikker.mål(Operasjon.HENT_SPEKEMAT) { spekematClient.hentSpekemat(fnr, callId) }
    val person = metrikker.mål(Operasjon.DESERIALISER_PERSON) { Person.gjenopprett(EmptyLog, serialisertPerson.tilPersonDto()) }
    return metrikker.mål(Operasjon.BYGG_SNAPSHOT) { serializePersonForSpeil(person, spekemat) }
}
