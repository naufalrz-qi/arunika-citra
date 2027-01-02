package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Satu baris layer berisi banyak klip, beserta transisi dan efeknya. */
class RowTest {
    private val base = project(listOf(clip("k", 30.0)), listOf(clip("a", 4.0).copy(start = 2 * S), text("t", 0.0, 3.0)))
    private fun Project.rows() = root.rows.map { r -> r.map { it.name + "@" + it.start.toDouble() / S } }
    private fun named(vararg l: Pair<String, Double>) = l.map { it.first + "@" + it.second }

    @Test fun `split di layer tetap di baris yang sama`() {
        val p = base.split(ROOT, "a", 3 * S).split(ROOT, "a", 2 * S + S / 2)
        assertEquals(listOf(named("a" to 2.0, "a" to 2.5, "a" to 3.0), named("t" to 0.0)), p.rows())
        val copy = p.duplicate(ROOT, "a").first
        assertEquals("Salinan mendorong klip setelahnya", named("a" to 2.0, "a" to 2.5, "a" to 3.0, "a" to 3.5), copy.rows()[0])
        assertEquals("Track utama tidak ikut menyimpan baris", "", base.split(ROOT, "k", 3 * S).root.mainTrack[1].row)
    }

    @Test fun `klip pindah ke baris lain lalu keluar lagi`() {
        val p = base.place(ROOT, "t", 10 * S, "a")
        assertEquals(listOf(named("a" to 2.0, "t" to 10.0)), p.rows())
        assertEquals("Keluar ke baris baru di bawah", listOf(named("t" to 10.0), named("a" to 2.0)), p.place(ROOT, "t", 10 * S, null, 0).rows())
        // Nama barisnya memakai id klip pertama, jadi klip itu pun harus bisa keluar sendiri.
        assertEquals(listOf(named("t" to 10.0), named("a" to 2.0)), p.place(ROOT, "a", 2 * S, null, 9).rows())
        assertEquals("Dari track utama", listOf(named("a" to 2.0, "k" to 7.0), named("t" to 0.0)), base.place(ROOT, "k", 7 * S, "a").rows())
        val back = p.toMain(ROOT, "a", 0); assertEquals("", back.root.mainTrack[0].row); assertEquals("Terdorong klip yang masuk", listOf(named("t" to 14.0)), back.rows())
    }

    @Test fun `klip yang dilepas di atas klip lain tidak bertumpuk`() {
        val p = project(listOf(clip("k", 30.0)), listOf(clip("a", 3.0), clip("b", 3.0).copy(start = 3 * S, row = "a"), clip("c", 2.0).copy(start = 6 * S, row = "a")))
        assertEquals("Ke depan", listOf(named("c" to 0.0, "a" to 2.0, "b" to 5.0)), p.moveLayer(ROOT, "c", S).rows())
        assertEquals("Ke tengah", listOf(named("a" to 0.0, "c" to 3.0, "b" to 5.0)), p.moveLayer(ROOT, "c", 2 * S).rows())
        val loose = p.moveLayer(ROOT, "b", 20 * S)
        assertEquals("Celahnya cukup, jadi yang lain diam", listOf(named("a" to 0.0, "c" to 6.0, "b" to 20.0)), loose.rows())
        assertEquals("Digeser sedikit supaya muat", listOf(named("a" to 0.0, "b" to 3.0, "c" to 6.0)), loose.moveLayer(ROOT, "b", 4 * S).rows())
    }

    @Test fun `trim berhenti di klip sebelah, dan klip yang melambat mendorongnya`() {
        val p = project(listOf(clip("k", 30.0)), listOf(clip("a", 3.0, 10.0), clip("b", 3.0, 10.0).copy(start = 5 * S, row = "a")))
        near(5.0, p.trimEnd(ROOT, "a", 9 * S).len("a")); near(3.0, p.trimStart(ROOT, "b", -9 * S).at("b"))
        near(6.0, p.setSpeed(ROOT, "a", 50).at("b"))
    }

    @Test fun `layer baru mengisi baris teratas yang kosong`() {
        val p = project(listOf(clip("k", 30.0)), listOf(text("t", 0.0, 3.0)))
        assertEquals(listOf(named("t" to 0.0, "u" to 3.0)), p.addLayer(ROOT, text("u", 3.0, 2.0)).rows())
        assertEquals("Waktunya sudah terisi", 2, p.addLayer(ROOT, text("u", 2.0, 2.0)).root.rows.size)
        assertEquals("Jenisnya berbeda", 2, p.addLayer(ROOT, clip("v", 2.0).copy(start = 5 * S)).root.rows.size)
    }

    @Test fun `baris dipindah utuh, dan salinan composition punya baris sendiri`() {
        val p = base.split(ROOT, "a", 3 * S)
        assertEquals(listOf(named("t" to 0.0), named("a" to 2.0, "a" to 3.0)), p.restack(ROOT, "a", 1).rows())
        val (q, id) = p.group(ROOT, p.root.layers.map { it.id }.toSet(), "g")
        val (r, copy) = q.duplicate(ROOT, id)
        val inner = r.composition(r.root.find(copy)!!.compositionId!!)
        assertEquals(listOf(2, 1), inner.rows.map { it.size }); assertEquals(inner.layers[0].id, inner.layers[1].row)
        val one = p.group(ROOT, setOf("a"), "h").first
        assertEquals("Tetap di barisnya", named("h" to 2.0, "a" to 3.0), one.rows()[0])
    }

    @Test fun `transisi di baris layer`() {
        val p = base.split(ROOT, "a", 4 * S)
        val right = p.root.layers[1].id
        val x = p.setTransition(ROOT, "a", TransitionType.CROSSFADE, S)
        assertEquals(listOf("k", "a", right, "t").minus("t"), x.itemsAt(ROOT, 4 * S).map { it.layer.id })
        near(0.5f, x.itemsAt(ROOT, 4 * S)[2].alpha); near(1f, x.itemsAt(ROOT, 4 * S)[1].alpha)
        assertEquals("Dua video layer dan satu video utama", 3, x.videosAt(ROOT, 4 * S))
        assertTrue("Hilang saat klipnya berjauhan", x.moveLayer(ROOT, right, 9 * S).root.transitions.isEmpty())
        assertTrue(rejected { p.setTransition(ROOT, right, TransitionType.SLIDE, S) }.contains("side by side"))
        val texts = project(emptyList(), listOf(text("t", 0.0, 2.0), text("u", 2.0, 2.0).copy(row = "t"))).setTransition(ROOT, "t", TransitionType.CROSSFADE, S)
        assertEquals("Teks tidak saling menutup, jadi keduanya memudar", listOf(0.5f, 0.5f), texts.itemsAt(ROOT, 2 * S).map { it.alpha })
    }

    @Test fun `zoom bersambung dari klip ke klip tanpa tepi kosong`() {
        fun at(type: TransitionType, t: Double) = project(listOf(clip("a", 5.0), clip("b", 5.0))).setTransition(ROOT, "a", type, 2 * S, 0.5f, 1f).itemsAt(ROOT, seconds(t))
        for (type in listOf(TransitionType.ZOOM_IN, TransitionType.ZOOM_OUT)) {
            for (i in 0 until 60) at(type, 4 + i / 30.0).let { (a, b) ->
                near(if (type == TransitionType.ZOOM_IN) 2f else 0.5f, a.zoom / b.zoom)
                assertTrue("$type $i", a.alpha == 1f && a.mirror && b.mirror && a.blur == b.blur && a.blur in 0f..0.5f)
            }
            at(type, 4.0).let { (a, b) -> near(1f, a.zoom); near(0f, b.alpha); near(0f, a.blur) }
            at(type, 5.0).let { (a, b) -> near(0.5f, b.alpha); near(0.5f, a.blur) }
            at(type, 6 - 1 / 30.0).let { (_, b) -> near(1f, b.alpha); near(1f, b.zoom, 0.01f) }
        }
        val small = project(emptyList(), listOf(clip("a", 2.0), clip("b", 2.0).copy(start = 2 * S, row = "a")).map { it.copy(width = 0.5f) })
            .setTransition(ROOT, "a", TransitionType.ZOOM_IN, S).itemsAt(ROOT, seconds(2.4))
        assertTrue("Yang tidak memenuhi kanvas memudar tanpa cermin", small.none { it.mirror } && small[0].alpha < 0.2f)
    }

    @Test fun `transisi efek memotong di tengah dan memuncak di sana`() {
        val p = project(listOf(clip("a", 5.0), clip("b", 5.0))).setTransition(ROOT, "a", TransitionType.GLITCH, 2 * S, 0.8f)
        fun at(t: Double) = p.itemsAt(ROOT, seconds(t)).single()
        assertEquals("a", at(4.9).layer.id); assertEquals("b", at(5.0).layer.id)
        near(0.8f, at(5.0).effect(EffectType.GLITCH)!!.amount); near(0.4f, at(4.5).effect(EffectType.GLITCH)!!.amount); assertNull(at(3.0).effect(EffectType.GLITCH))
    }

    @Test fun `shake tidak pernah membuka tepi gambar`() {
        val l = clip("a", 20.0).withEffect(EffectType.SHAKE, Effect(EffectType.SHAKE, 1f, 2f))
        for (i in 0 until 600) {
            val s = DrawItem(l, i * S / 30, 0).shake()!!
            // Kanvas 9:16 yang diputar butuh pembesaran paling besar.
            val lean = kotlin.math.abs(kotlin.math.sin(Math.toRadians(s.turn.toDouble()))) * 16 / 9
            assertTrue("$i", s.zoom / 2 >= 0.5 + maxOf(kotlin.math.abs(s.x), kotlin.math.abs(s.y)) + lean / 2)
        }
        assertEquals(DrawItem(l, S, 0).shake()!!.x, DrawItem(l, S, 0).shake()!!.x)
        assertTrue(l.withEffect(EffectType.SHAKE, null).effects.isEmpty())
    }
}
