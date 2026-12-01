package no.nav.helse.serde.migration

import tools.jackson.databind.node.ObjectNode
import java.util.*

internal class V350LeggeTilSykepengegrunnlagId : JsonMigration(version = 350) {
    override val description = "Legger til sykepengegrunnlagId på alle komplette vilkårsgrunnlag"

    override fun doMigration(
        jsonNode: ObjectNode,
        meldingerSupplier: MeldingerSupplier,
    ) {
        jsonNode.path("vilkårsgrunnlagHistorikk").forEach { historikkInnslag ->
            historikkInnslag.path("vilkårsgrunnlag").forEach { vilkårsgrunnlag ->
                vilkårsgrunnlag as ObjectNode
                if (vilkårsgrunnlag["type"].asText() == "Rettighetskategori") return@forEach
                val vilkårsgrunnlagId = vilkårsgrunnlag["vilkårsgrunnlagId"].asText()
                vilkårsgrunnlag.put(
                    "sykepengegrunnlagId",
                    UUID.nameUUIDFromBytes("$vilkårsgrunnlagId:Sykepengegrunnlag".toByteArray()).toString(),
                )
            }
        }
    }
}
