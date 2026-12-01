package no.nav.helse.spleis

import com.github.navikt.tbd_libs.personpseudoid.Identitetsnummer
import com.github.navikt.tbd_libs.personpseudoid.PersonPseudoId
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import no.nav.helse.nyttFødselsnummer
import no.nav.helse.spleis.Applikasjonsservere.BlackboxTestContext
import no.nav.helse.spleis.speil.AbstractSpeilBuilderTest
import org.skyscreamer.jsonassert.JSONAssert
import org.skyscreamer.jsonassert.JSONCompareMode.LENIENT
import kotlin.test.assertEquals

/** Bygger personen med testhendelser og henter ressurser under /api/personer/{personPseudoId} gjennom hele appen. */
internal abstract class AbstractPersonressursTest : AbstractSpeilBuilderTest() {
    protected fun medApp(testblokk: suspend BlackboxTestContext.(PersonPseudoId) -> Unit) {
        val fødselsnummer = nyttFødselsnummer()
        val appservere = Applikasjonsservere()
        try {
            appservere.kjørTest({ lagrePerson(it.ds, fødselsnummer) }) {
                spekemat.leggTil(fødselsnummer, spekematresultat())
                testblokk(personProvider.nyPersonPseudoId(Identitetsnummer(fødselsnummer)))
            }
        } finally {
            appservere.ryddOpp()
        }
    }

    protected suspend fun assertProblem(
        response: HttpResponse,
        status: HttpStatusCode,
        instance: String,
    ) {
        assertEquals(status, response.status)
        assertEquals(ContentType.Application.ProblemJson, response.contentType()?.withoutParameters())
        JSONAssert.assertEquals("""{ "status": ${status.value}, "instance": "$instance" }""", response.bodyAsText(), LENIENT)
    }
}
