package no.nav.helse.spleis

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import no.nav.sykepenger.libs.ktor.openapi.assertOpenApiSnapshot
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertEquals

internal class OpenApiTest : AbstractApiTest() {
    @Test
    fun `OpenAPI-specen er lik snapshoten`() =
        blackboxTestApplication({}) {
            val response = client.get("/api/openapi.json")

            assertEquals(HttpStatusCode.OK, response.status)
            assertOpenApiSnapshot(response.bodyAsText(), Path.of("src/test/resources/openapi/spleis-api.json"))
        }
}
