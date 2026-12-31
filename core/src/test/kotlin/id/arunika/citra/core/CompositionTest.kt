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
        assertTrue(rejected { g.insertComposition(inner, inner, 0) }.contains("inside itself"))
        assertTrue(rejected { g.insertComposition(inner, ROOT, 0) }.contains("inside itself"))
        assertEquals(1, g.insertComposition(ROOT, inner, 0).first.root.layers.size)
    }

    @Test fun `paling dalam 3 tingkat`() {
        var p = base
        var ids = setOf("a")
        repeat(3) { val (q, id) = p.group(ROOT, ids, "T$it"); p = q; ids = setOf(id) }
        assertEquals(3, p.depthBelow(ROOT))
        assertTrue(rejected { p.group(ROOT, ids, "T4") }.contains("3 levels"))
    }

    @Test fun `penggabungan yang ditolak menjelaskan alasannya`() {
        assertTrue(rejected { base.group(ROOT, setOf("a", "c"), "x") }.contains("next to each other"))
        val out = base.addLayer(ROOT, text("t", 1.0, 2.0))
        assertTrue(rejected { out.group(ROOT, setOf("b", "t"), "x") }.contains("extends past"))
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

    @Test fun `composition berisi musik saja diperlakukan seperti musik`() {
        val music = Layer("lagu", LayerType.AUDIO, "lagu", sourceOut = 45 * S, mediaId = "m")
        val (p, id) = base.edit(ROOT) { it.copy(layers = listOf(music)) }.group(ROOT, setOf("lagu"), "G")
        near(11.0, p.total()); near(45.0, p.len(id))
        near(11.0, p.group(ROOT, setOf(id), "Luar").first.total())
    }

    /** Tiga tingkat di timeline utama, dan id composition dari yang terluar. */
    private fun nested(): Pair<Project, List<String>> {
        var p = base
        var id = "a"
        repeat(3) { val (q, new) = p.group(ROOT, setOf(id), "T$it"); p = q; id = new }
        val ids = generateSequence(p.root.find(id)!!.compositionId) { c -> p.composition(c).all.firstNotNullOfOrNull { it.compositionId } }.toList()
        return p to ids
    }

    @Test fun `batas 3 tingkat juga dihitung dari dalam composition`() {
        val (p, ids) = nested()
        assertEquals(3, ids.size)
        assertTrue(rejected { p.group(ids[2], setOf("a"), "T4") }.contains("3 levels"))
        val (q, one) = p.group(ROOT, setOf("b"), "Satu")
        val inner = q.root.find(one)!!.compositionId!!
        assertTrue(rejected { q.insertComposition(ids[2], inner, 0) }.contains("3 levels"))
        assertEquals(1, q.insertComposition(ids[1], inner, 0).first.composition(ids[1]).layers.size)
    }

    @Test fun `composition yang sudah dipakai dimasukkan sebagai salinan`() {
        val (g, id) = base.group(ROOT, setOf("b"), "G")
        val inner = g.root.find(id)!!.compositionId!!
        val (p, copy) = g.insertComposition(ROOT, inner, 0)
        val other = p.root.find(copy)!!.compositionId!!
        assertNotEquals(inner, other)
        val q = p.trimEnd(other, p.composition(other).mainTrack[0].id, -S)
        near(2.0, q.len(copy)); near(3.0, q.len(id))
    }

    @Test fun `mask di dalam salinan memakai layer di salinannya sendiri`() {
        val masked = base.addLayer(ROOT, text("t", 2.5, 1.0)).change(ROOT, "b") { it.copy(mask = Mask(MaskShape.LAYER, "t")) }
        val (g, id) = masked.group(ROOT, setOf("b", "t"), "G")
        val (p, copy) = g.duplicate(ROOT, id)
        val c = p.composition(p.root.find(copy)!!.compositionId!!)
        assertEquals(c.layers.single().id, c.mainTrack.single().mask!!.sourceLayerId); assertNotEquals("t", c.layers.single().id)
    }

    @Test fun `layer terkunci tidak bisa digabung`() {
        val p = base.edit(ROOT) { c -> c.mapLayers { if (it.id == "b") it.copy(locked = true) else it } }
        assertTrue(rejected { p.group(ROOT, setOf("b", "c"), "x") }.contains("locked"))
    }
}

class VideoNeedsTest {
    @Test fun `video di dalam composition dan sumber mask ikut dibutuhkan`() {
        val masked = clip("isi", 4.0, from = 10.0).copy(mask = Mask(MaskShape.LAYER, "bentuk"))
        val (p, id) = project(emptyList(), listOf(clip("bentuk", 4.0, from = 20.0), masked)).group(ROOT, setOf("bentuk", "isi"), "Dalam")
        assertEquals(mapOf("$id/isi" to 11 * S, "$id/bentuk" to 21 * S), p.videoNeeds(ROOT, S).associate { it.key to it.source })
        assertEquals(2, p.videosAt(ROOT, S)); assertEquals(0, p.copy(media = p.media.map { it.copy(missing = true) }).videosAt(ROOT, S))
    }

    @Test fun `composition yang di-split dan disambung transisi memakai kunci berbeda`() {
        val (p, id) = project(listOf(clip("a", 8.0))).group(ROOT, setOf("a"), "Dalam")
        val q = p.split(ROOT, id, 4 * S).let { it.setTransition(ROOT, id, TransitionType.CROSSFADE, S) }
        val needs = q.videoNeeds(ROOT, 4 * S); assertEquals(2, needs.map { it.key }.distinct().size); assertEquals(listOf(4 * S, 4 * S), needs.map { it.source })
    }

    @Test fun `chroma key membuang hijau terang dan gelap, dan menyimpan kulit serta abu-abu`() {
        val key = ChromaKey()
        for (c in listOf(0xFF00B140, 0xFF1AB852, 0xFF005A20)) assertEquals(0f, key.keep(c.toInt()), 0.01f)
        for (c in listOf(0xFFFFFFFF, 0xFF808080, 0xFF101010, 0xFFCC9980, 0xFFD02020, 0xFF2040E0)) assertEquals(java.lang.Long.toHexString(c), 1f, key.keep(c.toInt()), 0f)
        val edge = key.copy(tolerance = 0.5f, softness = 0.2f).keep(0xFF808080.toInt()); assertTrue("tepi $edge", edge > 0.1f && edge < 0.9f)
        assertEquals(0f, ChromaKey(0xFF1C4ED8).keep(0xFF1C4ED8.toInt()), 0f); assertEquals(1f, ChromaKey(0xFF1C4ED8).keep(0xFFCC9980.toInt()), 0f)
        assertEquals("tanpa tepi halus tidak membagi nol", 1f, ChromaKey(softness = 0f).keep(-1), 0f)
    }
}
