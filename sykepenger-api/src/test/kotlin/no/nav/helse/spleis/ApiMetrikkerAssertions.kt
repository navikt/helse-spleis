package no.nav.helse.spleis

import io.micrometer.core.instrument.MeterRegistry
import kotlin.test.assertEquals

/** Sjekker at hvert steg har publisert tid og allokering for ressursen, og at taggene bare er `ressurs` og `operasjon`. */
internal fun assertApiMetrikker(
    meterRegistry: MeterRegistry,
    ressurs: String,
    operasjoner: Set<String>,
) {
    listOf("person_snapshot_api", "spleis_api_allokert_bytes").forEach { navn ->
        val målinger = meterRegistry.find(navn).tag("ressurs", ressurs).meters()
        assertEquals(operasjoner, målinger.map { it.id.getTag("operasjon") }.toSet(), "operasjoner for $navn")
        målinger.forEach {
            assertEquals(
                setOf("ressurs", "operasjon"),
                it.id.tags
                    .map { tag -> tag.key }
                    .toSet(),
                "tags for $navn",
            )
        }
    }
}

private val størrelsesmetrikker =
    setOf(
        "spleis_api_person_json_bytes",
        "spleis_api_hendelser_antall",
        "spleis_api_hendelser_bytes",
        "spleis_api_snapshot_storrelse",
        "spleis_api_svar_bytes",
    )

/**
 * Sjekker at akkurat [metrikker] av størrelsesmetrikkene er publisert for ressursen, med taggen `ressurs`,
 * og at `spleis_api_snapshot_storrelse` har taggen `del` med verdiene i [deler].
 */
internal fun assertStørrelsesmetrikker(
    meterRegistry: MeterRegistry,
    ressurs: String,
    metrikker: Set<String>,
    deler: Set<String> = emptySet(),
) {
    val publisert =
        størrelsesmetrikker
            .filter {
                meterRegistry
                    .find(it)
                    .tag("ressurs", ressurs)
                    .meters()
                    .isNotEmpty()
            }.toSet()
    assertEquals(metrikker, publisert, "størrelsesmetrikker for $ressurs")
    publisert.forEach { navn ->
        val forventedeTags = if (navn == "spleis_api_snapshot_storrelse") setOf("ressurs", "del") else setOf("ressurs")
        meterRegistry.find(navn).tag("ressurs", ressurs).meters().forEach {
            assertEquals(
                forventedeTags,
                it.id.tags
                    .map { tag -> tag.key }
                    .toSet(),
                "tags for $navn",
            )
        }
    }
    val publiserteDeler =
        meterRegistry
            .find("spleis_api_snapshot_storrelse")
            .tag("ressurs", ressurs)
            .meters()
            .map { it.id.getTag("del") }
            .toSet()
    assertEquals(deler, publiserteDeler, "deler for spleis_api_snapshot_storrelse")
}

internal val alleSnapshotdeler =
    setOf("vedtaksperioder", "behandlinger", "generasjoner", "perioder_i_generasjoner", "tidslinjedager", "spekemat_rader")
