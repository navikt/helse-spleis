package no.nav.helse.spleis.mediator.e2e

import com.github.navikt.tbd_libs.rapids_and_rivers.JsonMessage
import com.github.navikt.tbd_libs.rapids_and_rivers.asLocalDate
import com.github.navikt.tbd_libs.rapids_and_rivers.toUUID
import com.github.navikt.tbd_libs.sql_dsl.*
import net.logstash.logback.argument.StructuredArguments.kv
import no.nav.helse.februar
import no.nav.helse.flex.sykepengesoknad.kafka.*
import no.nav.helse.hendelser.*
import no.nav.helse.januar
import no.nav.helse.nyttFødselsnummer
import no.nav.helse.person.aktivitetslogg.Varselkode
import no.nav.helse.person.tilstandsmaskin.TilstandType
import no.nav.helse.serde.spleisJsonMapperBuilder
import no.nav.helse.spill_av_im.Forespørsel
import no.nav.helse.spill_av_im.FørsteFraværsdag
import no.nav.helse.spleis.Behov
import no.nav.helse.spleis.HendelseMediator
import no.nav.helse.spleis.MessageMediator
import no.nav.helse.spleis.db.HendelseRepository
import no.nav.helse.spleis.db.PersonDao
import no.nav.helse.spleis.mediator.TestMessageFactory
import no.nav.helse.spleis.mediator.TestMessageFactory.*
import no.nav.helse.spleis.mediator.TestMessageFactory.Arbeidsforhold.Arbeidsforholdtype.ORDINÆRT
import no.nav.helse.spleis.mediator.TestMessageFactory.Arbeidsgiveropplysning
import no.nav.helse.spleis.mediator.VarseloppsamlerTest.Companion.Varsel
import no.nav.helse.spleis.mediator.databaseContainer
import no.nav.helse.spleis.mediator.meldinger.TestRapid
import no.nav.helse.spleis.meldinger.model.SimuleringMessage
import no.nav.helse.spleis.utboks.PostgresUtboksDao
import no.nav.helse.spleis.utboks.TestUtsender
import no.nav.helse.spleis.utboks.TestUtsenderObservatør
import no.nav.helse.spleis.utboks.UtgåendeMelding
import no.nav.helse.spleis.utboks.UtgåendeMelding.Mottaker.SUBSUMSJON
import no.nav.helse.testdatabase.TestDataSource
import no.nav.inntektsmeldingkontrakt.Inntektsmelding
import no.nav.inntektsmeldingkontrakt.OpphoerAvNaturalytelse
import no.nav.inntektsmeldingkontrakt.Periode
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.slf4j.LoggerFactory
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.convertValue
import tools.jackson.module.kotlin.treeToValue
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.util.*
import javax.sql.DataSource
import no.nav.helse.hendelser.Periode as Hendelseperiode

internal abstract class AbstractEndToEndMediatorTest {
    internal companion object {
        internal val UNG_PERSON_FØDSELSDATO = 12.februar(1992)
        internal const val ORGNUMMER = "987654321"
        internal const val INNTEKT = 31000.00
    }

    // unikt per testinstans (JUnit lager ny instans per testmetode) slik at flere tester
    // trygt kan dele samme database uten å kollidere på samme fødselsnummer
    protected val UNG_PERSON_FNR_2018: String = nyttFødselsnummer()
    protected val meldingsfabrikk = TestMessageFactory(UNG_PERSON_FNR_2018, ORGNUMMER, INNTEKT, UNG_PERSON_FØDSELSDATO)
    protected lateinit var testRapid: TestRapid
    protected lateinit var hendelseRepository: HendelseRepository
    private lateinit var hendelseMediator: HendelseMediator
    private lateinit var messageMediator: MessageMediator
    protected lateinit var dataSource: TestDataSource
    private val utsender = TestUtsender()
    protected var besvarRettighetskategoriAutomatisk = true
    protected var besvarSykepengegrunnlagAutomatisk = true
    protected val subsumsjoner: List<JsonNode> get() = utsender.ok.filter { it.mottaker == SUBSUMSJON }.map { it.json }

    @BeforeEach
    fun setupDatabase() {
        dataSource = databaseContainer.nyTilkobling()

        testRapid = TestRapid(utsender)
        hendelseRepository = HendelseRepository(dataSource.ds)
        hendelseMediator =
            HendelseMediator(
                hendelseRepository = hendelseRepository,
                personDao = PersonDao(dataSource.ds, STØTTER_IDENTBYTTE = true),
                versjonAvKode = "test-versjon",
                støtterIdentbytte = true,
            )

        messageMediator =
            MessageMediator(
                rapidsConnection = testRapid,
                hendelseMediator = hendelseMediator,
                hendelseRepository = hendelseRepository,
                utsender = utsender,
                utboksDao = PostgresUtboksDao(dataSource.ds),
            )

        testRapid.observer(InntektsmeldingerReplayObserver(testRapid, dataSource.ds))
        testRapid.observer(RettighetskategoriObserver())
        testRapid.observer(SykepengegrunnlagObserver())
    }

    @BeforeEach
    internal fun setupEach() {
        testRapid.reset()
    }

    // NB: filtrerer alltid på testens egne fødselsnumre. Databasen deles med andre tester
    // (ingen truncate mellom tester), så en uskalert COUNT(*) ville tellet rader fra andre tester.
    protected fun antallPersoner(vararg fnr: String = arrayOf(UNG_PERSON_FNR_2018)) =
        dataSource.ds.connection {
            prepareStatement("SELECT COUNT(1) FROM person WHERE fnr IN (${fnr.joinToString(",") { it.toLong().toString() }})").use {
                it.executeQuery().use { rs ->
                    rs.single { it.long(1) }
                }
            }
        }

    protected fun antallPersonalias(vararg fnr: String = arrayOf(UNG_PERSON_FNR_2018)) =
        dataSource.ds.connection {
            prepareStatement("SELECT COUNT(1) FROM person_alias WHERE fnr IN (${fnr.joinToString(",") { it.toLong().toString() }})").use {
                it.executeQuery().use { rs ->
                    rs.single { it.long(1) }
                }
            }
        }

    protected fun sendNySøknad(
        vararg perioder: SoknadsperiodeDTO,
        meldingOpprettet: LocalDateTime = perioder.minOfOrNull { it.fom!! }!!.atStartOfDay(),
        orgnummer: String = ORGNUMMER,
        fnr: String = UNG_PERSON_FNR_2018,
    ): UUID {
        val (id, message) = meldingsfabrikk.lagNySøknad(*perioder, opprettet = meldingOpprettet, orgnummer = orgnummer, fnr = fnr)
        testRapid.sendTestMessage(message)
        return id.toUUID()
    }

    protected fun sendNySøknadFrilanser(
        vararg perioder: SoknadsperiodeDTO,
        meldingOpprettet: LocalDateTime = perioder.minOfOrNull { it.fom!! }!!.atStartOfDay(),
        fnr: String = UNG_PERSON_FNR_2018,
    ): UUID {
        val (id, message) = meldingsfabrikk.lagNySøknadFrilanser(*perioder, opprettet = meldingOpprettet, fnr = fnr)
        testRapid.sendTestMessage(message)
        return id.toUUID()
    }

    protected fun sendNySøknadSelvstendig(
        vararg perioder: SoknadsperiodeDTO,
        arbeidssituasjon: ArbeidssituasjonDTO,
        meldingOpprettet: LocalDateTime = perioder.minOfOrNull { it.fom!! }!!.atStartOfDay(),
        fnr: String = UNG_PERSON_FNR_2018,
    ): UUID {
        val (id, message) =
            meldingsfabrikk.lagNySøknadSelvstendig(
                *perioder,
                opprettet = meldingOpprettet,
                fnr = fnr,
                arbeidssituasjon = arbeidssituasjon,
            )
        testRapid.sendTestMessage(message)
        return id.toUUID()
    }

    protected fun sendNySøknadArbeidsledig(
        vararg perioder: SoknadsperiodeDTO,
        meldingOpprettet: LocalDateTime = perioder.minOfOrNull { it.fom!! }!!.atStartOfDay(),
        fnr: String = UNG_PERSON_FNR_2018,
        tidligereArbeidsgiverOrgnummer: String? = null,
    ): UUID {
        val (id, message) =
            meldingsfabrikk.lagNySøknadArbeidsledig(
                *perioder,
                opprettet = meldingOpprettet,
                fnr = fnr,
                tidligereArbeidsgiverOrgnummer = tidligereArbeidsgiverOrgnummer,
            )
        testRapid.sendTestMessage(message)
        return id.toUUID()
    }

    protected fun sendSøknad(
        fnr: String = UNG_PERSON_FNR_2018,
        perioder: List<SoknadsperiodeDTO>,
        fravær: List<FravarDTO> = emptyList(),
        andreInntektskilder: List<InntektskildeDTO>? = null,
        ikkeJobbetIDetSisteFraAnnetArbeidsforhold: Boolean = false,
        sendtNav: LocalDateTime? = perioder.maxOfOrNull { it.tom!! }?.atStartOfDay(),
        orgnummer: String = ORGNUMMER,
        korrigerer: UUID? = null,
        opprinneligSendt: LocalDateTime? = null,
        historiskeFolkeregisteridenter: List<String> = emptyList(),
        sendTilGosys: Boolean? = false,
        egenmeldingerFraSykmelding: List<LocalDate> = emptyList(),
        inntektFraNyttArbeidsforhold: List<InntektFraNyttArbeidsforholdDTO> = emptyList(),
    ): UUID {
        val (id, message) =
            meldingsfabrikk.lagSøknadNav(
                fnr = fnr,
                perioder = perioder,
                fravær = fravær,
                andreInntektskilder = andreInntektskilder,
                ikkeJobbetIDetSisteFraAnnetArbeidsforhold = ikkeJobbetIDetSisteFraAnnetArbeidsforhold,
                sendtNav = sendtNav,
                orgnummer = orgnummer,
                korrigerer = korrigerer,
                opprinneligSendt = opprinneligSendt,
                historiskeFolkeregisteridenter = historiskeFolkeregisteridenter,
                sendTilGosys = sendTilGosys,
                egenmeldingerFraSykmelding = egenmeldingerFraSykmelding,
                inntektFraNyttArbeidsforhold = inntektFraNyttArbeidsforhold,
            )

        val antallVedtaksperioderFørSøknad = testRapid.inspektør.vedtaksperiodeteller
        testRapid.sendTestMessage(message)
        val antallVedtaksperioderEtterSøknad = testRapid.inspektør.vedtaksperiodeteller
        if (antallVedtaksperioderFørSøknad < antallVedtaksperioderEtterSøknad) {
            val vedtaksperiodeIndeks = antallVedtaksperioderEtterSøknad - 1
            if (testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Sykepengehistorikk)) {
                sendUtbetalingshistorikk(vedtaksperiodeIndeks)
            }
        }
        return id.toUUID()
    }

    protected fun sendFrilanssøknad(
        fnr: String = UNG_PERSON_FNR_2018,
        perioder: List<SoknadsperiodeDTO>,
        andreInntektskilder: List<InntektskildeDTO>? = null,
        sendtNav: LocalDateTime? = perioder.maxOfOrNull { it.tom!! }?.atStartOfDay(),
        korrigerer: UUID? = null,
        opprinneligSendt: LocalDateTime? = null,
        historiskeFolkeregisteridenter: List<String> = emptyList(),
        sendTilGosys: Boolean? = false,
        egenmeldingerFraSykmelding: List<LocalDate> = emptyList(),
    ): UUID {
        val (id, message) =
            meldingsfabrikk.lagSøknadFrilanser(
                fnr = fnr,
                perioder = perioder,
                andreInntektskilder = andreInntektskilder,
                sendtNav = sendtNav,
                korrigerer = korrigerer,
                opprinneligSendt = opprinneligSendt,
                historiskeFolkeregisteridenter = historiskeFolkeregisteridenter,
                sendTilGosys = sendTilGosys,
                egenmeldingerFraSykmelding = egenmeldingerFraSykmelding,
            )

        val antallVedtaksperioderFørSøknad = testRapid.inspektør.vedtaksperiodeteller
        testRapid.sendTestMessage(message)
        val antallVedtaksperioderEtterSøknad = testRapid.inspektør.vedtaksperiodeteller
        if (antallVedtaksperioderFørSøknad < antallVedtaksperioderEtterSøknad) {
            val vedtaksperiodeIndeks = antallVedtaksperioderEtterSøknad - 1
            if (testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Sykepengehistorikk)) {
                sendUtbetalingshistorikk(vedtaksperiodeIndeks)
            }
        }
        return id.toUUID()
    }

    protected fun sendArbeidsledigsøknad(
        fnr: String = UNG_PERSON_FNR_2018,
        perioder: List<SoknadsperiodeDTO>,
        tidligereArbeidsgiverOrgnummer: String? = null,
        andreInntektskilder: List<InntektskildeDTO>? = null,
        sendtNav: LocalDateTime? = perioder.maxOfOrNull { it.tom!! }?.atStartOfDay(),
        korrigerer: UUID? = null,
        opprinneligSendt: LocalDateTime? = null,
        historiskeFolkeregisteridenter: List<String> = emptyList(),
        sendTilGosys: Boolean? = false,
        egenmeldingerFraSykmelding: List<LocalDate> = emptyList(),
    ): UUID {
        val (id, message) =
            meldingsfabrikk.lagSøknadArbeidsledig(
                fnr = fnr,
                tidligereArbeidsgiverOrgnummer = tidligereArbeidsgiverOrgnummer,
                perioder = perioder,
                andreInntektskilder = andreInntektskilder,
                sendtNav = sendtNav,
                korrigerer = korrigerer,
                opprinneligSendt = opprinneligSendt,
                historiskeFolkeregisteridenter = historiskeFolkeregisteridenter,
                sendTilGosys = sendTilGosys,
                egenmeldingerFraSykmelding = egenmeldingerFraSykmelding,
            )

        val antallVedtaksperioderFørSøknad = testRapid.inspektør.vedtaksperiodeteller
        testRapid.sendTestMessage(message)
        val antallVedtaksperioderEtterSøknad = testRapid.inspektør.vedtaksperiodeteller
        if (antallVedtaksperioderFørSøknad < antallVedtaksperioderEtterSøknad) {
            val vedtaksperiodeIndeks = antallVedtaksperioderEtterSøknad - 1
            if (testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Sykepengehistorikk)) {
                sendUtbetalingshistorikk(vedtaksperiodeIndeks)
            }
        }
        return id.toUUID()
    }

    protected fun sendSelvstendigsøknad(
        fnr: String = UNG_PERSON_FNR_2018,
        perioder: List<SoknadsperiodeDTO>,
        arbeidssituasjon: ArbeidssituasjonDTO,
        andreInntektskilder: List<InntektskildeDTO>? = null,
        sendtNav: LocalDateTime? = perioder.maxOfOrNull { it.tom!! }?.atStartOfDay(),
        korrigerer: UUID? = null,
        opprinneligSendt: LocalDateTime? = null,
        historiskeFolkeregisteridenter: List<String> = emptyList(),
        sendTilGosys: Boolean? = false,
        egenmeldingerFraSykmelding: List<LocalDate> = emptyList(),
        ventetid: Hendelseperiode,
        harOppgittAvvikling: Boolean? = null,
        harOppgittNyIArbeidslivet: Boolean? = null,
        harOppgittVarigEndring: Boolean? = null,
        harOppgittForsikring: Boolean? = null,
        meldingTilNavDager: List<PeriodeDTO>? = null,
    ): UUID {
        val selvstendigHovedspørsmål =
            mapOf(
                "NARINGSDRIVENDE_VIRKSOMHETEN_AVVIKLET" to (harOppgittAvvikling ?: false),
                "NARINGSDRIVENDE_NY_I_ARBEIDSLIVET" to (harOppgittNyIArbeidslivet ?: false),
                "NARINGSDRIVENDE_VARIG_ENDRING" to (harOppgittVarigEndring ?: false),
            )
        val (id, message) =
            meldingsfabrikk.lagSøknadSelvstendig(
                fnr = fnr,
                perioder = perioder,
                andreInntektskilder = andreInntektskilder,
                sendtNav = sendtNav,
                korrigerer = korrigerer,
                opprinneligSendt = opprinneligSendt,
                historiskeFolkeregisteridenter = historiskeFolkeregisteridenter,
                sendTilGosys = sendTilGosys,
                egenmeldingerFraSykmelding = egenmeldingerFraSykmelding,
                ventetid = ventetid,
                arbeidssituasjon = arbeidssituasjon,
                selvstendigHovedspørsmål = selvstendigHovedspørsmål,
                harOppgittForsikring = harOppgittForsikring,
                meldingTilNavDager = meldingTilNavDager,
            )

        val antallVedtaksperioderFørSøknad = testRapid.inspektør.vedtaksperiodeteller
        testRapid.sendTestMessage(message)
        val antallVedtaksperioderEtterSøknad = testRapid.inspektør.vedtaksperiodeteller
        if (antallVedtaksperioderFørSøknad < antallVedtaksperioderEtterSøknad) {
            val vedtaksperiodeIndeks = antallVedtaksperioderEtterSøknad - 1
            if (testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Sykepengehistorikk)) {
                sendUtbetalingshistorikk(vedtaksperiodeIndeks)
            }
        }
        return id.toUUID()
    }

    protected fun sendDødsmelding(dødsdato: LocalDate) {
        val (_, message) = meldingsfabrikk.lagDødsmelding(dødsdato)
        testRapid.sendTestMessage(message)
    }

    protected fun sendIdentOpphørt(
        fnr: String = UNG_PERSON_FNR_2018,
        nyttFnr: String,
    ) {
        val (_, message) = meldingsfabrikk.lagIdentOpphørt(fnr, nyttFnr)
        testRapid.sendTestMessage(message)
    }

    protected fun sendKorrigerendeSøknad(
        perioder: List<SoknadsperiodeDTO>,
        fravær: List<FravarDTO> = emptyList(),
    ) {
        val (_, message) =
            meldingsfabrikk.lagSøknadNav(
                fnr = UNG_PERSON_FNR_2018,
                perioder = perioder,
                fravær = fravær,
            )
        testRapid.sendTestMessage(message)
    }

    protected fun sendSøknadArbeidsgiver(
        vedtaksperiodeIndeks: Int,
        perioder: List<SoknadsperiodeDTO>,
    ) {
        assertFalse(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Foreldrepenger))
        val (_, message) = meldingsfabrikk.lagSøknadArbeidsgiver(perioder)
        testRapid.sendTestMessage(message)
    }

    protected fun sendInntektsopplysningerFraLagretInntektsmelding(
        vedtaksperiodeId: UUID,
        inntektsmeldingMeldingsreferanseId: UUID,
        orgnummer: String = ORGNUMMER,
    ) = meldingsfabrikk
        .lagInntektsopplysningerFraLagretInntektsmelding(
            vedtaksperiodeId = vedtaksperiodeId,
            organisasjonsnummer = orgnummer,
            inntektsmeldingMeldingsreferanseId = inntektsmeldingMeldingsreferanseId,
        ).let { (id, message) ->
            testRapid.sendTestMessage(message)
            id.toUUID() to message
        }

    protected sealed interface VedtaksperiodeUtfisker {
        fun vedtaksperiodeId(testRapid: TestRapid): UUID

        data class Eksplisitt(
            private val vedtaksperiodeId: UUID,
        ) : VedtaksperiodeUtfisker {
            override fun vedtaksperiodeId(testRapid: TestRapid) = vedtaksperiodeId
        }

        data class SisteForArbeidsgiver(
            private val organisasjonsnummer: String,
        ) : VedtaksperiodeUtfisker {
            override fun vedtaksperiodeId(testRapid: TestRapid) = testRapid.inspektør.sisteVedtaksperiodeIdFor(organisasjonsnummer)
        }

        data class IndexForArbeidsgiver(
            private val organisasjonsnummer: String,
            private val idx: Int,
        ) : VedtaksperiodeUtfisker {
            override fun vedtaksperiodeId(testRapid: TestRapid) = testRapid.inspektør.vedtaksperiodeId(idx, organisasjonsnummer)
        }
    }

    protected fun sendNavNoInntektsmelding(
        arbeidsgiverperiode: List<Periode>,
        opphørAvNaturalytelser: List<OpphoerAvNaturalytelse> = emptyList(),
        beregnetInntekt: Double = INNTEKT,
        opphørsdatoForRefusjon: LocalDate? = null,
        orgnummer: String = ORGNUMMER,
        begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
        vedtaksperiodeIndeksForOrganisasjonsnummer: Int? = null,
    ) = sendNavNoInntektsmelding(
        arbeidsgiverperiode = arbeidsgiverperiode.map { it.fom til it.tom },
        opphørAvNaturalytelser = opphørAvNaturalytelser,
        beregnetInntekt = beregnetInntekt,
        opphørsdatoForRefusjon = opphørsdatoForRefusjon,
        orgnummer = orgnummer,
        begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
        vedtaksperiodeUtfisker =
            when (val idx = vedtaksperiodeIndeksForOrganisasjonsnummer) {
                null -> VedtaksperiodeUtfisker.SisteForArbeidsgiver(orgnummer)
                else -> VedtaksperiodeUtfisker.IndexForArbeidsgiver(orgnummer, idx)
            },
    )

    protected fun sendNavNoInntektsmelding(
        arbeidsgiverperiode: List<no.nav.helse.hendelser.Periode>,
        vedtaksperiodeUtfisker: VedtaksperiodeUtfisker,
        opphørAvNaturalytelser: List<OpphoerAvNaturalytelse> = emptyList(),
        beregnetInntekt: Double = INNTEKT,
        opphørsdatoForRefusjon: LocalDate? = null,
        orgnummer: String = ORGNUMMER,
        begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
    ): Pair<UUID, String> =
        meldingsfabrikk
            .lagNavNoInntektsmelding(
                arbeidsgiverperiode = arbeidsgiverperiode.map { Periode(it.start, it.endInclusive) },
                opphørAvNaturalytelser = opphørAvNaturalytelser,
                beregnetInntekt = beregnetInntekt,
                opphørsdatoForRefusjon = opphørsdatoForRefusjon,
                orgnummer = orgnummer,
                begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
                vedtaksperiodeId = vedtaksperiodeUtfisker.vedtaksperiodeId(testRapid),
            ).let { (id, message) ->
                testRapid.sendTestMessage(message)
                id.toUUID() to message
            }

    protected fun sendNavNoSelvbestemtInntektsmelding(
        arbeidsgiverperiode: List<no.nav.helse.hendelser.Periode>,
        vedtaksperiodeUtfisker: VedtaksperiodeUtfisker = VedtaksperiodeUtfisker.SisteForArbeidsgiver(ORGNUMMER),
        opphørAvNaturalytelser: List<OpphoerAvNaturalytelse> = emptyList(),
        beregnetInntekt: Double = INNTEKT,
        opphørsdatoForRefusjon: LocalDate? = null,
        orgnummer: String = ORGNUMMER,
        begrunnelseForReduksjonEllerIkkeUtbetalt: String? = null,
    ): Pair<UUID, String> =
        meldingsfabrikk
            .lagNavNoSelvbestemtInntektsmelding(
                arbeidsgiverperiode = arbeidsgiverperiode.map { Periode(it.start, it.endInclusive) },
                opphørAvNaturalytelser = opphørAvNaturalytelser,
                beregnetInntekt = beregnetInntekt,
                opphørsdatoForRefusjon = opphørsdatoForRefusjon,
                orgnummer = orgnummer,
                begrunnelseForReduksjonEllerIkkeUtbetalt = begrunnelseForReduksjonEllerIkkeUtbetalt,
                vedtaksperiodeId = vedtaksperiodeUtfisker.vedtaksperiodeId(testRapid),
            ).let { (id, message) ->
                testRapid.sendTestMessage(message)
                id.toUUID() to message
            }

    protected fun sendNyPåminnelse(
        vedtaksperiodeIndeks: Int = -1,
        tilstandType: TilstandType = TilstandType.START,
        orgnummer: String = ORGNUMMER,
        yrkesaktivitetstype: String = "ARBEIDSTAKER",
        flagg: Set<String> = emptySet(),
        tilstandsendringstidspunkt: LocalDateTime = LocalDateTime.now(),
    ): Pair<UUID, String> {
        val vedtaksperiodeId =
            if (vedtaksperiodeIndeks ==
                -1
            ) {
                UUID.randomUUID()
            } else {
                testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks)
            }
        val (meldingId, message) =
            meldingsfabrikk.lagPåminnelse(
                vedtaksperiodeId,
                tilstandType,
                orgnummer,
                yrkesaktivitetstype,
                flagg,
                tilstandsendringstidspunkt,
            )
        testRapid.sendTestMessage(message)
        return vedtaksperiodeId to meldingId
    }

    protected fun sendUtbetalingsgodkjenning(
        vedtaksperiodeIndeks: Int,
        godkjent: Boolean = true,
        saksbehandlerIdent: String = "O123456",
        saksbehandlerEpost: String = "jan@banan.no",
        automatiskBehandling: Boolean = false,
        makstidOppnådd: Boolean = false,
        godkjenttidspunkt: LocalDateTime = LocalDateTime.now(),
        orgnummer: String = ORGNUMMER,
    ) {
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Godkjenning))
        val behov = testRapid.inspektør.etterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Godkjenning)
        val yrkesaktivitetstype = behov.path("yrkesaktivitetstype").asText()
        val behandlingId = behov.path("behandlingId").asText().toUUID()
        val (_, message) =
            meldingsfabrikk.lagUtbetalingsgodkjenning(
                vedtaksperiodeId = testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks),
                behandlingId = behandlingId,
                orgnummer = orgnummer,
                yrkesaktivitetstype = yrkesaktivitetstype,
                utbetalingId =
                    UUID.fromString(
                        testRapid.inspektør
                            .etterspurteBehov(Behov.Behovstype.Godkjenning)
                            .path("utbetalingId")
                            .asText(),
                    ),
                utbetalingGodkjent = godkjent,
                saksbehandlerIdent = saksbehandlerIdent,
                saksbehandlerEpost = saksbehandlerEpost,
                automatiskBehandling = automatiskBehandling,
                makstidOppnådd = makstidOppnådd,
                godkjenttidspunkt = godkjenttidspunkt,
            )
        testRapid.sendTestMessage(message)
    }

    protected fun sendUtbetalingsgodkjenningSelvstendig(
        vedtaksperiodeIndeks: Int,
        godkjent: Boolean = true,
        orgnummer: String = "SELVSTENDIG",
        saksbehandlerIdent: String = "O123456",
        saksbehandlerEpost: String = "jan@banan.no",
        automatiskBehandling: Boolean = false,
        makstidOppnådd: Boolean = false,
        godkjenttidspunkt: LocalDateTime = LocalDateTime.now(),
    ) {
        sendUtbetalingsgodkjenning(
            vedtaksperiodeIndeks,
            godkjent,
            saksbehandlerIdent,
            saksbehandlerEpost,
            automatiskBehandling,
            makstidOppnådd,
            godkjenttidspunkt,
            orgnummer,
        )
    }

    protected fun sendYtelser(
        vedtaksperiodeIndeks: Int,
        pleiepenger: List<PleiepengerTestdata> = emptyList(),
        omsorgspenger: List<OmsorgspengerTestdata> = emptyList(),
        opplæringspenger: List<OpplæringspengerTestdata> = emptyList(),
        institusjonsoppholdsperioder: List<InstitusjonsoppholdTestdata> = emptyList(),
        arbeidsavklaringspengerV2: Arbeidsavklaringspenger = Arbeidsavklaringspenger(emptyList()),
        dagpengerV2: Dagpenger = Dagpenger(emptyList()),
        inntekterForBeregning: List<InntektsperiodeTestData> = emptyList(),
        forsikringsvurderingResultat: ForsikringsvurderingResultat? = null,
        orgnummer: String = ORGNUMMER,
        rettighetskategoriResultat: String? = null,
        grunnlagForLøpendeVilkårId: UUID? = null,
    ) {
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Foreldrepenger))
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Pleiepenger))
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Omsorgspenger))
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Opplæringspenger))
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Arbeidsavklaringspenger))
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Dagpenger))
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Institusjonsopphold))
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.InntekterForBeregning))
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.OpptjeningsvurderingResultat))
        val behov = testRapid.inspektør.etterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Foreldrepenger)
        val yrkesaktivitetstype = behov.path("yrkesaktivitetstype").asText()
        val behandlingId = behov.path("behandlingId").asText().toUUID()
        assertEquals(
            forsikringsvurderingResultat != null,
            testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.ForsikringsvurderingResultat),
        )
        val rettighetskategoriResultat =
            if (testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.RettighetskategoriResultat)) {
                rettighetskategoriResultat ?: if (yrkesaktivitetstype == "SELVSTENDIG") "SELVSTENDIG_NÆRINGSDRIVENDE" else "ARBEIDSTAKER"
            } else {
                null
            }
        val (_, message) =
            meldingsfabrikk.lagYtelser(
                vedtaksperiodeId = testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks),
                behandlingId = behandlingId,
                pleiepenger = pleiepenger,
                omsorgspenger = omsorgspenger,
                opplæringspenger = opplæringspenger,
                institusjonsoppholdsperioder = institusjonsoppholdsperioder,
                arbeidsavklaringspengerV2 = arbeidsavklaringspengerV2,
                dagpengerV2 = dagpengerV2,
                inntekterForBeregning = inntekterForBeregning,
                forsikringsvurderingResultat = forsikringsvurderingResultat,
                orgnummer = orgnummer,
                yrkesaktivitetstype = yrkesaktivitetstype,
                rettighetskategoriResultat = rettighetskategoriResultat,
                grunnlagForLøpendeVilkårId = grunnlagForLøpendeVilkårId,
            )
        testRapid.sendTestMessage(message)
    }

    private fun sendUtbetalingshistorikk(
        vedtaksperiodeIndeks: Int,
        sykepengehistorikk: List<UtbetalingshistorikkTestdata> = emptyList(),
    ) {
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Sykepengehistorikk))
        val behov = testRapid.inspektør.etterspurteBehov(Behov.Behovstype.Sykepengehistorikk)
        val yrkesaktivitetstype = behov.path("yrkesaktivitetstype").asText()
        val orgnummer = behov.path("organisasjonsnummer").asText()

        val (_, message) =
            meldingsfabrikk.lagUtbetalingshistorikk(
                testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks),
                yrkesaktivitetstype = yrkesaktivitetstype,
                sykepengehistorikk = sykepengehistorikk,
                orgnummer = orgnummer,
            )
        testRapid.sendTestMessage(message)
    }

    protected fun sendUtbetalingshistorikkEtterInfotrygdendring(sykepengehistorikk: List<UtbetalingshistorikkTestdata> = emptyList()) {
        val (_, message) = meldingsfabrikk.lagUtbetalingshistorikkEtterInfotrygdendring(sykepengehistorikk)
        testRapid.sendTestMessage(message)
    }

    protected fun sendUtbetalingshistorikkForFeriepenger(testdata: UtbetalingshistorikkForFeriepengerTestdata) {
        val (_, message) = meldingsfabrikk.lagUtbetalingshistorikkForFeriepenger(testdata)
        testRapid.sendTestMessage(message)
    }

    protected fun sendVilkårsgrunnlagSelvstendig(
        vedtaksperiodeIndeks: Int,
        medlemskapstatus: Medlemskapsvurdering.Medlemskapstatus = Medlemskapsvurdering.Medlemskapstatus.Ja,
        orgnummer: String = "SELVSTENDIG",
        forsikringsvurderingId: UUID?,
    ) {
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Medlemskap))
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Arbeidsforhold))
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.InntekterForSykepengegrunnlag))
        assertEquals(
            forsikringsvurderingId != null,
            testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Forsikringsvurdering),
        )
        val behov = testRapid.inspektør.etterspurteBehov(Behov.Behovstype.Medlemskap)
        val skjæringstidspunktFraBehov = behov.path("Medlemskap").path("skjæringstidspunkt").asLocalDate()
        val yrkesaktivitetstypeFraBehov = behov.path("yrkesaktivitetstype").asText()
        val behandlingId = behov.path("behandlingId").asText().toUUID()
        val (_, message) =
            meldingsfabrikk.lagVilkårsgrunnlag(
                vedtaksperiodeId = testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks),
                behandlingId = behandlingId,
                skjæringstidspunkt = skjæringstidspunktFraBehov,
                inntekterForSykepengegrunnlag = emptyList(),
                inntekterForOpptjeningsvurdering = emptyList(),
                arbeidsforhold = emptyList(),
                medlemskapstatus = medlemskapstatus,
                orgnummer = orgnummer,
                yrkesaktivitetstype = yrkesaktivitetstypeFraBehov,
                forsikringsvurderingId = forsikringsvurderingId,
            )
        testRapid.sendTestMessage(message)
    }

    protected fun sendVilkårsgrunnlag(
        vedtaksperiodeIndeks: Int,
        skjæringstidspunkt: LocalDate = 1.januar,
        orgnummer: String = ORGNUMMER,
        arbeidsforhold: List<Arbeidsforhold> =
            listOf(
                Arbeidsforhold(orgnummer, 1.januar(2010), null, ORDINÆRT),
            ),
        medlemskapstatus: Medlemskapsvurdering.Medlemskapstatus = Medlemskapsvurdering.Medlemskapstatus.Ja,
        inntekterForSykepengegrunnlag: List<InntekterForSykepengegrunnlagFraLøsning> =
            sykepengegrunnlag(
                skjæringstidspunkt = skjæringstidspunkt,
                inntekter = listOf(InntekterForSykepengegrunnlagFraLøsning.Inntekt(INNTEKT, orgnummer)),
            ),
        opptjeningsvurderingId: UUID? = null,
        medlemskapsvurderingId: UUID? = null,
    ) {
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Medlemskap))
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Arbeidsforhold))
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.InntekterForSykepengegrunnlag))
        val behov = testRapid.inspektør.etterspurteBehov(Behov.Behovstype.Medlemskap)
        val skjæringstidspunktFraBehov = behov.path("Medlemskap").path("skjæringstidspunkt").asLocalDate()
        val yrkesaktivitetstypeFraBehov = behov.path("yrkesaktivitetstype").asText()
        val behandlingId = behov.path("behandlingId").asText().toUUID()
        val (_, message) =
            meldingsfabrikk.lagVilkårsgrunnlag(
                vedtaksperiodeId = testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks),
                behandlingId = behandlingId,
                skjæringstidspunkt = skjæringstidspunktFraBehov,
                inntekterForSykepengegrunnlag = inntekterForSykepengegrunnlag,
                inntekterForOpptjeningsvurdering =
                    listOf(
                        InntekterForOpptjeningsvurderingFraLøsning(
                            måned = YearMonth.from(skjæringstidspunktFraBehov.minusMonths(1)),
                            inntekter = listOf(InntekterForOpptjeningsvurderingFraLøsning.Inntekt(32000.0, ORGNUMMER)),
                        ),
                    ),
                arbeidsforhold = (arbeidsforhold),
                medlemskapstatus = medlemskapstatus,
                orgnummer = orgnummer,
                yrkesaktivitetstype = yrkesaktivitetstypeFraBehov,
                forsikringsvurderingId = null,
                opptjeningsvurderingId = opptjeningsvurderingId,
                medlemskapsvurderingId = medlemskapsvurderingId,
            )
        testRapid.sendTestMessage(message)
    }

    fun sykepengegrunnlag(
        skjæringstidspunkt: LocalDate,
        inntekter: List<InntekterForSykepengegrunnlagFraLøsning.Inntekt>,
    ): List<InntekterForSykepengegrunnlagFraLøsning> =
        (3L downTo 1L).map {
            val mnd = YearMonth.from(skjæringstidspunkt).minusMonths(it)
            InntekterForSykepengegrunnlagFraLøsning(mnd, inntekter)
        }

    protected fun sendRettighetskategori(
        vedtaksperiodeIndeks: Int,
        rettighetskategoriId: UUID = UUID.randomUUID(),
        hovedkategori: String = "ARBEIDSTAKER",
    ) {
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Rettighetskategori))
        val behov = testRapid.inspektør.etterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Rettighetskategori)
        val detaljer = behov.path(Behov.Behovstype.Rettighetskategori.utgåendeNavn)
        val (_, message) =
            meldingsfabrikk.lagRettighetskategori(
                vedtaksperiodeId = testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks),
                behandlingId = behov.path("behandlingId").asText().toUUID(),
                skjæringstidspunkt = detaljer.path("skjæringstidspunkt").asLocalDate(),
                søknader = detaljer.path("søknader").values().map { it.asText().toUUID() },
                rettighetskategoriId = rettighetskategoriId,
                hovedkategori = hovedkategori,
                yrkesaktivitetstype = behov.path("yrkesaktivitetstype").asText(),
            )
        testRapid.sendTestMessage(message)
    }

    protected fun sendSykepengegrunnlag(
        vedtaksperiodeIndeks: Int,
        sykepengegrunnlagId: UUID = UUID.randomUUID(),
    ) {
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Sykepengegrunnlag))
        val behov = testRapid.inspektør.etterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Sykepengegrunnlag)
        val detaljer = behov.path(Behov.Behovstype.Sykepengegrunnlag.utgåendeNavn)
        val (_, message) =
            meldingsfabrikk.lagSykepengegrunnlag(
                vedtaksperiodeId = testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks),
                behandlingId = behov.path("behandlingId").asText().toUUID(),
                skjæringstidspunkt = detaljer.path("skjæringstidspunkt").asLocalDate(),
                sykepengegrunnlagId = sykepengegrunnlagId.toString(),
                yrkesaktivitetstype = behov.path("yrkesaktivitetstype").asText(),
            )
        testRapid.sendTestMessage(message)
    }

    protected fun sendSimulering(
        vedtaksperiodeIndeks: Int,
        status: SimuleringMessage.Simuleringstatus,
        forventedeFagområder: Set<String> = setOf("SPREF"),
        orgnummer: String = ORGNUMMER,
    ) {
        val fagområder = mutableSetOf<String>()
        assertTrue(testRapid.inspektør.harEtterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Simulering))
        val behov = testRapid.inspektør.etterspurteBehov(vedtaksperiodeIndeks, Behov.Behovstype.Simulering)
        val yrkesaktivitetstype = behov.path("yrkesaktivitetstype").asText()
        val behandlingId = behov.path("behandlingId").asText().toUUID()
        testRapid.inspektør.alleEtterspurteBehov(Behov.Behovstype.Simulering).forEach { behov ->
            val (_, message) =
                meldingsfabrikk.lagSimulering(
                    vedtaksperiodeId = testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks),
                    behandlingId = behandlingId,
                    orgnummer = orgnummer,
                    yrkesaktivitetstype = yrkesaktivitetstype,
                    status = status,
                    utbetalingId = UUID.fromString(behov.path("utbetalingId").asText()),
                    fagsystemId = behov.path("Simulering").path("fagsystemId").asText(),
                    fagområde =
                        behov.path("Simulering").path("fagområde").asText().also {
                            fagområder.add(it)
                        },
                )
            testRapid.sendTestMessage(message)
        }
        assertEquals(forventedeFagområder, fagområder)
    }

    protected fun sendSimuleringSelvstendig(
        vedtaksperiodeIndeks: Int,
        status: SimuleringMessage.Simuleringstatus = SimuleringMessage.Simuleringstatus.OK,
        forventedeFagområder: Set<String> = setOf("SP"),
        orgnummer: String = "SELVSTENDIG",
    ) {
        sendSimulering(vedtaksperiodeIndeks, status, forventedeFagområder, orgnummer)
    }

    protected fun sendEtterbetaling(
        fagsystemId: String =
            testRapid.inspektør
                .etterspurteBehov(Behov.Behovstype.Utbetaling)
                .path(Behov.Behovstype.Utbetaling.utgåendeNavn)
                .path("fagsystemId")
                .asText(),
        gyldighetsdato: LocalDate,
    ) {
        val (_, message) =
            meldingsfabrikk.lagEtterbetaling(
                fagsystemId = fagsystemId,
                gyldighetsdato = gyldighetsdato,
            )
        testRapid.sendTestMessage(message)
    }

    protected fun sendEtterbetalingMedHistorikk(
        fagsystemId: String =
            testRapid.inspektør
                .etterspurteBehov(Behov.Behovstype.Utbetaling)
                .path(Behov.Behovstype.Utbetaling.utgåendeNavn)
                .path("fagsystemId")
                .asText(),
        gyldighetsdato: LocalDate,
    ) {
        val (_, message) =
            meldingsfabrikk.lagEtterbetalingMedHistorikk(
                fagsystemId = fagsystemId,
                gyldighetsdato = gyldighetsdato,
            )

        testRapid.sendTestMessage(message)
    }

    protected fun sendUtbetaling(utbetalingOK: Boolean = true) {
        val etterspurteBehov = testRapid.inspektør.alleEtterspurteBehov(Behov.Behovstype.Utbetaling)
        etterspurteBehov.forEach { behov ->
            val (_, message) =
                meldingsfabrikk.lagUtbetaling(
                    fagsystemId = behov.path("Utbetaling").path("fagsystemId").asText(),
                    utbetalingId = behov.path("utbetalingId").asText(),
                    vedtaksperiodeId = behov.path("vedtaksperiodeId").asText().toUUID(),
                    behandlingId = behov.path("behandlingId").asText().toUUID(),
                    utbetalingOK = utbetalingOK,
                    yrkesaktivitetstype = behov.path("yrkesaktivitetstype").asText(),
                )
            testRapid.sendTestMessage(message)
        }
    }

    protected fun sendAvstemming() {
        val (_, message) = meldingsfabrikk.lagAvstemming()
        testRapid.sendTestMessage(message)
    }

    protected fun sendAnnullering(vedtaksperiodeIndeks: Int) {
        val (_, message) = meldingsfabrikk.lagAnnullering(testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks))
        testRapid.sendTestMessage(message)
    }

    protected fun sendAnnulleringSelvstendig(vedtaksperiodeIndeks: Int) {
        val (_, message) = meldingsfabrikk.lagAnnulleringSelvstendig(testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks))
        testRapid.sendTestMessage(message)
    }

    protected fun sendOverstyringTidslinje(dager: List<ManuellOverskrivingDag>) {
        val (_, message) = meldingsfabrikk.lagOverstyringTidslinje(dager)
        testRapid.sendTestMessage(message)
    }

    protected fun sendOverstyringTidslinjeSelvstendig(
        dager: List<ManuellOverskrivingDag>,
        orgnummer: String = "SELVSTENDIG",
    ) {
        val (_, message) = meldingsfabrikk.lagOverstyringTidslinjeSelvstendig(dager, orgnummer)
        testRapid.sendTestMessage(message)
    }

    protected fun sendOverstyringArbeidsforhold(
        skjæringstidspunkt: LocalDate,
        overstyrteArbeidsforhold: List<ArbeidsforholdOverstyrt>,
    ) {
        val (_, message) = meldingsfabrikk.lagOverstyrArbeidsforhold(skjæringstidspunkt, overstyrteArbeidsforhold)
        testRapid.sendTestMessage(message)
    }

    protected fun sendOverstyrArbeidsgiveropplysninger(
        skjæringstidspunkt: LocalDate,
        arbeidsgiveropplysninger: List<Arbeidsgiveropplysning>,
    ) {
        val (_, message) =
            meldingsfabrikk.lagOverstyrArbeidsgiveropplysninger(
                skjæringstidspunkt = skjæringstidspunkt,
                arbeidsgiveropplysninger = arbeidsgiveropplysninger,
            )
        testRapid.sendTestMessage(message)
    }

    protected fun sendMinimumSykdomdsgradVurdert(
        perioderMedMinimumSykdomsgradVurdertOK: List<Pair<LocalDate, LocalDate>>,
        perioderMedMinimumSykdomsgradVurdertIkkeOK: List<Pair<LocalDate, LocalDate>>,
    ) {
        val (_, message) =
            meldingsfabrikk.lagMinimumSykdomsgradVurdert(
                perioderMedMinimumSykdomsgradVurdertOK,
                perioderMedMinimumSykdomsgradVurdertIkkeOK,
            )
        testRapid.sendTestMessage(message)
    }

    protected fun sendSkjønnsmessigFastsettelse(
        skjæringstidspunkt: LocalDate,
        skjønnsmessigFastsatt: List<SkjønnsmessigFastsatt>,
    ): Pair<UUID, String> {
        val (id, message) =
            meldingsfabrikk.lagSkjønnsmessigFastsettelse(
                skjæringstidspunkt = skjæringstidspunkt,
                skjønnsmessigFastsatt = skjønnsmessigFastsatt,
            )
        testRapid.sendTestMessage(message)
        return id.toUUID() to message
    }

    protected fun sendInfotrygdendring(): String {
        val (id, message) = meldingsfabrikk.lagInfotrygdendringer()
        testRapid.sendTestMessage(message)
        return id
    }

    protected fun nyttVedtak(
        fom: LocalDate = LocalDate.of(2018, 1, 1),
        tom: LocalDate = LocalDate.of(2018, 1, 31),
    ) {
        val soknadperiode = SoknadsperiodeDTO(fom, tom, sykmeldingsgrad = 100)
        sendNySøknad(soknadperiode)
        sendSøknad(perioder = listOf(soknadperiode))
        sendNavNoInntektsmelding(arbeidsgiverperiode = listOf(Periode(fom, fom.plusDays(15))))
        sendVilkårsgrunnlag(0)
        sendYtelser(0)
        sendSimulering(0, SimuleringMessage.Simuleringstatus.OK)
        sendUtbetalingsgodkjenning(0)
        sendUtbetaling()
    }

    protected fun assertUtbetalingtype(
        utbetalingIndeks: Int,
        type: String,
    ) {
        assertEquals(
            type,
            testRapid.inspektør.utbetalingtype(utbetalingIndeks),
        )
    }

    protected fun assertTilstander(
        vedtaksperiodeIndeks: Int,
        vararg tilstand: String,
    ) {
        assertEquals(tilstand.toList(), testRapid.inspektør.tilstander(testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks)))
    }

    protected fun assertTilstand(
        vedtaksperiodeIndeks: Int,
        tilstand: String,
    ) {
        assertEquals(tilstand, testRapid.inspektør.tilstander(testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks)).lastOrNull())
    }

    protected fun assertUtbetalingTilstander(
        utbetalingIndeks: Int,
        vararg tilstand: String,
    ) {
        assertEquals(
            tilstand.toList(),
            testRapid.inspektør.utbetalingtilstander(utbetalingIndeks),
        )
    }

    protected fun assertIkkeForkastedeTilstander(
        vedtaksperiodeIndeks: Int,
        vararg tilstand: String,
    ) {
        assertEquals(
            tilstand.toList(),
            testRapid.inspektør.tilstanderUtenForkastede(testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks)),
        )
    }

    protected fun assertForkastedeTilstander(
        vedtaksperiodeIndeks: Int,
        vararg tilstand: String,
    ) {
        assertEquals(
            tilstand.toList(),
            testRapid.inspektør.forkastedeTilstander(testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks)),
        )
    }

    protected fun assertVarsel(
        vedtaksperiodeIndeks: Int,
        varselkode: Varselkode,
    ) {
        val vedtaksperiodeId = testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks)
        assertNotNull(testRapid.inspektør.varsel(vedtaksperiodeId, varselkode))
    }

    protected fun assertIngenVarsler(vedtaksperiodeIndeks: Int) {
        val vedtaksperiodeId = testRapid.inspektør.vedtaksperiodeId(vedtaksperiodeIndeks)
        assertNotNull(testRapid.inspektør.varsler(vedtaksperiodeId))
    }

    protected fun assertIngenVarsler() {
        assertEquals(emptyList<Varsel>(), testRapid.inspektør.varsler())
    }

    private inner class RettighetskategoriObserver :
        TestRapid.TestRapidObserver,
        TestUtsenderObservatør {
        private val objectMapper = spleisJsonMapperBuilder().build()
        private val besvarteBehov = mutableSetOf<String>()

        override fun okMelding(melding: UtgåendeMelding) {
            onMessagePublish(melding.json.toString())
        }

        override fun onMessagePublish(message: String) {
            if (!besvarRettighetskategoriAutomatisk) return
            val behov = objectMapper.readTree(message)
            if (behov.path("@event_name").asText() != "behov") return
            if (Behov.Behovstype.Rettighetskategori.utgåendeNavn !in behov.path("@behov").values().map(JsonNode::asText)) return
            if (!besvarteBehov.add(behov.path("@id").asText())) return
            val detaljer = behov.path(Behov.Behovstype.Rettighetskategori.utgåendeNavn)
            val yrkesaktivitetstype = behov.path("yrkesaktivitetstype").asText()
            val (_, løsning) =
                TestMessageFactory(behov.path("fødselsnummer").asText(), ORGNUMMER, INNTEKT, UNG_PERSON_FØDSELSDATO).lagRettighetskategori(
                    vedtaksperiodeId = behov.path("vedtaksperiodeId").asText().toUUID(),
                    behandlingId = behov.path("behandlingId").asText().toUUID(),
                    skjæringstidspunkt = detaljer.path("skjæringstidspunkt").asLocalDate(),
                    søknader = detaljer.path("søknader").values().map { it.asText().toUUID() },
                    rettighetskategoriId = UUID.randomUUID(),
                    hovedkategori = if (yrkesaktivitetstype == "SELVSTENDIG") "SELVSTENDIG_NÆRINGSDRIVENDE" else "ARBEIDSTAKER",
                    yrkesaktivitetstype = yrkesaktivitetstype,
                    orgnummer = behov.path("organisasjonsnummer").takeIf { it.isTextual }?.asText(),
                )
            testRapid.sendTestMessage(løsning)
        }
    }

    private inner class SykepengegrunnlagObserver :
        TestRapid.TestRapidObserver,
        TestUtsenderObservatør {
        private val objectMapper = spleisJsonMapperBuilder().build()
        private val besvarteBehov = mutableSetOf<String>()

        override fun okMelding(melding: UtgåendeMelding) {
            onMessagePublish(melding.json.toString())
        }

        override fun onMessagePublish(message: String) {
            if (!besvarSykepengegrunnlagAutomatisk) return
            val behov = objectMapper.readTree(message)
            if (behov.path("@event_name").asText() != "behov") return
            if (Behov.Behovstype.Sykepengegrunnlag.utgåendeNavn !in behov.path("@behov").values().map(JsonNode::asText)) return
            if (!besvarteBehov.add(behov.path("@id").asText())) return
            val detaljer = behov.path(Behov.Behovstype.Sykepengegrunnlag.utgåendeNavn)
            val (_, løsning) =
                TestMessageFactory(behov.path("fødselsnummer").asText(), ORGNUMMER, INNTEKT, UNG_PERSON_FØDSELSDATO).lagSykepengegrunnlag(
                    vedtaksperiodeId = behov.path("vedtaksperiodeId").asText().toUUID(),
                    behandlingId = behov.path("behandlingId").asText().toUUID(),
                    skjæringstidspunkt = detaljer.path("skjæringstidspunkt").asLocalDate(),
                    sykepengegrunnlagId = UUID.randomUUID().toString(),
                    yrkesaktivitetstype = behov.path("yrkesaktivitetstype").asText(),
                    orgnummer = behov.path("organisasjonsnummer").takeIf { it.isTextual }?.asText(),
                )
            testRapid.sendTestMessage(løsning)
        }
    }

    private class InntektsmeldingerReplayObserver(
        private val testRapid: TestRapid,
        private val dataSource: DataSource,
    ) : TestRapid.TestRapidObserver,
        TestUtsenderObservatør {
        private companion object {
            private val log = LoggerFactory.getLogger(InntektsmeldingerReplayObserver::class.java)
            private val objectMapper =
                spleisJsonMapperBuilder()
                    .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .build()
        }

        private val håndterteInntektsmeldinger = mutableListOf<UUID>()

        override fun okMelding(melding: UtgåendeMelding) {
            onMessagePublish(melding.json.toString())
        }

        override fun onMessagePublish(message: String) {
            val node = objectMapper.readTree(message)
            when (node.path("@event_name").asText()) {
                "trenger_inntektsmelding_replay" -> håndterInntektsmeldingReplay(node)
                "inntektsmelding_håndtert" -> håndterInntektsmeldingHåndtert(node)
            }
        }

        private fun håndterInntektsmeldingHåndtert(node: JsonNode) {
            val inntektsmeldingId = node.path("inntektsmeldingId").textValue().toUUID()
            håndterteInntektsmeldinger.add(inntektsmeldingId)
        }

        private fun håndterInntektsmeldingReplay(node: JsonNode) {
            val fnr = node.path("fødselsnummer").textValue()
            val orgnr = node.path("organisasjonsnummer").textValue()
            val vedtaksperiodeId = node.path("vedtaksperiodeId").textValue().toUUID()
            val forespørsel =
                Forespørsel(
                    fnr = fnr,
                    orgnr = orgnr,
                    vedtaksperiodeId = vedtaksperiodeId,
                    skjæringstidspunkt = node.path("skjæringstidspunkt").asLocalDate(),
                    førsteFraværsdager =
                        node.path("førsteFraværsdager").values().map {
                            FørsteFraværsdag(it.path("organisasjonsnummer").textValue(), it.path("førsteFraværsdag").asLocalDate())
                        },
                    sykmeldingsperioder =
                        node.path("sykmeldingsperioder").values().map {
                            no.nav.helse.spill_av_im
                                .Periode(it.path("fom").asLocalDate(), it.path("tom").asLocalDate())
                        },
                    egenmeldinger =
                        node.path("egenmeldinger").values().map {
                            no.nav.helse.spill_av_im
                                .Periode(it.path("fom").asLocalDate(), it.path("tom").asLocalDate())
                        },
                    harForespurtArbeidsgiverperiode = node.path("trengerArbeidsgiverperiode").asBoolean(),
                )

            val replayMessage = lagInntektsmeldingerReplayMessage(forespørsel)

            log.info("lager inntektsmeldinger_replay-melding for {}", kv("vedtaksperiodeId", vedtaksperiodeId))
            testRapid.sendTestMessage(replayMessage.toJson())
        }

        private fun finnInntektsmeldinger(fnr: String): List<JsonNode> =
            dataSource.connection {
                prepareStatementWithNamedParameters(
                    "SELECT data FROM melding WHERE fnr = :fnr AND melding_type = 'INNTEKTSMELDING' ORDER BY lest_dato ASC",
                ) {
                    withParameter("fnr", fnr.toLong())
                }.use {
                    it.executeQuery().use { rs ->
                        rs.mapNotNull { objectMapper.readTree(it.string("data")) }
                    }
                }
            }

        private fun lagInntektsmeldingerReplayMessage(forespørsel: Forespørsel): JsonMessage {
            // replayer alle inntektsmeldinger som ikke er hånderte og som kan være relevante
            val replays =
                finnInntektsmeldinger(forespørsel.fnr)
                    .filter { it.path("virksomhetsnummer").asText() == forespørsel.orgnr }
                    .filterNot { inntektsmelding ->
                        inntektsmelding.path("@id").textValue().toUUID() in håndterteInntektsmeldinger
                    }.filter { node ->
                        val im = objectMapper.treeToValue<Inntektsmelding>(node)
                        forespørsel.erInntektsmeldingRelevant(im)
                    }.map { inntektsmelding -> inntektsmelding.path("@id").asText().toUUID() to inntektsmelding }

            return JsonMessage.newMessage(
                "inntektsmeldinger_replay",
                mapOf(
                    "fødselsnummer" to forespørsel.fnr,
                    "organisasjonsnummer" to forespørsel.orgnr,
                    "vedtaksperiodeId" to "${forespørsel.vedtaksperiodeId}",
                    "inntektsmeldinger" to
                        replays.map { (internDokumentId, jsonNode) ->
                            mapOf(
                                "internDokumentId" to internDokumentId,
                                "inntektsmelding" to objectMapper.convertValue<Map<String, Any?>>(jsonNode),
                            )
                        },
                ),
            )
        }
    }

    protected fun assertMeldingOmMeldingIkkeHåndtertFordiPersonIkkeFunnet(
        originaltEventName: String,
        originalId: String,
    ) {
        assertEquals(1, testRapid.inspektør.antall())
        val melding = testRapid.inspektør.melding(0)
        assertEquals("melding_om_melding_ikke_håndtert_fordi_person_ikke_funnet", melding.path("@event_name").asText())
        assertEquals(originaltEventName, melding.path("originalt_event_name").asText())
        assertEquals(originalId, melding.path("original_id").asText())
    }
}
