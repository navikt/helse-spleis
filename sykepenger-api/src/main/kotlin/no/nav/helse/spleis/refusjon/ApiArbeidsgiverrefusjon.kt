package no.nav.helse.spleis.refusjon

import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

internal data class ApiArbeidsgiverrefusjon(
    val arbeidsgiver: String,
    val refusjonsopplysninger: List<ApiRefusjonsopplysning>,
)

internal data class ApiRefusjonsopplysning(
    val fom: LocalDate,
    val tom: LocalDate?,
    val belop: BigDecimal,
    val meldingsreferanseId: UUID,
)
