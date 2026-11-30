package no.nav.helse.spleis.tilgang

import com.github.navikt.tbd_libs.personpseudoid.Identitetsnummer
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.auth.AuthenticationChecked
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.Route
import io.ktor.server.routing.route
import io.ktor.util.AttributeKey
import no.nav.sykepenger.libs.ktor.auth.AZURE_AD_AUTHENTICATION_NAME

private val fødselsnummerKey = AttributeKey<Identitetsnummer>("fødselsnummer")

/** Fødselsnummeret som tilgangssjekken slo opp for `personPseudoId` i stien. Finnes bare i ruter under [personressurser]. */
internal val ApplicationCall.fødselsnummer: Identitetsnummer
    get() = attributes[fødselsnummerKey]

internal class PersontilgangskontrollConfig {
    lateinit var personoppslag: Personoppslag
}

private val Persontilgangskontroll =
    createRouteScopedPlugin("Persontilgangskontroll", ::PersontilgangskontrollConfig) {
        val personoppslag = pluginConfig.personoppslag
        on(AuthenticationChecked) { call ->
            if (call.response.isCommitted) return@on
            personoppslag.fødselsnummerMedTilgang(call)?.let { call.attributes.put(fødselsnummerKey, it) }
        }
    }

/**
 * Ressurser under `/api/personer/{personPseudoId}` for det nye saksbehandlingsbildet. De krever saksbehandlertoken,
 * og hvert kall får tilgangssjekk og auditlogging før handleren kjører. De andre ressursene i spleis-api berøres ikke.
 */
internal fun Route.personressurser(
    personoppslag: Personoppslag,
    build: Route.() -> Unit,
) {
    authenticate(AZURE_AD_AUTHENTICATION_NAME) {
        route("/api/personer/{personPseudoId}") {
            install(Persontilgangskontroll) { this.personoppslag = personoppslag }
            build()
        }
    }
}
