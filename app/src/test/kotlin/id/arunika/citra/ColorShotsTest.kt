package id.arunika.citra

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import id.arunika.citra.core.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hue, HSL, dan font style: dari panel sampai ke gambar di preview. */
class ColorShotsTest : Shots() {
    private val s get() = app.editor!!
    private fun rgb(c: Int) = listOf(c shr 16 and 255, c shr 8 and 255, c and 255)
    private fun solid(vararg colors: Long, adj: Layer? = null) {
        val p = newProject("Color", 1080, 1080, 30)
        val w = 1f / colors.size
        val bars = colors.mapIndexed { i, c -> p.shapeLayer(ShapeKind.RECT, 0).copy(name = "Bar $i", x = w * (i + 0.5f), y = 0.5f, width = w, height = 1f, shape = ShapeStyle(ShapeKind.RECT, fill = c)) }
        app.create(p.edit(p.rootCompositionId) { it.copy(layers = bars + listOfNotNull(adj)) }); s.seek(SECOND); ui.waitForIdle()
    }
    private fun at(x: Float, y: Float = 0.5f): List<Int> = preview().let { rgb(it.getPixel((it.width * x).toInt(), (it.height * y).toInt())) }

    @Test fun `hsl dari panel mengubah satu warna saja di preview`() {
        solid(0xFFE02020, 0xFF20C040, 0xFF2040E0, adj = adjustmentLayer(0))
        val (red, green, blue) = Triple(at(0.16f), at(0.5f), at(0.83f))
        s.select(s.comp.layers.last().id); s.panel = Panel.COLOR; ui.waitForIdle(); tap("HSL")
        ui.onNodeWithContentDescription("Blue").performTouchInput { down(center); up() }; ui.waitForIdle()
        ui.onNodeWithContentDescription("Hue").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(width * 0.2f, 0f)); moveBy(androidx.compose.ui.geometry.Offset(width * 0.1f, 0f)); up() }; ui.waitForIdle()
        val purple = at(0.83f)
        assertTrue("Biru $blue jadi ungu $purple", purple[0] > purple[1] + 50 && purple[2] > purple[0])
        assertEquals("Merah tetap", red, at(0.16f)); assertEquals("Hijau tetap", green, at(0.5f))
        assertEquals("Satu geseran satu undo", 1, s.history.past.size); shot("60-hsl")
        s.undo(); ui.waitForIdle(); assertEquals(blue, at(0.83f))
    }

    @Test fun `hue dan hsl di klip video`() {
        app.open(app.projects[0]); s.seek(2 * SECOND + SECOND / 2); val clip = s.comp.mainTrack[0].id; s.select(clip); s.panel = Panel.COLOR; ui.waitForIdle(); shot("61-basic")
        s.editSelected { it.copy(adjustment = Adjustment().withBand(ColorBand.BLUE, BandShift(hue = 80f)).withBand(ColorBand.AQUA, BandShift(hue = 100f)).withBand(ColorBand.RED, BandShift(saturation = -100f))) }
        ui.waitForIdle(); tap("HSL"); shot("62-hsl-video")
        s.editSelected { it.copy(adjustment = Adjustment(hue = 120f)) }; ui.waitForIdle(); tap("Basic"); shot("63-hue-video")
        val hue = ui.onNodeWithContentDescription("Hue"); hue.performScrollTo(); shot("63b-hue-slider")
        hue.performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(-width * 0.2f, 0f)); moveBy(androidx.compose.ui.geometry.Offset(-width * 0.05f, 0f)); up() }; ui.waitForIdle()
        assertTrue("Hue ${s.selected!!.adjustment.hue}", s.selected!!.adjustment.hue in -110f..-60f)
        // Tombol yang sama dengan warna lain: salin, tempel ke klip lain, lalu reset.
        val copied = s.selected!!.adjustment
        s.panel = null; ui.waitForIdle(); s.panel = Panel.COLOR; ui.waitForIdle(); tap("Copy"); s.select(s.comp.mainTrack[1].id); ui.waitForIdle(); tap("Paste"); assertEquals(copied.hue, s.selected!!.adjustment.hue)
        tap("Reset"); assertTrue(s.selected!!.adjustment.isNeutral)
    }

    @Test fun `hsl mengikuti rotasi, opacity, dan tepi layer`() {
        val p = newProject("Miring", 1080, 1080, 30)
        val back = p.shapeLayer(ShapeKind.RECT, 0).copy(name = "Background", x = 0.5f, y = 0.5f, width = 1f, height = 1f, shape = ShapeStyle(ShapeKind.RECT, fill = 0xFFFFFFFF))
        val box = back.copy(id = "b", name = "Kotak", width = 0.5f, height = 0.5f, rotation = 45f, opacity = 0.5f, shape = ShapeStyle(ShapeKind.RECT, fill = 0xFFFF0000), adjustment = Adjustment(hue = 120f))
        app.create(p.edit(p.rootCompositionId) { it.copy(layers = listOf(back, box)) }); s.seek(SECOND); ui.waitForIdle()
        val c = at(0.5f); assertTrue("Hijau setengah tembus: $c", c[1] > 250 && c[0] in 120..135 && c[2] in 120..135)
        assertEquals("Pojok kotak yang diputar kosong", listOf(255, 255, 255), at(0.28f, 0.28f))
        assertTrue("Ujung atas belah ketupat terisi", at(0.5f, 0.17f)[0] < 140); assertEquals(listOf(255, 255, 255), at(0.5f, 0.13f))
    }

    @Test fun `bold, italic, dan underline terlihat di preview dan bisa digabung`() {
        fun ink() = preview().let { b -> (0 until b.width step 2).sumOf { x -> (0 until b.height step 2).count { y -> rgb(b.getPixel(x, y))[0] > 128 } } }
        app.create(newProject("Text", 1080, 1080, 30)); s.add(textLayer("Hillside", 0, style = TextStyle("Hillside", size = 0.15f)), main = false, openPanel = Panel.TEXT); s.seek(SECOND); ui.waitForIdle()
        for (font in listOf("sans", "tebal", "serif", "santai", "sambung", "mesin")) {
            s.editSelected { it.copy(text = it.text!!.copy(font = font, bold = false, italic = false, underline = false)) }; ui.waitForIdle(); s.panel = null; val plain = ink(); val before = preview()
            // Font terberat tidak bisa ditebalkan lagi, jadi tombolnya dimatikan.
            for (name in listOf("Bold", "Italic", "Underline")) if (name != "Bold" || font != "tebal") {
                s.editSelected { it.copy(text = it.text!!.copy(bold = name == "Bold", italic = name == "Italic", underline = name == "Underline")) }; ui.waitForIdle()
                assertTrue("$name di $font", !before.sameAs(preview())); if (name == "Underline") assertTrue("$name di $font", ink() > plain)
            }
            s.editSelected { it.copy(text = it.text!!.copy(bold = true, italic = true, underline = true)) }; ui.waitForIdle(); shot("64-gaya-$font")
        }
        s.editSelected { it.copy(text = it.text!!.copy(font = "sans", bold = false, italic = false, underline = false)) }
        s.panel = Panel.TEXT; ui.waitForIdle(); tap("Bold"); tap("Italic")
        assertEquals(listOf(true, true, false), s.selected!!.text!!.let { listOf(it.bold, it.italic, it.underline) })
        ui.onNodeWithText("Bold").assertIsSelected(); shot("65-font-style")
        s.editSelected { it.copy(text = it.text!!.copy(font = "tebal")) }; ui.waitForIdle(); ui.onNodeWithText("Bold").assertIsNotEnabled()
    }
}
