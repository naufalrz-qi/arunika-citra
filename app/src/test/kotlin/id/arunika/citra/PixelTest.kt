package id.arunika.citra

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.geometry.Size
import id.arunika.citra.core.*
import id.arunika.citra.render.Assets
import id.arunika.citra.render.Renderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Memeriksa warna piksel di preview, untuk kriteria yang hanya bisa dibuktikan lewat gambar. */
class PixelTest : Shots() {
    private val red = 0xFFEB0000L
    private val green = SAMPLE_VIDEOS[4]
    private fun base() = newProject("Piksel", 1080, 1080, 30).withMedia(green).withMedia(SAMPLE_VIDEOS[2])
    private fun back(p: Project) = p.shapeLayer(ShapeKind.RECT, 0, 4 * SECOND).copy(name = "latar", width = 1f, height = 1f, shape = ShapeStyle(ShapeKind.RECT, red))
    private fun open(p: Project, vararg layers: Layer, at: Long = SECOND): Bitmap {
        app.open(p.edit(p.rootCompositionId) { it.copy(layers = layers.toList()) }); app.editor!!.seek(at); return preview()
    }
    private fun Int.near(o: Int, tol: Int = 24) = (0..16 step 8).all { abs((this shr it and 255) - (o shr it and 255)) <= tol }
    private fun Bitmap.at(x: Float, y: Float) = getPixel((x * width).toInt().coerceIn(0, width - 1), (y * height).toInt().coerceIn(0, height - 1))
    private val redPx = red.toInt()
    private val greenPx = 0xFF00B140.toInt()

    @Test fun `tahap 2 - teks dengan font sendiri sama di preview dan di hasil export`() {
        val file = File(System.getProperty("robolectric.nativeruntime.fontdir")!!).listFiles()!!.first { it.name == "DroidSansMono.ttf" }
        val assets = Assets(); val font = assets.readFont(ui.activity.contentResolver, Uri.fromFile(file), "fonts/uji", File(ui.activity.cacheDir, "uji.ttf"))
        val p = newProject("Font", 1080, 1920, 30)
        /** Gambar yang dikirim ke GPU, diperkecil ke ukuran preview. */
        fun draw(a: Assets, height: Float, id: String) = Renderer(a).picture(p, DrawItem(textLayer("Kopi pagi, kopi sore, dan cerita di antaranya", 0, 4 * SECOND, TextStyle("", id, 0.05f)).copy(width = 0.8f), 0, 0), Size(height * 9 / 16, height), 0)
        val preview = draw(assets, 960f, font.id)
        fun gap(b: Bitmap): Double {
            val small = Bitmap.createScaledBitmap(b, preview.width, preview.height, true)
            return (0 until preview.width).sumOf { x -> (0 until preview.height).sumOf { y -> abs((preview.getPixel(x, y) ushr 24) - (small.getPixel(x, y) ushr 24)) } }.toDouble() / preview.width / preview.height
        }
        val same = gap(draw(assets.originals(), 1920f, font.id)); val other = gap(draw(assets.originals(), 1920f, "sans"))
        assertTrue("Selisih $same, dengan font lain $other", same < 6 && other > same * 4)
    }

    @Test fun `tahap 3 - mask elips dibalik menampilkan bagian luar elips saja`() {
        val p = base()
        // Layer digeser dan diputar, supaya terbukti mask ikut bergerak bersama layernya.
        val angle = 30f
        fun video(inverted: Boolean) = p.layerFrom(green).copy(sourceOut = 4 * SECOND, x = 0.42f, y = 0.56f, width = 0.6f, height = 0.6f, rotation = angle, mask = Mask(MaskShape.ELLIPSE, inverted = inverted, width = 0.7f, height = 0.7f))
        fun point(u: Float, v: Float): Pair<Float, Float> { val a = Math.toRadians(angle.toDouble()); val x = (u - 0.5) * 0.6; val y = (v - 0.5) * 0.6; return (0.42 + x * cos(a) - y * sin(a)).toFloat() to (0.56 + x * sin(a) + y * cos(a)).toFloat() }
        val corners = listOf(0.06f to 0.06f, 0.94f to 0.06f, 0.06f to 0.94f, 0.94f to 0.94f).map { point(it.first, it.second) }
        val center = point(0.5f, 0.2f)
        val inverted = open(p, back(p), video(true)); shot("30-elips-dibalik")
        assertTrue("Tengah elips tembus ke latar", inverted.at(center.first, center.second).near(redPx))
        corners.forEach { assertTrue("Sudut layer terlihat di $it", inverted.at(it.first, it.second).near(greenPx)) }
        val normal = open(p, back(p), video(false))
        assertTrue(normal.at(center.first, center.second).near(greenPx))
        corners.forEach { assertTrue(normal.at(it.first, it.second).near(redPx)) }
    }

    @Test fun `tahap 4 - video hanya terlihat di dalam huruf dan huruf tidak ikut bergeser`() {
        val p = base()
        val letters = textLayer("HURUF", 0, 4 * SECOND, TextStyle("", "tebal", 0.24f)).copy(width = 1f, x = 0.47f, y = 0.42f, rotation = -8f)
        val video = p.layerFrom(SAMPLE_VIDEOS[2]).copy(sourceOut = 4 * SECOND, x = 0.6f, y = 0.55f, scale = 2.2f, rotation = 25f)
        val text = open(p, letters)
        val plain = open(p, video)
        val masked = open(p, letters, video.copy(mask = Mask(MaskShape.LAYER, letters.id))); shot("31-huruf")
        var inside = 0; var outside = 0; var wrong = 0
        for (y in 0 until text.height step 2) for (x in 0 until text.width step 2) {
            val t = text.getPixel(x, y) and 0xFFFFFF
            when (t) {
                0xFFFFFF -> { inside++; if (!masked.getPixel(x, y).near(plain.getPixel(x, y), 6)) wrong++ }
                0 -> { outside++; if (!masked.getPixel(x, y).near(0, 6)) wrong++ }
            }
        }
        assertTrue("Huruf terlalu sedikit untuk diuji: $inside", inside > 3000 && outside > 3000)
        assertEquals("Piksel yang salah dari ${inside + outside}", 0, wrong)
    }

    @Test fun `adjustment layer tidak mengubah gambar pada detik 1,9`() {
        val p = base()
        val adj = adjustmentLayer(2 * SECOND, 3 * SECOND).copy(adjustment = Adjustment(brightness = 60f))
        val shape = back(p).copy(shape = ShapeStyle(ShapeKind.RECT, 0xFF404040))
        assertTrue(open(p, shape, adj, at = seconds(1.9)).at(0.5f, 0.5f).near(0x404040, 3))
        assertTrue(open(p, shape, adj, at = seconds(2.0)).at(0.5f, 0.5f).near(0x8C8C8C, 6))
    }

    @Test fun `chroma key membuang warna latar dan membiarkan warna lain`() {
        val p = base()
        fun video(m: Media, key: ChromaKey?) = p.layerFrom(m).copy(sourceOut = 4 * SECOND, width = 0.6f, height = 0.6f, chromaKey = key)
        val plain = open(p, back(p), video(green, null)); val cut = open(p, back(p), video(green, ChromaKey())); shot("32-chroma-key")
        assertTrue("tanpa chroma key hijaunya terlihat", plain.at(0.23f, 0.23f).near(greenPx)); assertTrue("hijaunya hilang", cut.at(0.23f, 0.23f).near(redPx))
        assertTrue("orang di depannya tetap", cut.at(0.5f, 0.6f).near(plain.at(0.5f, 0.6f)) && !cut.at(0.5f, 0.6f).near(redPx))
        assertTrue("layar biru tidak membuang hijau", open(p, back(p), video(green, ChromaKey(color = 0xFF1C4ED8))).at(0.23f, 0.23f).near(greenPx))
    }
}
