package no.nav.helse.utbetalingstidslinje

// Antall sykepengedager etter folketrygdloven § 8-12 første ledd, og etter fylte 67 år (§ 8-51).
data class MaksimumSykepengedagerregler(
    val maksSykepengedager: Int,
    val maksSykepengedagerOver67: Int = 60,
) {
    companion object {
        val NormalArbeidstaker = MaksimumSykepengedagerregler(maksSykepengedager = 248)
        val AndreMedlemmer = MaksimumSykepengedagerregler(maksSykepengedager = 250)
        val TrygdenBetalerFraFørsteDag = MaksimumSykepengedagerregler(maksSykepengedager = 260)
    }
}
