package no.nav.helse.spleis.e2e.avslagsdager

import no.nav.helse.Toggle
import no.nav.helse.dsl.AbstractDslTest
import no.nav.helse.dsl.a1
import no.nav.helse.dsl.a2
import no.nav.helse.hendelser.Avslagsdager
import no.nav.helse.hendelser.Behandlingsporing
import no.nav.helse.hendelser.Periode
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Ferie
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Sykdom
import no.nav.helse.hendelser.Søknad.Søknadsperiode.Utlandsopphold
import no.nav.helse.hendelser.til
import no.nav.helse.januar
import no.nav.helse.person.EventSubscription
import no.nav.helse.person.GrunnlagForLøpendeVilkårId
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVSLUTTET
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVSLUTTET_UTEN_UTBETALING
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_AVSLUTTET_UTEN_UTBETALING
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_GODKJENNING_REVURDERING
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_HISTORIKK
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_HISTORIKK_REVURDERING
import no.nav.helse.økonomi.Prosentdel.Companion.prosent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * a1 er syk hele januar og har ferie de dagene a2 har oppgitt opphold utenfor EØS. a2 har først en AUU med oppholdet,
 * så en forlengelse. Når forlengelsen beregnes, starter beregningsperioden på forlengelsen, så behovet har ikke
 * dagene med opphold i AUU-en.
 */
internal class AuuUtenforBeregningsperiodenTest : AbstractDslTest() {
    @Test
    fun `AUU-en starter samme dag som a1 - behovet for forlengelsen har ikke oppholdet i AUU-en`() =
        Toggle.Avslagsdagerbehov.enable {
            val auu = 1.januar til 10.januar
            val forlengelse = 11.januar til 31.januar
            val utlandsopphold = 3.januar til 8.januar
            a1BeregnesMedAuuHosA2(auu, utlandsopphold)

            a2 {
                håndterSøknad(forlengelse)
                // Arbeidsgiveropplysningene åpner både AUU-en og a1 igjen. AUU-en har samme fom som a1, men tidligere tom,
                // så den gjenopptas først og lukkes igjen før a1 revurderes
                håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar), vedtaksperiodeId = 2.vedtaksperiode)
                assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            }
            a1Revurderes(utlandsopphold)
            a2 { assertSisteTilstand(2.vedtaksperiode, AVVENTER_HISTORIKK) }
            forlengelsenHosA2HarIkkeOppholdetIBehovet(forlengelse, utlandsopphold)
        }

    @Test
    fun `AUU-en starter etter a1 - AUU-en venter på a1, og behovet for forlengelsen har ikke oppholdet i AUU-en`() =
        Toggle.Avslagsdagerbehov.enable {
            val auu = 7.januar til 16.januar
            val forlengelse = 17.januar til 31.januar
            val utlandsopphold = 9.januar til 14.januar
            a1BeregnesMedAuuHosA2(auu, utlandsopphold)

            a2 {
                håndterSøknad(forlengelse)
                // Arbeidsgiveropplysningene åpner både AUU-en og a1 igjen, som i testen over. Men a1 starter før AUU-en,
                // så a1 gjenopptas først, og AUU-en blir stående i AVVENTER_AVSLUTTET_UTEN_UTBETALING mens a1 revurderes
                håndterArbeidsgiveropplysninger(listOf(7.januar til 22.januar), vedtaksperiodeId = 2.vedtaksperiode)
                assertSisteTilstand(1.vedtaksperiode, AVVENTER_AVSLUTTET_UTEN_UTBETALING)
            }
            a1Revurderes(utlandsopphold)
            a2 {
                assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
                assertSisteTilstand(2.vedtaksperiode, AVVENTER_HISTORIKK)
            }
            forlengelsenHosA2HarIkkeOppholdetIBehovet(forlengelse, utlandsopphold)
        }

    private fun a1BeregnesMedAuuHosA2(
        auu: Periode,
        utlandsopphold: Periode,
    ) {
        a2 {
            håndterSøknad(
                Sykdom(auu.start, auu.endInclusive, 100.prosent),
                Utlandsopphold(utlandsopphold.start, utlandsopphold.endInclusive),
            )
            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
        }
        a1 {
            håndterSøknad(Sykdom(1.januar, 31.januar, 100.prosent), Ferie(utlandsopphold.start, utlandsopphold.endInclusive))
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar), vedtaksperiodeId = 1.vedtaksperiode)
            håndterVilkårsgrunnlagFlereArbeidsgivere(1.vedtaksperiode, a1, a2)
        }
        sisteBehov().also {
            assertEquals(januar, it.beregningsperiode)
            assertTrue(it.datoerFor(a2).containsAll(utlandsopphold.toList()))
        }
        a1 {
            håndterYtelser(1.vedtaksperiode, avslagsdager = grunnlag())
            håndterSimulering(1.vedtaksperiode)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
            håndterUtbetalt()
            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET)
        }
    }

    private fun a1Revurderes(utlandsopphold: Periode) {
        a1 { assertSisteTilstand(1.vedtaksperiode, AVVENTER_HISTORIKK_REVURDERING) }
        sisteBehov().also {
            assertEquals(Behandlingsporing.Yrkesaktivitet.Arbeidstaker(a1), it.yrkesaktivitetssporing)
            assertEquals(januar, it.beregningsperiode)
            assertTrue(it.datoerFor(a2).containsAll(utlandsopphold.toList()))
        }
        a1 {
            håndterYtelser(1.vedtaksperiode, avslagsdager = grunnlag())
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_GODKJENNING_REVURDERING)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
        }
    }

    // Beregningsperioden starter på forlengelsen, så dagene med opphold i AUU-en er kuttet bort
    private fun forlengelsenHosA2HarIkkeOppholdetIBehovet(
        forlengelse: Periode,
        utlandsopphold: Periode,
    ) {
        sisteBehov().also {
            assertEquals(Behandlingsporing.Yrkesaktivitet.Arbeidstaker(a2), it.yrkesaktivitetssporing)
            assertEquals(forlengelse, it.beregningsperiode)
            assertTrue(it.yrkesaktiviteterIBeregningsperioden.flatMap { ya -> ya.datoer() }.none { dato -> dato in utlandsopphold })
        }
    }

    private fun sisteBehov() = observatør.trengerInformasjonTilBeregningEventer.last()

    private fun EventSubscription.TrengerInformasjonTilBeregningEvent.datoerFor(orgnummer: String) =
        yrkesaktiviteterIBeregningsperioden
            .single { it.yrkesaktivitetssporing == Behandlingsporing.Yrkesaktivitet.Arbeidstaker(orgnummer) }
            .datoer()

    private fun EventSubscription.TrengerInformasjonTilBeregningEvent.YrkesaktivitetIBeregningsperioden.datoer() =
        sykdomstidslinje.dager.map { it.dato }

    private fun grunnlag() =
        Avslagsdager(
            avslagsdager = emptyList(),
            grunnlagForLøpendeVilkårId = GrunnlagForLøpendeVilkårId(UUID.randomUUID()),
        )
}
