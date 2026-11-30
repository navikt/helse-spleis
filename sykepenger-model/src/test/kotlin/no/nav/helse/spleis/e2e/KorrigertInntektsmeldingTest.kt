package no.nav.helse.spleis.e2e

import no.nav.helse.dsl.*
import no.nav.helse.hendelser.Behandlingsporing
import no.nav.helse.hendelser.til
import no.nav.helse.februar
import no.nav.helse.person.infotrygdhistorikk.ArbeidsgiverUtbetalingsperiode
import no.nav.helse.januar
import no.nav.helse.person.VilkårsgrunnlagHistorikk.InfotrygdVilkårsgrunnlag
import no.nav.helse.person.EventSubscription.KorrigertInntektsmeldingEvent
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_AO_3
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_IM_4
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_VV_2
import no.nav.helse.spleis.e2e.AktivitetsloggFilter.Companion.filter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class KorrigertInntektsmeldingTest : AbstractDslTest() {
    @Test
    fun `korrigerte arbeidsgiveropplysninger med nytt beløp`() {
        a1 {
            nyttVedtak(januar)
            val inntektsmeldingId = håndterKorrigerteArbeidsgiveropplysninger(listOf(1.januar til 16.januar), beregnetInntekt = INNTEKT * 1.1)
            assertVarsel(RV_IM_4, 1.vedtaksperiode.filter())

            assertEquals(
                listOf(
                    KorrigertInntektsmeldingEvent(
                        arbeidstaker = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(a1),
                        skjæringstidspunkt = 1.januar,
                        inntektsmeldingMeldingsreferanseId = inntektsmeldingId,
                    ),
                ),
                observatør.korrigertInntektsmeldingEventer,
            )
        }
    }

    @Test
    fun `inntektsmelding fra Altinn når a-ordningen ligger til grunn`() {
        nyttVedtakMedA2SomGhost()
        val inntektsmeldingId = a2 { håndterGammelInntektsmeldingForÅBliFangetOppAvReplay(listOf(1.januar til 16.januar)) }
        a2 {
            håndterSøknad(januar)
            assertVarsel(RV_IM_4, 1.vedtaksperiode.filter())
        }

        assertEquals(
            listOf(
                KorrigertInntektsmeldingEvent(
                    arbeidstaker = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(a2),
                    skjæringstidspunkt = 1.januar,
                    inntektsmeldingMeldingsreferanseId = inntektsmeldingId,
                ),
            ),
            observatør.korrigertInntektsmeldingEventer,
        )
    }

    @Test
    fun `sendes også når inntektsmeldingen har samme beløp fra samme kilde`() {
        a1 {
            nyttVedtak(januar)
            val inntektsmeldingId = håndterKorrigerteArbeidsgiveropplysninger(listOf(1.januar til 16.januar), beregnetInntekt = INNTEKT)
            assertVarsel(RV_IM_4, 1.vedtaksperiode.filter())

            assertEquals(
                listOf(
                    KorrigertInntektsmeldingEvent(
                        arbeidstaker = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(a1),
                        skjæringstidspunkt = 1.januar,
                        inntektsmeldingMeldingsreferanseId = inntektsmeldingId,
                    ),
                ),
                observatør.korrigertInntektsmeldingEventer,
            )
        }
    }

    @Test
    fun `sendes ikke når a-ordningen beholdes fordi første fraværsdag er i en annen måned`() {
        nyttVedtakMedA2SomGhost()
        a1 { forlengVedtak(februar) }
        a2 { håndterGammelInntektsmeldingForÅBliFangetOppAvReplay(listOf(1.februar til 16.februar)) }
        a2 { håndterSøknad(februar) }

        assertEquals(emptyList<KorrigertInntektsmeldingEvent>(), observatør.korrigertInntektsmeldingEventer)
    }

    @Test
    fun `sendes ikke før vilkårsprøvingen`() {
        a1 {
            håndterSøknad(januar)
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar))
            håndterKorrigerteArbeidsgiveropplysninger(listOf(1.januar til 16.januar), beregnetInntekt = INNTEKT * 1.1)
            assertVarsel(RV_IM_4, 1.vedtaksperiode.filter())
            assertEquals(emptyList<KorrigertInntektsmeldingEvent>(), observatør.korrigertInntektsmeldingEventer)
        }
    }

    @Test
    fun `sendes ikke når arbeidsgiveren ikke er med i grunnlaget`() {
        a1 { nyttVedtak(januar) }
        a2 { håndterGammelInntektsmeldingForÅBliFangetOppAvReplay(listOf(1.januar til 16.januar)) }
        a2 { håndterSøknad(januar) }

        assertEquals(emptyList<KorrigertInntektsmeldingEvent>(), observatør.korrigertInntektsmeldingEventer)
    }

    @Test
    fun `sendes ikke når grunnlaget er fra Infotrygd`() {
        medJSONPerson("/personer/infotrygdforlengelse.json", 334)
        a1 {
            håndterUtbetalingshistorikkEtterInfotrygdendring(ArbeidsgiverUtbetalingsperiode(a1, 1.januar, 31.januar))
            assertTrue(inspektør.vilkårsgrunnlag(1.vedtaksperiode) is InfotrygdVilkårsgrunnlag)
            håndterSelvbestemtArbeidsgiveropplysninger(listOf(1.januar til 16.januar), beregnetInntekt = INNTEKT * 2, vedtaksperiodeId = 1.vedtaksperiode)
            assertVarsel(RV_AO_3, 1.vedtaksperiode.filter())
            assertEquals(emptyList<KorrigertInntektsmeldingEvent>(), observatør.korrigertInntektsmeldingEventer)
        }
    }

    private fun nyttVedtakMedA2SomGhost() {
        a1 {
            håndterSøknad(januar)
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar))
            håndterVilkårsgrunnlagFlereArbeidsgivere(1.vedtaksperiode, a1, a2)
            assertVarsel(RV_VV_2, 1.vedtaksperiode.filter())
            håndterYtelser(1.vedtaksperiode)
            håndterSimulering(1.vedtaksperiode)
            håndterUtbetalingsgodkjenning(1.vedtaksperiode)
            håndterUtbetalt()
        }
    }
}
