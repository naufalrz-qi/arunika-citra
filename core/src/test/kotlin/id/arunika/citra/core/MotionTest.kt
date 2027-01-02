package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MotionTest {
    private fun Project.at(t: Double) = itemsAt(ROOT, seconds(t))
    private fun one(l: Layer) = project(listOf(l))

    @Test fun `layer miring mengecil di sisi yang menjauh`() {
        assertNull(warp(100f, 50f, 0f, 0f, emptyList(), 500f))
        val m = warp(100f, 50f, 0f, 40f, emptyList(), 500f)!!
        val (left, right) = through(m, -50f, -25f)!! to through(m, 50f, -25f)!!
        assertTrue("$left $right", right.first < -left.first && right.second > left.second)
        val (cx, cy) = through(m, 0f, 0f)!!; near(0f, cx); near(0f, cy)
        val up = warp(100f, 50f, 40f, 0f, emptyList(), 500f)!!
        assertTrue("Sisi atas menjauh", through(up, 50f, -25f)!!.first < through(up, 50f, 25f)!!.first)
        assertNull("Di belakang kamera", through(warp(100f, 50f, 0f, 90f, emptyList(), 40f)!!, -50f, 0f))
    }

    @Test fun `sudut yang digeser pindah sendiri dan sudut lain tetap`() {
        val l = clip("a", 1.0).withCorner(0, 0.2f, 0.1f).withCorner(3, 0.3f, -0.1f)
        val m = warp(100f, 50f, 0f, 0f, l.corners, 500f)!!
        for ((from, to) in listOf((-50f to -25f) to (-30f to -20f), (50f to -25f) to (50f to -25f), (-50f to 25f) to (-50f to 25f), (50f to 25f) to (80f to 20f))) {
            val (x, y) = through(m, from.first, from.second)!!; near(to.first, x, 0.01f); near(to.second, y, 0.01f)
        }
        // Posisi jari dikembalikan ke tempatnya di dalam layer, juga saat layernya sedang miring.
        val tilted = warp(100f, 50f, 20f, -35f, l.corners, 500f)!!
        val (x, y) = through(tilted, 31f, -12f)!!; val (u, v) = through(inverse(tilted)!!, x, y)!!; near(31f, u, 0.01f); near(-12f, v, 0.01f)
        assertSame("Sudut yang bersilang ditolak", l, l.withCorner(0, 1.5f, 0f)); assertSame("Penyok ke dalam ditolak", l, l.withCorner(0, 0.9f, 0.9f))
    }

    @Test fun `dua sisi kubus selalu bertemu di rusuknya`() {
        for (d in Direction.entries) for (i in 1..9) {
            val (a, b) = project(listOf(clip("a", 5.0), clip("b", 5.0))).setTransition(ROOT, "a", TransitionType.CUBE, S, direction = d).at(4.5 + i / 10.0).sortedBy { it.layer.id }
            fun edge(x: DrawItem, side: Int) = through(warp(90f, 160f, x.tiltX, x.tiltY, emptyList(), 200f, x.hinge)!!, side * d.x * 45f + 7f * abs(d.y), side * d.y * 80f + 7f * abs(d.x))!!
            // Sisi yang keluar lebih dulu ada di depan arah geraknya, jadi rusuk bersamanya ada di belakang klip pertama.
            val (p, q) = edge(a, -1) to edge(b, 1); near(p.first, q.first, 0.05f); near(p.second, q.second, 0.05f)
        }
    }

    @Test fun `animasi hanya di awal dan akhir klip`() {
        val p = one(clip("a", 4.0).copy(animIn = Motion(MotionType.SLIDE, S), animOut = Motion(MotionType.FADE, S)))
        near(1f, p.at(0.0).single().rise); assertTrue(p.at(0.5).single().rise in 0.01f..0.5f); near(0f, p.at(1.0).single().rise)
        assertEquals(DrawItem(p.root.mainTrack[0], 2 * S, 2 * S), p.at(2.0).single())
        near(0.5f, p.at(3.5).single().alpha); assertTrue(p.at(4 - 1 / 30.0).single().alpha < 0.05f)
        val (x, y) = p.split(ROOT, "a", 2 * S).root.mainTrack
        assertNotNull(x.animIn); assertNull(x.animOut); assertNull(y.animIn); assertNotNull(y.animOut)
    }

    @Test fun `animasi yang lebih panjang dari klipnya tetap selesai`() {
        val p = one(clip("a", 1.0).copy(animIn = Motion(MotionType.FADE, 5 * S), animOut = Motion(MotionType.FADE, 5 * S)))
        near(0f, p.at(0.0).single().alpha); near(0.5f, p.at(0.5).single().alpha)
        for (t in MotionType.entries) for (i in 0 until 30) one(clip("a", 1.0).copy(animIn = Motion(t, S / 2), animOut = Motion(t, S))).at(i / 30.0)
    }

    @Test fun `sisi yang punya transisi tidak memakai animasinya`() {
        val move = Motion(MotionType.SLIDE, S)
        val p = project(listOf("a", "b").map { clip(it, 4.0).copy(animIn = move, animOut = move) }).setTransition(ROOT, "a", TransitionType.CROSSFADE, S)
        near(1f, p.at(0.0).single().rise); near(0f, p.at(3.4).single().rise); assertTrue(p.at(4.0).all { it.rise == 0f }); near(0f, p.at(4.6).single().rise)
        assertTrue(p.at(7.8).single().rise < -0.2f)
    }

    @Test fun `semua animasi tetap di batasnya dan berakhir di tempat asalnya`() {
        val bounce = Curve.Bezier(0.3f, -0.5f, 0.6f, 1.5f)
        for (type in MotionType.entries) for (d in Direction.entries) for (curve in listOf(null, bounce)) {
            val l = text("t", 0.0, 4.0).copy(animIn = Motion(type, S, curve, d), animOut = Motion(type, S, curve, d))
            val p = project(listOf(clip("a", 9.0)), listOf(l))
            for (i in 0 until 120) {
                val x = p.at(i / 30.0).last()
                assertTrue("$type $d $i $x", x.alpha in 0f..1f && x.zoom > 0f && x.effects.all { it.amount in 0f..1f } && (x.reveal?.progress ?: 0f) in 0f..1f)
                assertEquals("$type", type.letters && i !in 30..89, x.letters != null)
                if (i in 30..89) assertEquals(DrawItem(x.layer, x.local, x.source), x)
            }
        }
    }

    @Test fun `huruf muncul bergantian`() {
        fun at(type: MotionType, t: Float, leaving: Boolean = false) = Letters(type, t, Motion(type).flow(leaving), Direction.UP, leaving).let { a -> (0 until 10).map { a.away(it, 10) } }
        assertEquals(listOf(0, 3, 10), listOf(0f, 0.25f, 1f).map { t -> at(MotionType.TYPEWRITER, t).count { it == 0f } })
        assertEquals("Huruf terakhir terhapus dulu", listOf(0f, 0f, 1f), at(MotionType.TYPEWRITER, 0.75f, true).let { listOf(it[0], it[2], it[9]) })
        val half = at(MotionType.LETTERS, 0.5f); assertEquals(half.sorted(), half); assertEquals(0f, half.first()); assertEquals(1f, half.last())
        assertTrue(at(MotionType.LETTERS, 0f).all { it == 1f } && at(MotionType.LETTERS, 1f).all { it == 0f } && at(MotionType.LETTERS, 1f, true).all { it == 1f })
    }

    @Test fun `filter hitam putih membuang warna dan kekuatan 0 tidak mengubah apa pun`() {
        fun FloatArray.on(r: Float, g: Float, b: Float) = (0..2).map { this[it * 4] * r + this[it * 4 + 1] * g + this[it * 4 + 2] * b + this[it * 4 + 3] }
        for (f in Filter.entries) {
            val (r, g, b) = f.matrix(0f).on(0.2f, 0.5f, 0.9f); near(0.2f, r); near(0.5f, g); near(0.9f, b)
            val gray = f.matrix(1f).on(0.5f, 0.5f, 0.5f); assertTrue("$f $gray", gray.all { it in 0.25f..0.75f })
        }
        val (r, g, b) = Filter.MONO.matrix(1f).on(0.2f, 0.5f, 0.9f); near(r, g); near(g, b)
        val warm = Filter.WARM.matrix(1f).on(0.6f, 0.6f, 0.6f); assertTrue(warm[0] > warm[2] + 0.05f)
    }
}
