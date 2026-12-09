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
import no.nav.helse.spleis.dao.HentedeHendelser
import no.nav.helse.spleis.dao.PersonDao
import no.nav.helse.spleis.dto.HendelseDTO
import no.nav.helse.spleis.speil.SpekematDTO
import no.nav.helse.spleis.speil.dto.PersonDTO
import no.nav.helse.spleis.speil.serializePersonForSpeil
import org.slf4j.LoggerFactory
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

/** Det som telles i snapshotet, slik det står i taggen `del` på `spleis_api_snapshot_storrelse`. */
internal enum class Snapshotdel(
    val tag: String,
) {
    VEDTAKSPERIODER("vedtaksperioder"),
    BEHANDLINGER("behandlinger"),
    GENERASJONER("generasjoner"),
    PERIODER_I_GENERASJONER("perioder_i_generasjoner"),
    TIDSLINJEDAGER("tidslinjedager"),
    SPEKEMAT_RADER("spekemat_rader"),
}

private val tungeKallLogger = LoggerFactory.getLogger("no.nav.helse.spleis.TungeKall")

/**
 * Måler tid (`person_snapshot_api_seconds`) og allokerte byte (`spleis_api_allokert_bytes`) for hvert steg i et kall.
 * Allokeringen leses fra trådens allokeringsteller før og etter steget. Steget er en vanlig, ikke-suspenderende funksjon,
 * så det kjører synkront på samme tråd, og tellerne hører til samme tråd.
 *
 * Registrerer også størrelsen på personen, hendelsene, snapshotet og svaret (`spleis_api_*_bytes`, `spleis_api_hendelser_antall`
 * og `spleis_api_snapshot_storrelse`).
 */
internal class ApiMetrikker(
    private val meterRegistry: MeterRegistry,
    val ressurs: Ressurs,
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

    fun personJson(bytes: Long) = størrelse("spleis_api_person_json_bytes", "Størrelsen på person-JSON-en fra databasen", "bytes", bytes)

    fun hendelser(hendelser: HentedeHendelser) {
        størrelse("spleis_api_hendelser_antall", "Antall hendelser som hentes", null, hendelser.antall.toLong())
        størrelse("spleis_api_hendelser_bytes", "Størrelsen på JSON-ene til hendelsene som hentes, til sammen", "bytes", hendelser.bytes)
    }

    fun snapshot(størrelser: Map<Snapshotdel, Int>) =
        størrelser.forEach { (del, antall) ->
            størrelse(
                "spleis_api_snapshot_storrelse",
                "Antall av hver del i snapshotet som ble bygget",
                null,
                antall.toLong(),
                "del" to del.tag,
            )
        }

    fun svar(bytes: Int) = størrelse("spleis_api_svar_bytes", "Størrelsen på det serialiserte svaret", "bytes", bytes.toLong())

    private fun størrelse(
        navn: String,
        beskrivelse: String,
        enhet: String?,
        verdi: Long,
        vararg ekstraTags: Pair<String, String>,
    ) = DistributionSummary
        .builder(navn)
        .description(beskrivelse)
        .baseUnit(enhet)
        .tag("ressurs", ressurs.tag)
        .apply { ekstraTags.forEach { (nøkkel, tagverdi) -> tag(nøkkel, tagverdi) } }
        .register(meterRegistry)
        .record(verdi.toDouble())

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
    metrikker.svar(bytes.size)
    respondBytes(bytes, ContentType.Application.Json.withCharset(Charsets.UTF_8))
}

/** Henter person-JSON-en. Det er her et tungt kall starter, så størrelsen måles og logges med `callId` fra MDC. */
internal fun hentSerialisertPerson(
    personDao: PersonDao,
    fødselsnummer: String,
    metrikker: ApiMetrikker,
): SerialisertPerson? {
    val serialisertPerson = metrikker.mål(Operasjon.HENT_PERSON) { personDao.hentPersonFraFnr(fødselsnummer.toLong()) } ?: return null
    val bytes = serialisertPerson.json.antallUtf8Byte()
    metrikker.personJson(bytes)
    tungeKallLogger.info("Tungt kall startet: ressurs={} person_json_bytes={}", metrikker.ressurs.tag, bytes)
    return serialisertPerson
}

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
    metrikker.hendelser(hendelser)
    return PersonSnapshot(personDto, hendelser.hendelser)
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
    val personDto = metrikker.mål(Operasjon.BYGG_SNAPSHOT) { serializePersonForSpeil(person, spekemat) }
    val størrelser = snapshotstørrelser(personDto, spekemat)
    metrikker.snapshot(størrelser)
    tungeKallLogger.info(
        "Snapshot bygget: ressurs={} vedtaksperioder={} behandlinger={}",
        metrikker.ressurs.tag,
        størrelser.getValue(Snapshotdel.VEDTAKSPERIODER),
        størrelser.getValue(Snapshotdel.BEHANDLINGER),
    )
    return personDto
}

private fun snapshotstørrelser(
    person: PersonDTO,
    spekemat: SpekematDTO,
): Map<Snapshotdel, Int> {
    val generasjoner = person.arbeidsgivere.flatMap { it.generasjoner }
    val perioder = generasjoner.flatMap { it.perioder }
    return mapOf(
        Snapshotdel.VEDTAKSPERIODER to perioder.distinctBy { it.vedtaksperiodeId }.size,
        Snapshotdel.BEHANDLINGER to perioder.distinctBy { it.behandlingId }.size,
        Snapshotdel.GENERASJONER to generasjoner.size,
        Snapshotdel.PERIODER_I_GENERASJONER to perioder.size,
        Snapshotdel.TIDSLINJEDAGER to perioder.sumOf { it.sammenslåttTidslinje.size },
        Snapshotdel.SPEKEMAT_RADER to spekemat.pakker.sumOf { it.rader.size },
    )
}

/** Antall byte strengen blir i UTF-8, uten å kode den. */
internal fun String.antallUtf8Byte(): Long {
    var bytes = 0L
    var i = 0
    while (i < length) {
        val tegn = this[i]
        bytes +=
            when {
                tegn.code < 0x80 -> 1
                tegn.code < 0x800 -> 2
                tegn.isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate() -> 4.also { i++ }
                else -> 3
            }
        i++
    }
    return bytes
}
