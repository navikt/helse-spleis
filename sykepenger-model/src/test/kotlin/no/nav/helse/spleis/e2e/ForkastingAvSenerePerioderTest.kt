package no.nav.helse.spleis.e2e

import no.nav.helse.april
import no.nav.helse.assertForventetFeil
import no.nav.helse.dsl.*
import no.nav.helse.februar
import no.nav.helse.hendelser.Dagtype
import no.nav.helse.hendelser.ManuellOverskrivingDag
import no.nav.helse.hendelser.Vilkårsgrunnlag.Arbeidsforhold
import no.nav.helse.hendelser.Vilkårsgrunnlag.Arbeidsforhold.Arbeidsforholdtype
import no.nav.helse.hendelser.til
import no.nav.helse.januar
import no.nav.helse.mai
import no.nav.helse.mars
import no.nav.helse.oktober
import no.nav.helse.person.tilstandsmaskin.TilstandType.AVVENTER_BLOKKERENDE_PERIODE
import no.nav.helse.person.tilstandsmaskin.TilstandType.TIL_INFOTRYGD
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_IM_3
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_IV_3
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_RV_7
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_SØ_13
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_UT_23
import no.nav.helse.spleis.e2e.AktivitetsloggFilter.Companion.filter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.UUID

private const val FORKLARING = "forkasting som tar med senere perioder uten sammenheng med den forkastede (navikt/sas-issues#478)"

internal class ForkastingAvSenerePerioderTest : AbstractDslTest() {
    private fun TestPerson.TestArbeidsgiver.assertForkastet(id: UUID) = assertSisteForkastetTilstand(id, TIL_INFOTRYGD)

    private fun TestPerson.TestArbeidsgiver.assertIkkeForkastet(id: UUID) =
        assertFalse(inspektør.periodeErForkastet(id)) { "Perioden er forkastet" }

    @Test
    fun `scenario 1 - annullering forkaster forlengelse av revurdert periode i senere sykefraværstilfelle`() {
        a1 {
            nyttVedtak(januar)
            nyttVedtak(april)
            håndterOverstyrTidslinje(listOf(ManuellOverskrivingDag(20.april, Dagtype.Feriedag)))
            håndterYtelser(2.vedtaksperiode)
            håndterSimulering(2.vedtaksperiode)
            håndterSøknad(mai)
            håndterAnnullering(1.vedtaksperiode)
            håndterUtbetalt()

            assertVarsler(listOf(RV_UT_23, RV_RV_7), 2.vedtaksperiode.filter())
            assertForkastet(1.vedtaksperiode)
            assertIkkeForkastet(2.vedtaksperiode)
            assertForventetFeil(
                forklaring = FORKLARING,
                nå = { assertForkastet(3.vedtaksperiode) },
                ønsket = { assertIkkeForkastet(3.vedtaksperiode) },
            )
        }
    }

    @Test
    fun `scenario 2 - annullering forkaster uberegnet førstegangsbehandling i senere sykefraværstilfelle`() {
        a1 {
            nyttVedtak(januar)
            håndterSøknad(april)
            håndterArbeidsgiveropplysninger(listOf(1.april til 16.april), vedtaksperiodeId = 2.vedtaksperiode)
            håndterAnnullering(1.vedtaksperiode)
            håndterUtbetalt()

            assertForkastet(1.vedtaksperiode)
            assertForkastet(2.vedtaksperiode)
        }
    }

    @Test
    fun `scenario 3 - annullering forkaster forlengelse av utbetalt periode i senere sykefraværstilfelle`() {
        a1 {
            nyttVedtak(januar)
            nyttVedtak(april)
            håndterSøknad(mai)
            håndterAnnullering(1.vedtaksperiode)
            håndterUtbetalt()

            assertVarsler(listOf(RV_RV_7), 2.vedtaksperiode.filter())
            assertForkastet(1.vedtaksperiode)
            assertIkkeForkastet(2.vedtaksperiode)
            assertForventetFeil(
                forklaring = FORKLARING,
                nå = { assertForkastet(3.vedtaksperiode) },
                ønsket = { assertIkkeForkastet(3.vedtaksperiode) },
            )
        }
    }

    @Test
    fun `scenario 4 - annullering forkaster uberegnet periode hos annen arbeidsgiver`() {
        a1 { nyttVedtak(januar) }
        a2 { håndterSøknad(april) }
        a1 {
            håndterAnnullering(1.vedtaksperiode)
            håndterUtbetalt()
            assertForkastet(1.vedtaksperiode)
        }
        a2 { assertForkastet(1.vedtaksperiode) }
    }

    @Test
    fun `scenario 5 - annullering forkaster uberegnet periode etter mer enn 182 dagers opphold`() {
        a1 {
            nyttVedtak(januar)
            håndterSøknad(1.januar(2019) til 31.januar(2019))
            håndterAnnullering(1.vedtaksperiode)
            håndterUtbetalt()

            assertForkastet(1.vedtaksperiode)
            assertForventetFeil(
                forklaring = FORKLARING,
                nå = { assertForkastet(2.vedtaksperiode) },
                ønsket = { assertIkkeForkastet(2.vedtaksperiode) },
            )
        }
    }

    @Test
    fun `scenario 6 - anmodning om forkasting forkaster uberegnet periode i senere sykefraværstilfelle`() {
        a1 {
            håndterSøknad(januar)
            håndterSøknad(april)
            håndterAnmodningOmForkasting(1.vedtaksperiode)

            assertForkastet(1.vedtaksperiode)
            assertForkastet(2.vedtaksperiode)
        }
    }

    @Test
    fun `scenario 7 - tvungen forkasting av AUU forkaster forlengelse av utbetalt periode`() {
        a1 {
            håndterSøknad(1.januar til 10.januar)
            nyttVedtak(april)
            håndterSøknad(mai)
            håndterAnmodningOmForkasting(1.vedtaksperiode, force = true)

            assertForkastet(1.vedtaksperiode)
            assertIkkeForkastet(2.vedtaksperiode)
            assertForventetFeil(
                forklaring = FORKLARING,
                nå = { assertForkastet(3.vedtaksperiode) },
                ønsket = { assertIkkeForkastet(3.vedtaksperiode) },
            )
        }
    }

    @Test
    fun `scenario 8 - funksjonell feil i vilkårsprøving av out of order-periode forkaster forlengelse av utbetalt periode`() {
        a1 {
            nyttVedtak(april)
            håndterSøknad(mai)
            håndterSøknad(januar)
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar), vedtaksperiodeId = 3.vedtaksperiode)
            håndterVilkårsgrunnlag(
                3.vedtaksperiode,
                skatteinntekter = listOf(a1 to INNTEKT),
                arbeidsforhold =
                    listOf(
                        Arbeidsforhold(a1, LocalDate.EPOCH, type = Arbeidsforholdtype.ORDINÆRT),
                        Arbeidsforhold(a1, oktober(2017).atDay(1), oktober(2017).atEndOfMonth(), Arbeidsforholdtype.FRILANSER),
                    ),
            )

            assertForkastet(3.vedtaksperiode)
            assertFunksjonellFeil(RV_IV_3, 3.vedtaksperiode.filter())
            assertIkkeForkastet(1.vedtaksperiode)
            assertForventetFeil(
                forklaring = FORKLARING,
                nå = { assertForkastet(2.vedtaksperiode) },
                ønsket = { assertIkkeForkastet(2.vedtaksperiode) },
            )
        }
    }

    @Test
    fun `scenario 9 - anmodning om forkasting forkaster uberegnet periode hos annen arbeidsgiver`() {
        a1 { håndterSøknad(januar) }
        a2 { håndterSøknad(april) }
        a1 {
            håndterAnmodningOmForkasting(1.vedtaksperiode)
            assertForkastet(1.vedtaksperiode)
        }
        a2 { assertForkastet(1.vedtaksperiode) }
    }

    @Test
    fun `scenario 10 - delvis overlappende søknad forkastes uten å ta med senere perioder`() {
        a1 {
            nyttVedtak(januar)
            håndterSøknad(april)
            håndterSøknad(20.januar til 10.februar)

            assertVarsler(listOf(RV_SØ_13), 1.vedtaksperiode.filter())
            assertIkkeForkastet(1.vedtaksperiode)
            assertIkkeForkastet(2.vedtaksperiode)
            assertForkastet(3.vedtaksperiode)
        }
    }

    @Test
    fun `scenario 11 - manuell forkasting av strukket periode på nytt orgnummer forkaster perioder hos andre arbeidsgivere`() {
        a1 {
            nyttVedtak(januar)
            håndterSøknad(februar)
            håndterYtelser(2.vedtaksperiode)
            håndterSimulering(2.vedtaksperiode)
        }
        a2 { håndterSøknad(1.mars til 31.mars) }
        a3 { håndterSøknad(1.januar(2019) til 31.januar(2019)) }
        a2 {
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar), vedtaksperiodeId = 1.vedtaksperiode)
            assertEquals(1.januar til 31.mars, inspektør.periode(1.vedtaksperiode))
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)
            assertVarsler(listOf(RV_IM_3), 1.vedtaksperiode.filter())
            håndterAnmodningOmForkasting(1.vedtaksperiode, force = true)
            assertForkastet(1.vedtaksperiode)
        }
        a1 {
            assertIkkeForkastet(1.vedtaksperiode)
            assertForventetFeil(
                forklaring = FORKLARING,
                nå = { assertForkastet(2.vedtaksperiode) },
                ønsket = { assertIkkeForkastet(2.vedtaksperiode) },
            )
        }
        a3 {
            assertForventetFeil(
                forklaring = FORKLARING,
                nå = { assertForkastet(1.vedtaksperiode) },
                ønsket = { assertIkkeForkastet(1.vedtaksperiode) },
            )
        }
    }
}
