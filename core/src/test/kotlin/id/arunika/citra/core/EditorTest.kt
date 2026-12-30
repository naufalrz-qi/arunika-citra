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
        for (i in 1..40) h = h.commit(h.project.moveLayer(ROOT, "t", i * h.project.frame))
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
        val (withComp, comp) = p.group(ROOT, setOf("k5", "k6"), "G")
        val actions: List<(Project) -> Project> = listOf(
            { it.split(ROOT, "k1", S) }, { it.delete(ROOT, setOf("u")).project }, { it.trimStart(ROOT, "k1", S) }, { it.trimEnd(ROOT, "k1", -S) },
            { it.setSpeed(ROOT, "k1", 50) }, { it.moveClip(ROOT, "k1", 4) }, { it.moveLayer(ROOT, "t", S) }, { it.restack(ROOT, "t", 1) },
            { it.setTransition(ROOT, "k1", null, 0) }, { it.putMarker(ROOT, Marker("r", S, "r")) }, { it.group(ROOT, setOf("k1", "k2"), "x").first },
            { it.duplicate(ROOT, comp).first }, { it.applyAdjustmentToAll(ROOT, Adjustment(1f)) }, { q -> q.change(ROOT, "k1") { it.addKey(PropGroup.SIZE, 0) } },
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
        assertEquals(null, e.project.root.find("k1")!!.mask); assertTrue(e.note!!.contains("dilepas"))
    }

    @Test fun `video bersamaan dihitung sampai ke dalam composition`() {
        val p = ten.addLayer(ROOT, clip("o1", 2.0)).addLayer(ROOT, clip("o2", 2.0)).group(ROOT, setOf("o1", "o2"), "G").first
        assertEquals(3, p.videosAt(ROOT, S))
    }
}
