package no.nav.helse.spleis.tilgang

import com.github.navikt.tbd_libs.personpseudoid.Identitetsnummer
import com.github.navikt.tbd_libs.personpseudoid.PersonPseudoId
import com.github.navikt.tbd_libs.personpseudoid.PersonPseudoIdProvider
import com.github.navikt.tbd_libs.populasjonstilgang.api.PopulasjonstilgangskontrollProvider
import com.github.navikt.tbd_libs.populasjonstilgang.api.TilgangskontrollResultat
import no.nav.sykepenger.libs.ktor.auth.NavIdent
import no.nav.sykepenger.libs.ktor.auth.Saksbehandler
import java.util.UUID

internal class FakePersonProvider : PersonPseudoIdProvider {
    private val personer = mutableMapOf<PersonPseudoId, Identitetsnummer>()

    override fun nyPersonPseudoId(identitetsnummer: Identitetsnummer): PersonPseudoId =
        PersonPseudoId(UUID.randomUUID()).also {
            personer[it] =
                identitetsnummer
        }

    override fun finnIdentitetsnummer(personPseudoId: PersonPseudoId): Identitetsnummer? = personer[personPseudoId]
}

internal class FakeTilgangskontroll(
    var resultat: () -> TilgangskontrollResultat = { TilgangskontrollResultat.Ok },
) : PopulasjonstilgangskontrollProvider {
    var antallKall = 0
        private set

    override fun kontrollerKomplettTilgang(
        accessToken: String,
        fødselsnummer: String,
    ): TilgangskontrollResultat = error("Skal bruke kjernetilgang")

    override fun kontrollerKjerneTilgang(
        accessToken: String,
        fødselsnummer: String,
    ): TilgangskontrollResultat {
        antallKall++
        return resultat()
    }

    override fun kontrollerKjerneTilgangForAnsatt(
        ansattId: String,
        fødselsnummer: String,
    ): TilgangskontrollResultat = error("Skal bruke saksbehandlers token")
}

internal class FakeAuditlogger : Auditlogger {
    data class Innslag(
        val navIdent: NavIdent,
        val fødselsnummer: String,
        val tillatt: Boolean,
    )

    val innslag = mutableListOf<Innslag>()

    override fun tillatt(
        saksbehandler: Saksbehandler,
        fødselsnummer: Identitetsnummer,
    ) {
        innslag.add(Innslag(saksbehandler.navIdent, fødselsnummer.value, tillatt = true))
    }

    override fun avslått(
        saksbehandler: Saksbehandler,
        fødselsnummer: Identitetsnummer,
    ) {
        innslag.add(Innslag(saksbehandler.navIdent, fødselsnummer.value, tillatt = false))
    }
}
