plugins {
    id("no.nav.sykepenger.deployable")
}

sykepengerDeployable {
    mainClass = "no.nav.helse.spleis.AppKt"
    imageName = "helse-spleis-api"
}

dependencies {
    implementation(project(":sykepenger-model"))
    implementation(project(":sykepenger-serde"))
    implementation(project(":sykepenger-api-rest"))
    implementation(project(":sykepenger-api-dto"))
    implementation(libs.tbd.naisful.app)
    implementation(libs.tbd.naisful.postgres)
    implementation(libs.tbd.azure.token.client.default)
    implementation(libs.tbd.retry)
    implementation(libs.bundles.jackson)
    implementation(libs.bundles.logging) {
        exclude("tools.jackson.core")
        exclude("tools.jackson.dataformat")
    }

    implementation(libs.bundles.database)
    implementation(libs.cloudsql)

    implementation(libs.ktor.serialization.jackson3)
    implementation(libs.ktor.server.auth)
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.server.auth.jwt) {
        exclude(group = "junit")
    }
    implementation(libs.sykepenger.libs.ktor.auth)
    implementation(libs.sykepenger.libs.ktor.openapi)
    implementation(libs.tbd.access.token.provider.texas)
    implementation(libs.tbd.person.pseudo.id)
    implementation(libs.tbd.populasjonstilgangskontroll.provider.api)
    implementation(libs.tbd.populasjonstilgangskontroll.provider.tilgangsmaskinen)
    implementation(libs.logback.syslog4j)

    testImplementation(testFixtures(project(":sykepenger-primitiver")))
    testImplementation(project(":sykepenger-mediators")) // for å få tilgang på db/migrations-filene
    testImplementation(libs.bundles.flyway)

    testImplementation(libs.tbd.naisful.test.app)
    testImplementation(libs.awaitility)
    testImplementation(libs.mockk)
    testImplementation(libs.jsonassert)
    testImplementation(testFixtures(libs.sykepenger.libs.ktor.openapi))

    testImplementation(libs.tbd.mock.http.client)
    testImplementation(libs.tbd.signed.jwt.issuer.test) {
        // Jetty-BOM-en fra sykepenger-pluginene gir Jetty 12, så bruk WireMock-varianten for Jetty 12
        exclude(group = "org.wiremock", module = "wiremock")
    }
    testImplementation(libs.wiremock)
    testImplementation(libs.ktor.server.test.host)

    testImplementation(libs.spekemat.fabrikk)

    // for å kunne gjenopprette personer fra json
    testImplementation(project(":sykepenger-serde"))
}
