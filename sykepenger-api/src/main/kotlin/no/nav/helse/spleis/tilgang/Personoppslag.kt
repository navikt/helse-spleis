package no.nav.helse.spleis.tilgang

import com.github.navikt.tbd_libs.access_token.AccessTokenException
import com.github.navikt.tbd_libs.personpseudoid.Identitetsnummer
import com.github.navikt.tbd_libs.personpseudoid.PersonPseudoId
import com.github.navikt.tbd_libs.personpseudoid.PersonPseudoIdProvider
import com.github.navikt.tbd_libs.populasjonstilgang.api.PopulasjonstilgangskontrollProvider
import com.github.navikt.tbd_libs.populasjonstilgang.api.TilgangskontrollResultat
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.principal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import no.nav.helse.spleis.respondProblem
import no.nav.sykepenger.libs.ktor.auth.SaksbehandlerPrincipal
import no.nav.sykepenger.libs.ktor.auth.Tilgang
import org.slf4j.LoggerFactory
import tools.jackson.core.JacksonException
import java.io.IOException

private val logger = LoggerFactory.getLogger(Personoppslag::class.java)

internal class Personoppslag(
    private val personProvider: PersonPseudoIdProvider,
    private val tilgangskontroll: PopulasjonstilgangskontrollProvider,
    private val auditlogger: Auditlogger,
) {
    /**
     * Slår opp fødselsnummeret til `personPseudoId` i stien og sjekker at saksbehandleren har lesetilgang og
     * populasjonstilgang til personen. Hvert oppslag på en person som finnes, auditlogges, også når tilgangen mangler.
     * Svarer med problem details og gir `null` når kallet ikke skal få persondata.
     */
    suspend fun fødselsnummerMedTilgang(call: ApplicationCall): Identitetsnummer? {
        val principal =
            call.principal<SaksbehandlerPrincipal>()
                ?: return null.also { call.respondProblem(HttpStatusCode.Unauthorized, "Ikke innlogget", "Kallet krever et gyldig token") }
        val pseudoId = call.parameters["personPseudoId"]?.let(::personPseudoIdOrNull) ?: return null.also { call.respondPersonIkkeFunnet() }
        val fødselsnummer =
            withContext(Dispatchers.IO) { personProvider.finnIdentitetsnummer(pseudoId) }
                ?: return null.also { call.respondPersonIkkeFunnet() }

        if (!principal.harTilgang(Tilgang.Les)) {
            logger.info("403: saksbehandler mangler lesetilgang")
            auditlogger.avslått(principal.saksbehandler, fødselsnummer)
            return null.also { call.respondManglerTilgang("Saksbehandleren mangler lesetilgang") }
        }

        return when (val resultat = kontrollerTilgang(principal, fødselsnummer)) {
            TilgangskontrollResultat.Ok -> {
                auditlogger.tillatt(principal.saksbehandler, fødselsnummer)
                fødselsnummer
            }
            TilgangskontrollResultat.IdentIkkeFunnet -> {
                auditlogger.avslått(principal.saksbehandler, fødselsnummer)
                null.also { call.respondPersonIkkeFunnet() }
            }
            is TilgangskontrollResultat.ManglerTilgang -> {
                logger.info("403: populasjonstilgangskontrollen ga avslag: {}", resultat.tilgangSomMangler.name)
                avslå(call, principal, fødselsnummer)
            }
            is TilgangskontrollResultat.UventetFeil -> {
                logger.warn("403: tilgangskontrollen feilet uventet: {}", resultat.menneskeligLesbarForklaring)
                avslå(call, principal, fødselsnummer)
            }
            null -> avslå(call, principal, fødselsnummer)
        }
    }

    private suspend fun avslå(
        call: ApplicationCall,
        principal: SaksbehandlerPrincipal,
        fødselsnummer: Identitetsnummer,
    ): Identitetsnummer? {
        auditlogger.avslått(principal.saksbehandler, fødselsnummer)
        return null.also { call.respondManglerTilgang("Saksbehandleren har ikke tilgang til personen") }
    }

    /** Gir `null` når tilgangskontrollen ikke kunne fullføres. Det behandles som manglende tilgang. */
    private suspend fun kontrollerTilgang(
        principal: SaksbehandlerPrincipal,
        fødselsnummer: Identitetsnummer,
    ): TilgangskontrollResultat? =
        try {
            withContext(Dispatchers.IO) { tilgangskontroll.kontrollerKjerneTilgang(principal.accessToken.value, fødselsnummer.value) }
        } catch (ex: Exception) {
            when (ex) {
                is IOException, is AccessTokenException, is JacksonException -> null
                is InterruptedException -> null.also { Thread.currentThread().interrupt() }
                else -> throw ex
            }.also { logger.warn("403: tilgangskontrollen kunne ikke fullføres", ex) }
        }
}

private fun personPseudoIdOrNull(verdi: String): PersonPseudoId? =
    try {
        PersonPseudoId.fraString(verdi)
    } catch (_: IllegalArgumentException) {
        null
    }

private suspend fun ApplicationCall.respondManglerTilgang(detail: String) =
    respondProblem(HttpStatusCode.Forbidden, "Mangler tilgang", detail)

private suspend fun ApplicationCall.respondPersonIkkeFunnet() = respondProblem(HttpStatusCode.NotFound, "Ikke funnet", "Fant ikke personen")
