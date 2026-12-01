package no.nav.helse.spleis.e2e

import no.nav.helse.april
import no.nav.helse.dsl.AbstractDslTest
import no.nav.helse.dsl.a1
import no.nav.helse.dsl.nyttVedtak
import no.nav.helse.dto.serialisering.VilkårsgrunnlagUtDto
import no.nav.helse.hendelser.OverstyrArbeidsforhold
import no.nav.helse.januar
import no.nav.helse.mars
import no.nav.helse.person.VilkårsgrunnlagHistorikk.KomplettVilkårsgrunnlag
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.*

internal class SykepengegrunnlagIdTest : AbstractDslTest() {
    @Test
    fun `nytt vilkårsgrunnlag får deterministisk sykepengegrunnlagId`() {
        a1 {
            nyttVedtak(januar)
            val grunnlag = inspektør.vilkårsgrunnlag(1.vedtaksperiode)!!
            assertEquals(deterministisk(grunnlag.vilkårsgrunnlagId), grunnlag.sykepengegrunnlagId)
        }
    }

    @Test
    fun `vilkårsgrunnlag som lages uten ny vilkårsprøving får sykepengegrunnlagId avledet av sin egen vilkårsgrunnlagId`() {
        a1 {
            nyttVedtak(januar)
            val grunnlagFør = inspektør.vilkårsgrunnlag(1.vedtaksperiode)!!
            håndterOverstyrArbeidsforhold(1.januar, OverstyrArbeidsforhold.ArbeidsforholdOverstyrt(a1, deaktivert = true, "test"))
            val grunnlagEtter = inspektør.vilkårsgrunnlag(1.vedtaksperiode)!!
            assertNotEquals(grunnlagFør.vilkårsgrunnlagId, grunnlagEtter.vilkårsgrunnlagId)
            assertNotEquals(grunnlagFør.sykepengegrunnlagId, grunnlagEtter.sykepengegrunnlagId)
            assertEquals(deterministisk(grunnlagEtter.vilkårsgrunnlagId), grunnlagEtter.sykepengegrunnlagId)
        }
    }

    @Test
    fun `migreringen gir samme sykepengegrunnlagId som Spleis lager for nye vilkårsgrunnlag`() {
        medJSONPerson("/personer/vedtak_januar_uten_opptjeningsvurderingid.json", 344)
        a1 {
            nyttVedtak(mars)
        }
        val alleGrunnlag =
            dto()
                .vilkårsgrunnlagHistorikk.historikk
                .flatMap { it.vilkårsgrunnlag }
                .filterIsInstance<VilkårsgrunnlagUtDto.Spleis>()
        val (migrerte, nye) = alleGrunnlag.partition { it.skjæringstidspunkt == 1.januar }
        assertTrue(migrerte.isNotEmpty())
        assertEquals(1.mars, nye.single().skjæringstidspunkt)
        alleGrunnlag.forEach { grunnlag ->
            assertEquals(deterministisk(grunnlag.vilkårsgrunnlagId), grunnlag.sykepengegrunnlagId)
            assertEquals(
                KomplettVilkårsgrunnlag.deterministiskSykepengegrunnlagId(grunnlag.vilkårsgrunnlagId),
                grunnlag.sykepengegrunnlagId,
            )
        }
        assertGjenoppbygget(dto())
    }

    @Test
    fun `vilkårsgrunnlag fra Infotrygd får deterministisk sykepengegrunnlagId`() {
        medJSONPerson("/personer/infotrygdforlengelse.json", 334)
        a1 {
            nyttVedtak(april)
        }
        val infotrygdgrunnlag =
            dto()
                .vilkårsgrunnlagHistorikk.historikk
                .flatMap { it.vilkårsgrunnlag }
                .filterIsInstance<VilkårsgrunnlagUtDto.Infotrygd>()
        assertTrue(infotrygdgrunnlag.isNotEmpty())
        infotrygdgrunnlag.forEach { grunnlag ->
            assertEquals(deterministisk(grunnlag.vilkårsgrunnlagId), grunnlag.sykepengegrunnlagId)
        }
        assertGjenoppbygget(dto())
    }

    private fun deterministisk(vilkårsgrunnlagId: UUID) = UUID.nameUUIDFromBytes("$vilkårsgrunnlagId:Sykepengegrunnlag".toByteArray())
}
