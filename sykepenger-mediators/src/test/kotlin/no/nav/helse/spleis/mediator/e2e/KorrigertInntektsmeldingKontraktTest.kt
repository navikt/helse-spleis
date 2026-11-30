package no.nav.helse.spleis.mediator.e2e

import no.nav.helse.hendelser.til
import no.nav.helse.januar
import no.nav.helse.spleis.mediator.e2e.KontraktAssertions.assertUtgåendeMelding
import org.intellij.lang.annotations.Language
import org.junit.jupiter.api.Test

internal class KorrigertInntektsmeldingKontraktTest : AbstractEndToEndMediatorTest() {
    @Test
    fun `korrigert inntektsmelding`() {
        nyttVedtak()
        val (inntektsmeldingId, _) = sendNavNoSelvbestemtInntektsmelding(listOf(1.januar til 16.januar), beregnetInntekt = INNTEKT * 1.1)

        @Language("JSON")
        val forventet = """
        {
            "@event_name": "korrigert_inntektsmelding",
            "fødselsnummer": "$UNG_PERSON_FNR_2018",
            "skjæringstidspunkt": "2018-01-01",
            "orgnummer": "$ORGNUMMER",
            "inntektsmeldingMeldingsreferanseId": "$inntektsmeldingId"
        }
        """
        testRapid.assertUtgåendeMelding(forventet)
    }
}
