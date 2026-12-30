package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompositionTest {
    private val base = project(listOf(clip("a", 2.0), clip("b", 3.0), clip("c", 4.0), clip("d", 2.0)))

    @Test fun `tahap 4 - gabung 3 dan 4 detik menjadi 7 detik di posisi yang sama`() {
        val (p, id) = base.group(ROOT, setOf("b", "c"), "Gabungan")
        near(7.0, p.len(id)); near(2.0, p.at(id)); near(9.0, p.at("d")); near(11.0, p.total())
    }

    @Test fun `tahap 4 - isi dipotong 1 detik merambat ke luar`() {
        val (g, id) = base.group(ROOT, setOf("b", "c"), "Gabungan")
        val inner = g.root.find(id)!!.compositionId!!
        val p = g.trimEnd(inner, "c", -S)
        near(6.0, p.len(id)); near(8.0, p.at("d"))
    }

    @Test fun `composition yang sudah di-trim tidak ikut berubah kecuali isinya lebih pendek`() {
        val (g, id) = base.group(ROOT, setOf("b", "c"), "Gabungan")
        val inner = g.root.find(id)!!.compositionId!!
        val t = g.trimEnd(ROOT, id, -2 * S)
        near(5.0, t.trimEnd(inner, "c", -S).len(id))
        near(4.0, t.trimEnd(inner, "c", -3 * S).len(id))
    }

    @Test fun `tahap 4 - tidak bisa masuk ke dirinya sendiri`() {
        val (g, id) = base.group(ROOT, setOf("b"), "Pembuka")
        val inner = g.root.find(id)!!.compositionId!!
        assertTrue(rejected { g.insertComposition(inner, inner, 0) }.contains("dirinya sendiri"))
        assertTrue(rejected { g.insertComposition(inner, ROOT, 0) }.contains("dirinya sendiri"))
        assertEquals(1, g.insertComposition(ROOT, inner, 0).first.root.layers.size)
    }

    @Test fun `paling dalam 3 tingkat`() {
        var p = base
        var ids = setOf("a")
        repeat(3) { val (q, id) = p.group(ROOT, ids, "T$it"); p = q; ids = setOf(id) }
        assertEquals(3, p.depthBelow(ROOT))
        assertTrue(rejected { p.group(ROOT, ids, "T4") }.contains("3 tingkat"))
    }

    @Test fun `penggabungan yang ditolak menjelaskan alasannya`() {
        assertTrue(rejected { base.group(ROOT, setOf("a", "c"), "x") }.contains("tidak bersebelahan"))
        val out = base.addLayer(ROOT, text("t", 1.0, 2.0))
        assertTrue(rejected { out.group(ROOT, setOf("b", "t"), "x") }.contains("keluar dari rentang"))
        val masked = base.addLayer(ROOT, text("t", 2.5, 1.0)).change(ROOT, "b") { it.copy(mask = Mask(MaskShape.LAYER, "t")) }
        assertTrue(rejected { masked.group(ROOT, setOf("b"), "x") }.contains("mask"))
        masked.group(ROOT, setOf("b", "t"), "x")
    }

    @Test fun `layer bebas digabung menjadi layer bebas`() {
        val p = base.addLayer(ROOT, text("t", 3.0, 1.0)).addLayer(ROOT, text("u", 4.0, 2.0))
        val (g, id) = p.group(ROOT, setOf("t", "u"), "Judul")
        near(3.0, g.at(id)); near(3.0, g.len(id)); assertEquals(4, g.root.mainTrack.size)
    }

    @Test fun `duplikat berdiri sendiri sampai ke dalam`() {
        val (g, id) = base.group(ROOT, setOf("b", "c"), "Gabungan")
        val (h, outer) = g.group(ROOT, setOf(id), "Luar")
        val (p, copy) = h.duplicate(ROOT, outer)
        val a = p.root.find(outer)!!.compositionId!!
        val b = p.root.find(copy)!!.compositionId!!
        assertNotEquals(p.composition(a).mainTrack[0].compositionId, p.composition(b).mainTrack[0].compositionId)
        val deep = p.composition(b).mainTrack[0].compositionId!!
        val q = p.trimEnd(deep, p.composition(deep).mainTrack[1].id, -S)
        near(6.0, q.len(copy)); near(7.0, q.len(outer))
    }

    @Test fun `transisi di dalam ikut masuk dan di tepi ikut composition`() {
        val p = base.setTransition(ROOT, "a", TransitionType.SLIDE, S).setTransition(ROOT, "b", TransitionType.CROSSFADE, S)
        val (g, id) = p.group(ROOT, setOf("b", "c"), "Gabungan")
        assertEquals("a" to id, g.root.transitions.single().let { it.leftId to it.rightId })
        assertEquals("b", g.composition(g.root.find(id)!!.compositionId!!).transitions.single().leftId)
    }
}
