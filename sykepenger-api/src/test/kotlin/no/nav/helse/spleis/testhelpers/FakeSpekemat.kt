package no.nav.helse.spleis.testhelpers

import no.nav.helse.spleis.Spekematoppslag
import no.nav.helse.spleis.speil.SpekematDTO

internal class FakeSpekemat : Spekematoppslag {
    private val pølsepakker = mutableMapOf<String, SpekematDTO>()

    fun leggTil(
        fnr: String,
        spekemat: SpekematDTO,
    ) {
        pølsepakker[fnr] = spekemat
    }

    override fun hentSpekemat(
        fnr: String,
        callId: String,
    ) = pølsepakker[fnr] ?: SpekematDTO(pakker = emptyList())
}
