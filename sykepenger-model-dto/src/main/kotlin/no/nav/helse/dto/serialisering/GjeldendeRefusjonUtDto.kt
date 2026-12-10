package no.nav.helse.dto.serialisering

import no.nav.helse.dto.BeløpstidslinjeDto
import java.time.LocalDate

data class GjeldendeRefusjonUtDto(
    val organisasjonsnummer: String,
    val vedtaksperioder: List<Vedtaksperiode>,
) {
    data class Vedtaksperiode(
        val skjæringstidspunkt: LocalDate,
        val refusjonstidslinje: BeløpstidslinjeDto,
    )
}
