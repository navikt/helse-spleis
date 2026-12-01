package no.nav.helse.spleis.e2e.avslagsdager

import no.nav.helse.Toggle
import no.nav.helse.dsl.AbstractDslTest
import no.nav.helse.dsl.a1
import no.nav.helse.etterlevelse.Ledd.LEDD_1
import no.nav.helse.etterlevelse.Paragraf.PARAGRAF_8_9
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Ferie
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Sykdom
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Utlandsopphold
import no.nav.helse.hendelser.til
import no.nav.helse.inspectors.SubsumsjonInspektør
import no.nav.helse.inspectors.inspektør
import no.nav.helse.januar
import no.nav.helse.juni
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_SØ_8
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_GODKJENNING
import no.nav.helse.spleis.e2e.AktivitetsloggFilter.Companion.filter
import no.nav.helse.sykdomstidslinje.Dag
import no.nav.helse.økonomi.Prosentdel.Companion.prosent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class UtlandsoppholdTest : AbstractDslTest() {
    private val utlandsopphold = 22.januar til 28.januar
    private val hverdager = 22.januar til 26.januar
    private val helg = 27.januar til 28.januar

    @Test
    fun `utlandsopphold i søknaden gir sykedager som utbetales`() =
        Toggle.Avslagsdagerbehov.disable {
            a1 {
                håndterSykmelding(januar)
                håndterSøknad(
                    Sykdom(1.januar, 31.januar, 50.prosent),
                    Utlandsopphold(utlandsopphold.start, utlandsopphold.endInclusive),
                )
                tilGodkjenning()

                hverdager.forEach { assertEquals(Dag.Sykedag::class, inspektør.sykdomstidslinje[it]::class) }
                helg.forEach { assertEquals(Dag.SykHelgedag::class, inspektør.sykdomstidslinje[it]::class) }
                utlandsopphold.forEach { assertEquals(50, inspektør.sykdomstidslinje.inspektør.grader[it]) }
                inspektør.utbetalingstidslinjer(1.vedtaksperiode).inspektør.also { utbetalingstidslinje ->
                    assertEquals(hverdager.toList(), utbetalingstidslinje.navdager.map { it.dato }.filter { it in utlandsopphold })
                    assertEquals(helg.toList(), utbetalingstidslinje.navHelgdager.map { it.dato }.filter { it in utlandsopphold })
                }
                assertVarsler(listOf(RV_SØ_8), 1.vedtaksperiode.filter())
                assertGjenoppbygget(dto())
            }
        }

    @Test
    fun `ferie samme dag som utlandsopphold vinner`() =
        Toggle.Avslagsdagerbehov.disable {
            a1 {
                håndterSykmelding(januar)
                håndterSøknad(
                    Sykdom(1.januar, 31.januar, 100.prosent),
                    Utlandsopphold(utlandsopphold.start, utlandsopphold.endInclusive),
                    Ferie(25.januar, 28.januar),
                )

                (22.januar til 24.januar).forEach { assertEquals(Dag.Sykedag::class, inspektør.sykdomstidslinje[it]::class) }
                (25.januar til 28.januar).forEach { assertEquals(Dag.Feriedag::class, inspektør.sykdomstidslinje[it]::class) }
            }
        }

    @Test
    fun `søknaden gir verken RV_SØ_8 eller subsumsjon for § 8-9 når behovet for avslagsdager er på`() =
        Toggle.Avslagsdagerbehov.enable {
            a1 {
                håndterSykmelding(januar)
                håndterSøknad(
                    Sykdom(1.januar, 31.januar, 100.prosent),
                    Utlandsopphold(utlandsopphold.start, utlandsopphold.endInclusive),
                )

                assertVarsler(emptyList(), 1.vedtaksperiode.filter())
                SubsumsjonInspektør(jurist).assertIkkeVurdert(paragraf = PARAGRAF_8_9, versjon = 1.juni(2021), ledd = LEDD_1)
            }
        }

    @Test
    fun `søknaden gir RV_SØ_8 og subsumsjon for § 8-9 når behovet for avslagsdager er av`() =
        Toggle.Avslagsdagerbehov.disable {
            a1 {
                håndterSykmelding(januar)
                håndterSøknad(
                    Sykdom(1.januar, 31.januar, 100.prosent),
                    Utlandsopphold(utlandsopphold.start, utlandsopphold.endInclusive),
                )

                assertVarsler(listOf(RV_SØ_8), 1.vedtaksperiode.filter())
                SubsumsjonInspektør(jurist).assertIkkeOppfylt(
                    paragraf = PARAGRAF_8_9,
                    versjon = 1.juni(2021),
                    ledd = LEDD_1,
                    input =
                        mapOf(
                            "soknadsPerioder" to
                                listOf(
                                    mapOf("fom" to 1.januar, "tom" to 31.januar, "type" to "sykdom"),
                                    mapOf("fom" to 22.januar, "tom" to 28.januar, "type" to "utlandsopphold"),
                                ),
                        ),
                    output = mapOf("perioder" to listOf(mapOf("fom" to 22.januar, "tom" to 28.januar))),
                )
            }
        }

    private fun no.nav.helse.dsl.TestPerson.TestArbeidsgiver.tilGodkjenning() {
        håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar))
        håndterVilkårsgrunnlag(1.vedtaksperiode)
        håndterYtelser(1.vedtaksperiode)
        håndterSimulering(1.vedtaksperiode)
        assertSisteTilstand(1.vedtaksperiode, AVVENTER_GODKJENNING)
    }
}
