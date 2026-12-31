package id.arunika.citra

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import id.arunika.citra.core.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Keadaan di pinggir: klip lebih panjang dari layar, ujung klip, playhead di luar layer, dan gestur yang terputus. */
class EdgeTest : Shots() {
    private val s get() = app.editor!!
    private fun reels(at: Double) { app.open(app.projects[0]); s.seek(seconds(at)); ui.waitForIdle() }
    private fun name(l: Layer) = when (l.type) { LayerType.AUDIO -> "Musik"; LayerType.TEXT -> "Teks"; else -> "Video" } + " ${l.name}"
    private fun bounds(label: String) = ui.onNode(androidx.compose.ui.test.hasContentDescription(label, substring = true)).fetchSemanticsNode().boundsInRoot
    private fun frames(l: Layer) = l.duration(s.project.fps) / s.project.frame

    @Test fun `klip lebih panjang dari layar tergambar sampai ujungnya`() {
        reels(0.0)
        val width = ui.onRoot().fetchSemanticsNode().size.width.toFloat()
        val music = s.comp.layers.first { it.type == LayerType.AUDIO }
        for (at in listOf(0.0, 5.0, 11.0)) for (zoom in listOf(20f, 56f, 600f)) {
            s.zoom = zoom; s.seek(seconds(at)); ui.waitForIdle()
            val perSecond = zoom * ui.density.density
            val from = (width / 2 - at.toFloat() * perSecond).coerceAtLeast(0f)
            val to = (width / 2 + (music.duration(30).toFloat() / SECOND - at.toFloat()) * perSecond).coerceAtMost(width)
            val b = bounds(name(music))
            assertEquals("Kiri di detik $at, zoom $zoom", from, b.left, 2f); assertEquals("Kanan di detik $at, zoom $zoom", to, b.right, 2f)
        }
        s.zoom = 56f; s.seek(5 * SECOND); shot("50-klip-panjang")
    }

    @Test fun `klip satu jam di zoom terbesar tidak crash`() {
        app.create(newProject("Panjang", 1080, 1920, 30))
        val m = SAMPLE_VIDEOS[0].copy(duration = 3600 * SECOND)
        s.add(s.project.withMedia(m).layerFrom(m), true, m); s.zoom = 600f
        for (at in listOf(0L, 1800L, 3599L)) { s.seek(at * SECOND); shot("51-satu-jam") }
        assertEquals(3600L * 30, frames(s.comp.mainTrack[0]))
    }

    @Test fun `tahan lalu geser klip panjang dari bagian tengahnya`() {
        reels(8.0); val music = s.comp.layers.first { it.type == LayerType.AUDIO }
        ui.onNodeWithContentDescription("Musik Akustik pagi, 45 dtk").performTouchInput { down(center); advanceEventTime(700); repeat(20) { moveBy(Offset(20f, 0f)); advanceEventTime(16) }; up() }
        ui.waitForIdle()
        val moved = (s.comp.find(music.id)!!.start - music.start).toDouble() / SECOND
        assertEquals("Bergeser sejauh jari", 400.0 / (56 * ui.density.density), moved, 0.4)
    }

    @Test fun `tepi kanan klip utama mengikuti jari per frame`() {
        // Tanpa marker dan layer lain, jadi tidak ada titik yang sah untuk ditempeli di sekitar tepinya.
        val l = video(); s.run { it.split(s.compId, l.id, 5 * SECOND) }; s.seek(3 * SECOND); ui.waitForIdle()
        val steps0 = s.history.past.size
        val handle = ui.onNodeWithContentDescription("Tarik akhir ${l.name}")
        val seen = mutableListOf<Long>()
        handle.performTouchInput { down(center) }
        repeat(24) { handle.performTouchInput { moveBy(Offset(-5f, 0f)) }; ui.waitForIdle(); seen += frames(s.comp.mainTrack[0]) }
        handle.performTouchInput { up() }; ui.waitForIdle()
        val steps = seen.dropWhile { it == seen[0] }.zipWithNext { a, b -> a - b }
        assertTrue("Loncat di $seen", steps.size >= 8 && steps.all { it in 0..2 }); assertEquals(steps0 + 1, s.history.past.size)
    }

    @Test fun `tepi kanan tidak kedip saat melewati awal sebuah layer`() {
        val l = video(); s.run { it.split(s.compId, l.id, 5 * SECOND).addLayer(s.compId, textLayer("Teks", 4 * SECOND)) }; s.seek(3 * SECOND); ui.waitForIdle()
        val handle = ui.onNodeWithContentDescription("Tarik akhir ${l.name}")
        val seen = mutableListOf<Long>()
        handle.performTouchInput { down(center) }
        repeat(48) { handle.performTouchInput { moveBy(Offset(-5f, 0f)) }; ui.waitForIdle(); seen += frames(s.comp.mainTrack[0]) }
        handle.performTouchInput { up() }
        assertTrue("Menempel di 4 detik: $seen", seen.count { it == 120L } >= 3 && seen.last() < 120)
        assertTrue("Tidak pernah berbalik arah: $seen", seen.zipWithNext().all { (a, b) -> b <= a })
    }

    @Test fun `klip utama yang awalnya di luar layar pindah urutan sesuai posisi jari`() {
        val l = video(); s.run { it.split(s.compId, l.id, 10 * SECOND) }; s.seek(8 * SECOND); s.clearSelection(); ui.waitForIdle()
        val second = s.comp.mainTrack[1].id
        // Jari turun di detik 8, lalu melewati tengah klip kedua di detik 11.
        ui.onRoot().performTouchInput { down(Offset(centerX - 60f, ui.onNodeWithContentDescription("${name(l)}, 10 dtk").fetchSemanticsNode().boundsInRoot.center.y)); advanceEventTime(700); repeat(26) { moveBy(Offset(20f, 0f)); advanceEventTime(16) }; up() }
        ui.waitForIdle(); assertEquals(listOf(second, l.id), s.comp.mainTrack.map { it.id })
    }

    @Test fun `panel ditutup saat slider ditahan tidak menghilangkan editan berikutnya`() {
        reels(1.0); s.select(s.comp.mainTrack[0].id); s.panel = Panel.TRANSFORM; ui.waitForIdle()
        ui.onNodeWithContentDescription("Skala").performTouchInput { down(center); repeat(6) { moveBy(Offset(20f, 0f)) } }; ui.waitForIdle()
        val scale = s.selected!!.scale
        s.panel = null; ui.waitForIdle(); ui.onRoot().performTouchInput { up() }; ui.waitForIdle()
        assertEquals("Gestur tercatat walaupun panelnya hilang", 1, s.history.past.size)
        s.seek(2 * SECOND); s.split(); s.liveSelected { it.setValue(Prop.OPACITY, 0, 0.5f) }; s.done()
        assertEquals("Split tetap ada", 4, s.comp.mainTrack.size); assertEquals(scale, s.comp.mainTrack[0].scale); assertEquals(3, s.history.past.size)
    }

    private fun video(): Layer {
        app.create(newProject("Keyframe", 1080, 1920, 30)); val m = SAMPLE_VIDEOS[0]
        s.add(s.project.withMedia(m).layerFrom(m), true, m); s.seek(0); return s.selected!!
    }

    @Test fun `keyframe setelah ganti kecepatan bisa dipilih dan dihapus`() {
        val l = video(); val f = s.project.frame
        s.editSelected { it.addKey(PropGroup.POSITION, 0).addKey(PropGroup.POSITION, 15 * f) }; s.run { it.setSpeed(s.compId, l.id, 200) }
        s.panel = Panel.KEYFRAME; ui.waitForIdle(); tap("Keyframe berikutnya"); tap("Hapus keyframe")
        assertEquals(listOf(0L), s.selected!!.keyTimes(PropGroup.POSITION))
    }

    @Test fun `keyframe di ujung klip setelah split bisa diubah dan dihapus`() {
        val l = video(); val f = s.project.frame
        s.editSelected { it.addKey(PropGroup.POSITION, 0).setValue(Prop.X, 3 * SECOND, 0.9f) }
        s.run { it.split(s.compId, l.id, 2 * SECOND) }; s.panel = Panel.KEYFRAME; ui.waitForIdle()
        tap("Keyframe berikutnya"); assertEquals(2 * SECOND - f, s.local); ui.onNodeWithText("Hapus keyframe").assertIsEnabled()
        s.liveSelected { it.setValue(Prop.X, s.keyTime(PropGroup.POSITION), 0.2f) }; s.done()
        assertEquals("Tidak menambah keyframe kedua di frame yang sama", listOf(0L, 2 * SECOND), s.selected!!.track(Prop.X).map { it.time })
        tap("Hapus keyframe"); assertEquals(listOf(0L), s.selected!!.keyTimes(PropGroup.POSITION))
    }

    @Test fun `di luar layer, keyframe dan nilai beranimasi tidak bisa diubah`() {
        reels(10.0); s.select(s.comp.layers.first { it.name == "Pagi di pantai" }.id); s.keyGroup = PropGroup.ROTATION; s.panel = Panel.KEYFRAME; ui.waitForIdle()
        ui.onNodeWithText("Tambah keyframe").assertIsNotEnabled(); shot("52-di-luar-layer")
        s.panel = Panel.TRANSFORM; ui.waitForIdle()
        ui.onNodeWithContentDescription("Posisi X").assertIsNotEnabled(); ui.onNodeWithContentDescription("Skala").assertIsEnabled()
        s.seek(2 * SECOND); ui.waitForIdle(); ui.onNodeWithContentDescription("Posisi X").assertIsEnabled()
    }

    @Test fun `frame terakhir tetap terlihat di akhir proyek`() {
        reels(12.9); val before = preview(); s.seek(s.duration); val end = preview()
        fun lit(b: android.graphics.Bitmap) = (0 until b.width step 9).sumOf { x -> (0 until b.height step 9).count { y -> b.getPixel(x, y) and 0xFFFFFF != 0 } }
        assertEquals(s.duration, s.playhead); assertTrue("${lit(end)} dari ${lit(before)}", lit(end) > lit(before) * 0.9)
        s.select(s.comp.mainTrack.last().id); assertTrue("Klip terakhir masih bisa diedit", s.playheadOnSelected)
    }

    @Test fun `preview berhenti saat aplikasi ditinggal`() {
        reels(1.0); ui.mainClock.autoAdvance = false
        ui.onNodeWithContentDescription("Putar").performClick(); ui.mainClock.advanceTimeBy(500); assertTrue(s.playing)
        ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED); assertFalse(s.playing); val at = s.playhead
        ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED); ui.mainClock.advanceTimeBy(500); assertEquals(at, s.playhead)
    }

    @Test fun `petunjuk angka menampilkan desimal`() {
        reels(5.0); s.select(s.comp.mainTrack[0].id); s.panel = Panel.TRANSITION; ui.waitForIdle(); tap("1,0 dtk")
        ui.onNode(hasText("0,1 sampai 2,0 dtk")).assertExists()
    }
}
