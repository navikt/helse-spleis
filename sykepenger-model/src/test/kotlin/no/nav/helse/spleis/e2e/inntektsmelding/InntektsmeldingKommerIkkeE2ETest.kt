package no.nav.helse.spleis.e2e.inntektsmelding

import no.nav.helse.*
import no.nav.helse.dsl.AbstractDslTest
import no.nav.helse.dsl.a1
import no.nav.helse.dsl.a2
import no.nav.helse.dsl.nyttVedtak
import no.nav.helse.hendelser.*
import no.nav.helse.inspectors.inspektør
import no.nav.helse.person.EventSubscription
import no.nav.helse.person.EventSubscription.SkatteinntekterLagtTilGrunnEvent.Skatteinntekt
import no.nav.helse.person.aktivitetslogg.Varselkode
import no.nav.helse.person.aktivitetslogg.Varselkode.RV_IV_10
import no.nav.helse.person.tilstandsmaskin.TilstandType.*
import no.nav.helse.spleis.e2e.AktivitetsloggFilter.Companion.filter
import no.nav.helse.økonomi.Inntekt.Companion.INGEN
import no.nav.helse.økonomi.Inntekt.Companion.månedlig
import no.nav.helse.økonomi.Prosentdel.Companion.prosent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDateTime
import java.time.YearMonth

internal class InntektsmeldingKommerIkkeE2ETest : AbstractDslTest() {
    @Test
    fun `Mursteinspølser møter periode som har ventet tre måneder på inntektsmelding`() {
        a1 {
            håndterSøknad(1.januar til 16.januar)
            håndterSøknad(25.februar til 25.mars)
            håndterSøknad(26.mars til 25.april)
        }
        a2 {
            håndterSøknad(januar)
            håndterSøknad(februar)
            håndterSøknad(mars)
            håndterSøknad(april)
            håndterArbeidsgiveropplysninger(listOf(1.januar til 16.januar), vedtaksperiodeId = 1.vedtaksperiode)
        }
        a1 {
            håndterPåminnelse(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))
        }
        a2 {
            val feil =
                assertThrows<IllegalStateException> {
                    håndterVilkårsgrunnlag(1.vedtaksperiode)
                }
            assertEquals(
                "Fant ikke noen periode i forventet tilstand, i forbindelse med å gå videre uten arbeidsgiveropplysninger",
                feil.message,
            )
        }
    }

    @Test
    fun `Periode går videre til vilkårsprøving uten inntektsmelding, annen overlappende arbeidsgiver står å venter på forlengelsen til perioden som går videre - ulik første fraværsdag`() {
        a1 {
            håndterSøknad(januar)
            håndterSøknad(10.februar til 28.februar)
        }
        a2 {
            håndterSøknad(januar)
            håndterSøknad(februar)
        }
        a1 {
            håndterPåminnelse(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))
        }
        a2 {
            håndterPåminnelse(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))
            håndterPåminnelse(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_REFUSJONSOPPLYSNINGER_ANNEN_PERIODE)
        }
        a1 {
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_VILKÅRSPRØVING)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
            håndterVilkårsgrunnlagFlereArbeidsgivere(1.vedtaksperiode, a1, a2)
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_HISTORIKK)
            assertVarsler(1.vedtaksperiode, RV_IV_10)
        }
    }

    @Test
    fun `Periode går videre til vilkårsprøving uten inntektsmelding, annen overlappende arbeidsgiver står å venter på forlengelsen til perioden som går videre-samme første fraværsdag`() {
        a1 {
            håndterSøknad(januar)
            håndterSøknad(februar)
        }
        a2 {
            håndterSøknad(januar)
            håndterSøknad(februar)
        }
        a1 {
            håndterPåminnelse(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))
        }
        a2 {
            håndterPåminnelse(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))
            håndterPåminnelse(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_REFUSJONSOPPLYSNINGER_ANNEN_PERIODE)
        }
        a1 {
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_VILKÅRSPRØVING)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
            håndterVilkårsgrunnlagFlereArbeidsgivere(1.vedtaksperiode, a1, a2)
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_HISTORIKK)
            assertVarsler(1.vedtaksperiode, RV_IV_10)
        }
    }

    @Test
    fun `vedtaksperiode bør kanskje strekkes tilbake over egenmeldingsdager fra SM når IM aldri kommer`() {
        a1 {
            håndterSøknad(15.januar til 25.januar, egenmeldinger = listOf(1.januar.somPeriode()))
            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertSkjæringstidspunktOgVenteperiode(
                1.vedtaksperiode,
                forventetSkjæringstidspunkt = 15.januar,
                forventetVenteperiode = listOf(1.januar.somPeriode(), 15.januar til 25.januar),
                forventetEgenmeldinger = listOf(1.januar.somPeriode()),
            )

            håndterSøknad(mars, egenmeldinger = listOf(20.januar.somPeriode(), 5.februar.somPeriode(), 19.februar.somPeriode()))
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)

            assertSkjæringstidspunktOgVenteperiode(
                1.vedtaksperiode,
                forventetSkjæringstidspunkt = 15.januar,
                forventetVenteperiode =
                    listOf(
                        1.januar.somPeriode(),
                        15.januar til 25.januar,
                        5.februar.somPeriode(),
                        19.februar.somPeriode(),
                        1.mars til 2.mars,
                    ),
                forventetEgenmeldinger = listOf(1.januar.somPeriode()),
            )

            assertSkjæringstidspunktOgVenteperiode(
                2.vedtaksperiode,
                forventetSkjæringstidspunkt = 1.mars,
                forventetVenteperiode =
                    listOf(
                        1.januar.somPeriode(),
                        15.januar til 25.januar,
                        5.februar.somPeriode(),
                        19.februar.somPeriode(),
                        1.mars til 2.mars,
                    ),
                forventetEgenmeldinger = listOf(20.januar.somPeriode(), 5.februar.somPeriode(), 19.februar.somPeriode()),
            )

            assertEquals(15.januar til 25.januar, inspektør.periode(1.vedtaksperiode))
            assertEquals(mars, inspektør.periode(2.vedtaksperiode))

            håndterPåminnelse(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))

            assertForventetFeil(
                nå = {
                    assertEquals(15.januar til 25.januar, inspektør.periode(1.vedtaksperiode))
                    assertEquals("SSSSSHH SSSS", inspektør.vedtaksperioder(1.vedtaksperiode).sykdomstidslinje.toShortString())
                    assertEquals(mars, inspektør.periode(2.vedtaksperiode))
                    assertEquals(
                        "SSHH SSSSSHH SSSSSHH SSSSSHH SSSSSH",
                        inspektør.vedtaksperioder(2.vedtaksperiode).sykdomstidslinje.toShortString(),
                    )

                    assertSkjæringstidspunktOgVenteperiode(
                        1.vedtaksperiode,
                        forventetSkjæringstidspunkt = 15.januar,
                        forventetVenteperiode =
                            listOf(
                                1.januar.somPeriode(),
                                15.januar til 25.januar,
                                5.februar.somPeriode(),
                                19.februar.somPeriode(),
                                1.mars til 2.mars,
                            ),
                        forventetEgenmeldinger = listOf(1.januar.somPeriode()),
                    )

                    assertSkjæringstidspunktOgVenteperiode(
                        2.vedtaksperiode,
                        forventetSkjæringstidspunkt = 1.mars,
                        forventetVenteperiode =
                            listOf(
                                1.januar.somPeriode(),
                                15.januar til 25.januar,
                                5.februar.somPeriode(),
                                19.februar.somPeriode(),
                                1.mars til 2.mars,
                            ),
                        forventetEgenmeldinger = listOf(20.januar.somPeriode(), 5.februar.somPeriode(), 19.februar.somPeriode()),
                    )
                },
                ønsket = {
                    // ??
                    assertEquals(1.januar til 25.januar, inspektør.periode(1.vedtaksperiode))
                    assertEquals(
                        "UAAAARR AAAAARR SSSSSHH SSSS",
                        inspektør.vedtaksperioder(1.vedtaksperiode).sykdomstidslinje.toShortString(),
                    )
                    assertEquals(26.januar til 31.mars, inspektør.periode(2.vedtaksperiode))
                    assertEquals(
                        "ARR AAAAARR UAAAARR AAAAARR UAAAARR AAASSHH SSSSSHH SSSSSHH SSSSSHH SSSSSH",
                        inspektør.vedtaksperioder(2.vedtaksperiode).sykdomstidslinje.toShortString(),
                    )

                    assertSkjæringstidspunktOgVenteperiode(
                        1.vedtaksperiode,
                        forventetSkjæringstidspunkt = 15.januar,
                        forventetVenteperiode =
                            listOf(
                                1.januar.somPeriode(),
                                15.januar til 25.januar,
                                5.februar.somPeriode(),
                                19.februar.somPeriode(),
                                1.mars til 2.mars,
                            ),
                        forventetEgenmeldinger = emptyList(),
                    ) // fordi nå ligger de på sykdomstidslinjen

                    assertSkjæringstidspunktOgVenteperiode(
                        2.vedtaksperiode,
                        forventetSkjæringstidspunkt = 1.mars,
                        forventetVenteperiode =
                            listOf(
                                1.januar.somPeriode(),
                                15.januar til 25.januar,
                                5.februar.somPeriode(),
                                19.februar.somPeriode(),
                                1.mars til 2.mars,
                            ),
                        forventetEgenmeldinger = emptyList(),
                    )
                },
            )
        }
    }

    @Test
    fun `IM med tilsvarende opplysninger oppfører seg som ønsket for egenmeldingsdager fra SM i testen over`() {
        a1 {
            håndterSøknad(15.januar til 25.januar, egenmeldinger = listOf(1.januar.somPeriode()))
            assertSisteTilstand(1.vedtaksperiode, AVSLUTTET_UTEN_UTBETALING)
            assertSkjæringstidspunktOgVenteperiode(
                1.vedtaksperiode,
                forventetSkjæringstidspunkt = 15.januar,
                forventetVenteperiode = listOf(1.januar.somPeriode(), 15.januar til 25.januar),
                forventetEgenmeldinger = listOf(1.januar.somPeriode()),
            )

            håndterSøknad(mars, egenmeldinger = listOf(20.januar.somPeriode(), 5.februar.somPeriode(), 19.februar.somPeriode()))
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)

            assertSkjæringstidspunktOgVenteperiode(
                1.vedtaksperiode,
                forventetSkjæringstidspunkt = 15.januar,
                forventetVenteperiode =
                    listOf(
                        1.januar.somPeriode(),
                        15.januar til 25.januar,
                        5.februar.somPeriode(),
                        19.februar.somPeriode(),
                        1.mars til 2.mars,
                    ),
                forventetEgenmeldinger = listOf(1.januar.somPeriode()),
            )

            assertSkjæringstidspunktOgVenteperiode(
                2.vedtaksperiode,
                forventetSkjæringstidspunkt = 1.mars,
                forventetVenteperiode =
                    listOf(
                        1.januar.somPeriode(),
                        15.januar til 25.januar,
                        5.februar.somPeriode(),
                        19.februar.somPeriode(),
                        1.mars til 2.mars,
                    ),
                forventetEgenmeldinger = listOf(20.januar.somPeriode(), 5.februar.somPeriode(), 19.februar.somPeriode()),
            )

            assertEquals(15.januar til 25.januar, inspektør.periode(1.vedtaksperiode))
            assertEquals(mars, inspektør.periode(2.vedtaksperiode))

            // håndterPåminnelse(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))
            håndterArbeidsgiveropplysninger(
                vedtaksperiodeId = 2.vedtaksperiode,
                arbeidsgiverperioder =
                    listOf(
                        1.januar.somPeriode(),
                        15.januar til 25.januar,
                        5.februar.somPeriode(),
                        19.februar.somPeriode(),
                        1.mars til 2.mars,
                    ),
            )

            assertEquals(1.januar til 25.januar, inspektør.periode(1.vedtaksperiode))
            assertEquals("UAAAARR AAAAARR SSSSSHH SSSS", inspektør.vedtaksperioder(1.vedtaksperiode).sykdomstidslinje.toShortString())
            assertEquals(26.januar til 31.mars, inspektør.periode(2.vedtaksperiode))
            assertEquals(
                "ARR AAAAARR UAAAARR AAAAARR UAAAARR AAASSHH SSSSSHH SSSSSHH SSSSSHH SSSSSH",
                inspektør.vedtaksperioder(2.vedtaksperiode).sykdomstidslinje.toShortString(),
            )

            assertSkjæringstidspunktOgVenteperiode(
                1.vedtaksperiode,
                forventetSkjæringstidspunkt = 15.januar,
                forventetVenteperiode =
                    listOf(
                        1.januar.somPeriode(),
                        15.januar til 25.januar,
                        5.februar.somPeriode(),
                        19.februar.somPeriode(),
                        1.mars til 2.mars,
                    ),
                forventetEgenmeldinger = emptyList(),
            ) // fordi nå ligger de på sykdomstidslinjen

            assertSkjæringstidspunktOgVenteperiode(
                2.vedtaksperiode,
                forventetSkjæringstidspunkt = 1.mars,
                forventetVenteperiode =
                    listOf(
                        1.januar.somPeriode(),
                        15.januar til 25.januar,
                        5.februar.somPeriode(),
                        19.februar.somPeriode(),
                        1.mars til 2.mars,
                    ),
                forventetEgenmeldinger = emptyList(),
            )
        }
    }

    @Test
    fun `friskmelding etter at perioden er vilkårsprøvd tidligere, ønsker ikke å forelegge opplysninger til den sykmeldte eller legge på varsel`() {
        a1 {
            nyttVedtak(januar)
            håndterSøknad(februar)
            håndterYtelser(2.vedtaksperiode)
            håndterSimulering(2.vedtaksperiode)
            håndterSøknad(
                Søknad.Søknadsperiode.Sykdom(1.februar, 28.februar, 100.prosent),
                Søknad.Søknadsperiode.Arbeid(1.februar, 28.februar),
            )

            assertTilstander(
                2.vedtaksperiode,
                START,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_HISTORIKK,
                AVVENTER_SIMULERING,
                AVVENTER_GODKJENNING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_HISTORIKK,
            )
            assertEquals(0, observatør.skatteinntekterLagtTilGrunnEventer.size)
            assertSkjæringstidspunktOgVenteperiode(2.vedtaksperiode, 1.januar, listOf(1.januar til 16.januar))
        }
    }

    @Test
    fun `mangler inntektsmelding fra flere arbeidsgivere`() {
        a1 {
            håndterSøknad(januar)
        }
        a2 {
            håndterSøknad(januar)
            håndterPåminnelse(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))
            assertTilstander(1.vedtaksperiode, START, AVVENTER_INNTEKTSMELDING, AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER)
        }
        a1 {
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
            håndterPåminnelse(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_VILKÅRSPRØVING)
        }
        a2 {
            assertTilstander(
                1.vedtaksperiode,
                START,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_INNTEKTSOPPLYSNINGER_FOR_ANNEN_ARBEIDSGIVER,
                AVVENTER_BLOKKERENDE_PERIODE,
            )
        }
        a1 {
            håndterVilkårsgrunnlag(1.vedtaksperiode)
            assertVarsler(1.vedtaksperiode, RV_IV_10)
        }
    }

    @Test
    fun `får aldri nye refusjonsopplysninger etter opphold hos én arbeidsgiver`() {
        (a1 og a2).nyeVedtak(januar)
        a1 {
            håndterSøknad(10.februar til 28.februar)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
        }
        a2 {
            håndterSøknad(februar)
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_REFUSJONSOPPLYSNINGER_ANNEN_PERIODE)
        }
        a1 {
            håndterPåminnelse(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, flagg = setOf("ønskerInntektFraAOrdningen"))
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)
            assertVarsler(2.vedtaksperiode, RV_IV_10)
        }
        a2 {
            assertSisteTilstand(2.vedtaksperiode, AVVENTER_HISTORIKK)
        }
    }

    @Test
    fun `varsel legges på perioden som håndterer skatteopplysningene -- helgegap og out of order`() {
        a1 {
            håndterSøknad(29.januar til 10.februar)
            håndterSøknad(1.januar til 26.januar)
            assertTilstand(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
            assertTilstand(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)

            håndterPåminnelse(
                1.vedtaksperiode,
                AVVENTER_INNTEKTSMELDING,
                tilstandsendringstidspunkt = 1.januar.atStartOfDay(),
                nåtidspunkt = 1.januar.plusDays(90).atStartOfDay(),
            )
            assertTilstand(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
            assertTilstand(1.vedtaksperiode, AVVENTER_BLOKKERENDE_PERIODE)

            håndterPåminnelse(
                2.vedtaksperiode,
                AVVENTER_INNTEKTSMELDING,
                tilstandsendringstidspunkt = 1.januar.atStartOfDay(),
                nåtidspunkt = 1.januar.plusDays(90).atStartOfDay(),
            )
            håndterVilkårsgrunnlag(2.vedtaksperiode)
            assertVarsel(RV_IV_10, 2.vedtaksperiode.filter())
        }
    }

    @Test
    fun `legger varsel på riktig periode når det er en senere periode som blir påminnet -- helgegap`() {
        a1 {
            håndterSøknad(1.januar til 26.januar)
            håndterSøknad(29.januar til 10.februar)
            assertTilstand(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
            assertTilstand(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
            nullstillTilstandsendringer()
            håndterPåminnelse(
                2.vedtaksperiode,
                AVVENTER_INNTEKTSMELDING,
                tilstandsendringstidspunkt = 1.januar.atStartOfDay(),
                nåtidspunkt = 1.januar.plusDays(90).atStartOfDay(),
            )
            assertTilstander(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
            assertTilstander(2.vedtaksperiode, AVVENTER_INNTEKTSMELDING, AVVENTER_BLOKKERENDE_PERIODE)

            håndterPåminnelse(
                1.vedtaksperiode,
                AVVENTER_INNTEKTSMELDING,
                tilstandsendringstidspunkt = 1.januar.atStartOfDay(),
                nåtidspunkt = 1.januar.plusDays(90).atStartOfDay(),
            )
            håndterVilkårsgrunnlag(1.vedtaksperiode)
            assertVarsel(RV_IV_10, 1.vedtaksperiode.filter())
        }
    }

    @Test
    fun `event om at vi bruker skatteopplysninger`() {
        val inntektFraSkatt = 10000.månedlig
        a1 {
            håndterSøknad(januar)
            håndterPåminnelse(
                1.vedtaksperiode,
                AVVENTER_INNTEKTSMELDING,
                tilstandsendringstidspunkt = 10.november(2024).atStartOfDay(),
                nåtidspunkt = 10.februar(2025).atStartOfDay(),
            )
            håndterVilkårsgrunnlag(1.vedtaksperiode, skatteinntekt = inntektFraSkatt)
            assertVarsel(RV_IV_10, 1.vedtaksperiode.filter())
            håndterYtelser(1.vedtaksperiode)
            val event = observatør.skatteinntekterLagtTilGrunnEventer.single()
            val forventet =
                EventSubscription.SkatteinntekterLagtTilGrunnEvent(
                    arbeidstaker = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(a1),
                    vedtaksperiodeId = 1.vedtaksperiode,
                    behandlingId =
                        inspektør
                            .vedtaksperioder(1.vedtaksperiode)
                            .inspektør.behandlinger
                            .single()
                            .id,
                    skjæringstidspunkt = 1.januar,
                    skatteinntekter =
                        listOf(
                            Skatteinntekt(oktober(2017), 10000.0),
                            Skatteinntekt(november(2017), 10000.0),
                            Skatteinntekt(desember(2017), 10000.0),
                        ),
                    omregnetÅrsinntekt = 120000.0,
                )
            assertEquals(forventet, event)
        }
    }

    @Test
    fun `event om at vi bruker skatteopplysninger med sprø minus`() {
        val inntektFraSkatt = 10000.månedlig
        val sprøInntektFraSkatt = 30000.månedlig * -1
        a1 {
            håndterSøknad(januar)
            håndterPåminnelse(
                1.vedtaksperiode,
                AVVENTER_INNTEKTSMELDING,
                tilstandsendringstidspunkt = 10.november(2024).atStartOfDay(),
                nåtidspunkt = 10.februar(2025).atStartOfDay(),
            )
            håndterVilkårsgrunnlag(
                vedtaksperiodeId = 1.vedtaksperiode,
                arbeidsforhold =
                    listOf(
                        Vilkårsgrunnlag.Arbeidsforhold(
                            a1,
                            1.januar(2017),
                            type = Vilkårsgrunnlag.Arbeidsforhold.Arbeidsforholdtype.ORDINÆRT,
                        ),
                    ),
                inntektsvurderingForSykepengegrunnlag =
                    InntektForSykepengegrunnlag(
                        listOf(
                            ArbeidsgiverInntekt(
                                a1,
                                listOf(
                                    ArbeidsgiverInntekt.MånedligInntekt(
                                        YearMonth.of(2017, 12),
                                        inntektFraSkatt,
                                        ArbeidsgiverInntekt.MånedligInntekt.Inntekttype.LØNNSINNTEKT,
                                        "",
                                        "",
                                    ),
                                    ArbeidsgiverInntekt.MånedligInntekt(
                                        YearMonth.of(2017, 11),
                                        inntektFraSkatt,
                                        ArbeidsgiverInntekt.MånedligInntekt.Inntekttype.LØNNSINNTEKT,
                                        "",
                                        "",
                                    ),
                                    ArbeidsgiverInntekt.MånedligInntekt(
                                        YearMonth.of(2017, 10),
                                        sprøInntektFraSkatt,
                                        ArbeidsgiverInntekt.MånedligInntekt.Inntekttype.LØNNSINNTEKT,
                                        "",
                                        "",
                                    ),
                                ),
                            ),
                        ),
                    ),
            )
            assertVarsel(RV_IV_10, 1.vedtaksperiode.filter())
            håndterYtelser(1.vedtaksperiode)
            assertVarsler(listOf(Varselkode.RV_SV_1, RV_IV_10, Varselkode.RV_VV_4), 1.vedtaksperiode.filter())

            val event = observatør.skatteinntekterLagtTilGrunnEventer.single()
            val forventet =
                EventSubscription.SkatteinntekterLagtTilGrunnEvent(
                    arbeidstaker = Behandlingsporing.Yrkesaktivitet.Arbeidstaker(a1),
                    vedtaksperiodeId = 1.vedtaksperiode,
                    behandlingId =
                        inspektør
                            .vedtaksperioder(1.vedtaksperiode)
                            .inspektør.behandlinger
                            .single()
                            .id,
                    skjæringstidspunkt = 1.januar,
                    skatteinntekter =
                        listOf(
                            Skatteinntekt(desember(2017), 10000.0),
                            Skatteinntekt(november(2017), 10000.0),
                            Skatteinntekt(oktober(2017), -30000.0),
                        ),
                    omregnetÅrsinntekt = 0.0,
                )
            assertEquals(forventet, event)
        }
    }

    @Test
    fun `lager ikke påminnelse om vedtaksperioden har ventet mindre enn tre måneder`() {
        val nå = LocalDateTime.now()
        val tilstandsendringstidspunkt = nå.minusDays(89)
        a1 {
            håndterSøknad(januar)
            håndterPåminnelse(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING, tilstandsendringstidspunkt, nå)
            assertSisteTilstand(1.vedtaksperiode, AVVENTER_INNTEKTSMELDING)
        }
    }

    @Test
    fun `lagrer skatteinntektene som inntektsmelding og går videre`() {
        val inntektFraSkatt = 10000.månedlig
        a1 {
            håndterSøknad(januar)
            håndterPåminnelse(
                1.vedtaksperiode,
                AVVENTER_INNTEKTSMELDING,
                tilstandsendringstidspunkt = 1.januar.atStartOfDay(),
                nåtidspunkt = 1.januar.plusDays(90).atStartOfDay(),
            )

            håndterVilkårsgrunnlag(1.vedtaksperiode, skatteinntekt = inntektFraSkatt)
            håndterYtelser(1.vedtaksperiode)
            assertVarsel(RV_IV_10, 1.vedtaksperiode.filter())
            assertUtbetalingsbeløp(
                1.vedtaksperiode,
                forventetArbeidsgiverbeløp = 0,
                forventetArbeidsgiverRefusjonsbeløp = 0,
                forventetPersonbeløp = 462,
                subset = 17.januar til 31.januar,
            )
            assertTilstander(
                1.vedtaksperiode,
                START,
                AVVENTER_INFOTRYGDHISTORIKK,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
                AVVENTER_SYKEPENGEGRUNNLAG,
                AVVENTER_HISTORIKK,
                AVVENTER_SIMULERING,
            )
        }
    }

    @Test
    fun `Tar med inntekter når det er rapportert 0 kr i AOrdningen`() {
        a1 {
            håndterSøknad(januar)
            håndterPåminnelse(
                1.vedtaksperiode,
                AVVENTER_INNTEKTSMELDING,
                tilstandsendringstidspunkt = 1.januar.atStartOfDay(),
                nåtidspunkt = 1.januar.plusDays(90).atStartOfDay(),
            )
            håndterVilkårsgrunnlag(1.vedtaksperiode, skatteinntekt = INGEN)
            håndterYtelser(1.vedtaksperiode)
            assertVarsler(listOf(Varselkode.RV_SV_1, RV_IV_10, Varselkode.RV_VV_4), 1.vedtaksperiode.filter())
            assertUtbetalingsbeløp(
                1.vedtaksperiode,
                forventetArbeidsgiverbeløp = 0,
                forventetArbeidsgiverRefusjonsbeløp = 0,
                forventetPersonbeløp = 0,
                subset = 17.januar til 31.januar,
            )

            assertTilstander(
                1.vedtaksperiode,
                START,
                AVVENTER_INFOTRYGDHISTORIKK,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
                AVVENTER_SYKEPENGEGRUNNLAG,
                AVVENTER_HISTORIKK,
                AVVENTER_GODKJENNING,
            )

            val forelagteOpplysninger = observatør.skatteinntekterLagtTilGrunnEventer.last()
            assertEquals(
                listOf(
                    Skatteinntekt(YearMonth.of(2017, 10), 0.0),
                    Skatteinntekt(YearMonth.of(2017, 11), 0.0),
                    Skatteinntekt(YearMonth.of(2017, 12), 0.0),
                ),
                forelagteOpplysninger.skatteinntekter,
            )
            assertEquals(0.0, forelagteOpplysninger.omregnetÅrsinntekt)
        }
    }

    @Test
    fun `Tar ikke med inntekter når det ikke er rapportert inntekt i AOrdningen`() {
        a1 {
            håndterSøknad(januar)
            håndterPåminnelse(
                1.vedtaksperiode,
                AVVENTER_INNTEKTSMELDING,
                tilstandsendringstidspunkt = 1.januar.atStartOfDay(),
                nåtidspunkt = 1.januar.plusDays(90).atStartOfDay(),
            )
            håndterVilkårsgrunnlag(1.vedtaksperiode, skatteinntekt = null)
            håndterYtelser(1.vedtaksperiode)
            assertVarsler(listOf(Varselkode.RV_SV_1, RV_IV_10, Varselkode.RV_VV_4), 1.vedtaksperiode.filter())
            assertUtbetalingsbeløp(
                1.vedtaksperiode,
                forventetArbeidsgiverbeløp = 0,
                forventetArbeidsgiverRefusjonsbeløp = 0,
                forventetPersonbeløp = 0,
                subset = 17.januar til 31.januar,
            )
            assertTilstander(
                1.vedtaksperiode,
                START,
                AVVENTER_INFOTRYGDHISTORIKK,
                AVVENTER_INNTEKTSMELDING,
                AVVENTER_BLOKKERENDE_PERIODE,
                AVVENTER_RETTIGHETSKATEGORI,
                AVVENTER_VILKÅRSPRØVING,
                AVVENTER_SYKEPENGEGRUNNLAG,
                AVVENTER_HISTORIKK,
                AVVENTER_GODKJENNING,
            )

            val forelagteOpplysninger = observatør.skatteinntekterLagtTilGrunnEventer.last()
            assertEquals(emptyList<Skatteinntekt>(), forelagteOpplysninger.skatteinntekter)
            assertEquals(0.0, forelagteOpplysninger.omregnetÅrsinntekt)
        }
    }
}
