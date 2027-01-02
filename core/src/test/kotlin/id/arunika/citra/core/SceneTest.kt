package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Video buatan dengan pergantian scene yang diketahui pasti. */
class SceneTest {
    private val fps = 30

    /** Pemandangan halus yang warnanya berbeda di setiap [seed]. [x] dan [y] adalah arah kamera, dan [light] terangnya. */
    private class View(seed: Int) {
        private val dice = Random(seed)
        private val waves = List(7) { List(4) { dice.nextDouble() } + List(3) { dice.nextDouble(-1.0, 1.0) } }
        private val base = List(3) { dice.nextDouble(50.0, 190.0) }
        fun paint(x: Double, y: Double, light: Double, noise: Random) = ByteArray(SCENE_WIDTH * SCENE_HEIGHT * 4).also { out ->
            for (py in 0 until SCENE_HEIGHT) for (px in 0 until SCENE_WIDTH) for (c in 0..2) {
                val v = base[c] + waves.sumOf { w -> sin((px.toDouble() / SCENE_WIDTH + x) * (2 + w[0] * 14) + (py.toDouble() / SCENE_WIDTH + y) * (2 + w[1] * 14) + w[2] * 2 * PI) * w[4 + c] * 30 }
                out[(py * SCENE_WIDTH + px) * 4 + c] = (v * light + noise.nextDouble(-6.0, 6.0)).toInt().coerceIn(0, 255).toByte()
            }
        }
    }

    /** [cuts] dalam nomor frame. [shot] menggambar satu frame dari nomor scene dan nomor framenya. */
    private fun find(frames: Int, cuts: List<Int>, shot: (View, Int, Random) -> ByteArray = { v, i, r -> v.paint(i * 0.002, 0.0, 1.0, r) }): List<Int> {
        val noise = Random(5); val views = List(cuts.size + 1) { View(it + 1) }; val f = SceneFinder()
        for (i in 0 until frames) f.add(i * SECOND / fps, shot(views[cuts.count { it <= i }], i, noise))
        return f.cuts().map { (it * fps / SECOND).toInt() }
    }

    private val cuts = listOf(40, 75, 90, 200, 260, 410)

    @Test fun `potongan ditemukan tepat di frame pertamanya`() {
        assertEquals(cuts, find(450, cuts))
        assertEquals("Kamera goyang", cuts, find(450, cuts) { v, i, r -> v.paint(sin(i * 1.3) * 0.02, sin(i * 1.7) * 0.02, 1.0, r) })
        assertEquals("Kamera bergerak cepat", cuts, find(450, cuts) { v, i, r -> v.paint(i * 0.03, 0.0, 1.0, r) })
        assertEquals("Gelap", cuts, find(450, cuts) { v, i, r -> v.paint(i * 0.002, 0.0, 0.35, r) })
        assertEquals("Setiap frame dobel", cuts, find(450, cuts) { v, i, r -> v.paint(i / 2 * 0.004, 0.0, 1.0, Random(i / 2)) })
    }

    @Test fun `yang bukan ganti scene tidak ditandai`() {
        assertEquals("Diam", emptyList<Int>(), find(300, emptyList()))
        assertEquals("Kamera mendadak bergerak cepat", emptyList<Int>(), find(300, emptyList()) { v, i, r -> v.paint(if (i < 150) 0.0 else minOf(i - 150, 20) * 0.04, 0.0, 1.0, r) })
        assertEquals("Kilatan", emptyList<Int>(), find(300, emptyList()) { v, i, r -> v.paint(0.0, 0.0, if (i % 70 in 30..32) 2.2 else 1.0, r) })
        assertEquals("Terang berubah pelan", emptyList<Int>(), find(300, emptyList()) { v, i, r -> v.paint(0.0, 0.0, 1 + 0.5 * sin(i * 0.1), r) })
        assertEquals("Video satu frame", emptyList<Int>(), find(1, emptyList())); assertEquals(emptyList<Long>(), SceneFinder().cuts())
    }

    @Test fun `klip dipotong di setiap scene`() {
        // Waktu frame di file video dibulatkan ke mikrodetik, ke atas maupun ke bawah.
        val at = listOf(1_466_667L, 2_033_333L, 4_000_000L, 9_000_000L).map(::fromMicros)
        val p = project(listOf(clip("z", 1.0), clip("a", 5.0), clip("b", 2.0))).let { p -> p.copy(media = p.media.map { it.copy(scenes = at) }) }
            .edit(ROOT) { c -> c.mapLayers { if (it.id == "a") it.copy(sceneMarks = true) else it } }
        val marks = p.snapPoints(ROOT, "b").map { it / p.frame }
        for (f in listOf(45 + 30L, 61 + 30L, 120 + 30L)) assertTrue("$f di $marks", f in marks)
        val e = p.splitAtScenes(ROOT, "a")
        assertEquals("Split into 4 clips.", e.note); assertEquals(listOf(30L, 45L, 16L, 59L, 30L, 60L), e.project.root.mainTrack.map { it.duration(30) / p.frame })
        assertEquals(p.duration, e.project.duration); assertEquals("There is no scene change inside this clip.", p.splitAtScenes(ROOT, "z").note)
        // Yang ditampilkan mesin video adalah frame terakhir yang waktunya tidak melewati waktu yang diminta.
        for ((k, us) in e.project.root.mainTrack.drop(2).zip(listOf(1_466_667L, 2_033_333L, 4_000_000L))) {
            assertTrue("Frame pertamanya scene baru", toMicros(k.sourceAt(0)) >= us); assertTrue("Frame sebelumnya scene lama", toMicros(k.sourceIn - p.frame) < us)
        }
        // Klip yang dipercepat dua kali.
        val fast = p.setSpeed(ROOT, "a", 200).splitAtScenes(ROOT, "a").project.root.mainTrack.drop(1).dropLast(1).map { it.duration(30) / p.frame }
        assertEquals(listOf(23L, 8L, 29L, 15L), fast)
    }
}
