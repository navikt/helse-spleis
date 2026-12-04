package no.nav.helse.dsl

import no.nav.helse.hendelser.Behandlingsporing
import no.nav.helse.hendelser.Inntektsmelding
import no.nav.helse.hendelser.InntektsmeldingerReplay
import no.nav.helse.hendelser.Rettighetskategori
import no.nav.helse.hendelser.Sykepengegrunnlag
import no.nav.helse.hendelser.Utbetalingshistorikk
import no.nav.helse.person.EventSubscription
import no.nav.helse.person.tilstandsmaskin.TilstandType
import no.nav.helse.somOrganisasjonsnummer
import no.nav.inntektsmeldingkontrakt.Arbeidsgivertype
import no.nav.inntektsmeldingkontrakt.AvsenderSystem
import no.nav.inntektsmeldingkontrakt.Refusjon
import no.nav.inntektsmeldingkontrakt.Status
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.assertNotNull
import java.math.BigDecimal
import java.util.*

class Behovshåndterer(
    private val behovsoppsamler: Behovsoppsamler,
) : EventSubscription {
    private val tilstander = mutableMapOf<UUID, TilstandType>()
    private val uhåndterteInntektsmeldinger = mutableMapOf<UUID, Inntektsmeldingdetaljer>()
    internal var besvarRettighetskategoriAutomatisk = true
    internal var besvarSykepengegrunnlagAutomatisk = true

    fun utbetalingsdetaljer(orgnummer: String): List<Behovsoppsamler.Behovsdetaljer.Utbetaling> =
        behovsoppsamler
            .behovsdetaljer<Behovsoppsamler.Behovsdetaljer.Utbetaling>()
            .filter { it.organisasjonsnummer == orgnummer }
            .groupBy { "${it.utbetalingId}-${it.fagsystemId}" }
            // velger bare siste behov per utbetalingId-fagsystemId-kombinasjon for å håndtere at vedtaksperioden kan ha blitt påminnet og produsert behovet flere ganger
            .mapValues { (_, utbetalingsdetaljer) -> utbetalingsdetaljer.last() }
            .values
            .toList()
            .also { if (it.isEmpty()) fail("Forventet at det skal være spurt om utbetaling, men det var det ikke!") }

    fun simuleringsdetaljer(vedtaksperiodeId: UUID) =
        behovsoppsamler
            .behovsdetaljer<Behovsoppsamler.Behovsdetaljer.Simulering>()
            .filter { it.vedtaksperiodeId == vedtaksperiodeId }
            .also { if (it.isEmpty()) fail("Forventet at det skal være spurt om simulering, men det var det ikke!") }

    fun godkjenningsdetaljer(vedtaksperiodeId: UUID): Behovsoppsamler.Behovsdetaljer.Godkjenning {
        val godkjenningsdetaljer =
            behovsoppsamler.behovsdetaljer<Behovsoppsamler.Behovsdetaljer.Godkjenning>().filter {
                it.vedtaksperiodeId ==
                    vedtaksperiodeId
            }
        assert(godkjenningsdetaljer.size == 1) {
            "Forventet at det skulle være forspurt nøyaktig én godkjenning. Fant ${godkjenningsdetaljer.size}"
        }
        return godkjenningsdetaljer.single()
    }

    fun feriepengerutbetalingsdetaljer() =
        behovsoppsamler
            .behovsdetaljer<Behovsoppsamler.Behovsdetaljer.Feriepengeutbetaling>()
            .also { if (it.isEmpty()) fail("Forventet at det skal være spurt om feriepengerutbetaling, men det var det ikke!") }

    fun bekreftForespurtVilkårsprøving(vedtaksperiodeId: UUID) =
        assertNotNull(
            behovsoppsamler.behovsdetaljer<Behovsoppsamler.Behovsdetaljer.InformasjonTilVilkårsprøving>().filter {
                it.vedtaksperiodeId ==
                    vedtaksperiodeId
            },
        ) {
            "Forventet at det skulle være forspurt informasjon til vilkårsprøving. Vedtaksperioden er i tilstand ${tilstander[vedtaksperiodeId]}"
        }

    fun bekreftForespurtRettighetskategori(vedtaksperiodeId: UUID) =
        assertNotNull(
            behovsoppsamler.behovsdetaljer<Behovsoppsamler.Behovsdetaljer.Rettighetskategori>().filter {
                it.vedtaksperiodeId ==
                    vedtaksperiodeId
            },
        ) {
            "Forventet at det skulle være forespurt rettighetskategori. Vedtaksperioden er i tilstand ${tilstander[vedtaksperiodeId]}"
        }

    fun bekreftForespurtSykepengegrunnlag(vedtaksperiodeId: UUID) =
        assertTrue(
            behovsoppsamler.behovsdetaljer<Behovsoppsamler.Behovsdetaljer.Sykepengegrunnlag>().any { it.vedtaksperiodeId == vedtaksperiodeId },
        ) {
            "Forventet at det skulle være forespurt sykepengegrunnlag. Vedtaksperioden er i tilstand ${tilstander[vedtaksperiodeId]}"
        }

    fun bekreftForespurtBeregningAvSelvstendig(vedtaksperiodeId: UUID) =
        assertNotNull(
            behovsoppsamler.behovsdetaljer<Behovsoppsamler.Behovsdetaljer.InformasjonTilBeregningAvSelvstendig>().filter {
                it.vedtaksperiodeId ==
                    vedtaksperiodeId
            },
        ) {
            "Forventet at det skulle være forspurt informasjon til beregning av selvstendig periode. Vedtaksperioden er i tilstand ${tilstander[vedtaksperiodeId]}"
        }

    fun bekreftForespurtBeregningAvArbeidstaker(vedtaksperiodeId: UUID) =
        assertNotNull(
            behovsoppsamler.behovsdetaljer<Behovsoppsamler.Behovsdetaljer.InformasjonTilBeregningAvSelvstendig>().filter {
                it.vedtaksperiodeId ==
                    vedtaksperiodeId
            },
        ) {
            "Forventet at det skulle være forspurt informasjon til beregning av arbeidstaker-periode. Vedtaksperioden er i tilstand ${tilstander[vedtaksperiodeId]}"
        }

    fun bekreftForespurtMedlemskapsvurderingResultat(vedtaksperiodeId: UUID): UUID =
        behovsoppsamler
            .behovsdetaljer<Behovsoppsamler.Behovsdetaljer>()
            .filter { it.vedtaksperiodeId == vedtaksperiodeId }
            .mapNotNull {
                when (it) {
                    is Behovsoppsamler.Behovsdetaljer.InformasjonTilBeregningAvArbeidstaker -> it.medlemskapsvurderingId
                    is Behovsoppsamler.Behovsdetaljer.InformasjonTilBeregningAvSelvstendig -> it.medlemskapsvurderingId
                    else -> null
                }
            }.lastOrNull()
            ?: fail(
                "Forventet at det skulle være forespurt medlemskapsvurderingresultat. Vedtaksperioden er i tilstand ${tilstander[vedtaksperiodeId]}",
            )

    override fun vedtaksperiodeEndret(event: EventSubscription.VedtaksperiodeEndretEvent) {
        tilstander[event.vedtaksperiodeId] = event.gjeldendeTilstand
    }

    override fun inntektsmeldingHåndtert(event: EventSubscription.InntektsmeldingHåndtertEvent) {
        uhåndterteInntektsmeldinger.remove(event.meldingsreferanseId)
    }

    fun gammelInntektsmelding(inntektsmelding: Inntektsmelding) {
        uhåndterteInntektsmeldinger[inntektsmelding.metadata.meldingsreferanseId.id] = Inntektsmeldingdetaljer(inntektsmelding)
    }

    fun håndterBehovSomOppstårAutomatisk(
        operasjon: () -> Unit,
        håndterInntektsmeldingerReplay: (inntektsmeldingerReplay: InntektsmeldingerReplay) -> Unit,
        håndterInitiellHistorikkFraInfotrygd: (utbetalingshistorikk: Utbetalingshistorikk) -> Unit,
        håndterRettighetskategori: (rettighetskategori: Rettighetskategori) -> Unit,
        håndterSykepengegrunnlag: (sykepengegrunnlag: Sykepengegrunnlag) -> Unit,
    ) {
        val nyeBehov =
            alleBehovSomOppstårSomFølgeAv {
                operasjon()
            }

        nyeBehov.filterIsInstance<Behovsoppsamler.Behovsdetaljer.InitiellHistorikFraInfotrygd>().forEach { initiellHistorikFraInfotrygdBehov ->
            val fabrikk =
                initiellHistorikFraInfotrygdBehov.yrkesaktivitetssporing.let {
                    ArbeidsgiverHendelsefabrikk(
                        it.somOrganisasjonsnummer,
                        it,
                    )
                }
            val løsning = fabrikk.lagUtbetalingshistorikk(initiellHistorikFraInfotrygdBehov.vedtaksperiodeId)
            håndterInitiellHistorikkFraInfotrygd(løsning)
        }

        nyeBehov.filterIsInstance<Behovsoppsamler.Behovsdetaljer.InntektsmeldingReplay>().forEach { trengerInntektsmeldingReplayBehov ->
            val fabrikk =
                trengerInntektsmeldingReplayBehov.forespørsel.orgnr.let {
                    ArbeidsgiverHendelsefabrikk(it, Behandlingsporing.Yrkesaktivitet.Arbeidstaker(it))
                }
            val inntektsmeldinger =
                uhåndterteInntektsmeldinger.values
                    .filter { inntektsmeldingdetaljer ->
                        trengerInntektsmeldingReplayBehov.forespørsel.orgnr ==
                            inntektsmeldingdetaljer.inntektsmelding.behandlingsporing.organisasjonsnummer
                    }.filter { inntektsmeldingdetaljer ->
                        trengerInntektsmeldingReplayBehov.forespørsel.erInntektsmeldingRelevant(inntektsmeldingdetaljer.eksternKontrakt)
                    }.map { it.inntektsmelding }
                    .sortedBy { it.metadata.innsendt }

            val løsning =
                fabrikk.lagInntektsmeldingReplay(
                    vedtaksperiodeId = trengerInntektsmeldingReplayBehov.vedtaksperiodeId,
                    inntektsmeldinger = inntektsmeldinger,
                )
            behovsoppsamler.besvart(trengerInntektsmeldingReplayBehov)
            håndterInntektsmeldingerReplay(løsning)
        }

        besvarSykepengegrunnlag(nyeBehov, håndterSykepengegrunnlag)

        if (!besvarRettighetskategoriAutomatisk) return
        nyeBehov
            .filterIsInstance<Behovsoppsamler.Behovsdetaljer.Rettighetskategori>()
            .filter { tilstander[it.vedtaksperiodeId] == TilstandType.AVVENTER_RETTIGHETSKATEGORI }
            .distinctBy { it.vedtaksperiodeId }
            .forEach { rettighetskategoriBehov ->
                val fabrikk =
                    ArbeidsgiverHendelsefabrikk(
                        rettighetskategoriBehov.yrkesaktivitetssporing.somOrganisasjonsnummer,
                        rettighetskategoriBehov.yrkesaktivitetssporing,
                    )
                val løsning =
                    fabrikk.lagRettighetskategori(
                        vedtaksperiodeId = rettighetskategoriBehov.vedtaksperiodeId,
                        skjæringstidspunkt = rettighetskategoriBehov.skjæringstidspunkt,
                        rettighetskategoriId = UUID.randomUUID(),
                        hovedkategori = fabrikk.standardHovedkategori,
                    )
                behovsoppsamler.besvart(rettighetskategoriBehov)
                håndterRettighetskategori(løsning)
            }
    }

    private fun besvarSykepengegrunnlag(
        nyeBehov: Set<Behovsoppsamler.Behovsdetaljer>,
        håndterSykepengegrunnlag: (sykepengegrunnlag: Sykepengegrunnlag) -> Unit,
    ) {
        if (!besvarSykepengegrunnlagAutomatisk) return
        nyeBehov
            .filterIsInstance<Behovsoppsamler.Behovsdetaljer.Sykepengegrunnlag>()
            .filter { tilstander[it.vedtaksperiodeId] in setOf(TilstandType.AVVENTER_SYKEPENGEGRUNNLAG, TilstandType.AVVENTER_SYKEPENGEGRUNNLAG_REVURDERING) }
            .distinctBy { it.vedtaksperiodeId }
            .forEach { sykepengegrunnlagBehov ->
                val yrkesaktivitetssporing = sykepengegrunnlagBehov.event.yrkesaktivitetssporing
                val løsning =
                    ArbeidsgiverHendelsefabrikk(yrkesaktivitetssporing.somOrganisasjonsnummer, yrkesaktivitetssporing)
                        .lagSykepengegrunnlag(sykepengegrunnlagBehov.vedtaksperiodeId, sykepengegrunnlagBehov.event.skjæringstidspunkt)
                behovsoppsamler.besvart(sykepengegrunnlagBehov)
                håndterSykepengegrunnlag(løsning)
            }
    }

    internal inline fun <reified R : Behovsoppsamler.Behovsdetaljer> behovSomOppstårSomFølgeAv(block: () -> Unit): Set<R> {
        val før = behovsoppsamler.behovsdetaljer<R>().toSet()
        block()
        val etter = behovsoppsamler.behovsdetaljer<R>().toSet()
        return etter - før
    }

    private inline fun alleBehovSomOppstårSomFølgeAv(block: () -> Unit) = behovSomOppstårSomFølgeAv<Behovsoppsamler.Behovsdetaljer>(block)

    private class Inntektsmeldingdetaljer private constructor(
        val inntektsmelding: Inntektsmelding,
        val eksternKontrakt: no.nav.inntektsmeldingkontrakt.Inntektsmelding,
    ) {
        constructor(inntektsmelding: Inntektsmelding) : this(inntektsmelding.kopier(), inntektsmelding.somEksternKontrakt())

        private companion object {
            // Må lage en kopi av inntektsmeldingen slik at Spleis får håndtere den helt på ny
            // .. er enkelte verdier rundt daghåndtering og refusjon som blir lagret i selve objektet, så blir feil å sende inn samme objektet på nytt
            private fun Inntektsmelding.kopier() =
                Inntektsmelding(
                    meldingsreferanseId = metadata.meldingsreferanseId,
                    refusjon = refusjon,
                    behandlingsporing = behandlingsporing,
                    beregnetInntekt = faktaavklartInntekt.inntektsdata.beløp,
                    arbeidsgiverperioder = arbeidsgiverperioder,
                    begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
                    opphørAvNaturalytelser = opphørAvNaturalytelser,
                    førsteFraværsdag = førsteFraværsdag,
                    mottatt = metadata.innsendt,
                )

            private fun Inntektsmelding.somEksternKontrakt(): no.nav.inntektsmeldingkontrakt.Inntektsmelding {
                val beregnetInntekt = faktaavklartInntekt.inntektsdata.beløp
                return no.nav.inntektsmeldingkontrakt.Inntektsmelding(
                    inntektsmeldingId = UUID.randomUUID().toString(),
                    arbeidstakerFnr = "fnr",
                    arbeidstakerAktorId = "aktør",
                    virksomhetsnummer = behandlingsporing.organisasjonsnummer,
                    arbeidsgiverFnr = null,
                    arbeidsgiverAktorId = null,
                    arbeidsgivertype = Arbeidsgivertype.VIRKSOMHET,
                    arbeidsforholdId = null,
                    beregnetInntekt = BigDecimal.valueOf(beregnetInntekt.månedlig),
                    refusjon = Refusjon(BigDecimal.valueOf(beregnetInntekt.månedlig), null),
                    endringIRefusjoner = emptyList(),
                    opphoerAvNaturalytelser = emptyList(),
                    gjenopptakelseNaturalytelser = emptyList(),
                    arbeidsgiverperioder =
                        arbeidsgiverperioder.map {
                            no.nav.inntektsmeldingkontrakt.Periode(it.start, it.endInclusive)
                        },
                    status = Status.GYLDIG,
                    arkivreferanse = "",
                    ferieperioder = emptyList(),
                    foersteFravaersdag = førsteFraværsdag,
                    mottattDato = metadata.innsendt,
                    begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt?.toString(),
                    naerRelasjon = null,
                    avsenderSystem = AvsenderSystem("SpleisModell"),
                    innsenderTelefon = "tlfnr",
                    innsenderFulltNavn = "SPLEIS Modell",
                )
            }
        }
    }
}
