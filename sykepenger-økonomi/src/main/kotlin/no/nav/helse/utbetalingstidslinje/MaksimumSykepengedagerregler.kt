package no.nav.helse.utbetalingstidslinje

interface MaksimumSykepengedagerregler {
    fun maksSykepengedager(): Int

    fun maksSykepengedagerOver67(): Int

    // Antall sykepengedager etter folketrygdloven § 8-12 første ledd, og 60 dager etter fylte 67 år (§ 8-51).
    companion object {
        private const val MAKS_SYKEPENGEDAGER_OVER_67 = 60

        object NormalArbeidstaker : MaksimumSykepengedagerregler {
            override fun maksSykepengedager() = 248

            override fun maksSykepengedagerOver67() = MAKS_SYKEPENGEDAGER_OVER_67
        }

        object AndreMedlemmer : MaksimumSykepengedagerregler {
            override fun maksSykepengedager() = 250

            override fun maksSykepengedagerOver67() = MAKS_SYKEPENGEDAGER_OVER_67
        }

        object TrygdenBetalerFraFørsteDag : MaksimumSykepengedagerregler {
            override fun maksSykepengedager() = 260

            override fun maksSykepengedagerOver67() = MAKS_SYKEPENGEDAGER_OVER_67
        }
    }
}
