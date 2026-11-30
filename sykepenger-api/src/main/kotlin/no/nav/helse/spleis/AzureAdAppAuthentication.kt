package no.nav.helse.spleis

import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.jwt
import no.nav.helse.spleis.config.AzureAdAppConfig
import no.nav.sykepenger.libs.ktor.auth.AZURE_AD_AUTHENTICATION_NAME
import no.nav.sykepenger.libs.ktor.auth.AzureAdConfig
import no.nav.sykepenger.libs.ktor.auth.TilgangsgrupperTilTilganger
import no.nav.sykepenger.libs.ktor.auth.configureJwtAuthentication

/**
 * Standardprovideren godtar alle token til spleis-api og brukes av de eksisterende ressursene.
 * Ressursene for personer under `/api/personer/{personPseudoId}` bruker [AZURE_AD_AUTHENTICATION_NAME],
 * som bare godtar saksbehandlertoken og gir saksbehandlerens tilganger.
 */
internal fun Application.azureAdAppAuthentication(
    appConfig: AzureAdAppConfig,
    saksbehandlerConfig: AzureAdConfig,
    tilgangsgrupper: TilgangsgrupperTilTilganger,
) {
    install(Authentication) {
        jwt {
            appConfig.configureVerification(this)
        }
    }
    configureJwtAuthentication(saksbehandlerConfig, tilgangsgrupper)
}
