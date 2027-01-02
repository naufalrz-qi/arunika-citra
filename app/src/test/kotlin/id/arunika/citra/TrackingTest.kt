package id.arunika.citra

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import id.arunika.citra.core.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Auto tracking dari panel sampai keyframe-nya. Pencariannya sendiri diuji di core, dan pembacaan videonya lewat Engine test di HP. */
class TrackingTest : Shots() {
    private val s get() = app.editor!!
    private fun tool(label: String) { ui.onNodeWithText(label).performScrollTo(); tap(label) }
    private fun pick(label: String) { val all = ui.onAllNodes(hasText(label).or(hasContentDescription(label))); all.onLast().performScrollTo(); all.onLast().performClick(); ui.waitForIdle() }
    private fun drag(from: Offset, by: Offset) { ui.onNodeWithContentDescription("Preview").performTouchInput { down(from); repeat(10) { moveBy(by / 10f) }; up() }; ui.waitForIdle() }
    private val canvas get() = ui.onNodeWithContentDescription("Preview").fetchSemanticsNode().size.let { Size(it.width.toFloat(), it.height.toFloat()) }
    /** Titik di gambar klip terpilih menjadi titik di preview. */
    private fun at(u: Float, v: Float) = s.project.onCanvas(s.selected!!, s.local, u, v)!!.let { (x, y) -> Offset(x * canvas.width / s.project.width, y * canvas.height / s.project.height) }

    private fun open() { app.open(app.projects[0]); s.seek(seconds(2.0)); ui.waitForIdle(); tap("Video Morning beach, 5 s"); tool("Tracking") }
    /** Hasil pencarian tiruan di klip pertama: objeknya bergerak ke kanan bawah mulai dari playhead. */
    private fun result(lost: Boolean) = Track("s-pantai", List(60) { i -> Spot(3 * SECOND + i * SECOND / 30, 0.35f + i * 0.005f, 0.4f + i * 0.002f, 0.2f * (1 + i / 120f), 0.12f * (1 + i / 120f)) }, lost)

    @Test fun `kotaknya digeser, diubah ukurannya, dan dipindah dengan ketukan`() {
        open(); val clip = s.selected!!; val first = s.marking!!; assertEquals(0.3f, first.w, 1e-3f); assertEquals("Persegi di video tegak", 0.3f * 1080 / 1920, first.h, 1e-3f); shot("200-tracking-kotak")
        drag(at(0.5f, 0.5f), Offset(-40f, 30f)); val moved = s.marking!!; assertEquals(0.5f - 40 / canvas.width, moved.x, 0.01f); assertEquals(0.5f + 30 / canvas.height, moved.y, 0.01f); assertEquals(first.w, moved.w, 1e-4f)
        drag(at(moved.x + moved.w / 2, moved.y + moved.h / 2), Offset(36f, 50f)); val big = s.marking!!
        assertEquals("Sudut seberangnya diam", moved.x - moved.w / 2, big.x - big.w / 2, 1e-3f); assertEquals(moved.w + 36 / canvas.width, big.w, 0.01f); assertEquals(moved.h + 50 / canvas.height, big.h, 0.01f)
        drag(at(big.x + big.w / 2, big.y + big.h / 2), Offset(-400f, -400f)); assertEquals("Tidak bisa hilang", 0.06f, s.marking!!.w, 1e-3f)
        // Kotak sekecil ini masih bisa digeser dari tengahnya.
        val small = s.marking!!; drag(at(small.x, small.y), Offset(60f, 0f)); assertEquals(small.w, s.marking!!.w, 1e-4f); assertTrue(s.marking!!.x > small.x + 0.05f)
        ui.onNodeWithContentDescription("Preview").performTouchInput { down(at(0.7f, 0.3f)); up() }; ui.waitForIdle(); assertEquals(0.7f, s.marking!!.x, 0.01f); assertEquals(0.3f, s.marking!!.y, 0.01f); shot("201-tracking-kotak-kecil")
        // Kotak kecil di tepi gambar, yang sisanya kurang dari ukuran terkecil, tetap bisa ditarik.
        s.mark = s.marking!!.copy(x = 0.98f, y = 0.5f); ui.waitForIdle(); drag(at(1f, 0.5f) + Offset(-2f, 75f), Offset(30f, 30f)); assertTrue(s.marking!!.h > small.h); assertEquals(0.06f, s.marking!!.w, 1e-3f)
        assertEquals("Klipnya sendiri tidak berubah", clip, s.selected); assertFalse(s.history.canUndo)
        s.seek(seconds(7.0)); ui.waitForIdle(); ui.onNodeWithText("The playhead is outside this clip", substring = true).assertExists()
    }

    @Test fun `layer dibuat mengikuti objeknya, lalu digeser dan diubah ukurannya`() {
        open(); s.track = result(lost = false); s.mark = null; ui.waitForIdle(); ui.onNodeWithText("Followed until 00:03.29.").assertExists(); shot("202-tracking-hasil")
        val title = s.comp.layers.first { it.text?.text == "Beach morning" }; fun now() = s.comp.find(title.id)!!
        fun x(t: Double) = now().valueAt(Prop.X, seconds(t) - title.start)
        val before = x(2.0)
        pick("Beach morning"); assertTrue(s.follows(now())); assertEquals("Satu langkah undo", 1, s.history.past.size); assertEquals("Tetap di tempatnya di playhead", before, x(2.0), 1e-3f); assertEquals(0.15f, x(3.0) - x(2.0), 0.002f)
        assertFalse(now().isAnimated(PropGroup.SIZE)); s.seek(seconds(3.0)); ui.waitForIdle(); shot("203-tracking-menempel")
        // Yang digeser di preview adalah seluruh gerakannya, bukan klip yang berisi objeknya.
        val clip = s.selected!!; drag(Offset(canvas.width / 2, canvas.height * 0.7f), Offset(0f, 60f)); assertEquals(clip, s.selected); assertEquals(0.15f, x(3.0) - x(2.0), 0.002f); assertEquals(2, s.history.past.size)
        pick("Resize with object"); assertEquals(1.2f, now().valueAt(Prop.SCALE, seconds(3.8) - title.start) / now().valueAt(Prop.SCALE, seconds(2.0) - title.start), 0.25f); assertTrue(now().isAnimated(PropGroup.SIZE)); shot("204-tracking-ukuran")
        pick("Resize with object"); assertFalse(now().isAnimated(PropGroup.SIZE))
        repeat(s.history.past.size) { s.undo() }; assertEquals(title, now()); assertFalse(s.follows(now())); assertNotNull("Hasilnya masih bisa dipakai lagi", s.tracked)
    }

    @Test fun `objek yang hilang diberitahukan dan bisa dilanjutkan`() {
        open(); s.track = result(lost = true); s.mark = null; ui.waitForIdle(); ui.onNodeWithText("then the object went out of sight", substring = true).assertExists(); shot("205-tracking-hilang")
        s.seek(seconds(4.5)); ui.waitForIdle(); pick("Mark again here"); assertEquals("Kotaknya mulai dari letak terakhir", s.track!!.spots.last(), s.marking); shot("206-tracking-lanjut")
        tap("Cancel"); assertNull(s.marking); pick("New object"); assertNull(s.track); assertEquals(0.5f, s.marking!!.x, 0f)
        // Klip lain belum punya hasil, jadi mulai dari menandai.
        s.track = result(lost = false); s.panel = null; ui.waitForIdle(); s.seek(seconds(6.0)); tap("Video City street, 4 s"); tool("Tracking"); assertNull(s.tracked); assertNotNull(s.marking)
    }

    @Test fun `video yang gagal dibaca tidak membuat panelnya macet`() {
        open(); tap("Follow from here"); until("gagal dengan pesan") { s.message != null }; assertTrue(s.message!!, "couldn't be read" in s.message!!); assertFalse(app.following)
    }
}
