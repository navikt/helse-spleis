package no.nav.helse.serde.migration

import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode

internal class V351SykUtenforEøsTilSykedag : JsonMigration(version = 351) {
    override val description = "gjør dagtypen syk utenfor EØS om til sykedag"

    override fun doMigration(
        jsonNode: ObjectNode,
        meldingerSupplier: MeldingerSupplier,
    ) {
        jsonNode.path("arbeidsgivere").forEach { arbeidsgiver ->
            arbeidsgiver.path("sykdomshistorikk").forEach { element ->
                migrerSykdomstidslinje(element.path("hendelseSykdomstidslinje"))
                migrerSykdomstidslinje(element.path("beregnetSykdomstidslinje"))
            }
            arbeidsgiver.path("vedtaksperioder").forEach { migrerVedtaksperiode(it) }
            arbeidsgiver.path("forkastede").forEach { migrerVedtaksperiode(it.path("vedtaksperiode")) }
        }
    }

    private fun migrerVedtaksperiode(vedtaksperiode: JsonNode) {
        vedtaksperiode.path("behandlinger").forEach { behandling ->
            behandling.path("endringer").forEach { endring ->
                migrerSykdomstidslinje(endring.path("sykdomstidslinje"))
            }
        }
    }

    private fun migrerSykdomstidslinje(sykdomstidslinje: JsonNode) {
        sykdomstidslinje
            .path("dager")
            .filter { it.path("type").asString() == "SYK_UTENFOR_EØS" }
            .forEach { (it as ObjectNode).put("type", "SYKEDAG") }
    }
}
