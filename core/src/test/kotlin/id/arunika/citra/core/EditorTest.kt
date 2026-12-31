package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorTest {
    private val ten = project((1..10).map { clip("k$it", 2.0) }, listOf(text("t", 0.0, 2.0)))

    @Test fun `tahap 3 - brightness ke 10 klip dan satu undo mengembalikan semuanya`() {
        val h = History(ten)
        val done = h.commit(ten.applyAdjustmentToAll(ROOT, Adjustment(brightness = 20f)))
        assertTrue(done.project.root.mainTrack.all { it.adjustment.brightness == 20f })
        assertTrue("Teks tidak berubah", done.project.root.layers.single().adjustment.isNeutral)
        assertEquals(ten, done.undo().project)
    }

    @Test fun `tahap 3 - adjustment layer hanya berlaku selama durasinya`() {
        val adj = Layer("adj", LayerType.ADJUSTMENT, "adj", sourceOut = 3 * S, start = 2 * S, adjustment = Adjustment(brightness = 50f))
        val p = ten.addLayer(ROOT, adj)
        fun active(t: Double) = p.itemsAt(ROOT, seconds(t)).any { it.layer.id == "adj" }
        assertFalse(active(1.9)); assertTrue(active(2.0)); assertTrue(active(4.9)); assertFalse(active(5.0))
    }

    @Test fun `terapkan ke semua menimpa keyframe warna di tujuan`() {
        val p = ten.change(ROOT, "k2") { it.addKey(PropGroup.ADJUSTMENT, 0) }.applyAdjustmentToAll(ROOT, Adjustment(contrast = 10f))
        assertEquals(10f, p.root.find("k2")!!.adjustmentAt(S).contrast)
    }

    @Test fun `satu gestur dihitung satu langkah`() {
        var h = History(ten).beginGesture()
        for (i in 1..40) h = h.live { it.moveLayer(ROOT, "t", i * it.frame) }
        h = h.endGesture()
        assertEquals(1, h.past.size); assertEquals(ten, h.undo().project); assertEquals(h.project, h.undo().redo().project)
    }

    @Test fun `undo menyimpan 100 langkah`() {
        var h = History(ten)
        for (i in 1..130) h = h.commit(h.project.copy(name = "n$i"))
        repeat(200) { h = h.undo() }
        assertEquals("n30", h.project.name)
    }

    @Test fun `satu undo mengembalikan setiap jenis tindakan`() {
        val p = ten.addLayer(ROOT, text("u", 3.0, 2.0)).setTransition(ROOT, "k1", TransitionType.CROSSFADE, S)
            .change(ROOT, "k3") { it.copy(mask = Mask(MaskShape.LAYER, "u")) }
            .change(ROOT, "k4") { it.addKey(PropGroup.POSITION, 0).addKey(PropGroup.POSITION, S) }.putMarker(ROOT, Marker("lama", S, "lama"))
        val (withComp, comp) = p.group(ROOT, setOf("k5", "k6"), "G")
        val inner = withComp.root.find(comp)!!.compositionId!!
        val short = Media("baru", MediaType.VIDEO, "baru.mp4", "contoh:2", duration = S)
        val actions: List<(Project) -> Project> = listOf(
            { it.split(ROOT, "k1", S) }, { it.delete(ROOT, setOf("u")).project }, { it.trimStart(ROOT, "k1", S) }, { it.trimEnd(ROOT, "k1", -S) },
            { it.setSpeed(ROOT, "k1", 50) }, { it.moveClip(ROOT, "k1", 4) }, { it.moveLayer(ROOT, "t", S) }, { it.restack(ROOT, "t", 1) },
            { it.setTransition(ROOT, "k1", null, 0) }, { it.putMarker(ROOT, Marker("r", S, "r")) }, { it.group(ROOT, setOf("k1", "k2"), "x").first },
            { it.duplicate(ROOT, comp).first }, { it.applyAdjustmentToAll(ROOT, Adjustment(1f)) }, { q -> q.change(ROOT, "k1") { it.addKey(PropGroup.SIZE, 0) } },
            { it.insertComposition(ROOT, inner, 0).first }, { it.relink("m", short).project }, { it.removeMarker(ROOT, "lama") },
            { q -> q.change(ROOT, "k1") { it.withAdjustment(Adjustment(contrast = 5f)) } }, { q -> q.change(ROOT, "k4") { it.moveKey(PropGroup.POSITION, S, S / 2) } },
            { q -> q.change(ROOT, "k4") { it.removeKey(PropGroup.POSITION, S) } }, { q -> q.change(ROOT, "k4") { it.setCurve(PropGroup.POSITION, 0, Curve.EaseIn) } },
        )
        for ((i, action) in actions.withIndex()) {
            val h = History(withComp).commit(action(withComp))
            assertEquals("Tindakan $i tidak tercatat", 1, h.past.size)
            assertEquals("Tindakan $i", withComp, h.undo().project)
        }
    }

    @Test fun `mask dilepas dan diberitahukan saat sumbernya dihapus`() {
        val p = ten.change(ROOT, "k1") { it.copy(mask = Mask(MaskShape.LAYER, "t")) }
        assertFalse("Sumber mask tidak ditampilkan", p.itemsAt(ROOT, S).any { it.layer.id == "t" })
        val e = p.delete(ROOT, setOf("t"))
        assertEquals(null, e.project.root.find("k1")!!.mask); assertTrue(e.note!!.contains("was removed"))
    }

    @Test fun `video bersamaan dihitung sampai ke dalam composition`() {
        val p = ten.addLayer(ROOT, clip("o1", 2.0)).addLayer(ROOT, clip("o2", 2.0)).group(ROOT, setOf("o1", "o2"), "G").first
        assertEquals(3, p.videosAt(ROOT, S))
    }

    @Test fun `edit baru saat gestur belum ditutup tidak ada yang hilang`() {
        var h = History(ten).beginGesture().live { it.moveLayer(ROOT, "t", S) }
        h = h.commit(h.project.split(ROOT, "k1", S))
        h = h.beginGesture().live { it.moveLayer(ROOT, "t", 2 * S) }.endGesture()
        assertEquals("Split tetap ada", 11, h.project.root.mainTrack.size); assertEquals(3, h.past.size)
        assertEquals(10, h.undo().undo().project.root.mainTrack.size)
    }

    @Test fun `edit baru setelah undo menghapus redo`() {
        val h = History(ten).commit(ten.copy(name = "a")).undo()
        assertTrue(h.canRedo); assertFalse(h.commit(ten.copy(name = "b")).canRedo)
    }

    @Test fun `terapkan ke semua melewati klip terkunci`() {
        val p = ten.edit(ROOT) { c -> c.mapLayers { if (it.id == "k2") it.copy(locked = true) else it } }.applyAdjustmentToAll(ROOT, Adjustment(contrast = 10f))
        assertTrue(p.root.find("k2")!!.adjustment.isNeutral); assertEquals(10f, p.root.find("k3")!!.adjustment.contrast)
    }

    @Test fun `fade hitam menggelapkan klip pertama lalu menerangkan klip kedua`() {
        val p = ten.setTransition(ROOT, "k1", TransitionType.FADE_BLACK, S)
        fun at(t: Double) = p.itemsAt(ROOT, seconds(t)).first().let { it.layer.id to it.black }
        assertEquals("k1" to 0f, at(1.4)); assertEquals("k1" to 0.5f, at(1.75)); assertEquals("k2" to 1f, at(2.0)); assertEquals("k2" to 0.5f, at(2.25))
    }
}
