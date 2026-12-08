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
        målinger.forEach { assertEquals(setOf("ressurs", "operasjon"), it.id.tags.map { tag -> tag.key }.toSet(), "tags for $navn") }
    }
}
