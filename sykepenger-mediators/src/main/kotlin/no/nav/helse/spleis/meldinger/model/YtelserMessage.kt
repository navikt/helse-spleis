package no.nav.helse.spleis.meldinger.model

import com.github.navikt.tbd_libs.rapids_and_rivers.JsonMessage
import com.github.navikt.tbd_libs.rapids_and_rivers.asLocalDate
import com.github.navikt.tbd_libs.rapids_and_rivers.asOptionalLocalDate
import com.github.navikt.tbd_libs.rapids_and_rivers.isMissingOrNull
import no.nav.helse.Toggle
import no.nav.helse.hendelser.*
import no.nav.helse.hendelser.Institusjonsopphold.Institusjonsoppholdsperiode
import no.nav.helse.person.GrunnlagForLøpendeVilkårId
import no.nav.helse.person.VurderingAvLøpendeVilkår
import no.nav.helse.spleis.BehandlingContext
import no.nav.helse.spleis.Behov.Behovstype
import no.nav.helse.spleis.IHendelseMediator
import no.nav.helse.spleis.Meldingsporing
import no.nav.helse.spleis.meldinger.yrkesaktivitetssporing
import no.nav.helse.økonomi.Inntekt.Companion.daglig
import no.nav.helse.økonomi.Inntekt.Companion.månedlig
import no.nav.helse.økonomi.Inntekt.Companion.årlig
import org.slf4j.LoggerFactory
import tools.jackson.databind.JsonNode
import java.util.*

// Understands a JSON message representing an Ytelserbehov
internal class YtelserMessage(
    packet: JsonMessage,
    override val meldingsporing: Meldingsporing,
) : BehovMessage(packet) {
    private companion object {
        private val sikkerlogg = LoggerFactory.getLogger("tjenestekall")
    }

    private val vedtaksperiodeId = packet["vedtaksperiodeId"].asString()
    private val yrkesaktivitetssporing = packet.yrkesaktivitetssporing

    private val foreldrepengerytelse =
        packet["@løsning.${Behovstype.Foreldrepenger.utgåendeNavn}.Foreldrepengeytelse.perioder"]
            .takeIf(JsonNode::isArray)
            ?.values()
            ?.map(::asGradertPeriode) ?: emptyList()
    private val svangerskapsytelse =
        packet["@løsning.${Behovstype.Foreldrepenger.utgåendeNavn}.Svangerskapsytelse.perioder"]
            .takeIf(JsonNode::isArray)
            ?.values()
            ?.map(::asGradertPeriode) ?: emptyList()

    internal val foreldrepenger = Foreldrepenger(foreldrepengeytelse = foreldrepengerytelse)
    internal val svangerskapspenger = Svangerskapspenger(svangerskapsytelse = svangerskapsytelse)

    internal val pleiepenger =
        Pleiepenger(
            packet.mapFraArrayEllerObjectMedArray("@løsning.${Behovstype.Pleiepenger.utgåendeNavn}", "perioder", ::asGradertPeriode),
        )

    internal val omsorgspenger =
        Omsorgspenger(
            packet.mapFraArrayEllerObjectMedArray("@løsning.${Behovstype.Omsorgspenger.utgåendeNavn}", "perioder", ::asGradertPeriode),
        )

    internal val opplæringspenger =
        Opplæringspenger(
            packet.mapFraArrayEllerObjectMedArray("@løsning.${Behovstype.Opplæringspenger.utgåendeNavn}", "perioder", ::asGradertPeriode),
        )

    internal val institusjonsopphold =
        Institusjonsopphold(
            packet.mapFraArrayEllerObjectMedArray("@løsning.${Behovstype.Institusjonsopphold.utgåendeNavn}", "perioder") {
                Institusjonsoppholdsperiode(
                    it.path("startdato").asLocalDate(),
                    it.path("faktiskSluttdato").asOptionalLocalDate(),
                )
            },
        )

    internal val graderteAndreYtelser =
        packet.mapFraArrayEllerObjectMedArray("@løsning", Behovstype.GraderteAndreYtelserForBeregning.utgåendeNavn) { yrkesaktivitet ->
            GraderteAndreYtelserForBeregning(
                yrkesaktivitet =
                    GraderteAndreYtelserForBeregning.yrkesaktivitet(
                        yrkesaktivitetstype = yrkesaktivitet.path("yrkesaktivitetstype").asString(),
                        organisasjonsnummer = yrkesaktivitet.path("organisasjonsnummer").takeUnless { it.isMissingOrNull() }?.asString(),
                    ),
                versjon = UUID.fromString(yrkesaktivitet.path("versjon").asString()),
                dager =
                    yrkesaktivitet.path("dager").values().map { dag ->
                        GraderteAndreYtelserForBeregning.Dag(
                            dato = dag.path("dato").asLocalDate(),
                            trekkFraSykdomsgrad = dag.path("trekkFraSykdomsgrad").asInt(),
                            sykdomsgradFørFordeling = dag.path("sykdomsgradFørFordeling").asInt(),
                        )
                    },
            )
        }

    internal val avslagsdager =
        packet
            .takeIf { Toggle.Avslagsdagerbehov.enabled }
            ?.get("@løsning.${Behovstype.Avslagsdager.utgåendeNavn}")
            ?.takeUnless { it.isMissingOrNull() }
            ?.let { løsning ->
                Avslagsdager(
                    vurderteDager =
                        løsning.path("vurderteDager").values().map { dag ->
                            Avslagsdager.VurdertDag(
                                dato = dag.path("dato").asLocalDate(),
                                vurdering =
                                    VurderingAvLøpendeVilkår(
                                        vilkår = Avslagsdager.løpendeVilkår(dag.path("vilkår").asString()),
                                        vurderingId = UUID.fromString(dag.path("vurderingId").asString()),
                                        utfall = Avslagsdager.utfall(dag.path("utfall").asString()),
                                    ),
                            )
                        },
                    avslagsdager =
                        løsning.path("avslagsdager").values().map { dag ->
                            Avslagsdager.Avslagsdag(
                                dato = dag.path("dato").asLocalDate(),
                                vilkår = Avslagsdager.løpendeVilkår(dag.path("vilkår").asString()),
                            )
                        },
                    grunnlagForLøpendeVilkårId = GrunnlagForLøpendeVilkårId(UUID.fromString(løsning.path("grunnlagForLøpendeVilkårId").asString())),
                    varsler =
                        løsning.path("varsler").values().map { varsel ->
                            Avslagsdager.Varsel(
                                yrkesaktivitet =
                                    Avslagsdager.yrkesaktivitet(
                                        yrkesaktivitetstype = varsel.path("yrkesaktivitetstype").asString(),
                                        organisasjonsnummer =
                                            varsel
                                                .path(
                                                    "organisasjonsnummer",
                                                ).takeUnless { it.isMissingOrNull() }
                                                ?.asString(),
                                    ),
                                varselkode = Avslagsdager.varselkode(varsel.path("varselkode").asString()),
                            )
                        },
                )
            }

    internal val inntekterForBeregning =
        InntekterForBeregning(
            packet["@løsning.${Behovstype.InntekterForBeregning.utgåendeNavn}.inntekter"].values().map {
                InntekterForBeregning.Inntektsperiode(
                    inntektskilde = it.path("inntektskilde").asString(),
                    periode = it.path("fom").asLocalDate() til it.path("tom").asLocalDate(),
                    beløp =
                        when {
                            it.path("daglig").isNumber -> it.path("daglig").asDouble().daglig
                            it.path("måndelig").isNumber -> it.path("måndelig").asDouble().månedlig
                            it.path("årlig").isNumber -> it.path("årlig").asDouble().årlig

                            else -> {
                                error("Fant ikke noe beløp")
                            }
                        },
                )
            },
        )

    internal val arbeidsavklaringspengerV2 =
        Arbeidsavklaringspenger(
            packet["@løsning.${Behovstype.Arbeidsavklaringspenger.utgåendeNavn}.utbetalingsperioder"]
                .values()
                .map { Periode(it.path("fom").asLocalDate(), it.path("tom").asLocalDate()) },
        )

    internal val forsikringsvurderingResultat =
        packet["@løsning.${Behovstype.ForsikringsvurderingResultat.utgåendeNavn}"]
            .takeUnless { it.isMissingOrNull() }
            ?.let { løsningJson ->
                ForsikringsvurderingResultat(
                    forsikringsvurderingId = UUID.fromString(løsningJson["forsikringsvurderingId"].asString()),
                    dekning =
                        løsningJson["dekning"]?.takeUnless { it.isMissingOrNull() }?.let { dekningJson ->
                            ForsikringsvurderingResultat.Dekning(
                                grad = dekningJson["grad"].asInt(),
                                iVentetid = dekningJson["iVentetid"].asBoolean(),
                            )
                        },
                    opphørsdato = løsningJson["opphørsdato"]?.takeUnless { it.isNull }?.asLocalDate(),
                    harIndividuellForsikring = løsningJson["harIndividuellForsikring"].asBoolean(),
                    villeHattForsikringOmDenVarBetalt = løsningJson["villeHattForsikringOmDenVarBetalt"].asBoolean(),
                    harForsikringSomIkkePasserMedSøknadstype = løsningJson["harForsikringSomIkkePasserMedSøknadstype"].asBoolean(),
                )
            }

    internal val opptjeningsvurderingResultatOk: Boolean =
        packet["@løsning.${Behovstype.OpptjeningsvurderingResultat.utgåendeNavn}.ok"]
            .asBoolean()

    internal val medlemskapsvurderingResultat: Medlemskapsvurdering.Medlemskapstatus? =
        packet["@løsning.${Behovstype.MedlemskapsvurderingResultat.utgåendeNavn}.svar"]
            .takeUnless { it.isMissingOrNull() }
            ?.let { svar ->
                when (svar.asString()) {
                    "JA" -> Medlemskapsvurdering.Medlemskapstatus.Ja
                    "NEI" -> Medlemskapsvurdering.Medlemskapstatus.Nei
                    "UAVKLART" -> Medlemskapsvurdering.Medlemskapstatus.VetIkke
                    "UAVKLART_MED_BRUKERSPORSMAAL" -> Medlemskapsvurdering.Medlemskapstatus.UavklartMedBrukerspørsmål
                    else -> error("Ukjent svar på ${Behovstype.MedlemskapsvurderingResultat.utgåendeNavn}: ${svar.asString()}")
                }
            }

    internal val rettighetskategoriResultat: Rettighetskategori.Hovedkategori? =
        packet["@løsning.${Behovstype.RettighetskategoriResultat.utgåendeNavn}.hovedkategori"]
            .takeUnless { it.isMissingOrNull() }
            ?.let { Rettighetskategori.Hovedkategori.valueOf(it.asString()) }

    internal val dagpengerV2 =
        Dagpenger(
            packet["@løsning.${Behovstype.Dagpenger.utgåendeNavn}.meldekortperioder"]
                .values()
                .map {
                    Periode(
                        it.path("fom").asLocalDate(),
                        it.path("tom").asLocalDate(),
                    )
                }.partition { it.start <= it.endInclusive }
                .also {
                    if (it.second.isNotEmpty()) sikkerlogg.warn("Arena inneholdt en eller flere Dagpengeperioder med ugyldig fom/tom for")
                }.first,
        )

    private val ytelser
        get() =
            Ytelser(
                meldingsreferanseId = meldingsporing.id,
                behandlingsporing = yrkesaktivitetssporing,
                vedtaksperiodeId = vedtaksperiodeId,
                foreldrepenger = foreldrepenger,
                svangerskapspenger = svangerskapspenger,
                pleiepenger = pleiepenger,
                omsorgspenger = omsorgspenger,
                opplæringspenger = opplæringspenger,
                institusjonsopphold = institusjonsopphold,
                arbeidsavklaringspenger = arbeidsavklaringspengerV2,
                dagpenger = dagpengerV2,
                inntekterForBeregning = inntekterForBeregning,
                graderteAndreYtelser = graderteAndreYtelser,
                avslagsdager = avslagsdager,
                forsikringsvurderingResultat = forsikringsvurderingResultat,
                opptjeningsvurderingResultatOk = opptjeningsvurderingResultatOk,
                medlemskapsvurderingResultat = medlemskapsvurderingResultat,
                rettighetskategoriResultat = rettighetskategoriResultat,
            )

    override fun behandle(
        mediator: IHendelseMediator,
        context: BehandlingContext,
    ) {
        mediator.behandle(this, ytelser, context)
    }

    private fun asGradertPeriode(jsonNode: JsonNode) =
        GradertPeriode(
            Periode(jsonNode.path("fom").asLocalDate(), jsonNode.path("tom").asLocalDate()),
            jsonNode.path("grad").asInt(),
        )
}
