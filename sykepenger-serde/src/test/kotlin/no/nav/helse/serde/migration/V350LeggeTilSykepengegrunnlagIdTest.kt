package no.nav.helse.serde.migration

import org.junit.jupiter.api.Test

internal class V350LeggeTilSykepengegrunnlagIdTest : MigrationTest(V350LeggeTilSykepengegrunnlagId()) {
    @Test
    fun `Legger på deterministisk sykepengegrunnlagId på vilkårsgrunnlag fra Spleis og Infotrygd, men ikke på rettighetskategorigrunnlag`() {
        assertMigration("/migrations/350/expected.json", "/migrations/350/original.json")
    }
}
