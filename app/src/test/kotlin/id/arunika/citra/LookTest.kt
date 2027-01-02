package id.arunika.citra

import android.graphics.Bitmap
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
import id.arunika.citra.render.Assets
import id.arunika.citra.render.Renderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Animasi klip, miring 3D, filter, preset teks, dan smooth motion: dari panel sampai ke gambarnya. */
class LookTest : Shots() {
    private val s get() = app.editor!!
    private fun tool(label: String) { ui.onNodeWithText(label).performScrollTo(); tap(label) }
    /** Kartu dan tombol di daftar yang harus digulir dulu. */
    private fun pick(label: String) { ui.onAllNodes(hasText(label).or(hasContentDescription(label))).onLast().performScrollTo(); ui.onAllNodes(hasText(label).or(hasContentDescription(label))).onLast().performClick(); ui.waitForIdle() }
    private fun reels(at: Double = 2.5) { app.open(app.projects[0]); s.seek(seconds(at)); ui.waitForIdle() }

    @Test fun `animasi dipilih, diputar sebentar, lalu kembali ke tempat semula`() {
        reels(); tap("Text Beach morning, 4 s"); tool("Animation"); val before = s.playhead
        pick("Letter pop"); assertEquals(Motion(MotionType.LETTER_POP, SECOND), s.selected!!.animIn)
        assertFalse("Cuplikannya berhenti sendiri", s.playing); assertEquals(before, s.playhead); shot("180-animasi")
        pick("Slide"); assertEquals("Durasinya tetap", Motion(MotionType.SLIDE, SECOND), s.selected!!.animIn); pick("Left"); assertEquals(Direction.LEFT, s.selected!!.animIn!!.direction)
        pick("Ease in-out"); assertEquals(Curve.EaseInOut, s.selected!!.animIn!!.curve)
        tap("Out"); ui.onNodeWithText("Duration").assertDoesNotExist(); pick("Fade"); assertEquals(MotionType.FADE, s.selected!!.animOut!!.type); shot("181-animasi-keluar")
        pick("None"); assertNull(s.selected!!.animOut); assertEquals(6, s.history.past.size)
        // Animasi huruf hanya untuk teks, dan sisi yang punya transisi tidak punya animasi sendiri.
        s.panel = null; tap("Video Morning beach, 5 s"); tool("Animation"); ui.onNodeWithText("Typewriter").assertDoesNotExist(); tap("Out")
        ui.onNodeWithText("already has a transition", substring = true).assertExists()
    }

    @Test fun `layer dimiringkan dan sudutnya ditarik di preview`() {
        reels(); tap("Text Beach morning, 4 s"); tool("3D"); pick("Left wall"); assertEquals(50f, s.selected!!.tiltY); shot("182-miring")
        fun corner(): Offset { val p = ui.onNodeWithContentDescription("Preview").fetchSemanticsNode().size.let { Size(it.width.toFloat(), it.height.toFloat()) }; return app.renderer.box(s.project.itemOf(s.compId, s.selected!!.id, s.shown)!!, p).corner(1, p)!! }
        val from = corner(); val to = from + Offset(-30f, 40f); val steps = s.history.past.size
        ui.onNodeWithContentDescription("Preview").performTouchInput { down(from + Offset(5f, 5f)); repeat(10) { moveBy(Offset(-3f, 4f)) }; up() }; ui.waitForIdle()
        assertTrue("Sudut ${corner()} seharusnya $to", (corner() - to).getDistance() < 1.5f); assertEquals("Satu tarikan satu undo", steps + 1, s.history.past.size); shot("183-sudut")
        ui.onNodeWithText("Reset corners").performScrollTo(); tap("Reset corners"); assertTrue(s.selected!!.corners.isEmpty())
    }

    @Test fun `filter, auto hd, dan smooth motion`() {
        reels(); tap("Video Morning beach, 5 s"); tool("Filters"); pick("Golden"); shot("184-filter"); pick("Apply to all")
        assertTrue(s.comp.all.filter { it.type == LayerType.VIDEO && !it.locked }.all { it.adjustment.filter == Filter.GOLDEN })
        s.panel = null; ui.waitForIdle(); tool("Color"); tap("Reset"); assertEquals("Reset warna tidak membuang filter", Filter.GOLDEN, s.selected!!.adjustment.filter)
        s.panel = null; ui.waitForIdle(); tool("Auto HD"); pick("Medium"); assertEquals(0.65f, s.selected!!.effects.single().amount); shot("185-hd")
        s.panel = null; ui.waitForIdle(); tool("Effects"); pick("Beat drop"); assertEquals("Auto HD tidak ikut diganti", 4, s.selected!!.effects.size); shot("186-preset-efek")
        pick("Beat drop"); assertEquals(listOf(EffectType.HD), s.selected!!.effects.map { it.type })
        s.panel = null; ui.waitForIdle(); tool("Speed"); pick("0.25x"); pick("Optical flow"); assertEquals(Smooth.FLOW, s.selected!!.smooth); shot("187-smooth")
        ui.onNodeWithText("Switch project to 60 fps").performScrollTo(); tap("Switch project to 60 fps"); assertEquals(60, s.project.fps); ui.onNodeWithText("Switch project to 60 fps").assertDoesNotExist()
    }

    @Test fun `preset teks membawa gaya dan animasinya`() {
        reels(); tap("Text Beach morning, 4 s"); tool("Text"); val old = s.selected!!.text!!; tap("Presets"); shot("188-preset-teks"); pick("Neon")
        val l = s.selected!!; assertEquals(old.text to old.size, l.text!!.text to l.text!!.size); assertEquals(MotionType.GLITCH, l.animIn!!.type); assertTrue(l.text!!.shadow > 0.5f); shot("189-neon")
        tap("Style"); ui.onNodeWithText("Distance").performScrollTo(); shot("190-gaya-teks")
    }

    @Test fun `halaman transisi baru`() {
        reels(); tap("Transition after Morning beach"); shot("191-transisi-dasar"); tap("Shapes"); pick("Blinds"); assertEquals(TransitionType.BLINDS, s.comp.transitions.first().type); shot("192-transisi-bentuk")
        tap("Motion"); pick("3D cube"); assertEquals(TransitionType.CUBE, s.comp.transitions.first().type); shot("193-transisi-kubus")
    }

    @Test fun `huruf yang selesai bergerak jatuh tepat di susunan aslinya`() {
        val p = newProject("Huruf", 1080, 1920, 30); val r = Renderer(Assets()); val size = Size(540f, 960f); val pad = 60
        fun draw(style: TextStyle, letters: Letters?) = r.picture(p, DrawItem(textLayer("Kopi pagi, AVA dan cerita\ndi antaranya", 0, SECOND, style).copy(width = 0.8f), 0, 0, letters = letters), size, pad)
        fun gap(a: Bitmap, b: Bitmap): Int { var worst = 0; for (y in 0 until a.height) for (x in 0 until a.width) { val (c, d) = a.getPixel(x, y) to b.getPixel(x, y); for (k in 0..24 step 8) worst = maxOf(worst, abs((c ushr k and 255) - (d ushr k and 255))) }; return worst }
        val sheet = mutableListOf<Bitmap>()
        for (type in MotionType.entries.filter { it.letters }) {
            val style = TextStyle("", size = 0.05f, align = TextAlign.entries[type.ordinal % 3], strokeWidth = 0.003f)
            val done = gap(draw(style, null), draw(style, Letters(type, 1f, Curve.Linear, Direction.UP, false)))
            assertTrue("$type bergeser $done dari tempatnya", done < 10)
            for (t in listOf(0.25f, 0.5f, 0.75f)) sheet += draw(style, Letters(type, t, Motion(type).flow(false), Direction.UP, false))
        }
        val w = sheet.maxOf { it.width }; val h = sheet.maxOf { it.height }; val all = Bitmap.createBitmap(w * 3, h * (sheet.size / 3), Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(all).run { drawColor(0xFF335577.toInt()); for ((i, b) in sheet.withIndex()) drawBitmap(b, (i % 3 * w).toFloat(), (i / 3 * h).toFloat(), null) }
        File("build/layar/194-huruf.png").apply { parentFile!!.mkdirs() }.outputStream().use { all.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
