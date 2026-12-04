package no.nav.helse.spleis.inntektsmeldinger

import com.github.navikt.tbd_libs.personpseudoid.Identitetsnummer
import com.github.navikt.tbd_libs.populasjonstilgang.api.TilgangSomMangler
import com.github.navikt.tbd_libs.populasjonstilgang.api.TilgangskontrollResultat
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.jackson3.JacksonConverter
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import no.nav.helse.nyttFødselsnummer
import no.nav.helse.spleis.AbstractApiTest
import no.nav.helse.spleis.dao.HendelseDao
import no.nav.helse.spleis.databaseContainer
import no.nav.helse.spleis.objectMapper
import no.nav.helse.spleis.tilgang.FakeAuditlogger
import no.nav.helse.spleis.tilgang.FakePersonProvider
import no.nav.helse.spleis.tilgang.FakeTilgangskontroll
import no.nav.helse.spleis.tilgang.Personoppslag
import no.nav.helse.spleis.tilgang.personressurser
import no.nav.sykepenger.libs.ktor.auth.AZURE_AD_AUTHENTICATION_NAME
import no.nav.sykepenger.libs.ktor.auth.AccessToken
import no.nav.sykepenger.libs.ktor.auth.NavIdent
import no.nav.sykepenger.libs.ktor.auth.Saksbehandler
import no.nav.sykepenger.libs.ktor.auth.SaksbehandlerOid
import no.nav.sykepenger.libs.ktor.auth.SaksbehandlerPrincipal
import no.nav.sykepenger.libs.ktor.auth.Tilgang
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.UUID
import kotlin.test.assertEquals

internal class InntektsmeldingerApiTest : AbstractApiTest() {
    private val fødselsnummer = nyttFødselsnummer()
    private val personProvider = FakePersonProvider()
    private val pseudoId = personProvider.nyPersonPseudoId(Identitetsnummer(fødselsnummer))
    private val tilgangskontroll = FakeTilgangskontroll()
    private val auditlogger = FakeAuditlogger()
    private val saksbehandler = Saksbehandler(NavIdent("Z999999"), SaksbehandlerOid("oid"), "Saksbehandler")
    private val dataSource = databaseContainer.nyTilkobling().ds
    private val periode = "fom=2018-01-10&tom=2018-01-31&organisasjonsnummer=$ORGNR"

    @Test
    fun `tar med inntektsmeldinger der arbeidsgiverperiode, første fraværsdag eller inntektsdato treffer perioden`() =
        testApplication {
            val agp = lagreInntektsmelding(mottatt = "2018-02-01T10:00:00", agp = "2018-01-25" to "2018-02-09")
            val førsteFraværsdag = lagreInntektsmelding(mottatt = "2018-02-03T10:00:00", førsteFraværsdag = "2018-01-31")
            val inntektsdato = lagreInntektsmelding(mottatt = "2018-02-02T10:00:00", inntektsdato = "2018-01-10")
            lagreInntektsmelding(mottatt = "2018-02-04T10:00:00", agp = "2018-01-01" to "2018-01-09", førsteFraværsdag = "2018-02-01")
            lagreInntektsmelding(mottatt = "2018-02-05T10:00:00", orgnr = "987654321", førsteFraværsdag = "2018-01-15")
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/inntektsmeldinger?$periode")

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(listOf(førsteFraværsdag, inntektsdato, agp), meldingsreferanser(response.bodyAsText()))
            assertEquals(listOf(FakeAuditlogger.Innslag(saksbehandler.navIdent, fødselsnummer, tillatt = true)), auditlogger.innslag)
        }

    @Test
    fun `svarer med feltene Speil viser`() =
        testApplication {
            val id =
                lagreInntektsmelding(
                    mottatt = "2018-02-01T10:00:00",
                    agp = "2018-01-10" to "2018-01-25",
                    førsteFraværsdag = "2018-01-10",
                    inntektsdato = "2018-01-10",
                )
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/inntektsmeldinger?$periode")

            val forventet =
                """
                [{"meldingsreferanseId":"$id","mottattDato":"2018-02-01T10:00:00","førsteFraværsdag":"2018-01-10",
                  "arbeidsgiverperioder":[{"fom":"2018-01-10","tom":"2018-01-25"}],"inntektsdato":"2018-01-10","beregnetInntekt":31000.0}]
                """
            assertEquals(objectMapper.readTree(forventet), objectMapper.readTree(response.bodyAsText()))
        }

    @Test
    fun `hopper over inntektsmeldinger som ikke kan leses`() =
        testApplication {
            dataSource.lagreHendelse(
                UUID.randomUUID(),
                HendelseDao.Meldingstype.INNTEKTSMELDING,
                fødselsnummer,
                """{"virksomhetsnummer":"$ORGNR"}""",
            )
            val id = lagreInntektsmelding(mottatt = "2018-02-01T10:00:00", førsteFraværsdag = "2018-01-10")
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/inntektsmeldinger?$periode")

            assertEquals(listOf(id), meldingsreferanser(response.bodyAsText()))
        }

    @Test
    fun `tar ikke med replay av inntektsmeldinger eller andre meldinger`() =
        testApplication {
            val data = inntektsmeldingJson(UUID.randomUUID(), mottatt = "2018-02-01T10:00:00", førsteFraværsdag = "2018-01-10")
            dataSource.lagreHendelse(UUID.randomUUID(), HendelseDao.Meldingstype.SENDT_SØKNAD_NAV, fødselsnummer, data)
            dataSource.lagreMelding(UUID.randomUUID(), "INNTEKTSMELDINGER_REPLAY", data)
            val treff =
                HendelseDao.Meldingstype.entries
                    .filter {
                        it.name.contains("INNTEKTSMELDING")
                    }.map { lagreInntektsmelding("2018-02-01T10:00:00", førsteFraværsdag = "2018-01-10", type = it) }
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/inntektsmeldinger?$periode")

            assertEquals(treff.toSet(), meldingsreferanser(response.bodyAsText()).toSet())
        }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "fom=2018-01-10&tom=2018-01-31",
            "fom=2018-02-01&tom=2018-01-31&organisasjonsnummer=$ORGNR",
            "fom=ugyldig&tom=2018-01-31&organisasjonsnummer=$ORGNR",
            "fom=2018-01-10&tom=2018-01-31&organisasjonsnummer=12345",
        ],
    )
    fun `svarer 400 når parameterne mangler eller er ugyldige`(query: String) =
        testApplication {
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/inntektsmeldinger?$query")

            assertEquals(HttpStatusCode.BadRequest, response.status)
            assertEquals(ContentType.Application.ProblemJson, response.contentType()?.withoutParameters())
        }

    @Test
    fun `svarer 403 når saksbehandleren mangler tilgang til personen`() =
        testApplication {
            lagreInntektsmelding(mottatt = "2018-02-01T10:00:00", førsteFraværsdag = "2018-01-10")
            tilgangskontroll.resultat = { TilgangskontrollResultat.ManglerTilgang(TilgangSomMangler.FortroligAdresse) }
            application { settOpp() }

            val response = client.get("/api/personer/$pseudoId/inntektsmeldinger?$periode")

            assertEquals(HttpStatusCode.Forbidden, response.status)
            assertEquals(listOf(FakeAuditlogger.Innslag(saksbehandler.navIdent, fødselsnummer, tillatt = false)), auditlogger.innslag)
        }

    private fun Application.settOpp() {
        install(Authentication) {
            provider(AZURE_AD_AUTHENTICATION_NAME) {
                authenticate { context ->
                    context.principal(SaksbehandlerPrincipal(saksbehandler, setOf(Tilgang.Les), AccessToken("token")))
                }
            }
        }
        install(ContentNegotiation) { register(ContentType.Application.Json, JacksonConverter(objectMapper)) }
        val hendelseDao = HendelseDao({ dataSource }, mockk(relaxed = true))
        routing {
            personressurser(Personoppslag(personProvider, tilgangskontroll, auditlogger)) {
                inntektsmeldingerApi(hendelseDao)
            }
        }
    }

    private fun lagreInntektsmelding(
        mottatt: String,
        orgnr: String = ORGNR,
        agp: Pair<String, String>? = null,
        førsteFraværsdag: String? = null,
        inntektsdato: String? = null,
        type: HendelseDao.Meldingstype = HendelseDao.Meldingstype.NAV_NO_INNTEKTSMELDING,
    ): UUID {
        val id = UUID.randomUUID()
        dataSource.lagreHendelse(id, type, fødselsnummer, inntektsmeldingJson(id, mottatt, orgnr, agp, førsteFraværsdag, inntektsdato))
        return id
    }

    private fun inntektsmeldingJson(
        id: UUID,
        mottatt: String,
        orgnr: String = ORGNR,
        agp: Pair<String, String>? = null,
        førsteFraværsdag: String? = null,
        inntektsdato: String? = null,
    ): String {
        val arbeidsgiverperioder = agp?.let { (fom, tom) -> """[{"fom":"$fom","tom":"$tom"}]""" } ?: "[]"
        return """
            {"@id":"$id","virksomhetsnummer":"$orgnr","mottattDato":"$mottatt","foersteFravaersdag":${førsteFraværsdag.somJson()},
             "arbeidsgiverperioder":$arbeidsgiverperioder,"inntektsdato":${inntektsdato.somJson()},"beregnetInntekt":31000.0}
        """
    }

    private fun meldingsreferanser(body: String): List<UUID> =
        objectMapper.readTree(body).values().map {
            UUID.fromString(it.path("meldingsreferanseId").asString())
        }

    private fun String?.somJson() = this?.let { "\"$it\"" } ?: "null"

    private fun javax.sql.DataSource.lagreMelding(
        id: UUID,
        meldingstype: String,
        data: String,
    ) {
        connection.use {
            it.prepareStatement("INSERT INTO melding (fnr, melding_id, melding_type, data) VALUES (?, ?, ?, cast(? as json))").use { stmt ->
                stmt.setLong(1, fødselsnummer.toLong())
                stmt.setString(2, id.toString())
                stmt.setString(3, meldingstype)
                stmt.setString(4, data)
                stmt.execute()
            }
        }
    }

    private companion object {
        private const val ORGNR = "987123456"
    }
}
