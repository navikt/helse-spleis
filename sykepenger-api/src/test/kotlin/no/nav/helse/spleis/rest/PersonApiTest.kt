package no.nav.helse.spleis.rest

import com.github.navikt.tbd_libs.naisful.test.TestContext
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.mockk.every
import io.mockk.mockk
import no.nav.helse.Alder.Companion.alder
import no.nav.helse.Personidentifikator
import no.nav.helse.etterlevelse.Regelverkslogg.Companion.EmptyLog
import no.nav.helse.nyttFødselsnummer
import no.nav.helse.person.EventBus
import no.nav.helse.person.Person
import no.nav.helse.spleis.AbstractSpleisApiTest
import no.nav.helse.spleis.SpekematClient
import no.nav.helse.spleis.alleSnapshotdeler
import no.nav.helse.spleis.assertApiMetrikker
import no.nav.helse.spleis.assertStørrelsesmetrikker
import no.nav.helse.spleis.testhelpers.FakeSpekemat
import no.nav.helse.spleis.objectMapper
import no.nav.helse.spleis.testhelpers.Spekemat
import no.nav.helse.spleis.testhelpers.TestObservatør
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skyscreamer.jsonassert.JSONAssert
import org.skyscreamer.jsonassert.JSONCompareMode.STRICT
import kotlin.test.assertTrue

internal class PersonApiTest : AbstractSpleisApiTest() {
    @Test
    fun `ugyldig fødselsnummer gir 400`() =
        spleisApiTestApplication {
            hentPerson("""{"fødselsnummer":"tullball"}""", HttpStatusCode.BadRequest)
            hentPerson("""{}""", HttpStatusCode.BadRequest)
        }

    @Test
    fun `person som ikke finnes returnerer en tom person`() =
        spleisApiTestApplication {
            val fødselsnummer = "40440440440"
            val body =
                hentPerson(
                    body = """{"fødselsnummer":"$fødselsnummer"}""",
                    forventetStatus = HttpStatusCode.OK,
                )
            val person = objectMapper.readTree(body)
            assertEquals(fødselsnummer, person["fodselsnummer"].asText())
            assertEquals("[]", person["arbeidsgivere"].toString())
            assertTrue(person["dodsdato"].isNull)
            assertEquals("[]", person["vilkarsgrunnlag"].toString())
        }

    @Test
    fun `REST-payloaden for en person har forventet form`() {
        val spekemat = Spekemat()
        observatør = TestObservatør()
        val eventBus =
            EventBus().apply {
                register(spekemat)
                register(observatør)
            }
        person = Person(Personidentifikator(UNG_PERSON_FNR), UNG_PERSON_FØDSELSDATO.alder, EmptyLog)

        val spekematClient = mockk<SpekematClient>()
        spleisApiTestApplication(spekematClient = spekematClient, testdata = opprettTestdata(eventBus)) {
            every { spekematClient.hentSpekemat(UNG_PERSON_FNR, any()) } returns spekemat.resultat()

            val restBody = hentPerson("""{"fødselsnummer":"$UNG_PERSON_FNR"}""", HttpStatusCode.OK)

            JSONAssert.assertEquals(
                forventetPayload,
                restBody.utenVariableVerdier(UNG_PERSON_FNR),
                STRICT,
            )
        }
    }

    @Test
    fun `publiserer tid og allokering for hvert steg`() {
        val fødselsnummer = nyttFødselsnummer()
        val person = Person(Personidentifikator(fødselsnummer), UNG_PERSON_FØDSELSDATO.alder, EmptyLog)
        spleisApiTestApplication(spekematClient = FakeSpekemat(), testdata = { lagrePerson(it.ds, fødselsnummer, person) }) {
            hentPerson("""{"fødselsnummer":"$fødselsnummer"}""", HttpStatusCode.OK)

            assertApiMetrikker(
                meterRegistry,
                ressurs = "person",
                operasjoner =
                    setOf(
                        "hent_person",
                        "hent_spekemat",
                        "deserialiser_person",
                        "bygg_snapshot",
                        "hent_hendelser",
                        "map_til_api",
                        "serialiser_svar",
                    ),
            )
        }
    }

    @Test
    fun `publiserer størrelsen på personen, hendelsene, snapshotet og svaret`() {
        val fødselsnummer = nyttFødselsnummer()
        val person = Person(Personidentifikator(fødselsnummer), UNG_PERSON_FØDSELSDATO.alder, EmptyLog)
        spleisApiTestApplication(spekematClient = FakeSpekemat(), testdata = { lagrePerson(it.ds, fødselsnummer, person) }) {
            hentPerson("""{"fødselsnummer":"$fødselsnummer"}""", HttpStatusCode.OK)

            assertStørrelsesmetrikker(
                meterRegistry,
                ressurs = "person",
                metrikker =
                    setOf(
                        "spleis_api_person_json_bytes",
                        "spleis_api_hendelser_antall",
                        "spleis_api_hendelser_bytes",
                        "spleis_api_snapshot_storrelse",
                        "spleis_api_svar_bytes",
                    ),
                deler = alleSnapshotdeler,
            )
        }
    }

    private suspend fun TestContext.hentPerson(
        body: String,
        forventetStatus: HttpStatusCode,
    ): String {
        val response =
            client.post("/api/person") {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        val responseBody = response.bodyAsText()
        assertEquals(forventetStatus, response.status, responseBody)
        return responseBody
    }

    private companion object {
        private val UUIDRegex = "\\b[0-9a-f]{8}\\b-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-\\b[0-9a-f]{12}\\b".toRegex()
        private const val NullUUID = "00000000-0000-0000-0000-000000000000"
        private val LocalDateTimeRegex = "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}".toRegex()
        private val LocalDateTimePrecisionRegex = "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d+".toRegex()
        private const val LocalDateTimeMandagsfrø = "2018-01-01T00:00:00"
        private val TidsstempelRegex = "\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3}".toRegex()
        private const val TidsstempelMandagsfrø = "2018-01-01 00:00:00.000"
        private val FagsystemIdRegex = "[A-Z,2-7]{26}".toRegex()
        private const val FagsystemId = "ZZZZZZZZZZZZZZZZZZZZZZZZZZ"

        private const val FnrMandagsfrø = "12029240045"

        private fun String.utenVariableVerdier(fnr: String) =
            replace(UUIDRegex, NullUUID)
                .replace(LocalDateTimeRegex, LocalDateTimeMandagsfrø)
                .replace(LocalDateTimePrecisionRegex, LocalDateTimeMandagsfrø)
                .replace(TidsstempelRegex, TidsstempelMandagsfrø)
                .replace(FagsystemIdRegex, FagsystemId)
                // fødselsnummeret genereres unikt per test (delt database), men fixture-payloaden er
                // bygget med et fast fødselsnummer — normaliser til det for stabil sammenligning
                .replace(fnr, FnrMandagsfrø)

        /**
         * Forventet payload for scenariet i `opprettTestdata`, hentet fra `/person-api-payload.json`.
         * Fungerer som en regresjonstest på formen til REST-payloaden. Erstatter den tidligere
         * live-sammenligningen mot GraphQL-payloaden (nå fjernet).
         */
        private val forventetPayload =
            object {}.javaClass.getResource("/person-api-payload.json")!!.readText(Charsets.UTF_8)
    }
}
