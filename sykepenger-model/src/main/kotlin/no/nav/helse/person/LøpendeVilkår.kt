package no.nav.helse.person

import no.nav.helse.utbetalingstidslinje.Begrunnelse

enum class LøpendeVilkår(
    internal val begrunnelse: Begrunnelse,
) {
    Oppholdskrav(Begrunnelse.Oppholdskrav),
}
