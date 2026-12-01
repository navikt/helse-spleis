package no.nav.helse.serde.migration

import org.junit.jupiter.api.Test

internal class V351SykUtenforEøsTilSykedagTest : MigrationTest(V351SykUtenforEøsTilSykedag()) {
    @Test
    fun `gjør syk utenfor EØS om til sykedager i alle sykdomstidslinjer`() {
        assertMigration("/migrations/351/expected.json", "/migrations/351/original.json")
    }
}
