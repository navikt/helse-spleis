package no.nav.helse.spleis.tilgang

import com.github.navikt.tbd_libs.personpseudoid.Identitetsnummer
import no.nav.sykepenger.libs.ktor.auth.Saksbehandler
import org.slf4j.LoggerFactory
import org.slf4j.event.Level

internal interface Auditlogger {
    fun tillatt(
        saksbehandler: Saksbehandler,
        fødselsnummer: Identitetsnummer,
    )

    fun avslått(
        saksbehandler: Saksbehandler,
        fødselsnummer: Identitetsnummer,
    )
}

/** Sender CEF-innslag til Arcsight gjennom `auditLogger`-appenderen i logback.xml, slik spesialist og sporhund gjør. */
internal object Syslogauditlogger : Auditlogger {
    private val auditLog = LoggerFactory.getLogger("auditLogger")

    override fun tillatt(
        saksbehandler: Saksbehandler,
        fødselsnummer: Identitetsnummer,
    ) = logg(Level.INFO, saksbehandler, fødselsnummer, "")

    override fun avslått(
        saksbehandler: Saksbehandler,
        fødselsnummer: Identitetsnummer,
    ) = logg(Level.WARN, saksbehandler, fødselsnummer, " flexString1=Deny flexString1Label=Decision")

    private fun logg(
        level: Level,
        saksbehandler: Saksbehandler,
        fødselsnummer: Identitetsnummer,
        beslutning: String,
    ) {
        auditLog
            .atLevel(level)
            .log("end=${System.currentTimeMillis()} suid=${saksbehandler.navIdent.value} duid=${fødselsnummer.value}$beslutning")
    }
}
