package id.arunika.citra

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import id.arunika.citra.core.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Memakai aplikasi seperti pengguna: hanya lewat ketukan, ketikan, dan gestur. */
class FlowTest : Shots() {
    private val s get() = app.editor!!
    private fun len(l: Layer) = l.duration(s.project.fps).toDouble() / SECOND
    private fun tool(label: String) { ui.onNodeWithText(label).performScrollTo(); tap(label) }
    private fun touch(label: String, block: androidx.compose.ui.test.TouchInjectionScope.() -> Unit) { ui.onNodeWithContentDescription(label).performTouchInput(block); ui.waitForIdle() }

    @Test fun `alur utama dari proyek baru sampai simulasi export`() {
        tap("Proyek baru"); tap("16:9"); tap("60"); tap("Buat proyek")
        assertEquals(1920 to 60, s.project.width to s.project.fps)
        ui.onNodeWithText("Export").assertIsNotEnabled()
        tap("Impor"); tap("Panggung"); ui.mainClock.advanceTimeBy(6000); ui.waitForIdle()
        assertEquals("Proxy simulasi selesai", true, s.proxies.values.all { it >= 1f })
        assertEquals(1, s.comp.mainTrack.size)
        s.seek(4 * SECOND); tap("Split di playhead")
        assertEquals(listOf(4.0, 21.0), s.comp.mainTrack.map(::len))
        s.select(s.comp.mainTrack[1].id); ui.waitForIdle()
        tool("Kecepatan"); tap("2x"); assertEquals(200, s.comp.mainTrack[1].speedPercent); tap("Tutup panel")
        s.select(s.comp.mainTrack[0].id); ui.waitForIdle(); tool("Transisi"); tap("Fade hitam")
        assertEquals(TransitionType.FADE_BLACK, s.comp.transitions.single().type); tap("Tutup panel"); tap("Batal pilih")
        tap("Teks"); ui.onNode(hasSetTextAction()).performTextInput("Halo dunia"); tap("Simpan"); tap("Tutup panel")
        assertEquals("Halo dunia", s.selected!!.text!!.text)
        tool("Keyframe"); tool("Opacity"); tap("Tambah keyframe"); s.seek(s.playhead + SECOND); ui.waitForIdle(); tap("Tambah keyframe")
        assertEquals(2, s.selected!!.keyTimes(PropGroup.OPACITY).size)
        s.seek(s.playhead - SECOND / 2); ui.waitForIdle(); tap("Ease out"); shot("40-alur-keyframe")
        assertEquals(Curve.EaseOut, s.selected!!.track(Prop.OPACITY)[0].curve)
        tap("Tutup panel"); tap("Batal pilih"); tap("Export"); shot("41-alur-export")
        tap("Mulai simulasi export"); ui.mainClock.advanceTimeBy(8000); ui.waitForIdle()
        ui.onNodeWithText("Simulasi selesai").assertExists(); tap("Kembali ke editor")
        repeat(30) { s.undo() }; assertTrue("Undo sampai kosong", s.comp.all.isEmpty())
    }

    private fun reels(at: Double = 2.5) { app.open(app.projects[0]); s.seek(seconds(at)); ui.waitForIdle() }

    @Test fun `tarik gagang untuk trim, satu gestur satu undo`() {
        reels(); tap("Video Pantai pagi, 5 dtk"); val before = s.project
        touch("Tarik akhir Pantai pagi") { swipe(center, center - Offset(200f, 0f), 300) }
        val now = len(s.comp.mainTrack[0]); assertTrue("Panjang $now", now in 3.0..4.5)
        assertEquals(0L, s.comp.mainTrack[0].duration(30) % s.project.frame)
        assertEquals(1, s.history.past.size); s.undo(); assertEquals(before, s.project)
        touch("Tarik awal Pantai pagi") { swipe(center, center + Offset(150f, 0f), 300) }
        assertTrue(s.comp.mainTrack[0].sourceIn > SECOND); assertEquals(1, s.history.past.size)
    }

    @Test fun `tahan lalu geser memindahkan layer dan mengurutkan klip`() {
        reels(); val start = s.comp.layers.first { it.name == "Pagi di pantai" }.start
        touch("Teks Pagi di pantai, 4 dtk") { down(center); advanceEventTime(700); repeat(20) { moveBy(Offset(10f, 0f)); advanceEventTime(16) }; up() }
        assertTrue(s.comp.layers.first { it.name == "Pagi di pantai" }.start > start); assertEquals(1, s.history.past.size)
        s.clearSelection(); s.seek(5 * SECOND); ui.waitForIdle()
        touch("Video Pantai pagi, 5 dtk") { down(centerRight - Offset(60f, 0f)); advanceEventTime(700); repeat(30) { moveBy(Offset(16f, 0f)); advanceEventTime(16) }; up() }
        assertEquals(listOf("Jalan kota", "Pantai pagi", "Kopi"), s.comp.mainTrack.map { it.name }); assertEquals(2, s.history.past.size)
    }

    @Test fun `geser timeline memindahkan playhead dan cubit mengubah zoom`() {
        reels(); val t = s.playhead; val z = s.zoom
        touch("Musik Akustik pagi, 45 dtk") { swipe(Offset(500f, centerY), Offset(300f, centerY), 200) }
        assertTrue(s.playhead > t); assertNull(s.selected)
        touch("Musik Akustik pagi, 45 dtk") { pinch(Offset(450f, 20f), Offset(300f, 20f), Offset(550f, 20f), Offset(700f, 20f), 300) }
        assertTrue("Zoom ${s.zoom}", s.zoom > z * 1.5f)
    }

    @Test fun `geser dan cubit layer di preview`() {
        reels(); val w = ui.onNodeWithContentDescription("Preview").fetchSemanticsNode().size
        touch("Preview") { click(Offset(w.width * 0.5f, w.height * 0.235f)) }
        assertEquals("Pagi di pantai", s.selected?.name)
        touch("Preview") { swipe(Offset(w.width * 0.5f, w.height * 0.24f), Offset(w.width * 0.5f, w.height * 0.6f), 300) }
        val y = s.selected!!.valueAt(Prop.Y, s.local); assertTrue("Y $y", y > 0.5f); assertEquals(1, s.history.past.size)
        touch("Preview") { pinch(center - Offset(50f, 0f), center - Offset(150f, 0f), center + Offset(50f, 0f), center + Offset(150f, 0f), 300) }
        assertTrue("Skala ${s.selected!!.scale}", s.selected!!.scale > 1.5f); assertEquals(2, s.history.past.size)
        touch("Preview") { click(Offset(w.width * 0.5f, w.height * 0.9f)) }; assertEquals("Pantai pagi", s.selected?.name)
    }

    @Test fun `grafik kurva dan tanda keyframe bisa digeser`() {
        reels(0.8); tap("Teks Pagi di pantai, 4 dtk"); s.keyGroup = PropGroup.OPACITY; s.panel = Panel.KEYFRAME; ui.waitForIdle()
        touch("Grafik kecepatan, geser dua pegangannya") { swipe(Offset(width * 0.42f, height * 0.74f), Offset(width * 0.3f, height * 0.05f), 300) }
        val c = s.selected!!.track(Prop.OPACITY)[0].curve as Curve.Bezier; assertTrue("Pegangan $c", c.y1 > 1f); assertEquals(1, s.history.past.size)
        touch("Keyframe 0,6 dtk") { swipe(center, center + Offset(90f, 0f), 300) }
        assertTrue(s.selected!!.keyTimes(PropGroup.OPACITY).last() > seconds(0.7)); assertEquals(2, s.history.past.size)
    }

    @Test fun `gabung, masuk, lalu undo mengembalikan ke timeline luar`() {
        reels(); tap("Pilih banyak"); tap("Video Pantai pagi, 5 dtk"); s.select(s.comp.mainTrack[2].id); ui.waitForIdle(); tap("Gabungkan")
        assertTrue(s.message!!.contains("tidak bersebelahan")); shot("42-tolak-gabung")
        s.select(s.comp.mainTrack[2].id); s.select(s.comp.mainTrack[1].id); ui.waitForIdle(); tap("Gabungkan"); tap("Buka")
        assertEquals(2, s.path.size); assertEquals(2, s.comp.mainTrack.size)
        tap("Impor"); tap("Composition"); ui.onAllNodes(hasText("Composition 1")).onLast().performClick(); ui.waitForIdle(); assertTrue(s.message!!.contains("dirinya sendiri")); shot("43-tolak-diri-sendiri")
        tap("Undo"); assertEquals("Kembali ke timeline yang masih ada", 1, s.path.size); assertEquals(3, s.comp.mainTrack.size)
    }

    @Test fun `tombol kembali menutup panel, pilihan, composition, lalu editor`() {
        app.open(app.projects[1]); s.open(s.comp.layers.last().compositionId!!); s.select(s.comp.layers[0].id); s.panel = Panel.TRANSFORM; ui.waitForIdle()
        fun back() { ui.activity.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
        back(); assertNull(s.panel); assertNotNull(s.selected); back(); assertNull(s.selected); back(); assertEquals(1, s.path.size); back(); assertNull(app.editor)
    }

    @Test fun `file hilang menahan export sampai diganti`() {
        app.open(app.projects[2]); s.select(s.comp.mainTrack[2].id); ui.waitForIdle(); tap("Export"); ui.onNodeWithText("Mulai simulasi export").assertIsNotEnabled(); tap("Kembali")
        tap("Pilih file"); ui.onNodeWithText("Kopi").performScrollTo(); tap("Kopi")
        assertTrue(s.message!!.contains("lebih pendek")); tap("Export"); ui.onNodeWithText("Mulai simulasi export").assertIsEnabled()
    }

    @Test fun `putar berhenti di akhir`() { reels(12.5); tap("Putar"); ui.mainClock.advanceTimeBy(1500); ui.waitForIdle(); assertEquals(s.duration, s.playhead); assertTrue(!s.playing) }

    @Test fun `kelola proyek dan editan tersimpan selama aplikasi terbuka`() {
        reels(); s.select(s.comp.mainTrack[0].id); s.delete(); s.clearSelection(); app.back(); ui.waitForIdle()
        assertEquals(2, app.projects[0].root.mainTrack.size)
        tap("Menu Reels pantai"); tap("Duplikat"); assertEquals("Reels pantai salinan", app.projects[1].name)
        tap("Menu Reels pantai salinan"); tap("Hapus"); tap("Hapus proyek"); assertEquals(3, app.projects.size)
        ui.activityRule.scenario.recreate(); ui.waitForIdle(); assertEquals("Tidak hilang saat layar dibuat ulang", 2, ui.activity.app.projects[0].root.mainTrack.size)
    }
}
