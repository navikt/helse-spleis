package no.nav.helse.spleis.e2e.avslagsdager

import no.nav.helse.Toggle
import no.nav.helse.dsl.AbstractDslTest
import no.nav.helse.dsl.TestPerson
import no.nav.helse.dsl.a1
import no.nav.helse.dsl.a2
import no.nav.helse.dsl.a3
import no.nav.helse.dsl.nyttVedtak
import no.nav.helse.dsl.selvstendig
import no.nav.helse.dto.SykdomstidslinjeDagDto
import no.nav.helse.februar
import no.nav.helse.hendelser.Avslagsdager
import no.nav.helse.hendelser.Behandlingsporing
import no.nav.helse.hendelser.Periode
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Ferie
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Sykdom
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Utlandsopphold
import no.nav.helse.hendelser.til
import no.nav.helse.inspectors.inspektør
import no.nav.helse.januar
import no.nav.helse.mars
import no.nav.helse.person.EventSubscription
import no.nav.helse.person.GrunnlagForLøpendeVilkårId
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_GODKJENNING
import no.nav.helse.serde.tilPersonData
import no.nav.helse.serde.tilSerialisertPerson
import no.nav.helse.spleis.e2e.AktivitetsloggFilter.Companion.filter
import no.nav.helse.spleis.e2e.enesteGodkjenningsbehovSomFølgeAv
import no.nav.helse.økonomi.Prosentdel.Companion.prosent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.UUID

internal class GrunnlagForLøpendeVilkårTest : AbstractDslTest() {
    @Test
    fun `behovet har sykdomstidslinja og søknadene for hver yrkesaktivitet i sykefraværstilfellet`() {
        val søknadA1 = UUID.randomUUID()
        val søknadA2 = UUID.randomUUID()
        val søknadA3 = UUID.randomUUID()
        a1 { håndterSøknad(Sykdom(1.januar, 31.januar, 100.prosent), Ferie(22.januar, 26.januar), søknadId = søknadA1) }
        a2 { håndterSøknad(januar, søknadId = søknadA2) }
        a3 { håndterSøknad(januar, søknadId = søknadA3) }
        listOf(a1, a2, a3).forEach { orgnummer ->
            orgnummer { håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar)) }
        }
        a1 { håndterVilkårsgrunnlagFlereArbeidsgivere(1.vedtaksperiode, a1, a2, a3) }

        val yrkesaktiviteter = sisteBehov().yrkesaktiviteterForLøpendeVilkår.associateBy { it.yrkesaktivitetssporing }
        assertEquals(
            mapOf(arbeidstaker(a1) to setOf(søknadA1), arbeidstaker(a2) to setOf(søknadA2), arbeidstaker(a3) to setOf(søknadA3)),
            yrkesaktiviteter.mapValues { (_, it) -> it.søknadIder },
        )
        yrkesaktiviteter.values.forEach { assertEquals(januar.toList(), it.datoer()) }
        val feriedager =
            yrkesaktiviteter
                .getValue(arbeidstaker(a1))
                .sykdomstidslinje.dager
                .filterIsInstance<SykdomstidslinjeDagDto.FeriedagDto>()
        assertEquals((22.januar til 26.januar).toList(), feriedager.map { it.dato })
    }

    @Test
    fun `behovet har dagene og søknadene i hele sykefraværstilfellet`() {
        val søknadJanuar = UUID.randomUUID()
        val søknadFebruar = UUID.randomUUID()
        a1 {
            håndterSøknad(januar, søknadId = søknadJanuar)
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar))
            håndterVilkårsgrunnlag(1.vedtaksperiode)
            håndterYtelser(1.vedtaksperiode, avslagsdager = grunnlag(UUID.randomUUID()))
            håndterSimulering(1.vedtaksperiode)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
            håndterUtbetalt()
            håndterSøknad(februar, søknadId = søknadFebruar)

            val behov = sisteBehov()
            assertEquals(februar, behov.beregningsperiode)
            assertEquals(februar, behov.graderteAndreYtelserPeriode)
            assertEquals(1.januar til 28.februar, behov.periodeForLøpendeVilkår)
            val yrkesaktivitet = behov.yrkesaktiviteterForLøpendeVilkår.single()
            assertEquals(arbeidstaker(a1), yrkesaktivitet.yrkesaktivitetssporing)
            assertEquals((1.januar til 28.februar).toList(), yrkesaktivitet.datoer())
            assertEquals(setOf(søknadJanuar, søknadFebruar), yrkesaktivitet.søknadIder)
        }
    }

    @Test
    fun `behovet har AUU-en som forlengelsen grenser inntil`() {
        val søknadAuu = UUID.randomUUID()
        val søknadForlengelse = UUID.randomUUID()
        a1 {
            håndterSøknad(1.januar til 16.januar, søknadId = søknadAuu)
            håndterSøknad(17.januar til 31.januar, søknadId = søknadForlengelse)
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar), vedtaksperiodeId = 2.vedtaksperiode)
            håndterVilkårsgrunnlag(2.vedtaksperiode)

            val behov = sisteBehov()
            assertEquals(17.januar til 31.januar, behov.beregningsperiode)
            assertEquals(januar, behov.periodeForLøpendeVilkår)
            val yrkesaktivitet = behov.yrkesaktiviteterForLøpendeVilkår.single()
            assertEquals(januar.toList(), yrkesaktivitet.datoer())
            assertEquals(setOf(søknadAuu, søknadForlengelse), yrkesaktivitet.søknadIder)
        }
    }

    @Test
    fun `behovet har ikke et tidligere periodeForLøpendeVilkår`() {
        val søknadMars = UUID.randomUUID()
        a1 {
            nyttVedtak(januar)
            håndterSøknad(mars, søknadId = søknadMars)
            håndterArbeidsgiveropplysninger(listOf(1.mars til 16.mars), vedtaksperiodeId = 2.vedtaksperiode)
            håndterVilkårsgrunnlag(2.vedtaksperiode)

            val behov = sisteBehov()
            assertEquals(mars, behov.periodeForLøpendeVilkår)
            assertEquals(setOf(søknadMars), behov.yrkesaktiviteterForLøpendeVilkår.single().søknadIder)
        }
    }

    @Test
    fun `behovet har søknaden fra selvstendig næringsdrivende`() {
        val søknad = UUID.randomUUID()
        selvstendig {
            håndterFørstegangssøknadSelvstendig(januar, søknadId = søknad)
            håndterVilkårsgrunnlagSelvstendig(1.vedtaksperiode)

            val yrkesaktivitet = sisteBehov().yrkesaktiviteterForLøpendeVilkår.single()
            assertEquals(Behandlingsporing.Yrkesaktivitet.Selvstendig, yrkesaktivitet.yrkesaktivitetssporing)
            assertEquals(setOf(søknad), yrkesaktivitet.søknadIder)
        }
    }

    @Test
    fun `ID-en fra løsningen lagres på vedtaksperioden til hver yrkesaktivitet`() {
        val grunnlagId = UUID.randomUUID()
        a1 { håndterSøknad(januar) }
        a2 { håndterSøknad(januar) }
        a3 { håndterSøknad(januar) }
        listOf(a1, a2, a3).forEach { orgnummer ->
            orgnummer { håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar)) }
        }
        a1 {
            håndterVilkårsgrunnlagFlereArbeidsgivere(1.vedtaksperiode, a1, a2, a3)
            håndterYtelser(1.vedtaksperiode, avslagsdager = grunnlag(grunnlagId))
        }
        a2 {
            assertEquals(listOf(grunnlagId), inspektør.vedtaksperioder(1.vedtaksperiode).inspektør.grunnlagForLøpendeVilkårIder)
        }
        a3 {
            assertEquals(listOf(grunnlagId), inspektør.vedtaksperioder(1.vedtaksperiode).inspektør.grunnlagForLøpendeVilkårIder)
        }
        a1 {
            assertEquals(listOf(grunnlagId), inspektør.vedtaksperioder(1.vedtaksperiode).inspektør.grunnlagForLøpendeVilkårIder)
        }
    }

    @Test
    fun `søknaden gir ikke RV_SØ_8 når behovet for avslagsdager er på`() =
        Toggle.Avslagsdagerbehov.enable {
            a1 {
                håndterSøknad(Sykdom(1.januar, 31.januar, 100.prosent), Utlandsopphold(22.januar, 26.januar))
                håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar))
                håndterVilkårsgrunnlag(1.vedtaksperiode)
                håndterYtelser(1.vedtaksperiode, avslagsdager = grunnlag(UUID.randomUUID()))

                assertVarsler(emptyList(), 1.vedtaksperiode.filter())
            }
        }

    @Test
    fun `ny beregning lagrer ID-en fra den nye løsningen`() {
        val førsteGrunnlag = UUID.randomUUID()
        val andreGrunnlag = UUID.randomUUID()
        a1 {
            tilYtelser(januar)
            håndterYtelser(1.vedtaksperiode, avslagsdager = grunnlag(førsteGrunnlag))
            val førsteGodkjenning = enesteGodkjenningsbehovSomFølgeAv({ 1.vedtaksperiode }) { håndterSimulering(1.vedtaksperiode) }
            assertEquals(førsteGrunnlag, førsteGodkjenning.event.grunnlagForLøpendeVilkårId)
            assertEquals(listOf(førsteGrunnlag), inspektør.vedtaksperioder(1.vedtaksperiode).inspektør.grunnlagForLøpendeVilkårIder)

            håndterPåminnelse(
                1.vedtaksperiode,
                AVVENTER_GODKJENNING,
                flagg = setOf("ønskerReberegning"),
            )
            val andreGodkjenning =
                enesteGodkjenningsbehovSomFølgeAv({ 1.vedtaksperiode }) {
                    håndterYtelser(1.vedtaksperiode, avslagsdager = grunnlag(andreGrunnlag))
                    håndterSimulering(1.vedtaksperiode)
                }
            assertEquals(andreGrunnlag, andreGodkjenning.event.grunnlagForLøpendeVilkårId)
            assertEquals(listOf(andreGrunnlag), inspektør.vedtaksperioder(1.vedtaksperiode).inspektør.grunnlagForLøpendeVilkårIder)
        }
    }

    @Test
    fun `uten ny løsning blir ID-en fra forrige beregning stående sammen med avslagstidslinjen`() {
        val grunnlagId = UUID.randomUUID()
        a1 {
            tilYtelser(januar)
            håndterYtelser(1.vedtaksperiode, avslagsdager = grunnlag(grunnlagId))
            håndterSimulering(1.vedtaksperiode)

            håndterPåminnelse(1.vedtaksperiode, AVVENTER_GODKJENNING, flagg = setOf("ønskerReberegning"))
            val godkjenning =
                enesteGodkjenningsbehovSomFølgeAv({ 1.vedtaksperiode }) {
                    håndterYtelser(1.vedtaksperiode)
                    håndterSimulering(1.vedtaksperiode)
                }
            assertEquals(grunnlagId, godkjenning.event.grunnlagForLøpendeVilkårId)
            assertEquals(listOf(grunnlagId), inspektør.vedtaksperioder(1.vedtaksperiode).inspektør.grunnlagForLøpendeVilkårIder)
        }
    }

    @Test
    fun `ID-en lagres når personen serialiseres`() {
        val grunnlagId = UUID.randomUUID()
        a1 {
            tilYtelser(januar)
            håndterYtelser(1.vedtaksperiode, avslagsdager = grunnlag(grunnlagId))
        }
        val gjenopprettet = dto().tilPersonData().tilSerialisertPerson().tilPersonDto()
        val endring =
            gjenopprettet.arbeidsgivere
                .single()
                .vedtaksperioder
                .single()
                .behandlinger.behandlinger
                .last()
                .endringer
                .last()
        assertEquals(grunnlagId, endring.grunnlagForLøpendeVilkårId)
    }

    @Test
    fun `uten løsning lagres ingen ID`() {
        a1 {
            tilYtelser(januar)
            håndterYtelser(1.vedtaksperiode)
            assertEquals(listOf(null), inspektør.vedtaksperioder(1.vedtaksperiode).inspektør.grunnlagForLøpendeVilkårIder)
        }
    }

    private fun TestPerson.TestArbeidsgiver.tilYtelser(periode: Periode) {
        håndterSøknad(periode)
        håndterArbeidsgiveropplysninger(listOf(periode.start til periode.start.plusDays(15)))
        håndterVilkårsgrunnlag(1.vedtaksperiode)
    }

    private fun sisteBehov(): EventSubscription.TrengerInformasjonTilBeregningEvent =
        observatør.trengerInformasjonTilBeregningEventer.last()

    private fun EventSubscription.TrengerInformasjonTilBeregningEvent.YrkesaktivitetForLøpendeVilkår.datoer() =
        sykdomstidslinje.dager.map { it.dato }

    private fun arbeidstaker(orgnummer: String) = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer)

    private fun grunnlag(grunnlagForLøpendeVilkårId: UUID) =
        Avslagsdager(
            avslagsdager = emptyList(),
            grunnlagForLøpendeVilkårId = GrunnlagForLøpendeVilkårId(grunnlagForLøpendeVilkårId),
        )
}
