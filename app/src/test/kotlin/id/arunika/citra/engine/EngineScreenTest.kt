package id.arunika.citra.engine

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import id.arunika.citra.Screen
import id.arunika.citra.Shots
import id.arunika.citra.core.Project
import id.arunika.citra.core.itemsAt
import id.arunika.citra.render.Assets
import id.arunika.citra.render.Renderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class EngineScreenTest : Shots() {
    @Test fun `layar tes mesin bisa dibuka dari Settings`() {
        app.go(Screen.ENGINE); shot("60-engine")
        File(ui.activity.filesDir, "engine.txt").writeText("Arunika Citra 0.3.0 engine test\n\nPreview, 61 s, heat normal\nPASS  12 of 1800 frames late (max 90), 3 of them skipped")
        app.back(); ui.waitForIdle(); app.go(Screen.ENGINE); shot("61-engine-laporan")
    }

    /** Di komputer tidak ada OpenGL maupun decoder, jadi yang diuji: kegagalan tercatat rapi dan aplikasinya tidak mati. */
    @Test fun `kegagalan masuk laporan dan tersimpan`() {
        val test = EngineTest(ui.activity)
        test.start(Surface(SurfaceTexture(0)))
        val limit = System.nanoTime() + 30_000_000_000L
        while (test.stage != null && System.nanoTime() < limit) Thread.sleep(20)
        assertNull("tes harus berhenti sendiri", test.stage)
        println(test.report)
        assertTrue(test.report!!, "FAIL" in test.report!!)
        assertEquals("laporan tetap ada setelah aplikasi dibuka lagi", test.report, EngineTest(ui.activity).report)
        test.close()
    }

    /** Salinan TEST_PATTERN, yaitu isi video uji di HP. */
    private fun pattern(n: Int): ImageBitmap {
        val w = 1080; val h = 1920; val t = n / 30f
        fun noise(x: Int, y: Int) = (sin(x * 12.9898 + y * 78.233) * 43758.5453).let { it - floor(it) }
        val grain = List(160) { y -> DoubleArray(90) { x -> (noise(x + n % 60, y + n % 60) - 0.5) * 0.2 } }
        val px = IntArray(w * h) { i ->
            val x = (i % w + 0.5f) / w; val y = (i / w + 0.5f) / h
            val sx = (x - STRIP[0]) / STRIP[2]; val sy = (y - STRIP[1]) / STRIP[3]
            val c = if (sx >= 0 && sx < 1 && sy >= 0 && sy < 1) {
                val cell = (sx * STRIP_CELLS).toInt(); val on = if (cell < STRIP_BITS) n shr cell and 1 == 1 else n % 30 == 0
                List(3) { if (on) 1.0 else 0.0 }
            } else if (hypot(x * 9 - 4.5f - 3 * sin(t), y * 16 - 6 - 3 * cos(t * 0.8f)) < 1.2f) if (n % 30 == 0) listOf(1.0, 1.0, 1.0) else listOf(1.0, 0.8, 0.4)
            else listOf(x, y, x).mapIndexed { k, v -> 0.5 + 0.4 * cos(t * 0.7 + v * 3 + 2 * k) + grain[(y * 160).toInt()][(x * 90).toInt()] }
            c.fold(255) { a, v -> a shl 8 or (v * 255).roundToInt().coerceIn(0, 255) }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    @Test fun `letak bola untuk tes tracking sama dengan gambarnya`() {
        for (n in listOf(1, 133, 299)) {
            val image = pattern(n).asAndroidBitmap(); val ball = testBall(n)
            fun yellow(x: Float, y: Float) = image.getPixel((x * 1080).toInt(), (y * 1920).toInt()) == 0xFFFFCC66.toInt()
            for ((dx, dy) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) {
                assertTrue("frame $n", yellow(ball.x + dx * ball.w * 0.49f, ball.y + dy * ball.h * 0.49f)); assertFalse("frame $n", yellow(ball.x + dx * ball.w * 0.51f, ball.y + dy * ball.h * 0.51f))
            }
        }
    }

    /** Adegan uji dengan gambar diam sebagai videonya, dalam RGBA selebar 540. [scale] 2 berarti digambar seukuran export lalu dikecilkan. */
    private fun frame(n: Long, scale: Int, change: (Project) -> Project = { it }): ByteArray {
        val renderer = Renderer(Assets().also { it.bitmaps["x"] = pattern(n.toInt()) })
        val w = PREVIEW_WIDTH * scale; val p = change(testScene("x"))
        val image = ImageBitmap(w, PREVIEW_HEIGHT * scale)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(w.toFloat(), image.height.toFloat())) { with(renderer) { drawFrame(p, "root", n * p.frame) } }
        val px = IntArray(w * image.height).also { image.asAndroidBitmap().getPixels(it, 0, w, 0, 0, w, image.height) }
        return ByteArray(PREVIEW_WIDTH * PREVIEW_HEIGHT * 4) { i ->
            val x = i / 4 % PREVIEW_WIDTH; val y = i / 4 / PREVIEW_WIDTH; val shift = listOf(16, 8, 0, 24)[i % 4]
            var sum = 0; for (dy in 0 until scale) for (dx in 0 until scale) sum += px[(y * scale + dy) * w + x * scale + dx] ushr shift and 255
            (sum / (scale * scale)).toByte()
        }
    }
    private fun ByteArray.each(f: (r: Double, g: Double, b: Double) -> List<Double>) = copyOf().also { o ->
        for (i in o.indices step 4) f((this[i].toInt() and 255) / 255.0, (this[i + 1].toInt() and 255) / 255.0, (this[i + 2].toInt() and 255) / 255.0).forEachIndexed { c, v -> o[i + c] = (v * 255).roundToInt().coerceIn(0, 255).toByte() }
    }

    /** Batas lolosnya belum pernah diukur di HP, jadi di sini dicek dengan kesalahan yang mungkin terjadi. */
    @Test fun `pembanding frame menerima sisa kompresi dan menolak gambar yang salah`() {
        val preview = frame(907, 1)
        fun compare(what: String, other: ByteArray) = difference(preview, other, PREVIEW_WIDTH).also { println("$what: rata-rata %.1f, terburuk %.1f di %d%%, %d%%, geser %s".format(it.mean, it.worst, it.x, it.y, it.shift.map { s -> "%.1f".format(s) })) }
        assertEquals(0.0, compare("sama persis", preview).worst, 0.0)
        val random = Random(1); val exported = frame(907, 2)
        assertTrue(compare("ukuran export dan derau", exported.each { r, g, b -> listOf(r, g, b).map { it + (random.nextDouble() - 0.5) * 0.12 } }).same)

        assertFalse("Salah frame", compare("1 frame kemudian", frame(908, 2)).same)
        assertFalse("Layer hilang", compare("tanpa judul", frame(907, 2) { p -> p.copy(compositions = p.compositions.map { c -> c.copy(layers = c.layers.filter { it.id != "title" }) }) }).same)
        assertFalse("Bergeser", compare("8 piksel ke bawah", ByteArray(exported.size) { exported[(it - 8 * PREVIEW_WIDTH * 4).coerceAtLeast(it % 4)] }).same)
        // YUV yang ditulis sebagai BT.601 lalu dibaca sebagai BT.709, dan rentang terbatas yang dibaca sebagai penuh.
        assertFalse("Matriks warna", compare("BT.601 dibaca BT.709", exported.each { r, g, b -> val y = 0.299 * r + 0.587 * g + 0.114 * b; val u = (b - y) / 1.772; val v = (r - y) / 1.402; listOf(y + 1.5748 * v, y - 0.1873 * u - 0.4681 * v, y + 1.8556 * u) }).same)
        assertFalse("Rentang warna", compare("rentang terbatas dibaca penuh", exported.each { r, g, b -> listOf(r, g, b).map { (16 + it * 219) / 255 } }).same)
        val spot = preview.copyOf().also { o -> for (y in 860 until 900) for (x in 100 until 140) for (c in 0..2) o[(y * PREVIEW_WIDTH + x) * 4 + c] = 0 }
        compare("kotak hitam", spot).let { assertFalse(it.same); assertTrue("${it.x} ${it.y}", it.x in 18..26 && it.y in 89..94) }
    }

    @Test fun `baris teks patah di kata yang sama di preview dan export`() {
        val renderer = Renderer(Assets()); val p = testScene("x"); val item = p.itemsAt("root", 0).first { it.layer.id == "outline" }
        val words = "Three videos, one phone and a long caption that wraps over several lines of the picture".split(" ")
        for (size in 20..60) for (n in 3..words.size) {
            val i = item.copy(layer = item.layer.copy(text = item.layer.text!!.copy(words.take(n).joinToString(" "), size = size / 1920f, bold = true)))
            // Beda satu baris berarti beda setinggi hurufnya. Kurang dari itu hanya pembulatan tinggi baris.
            assertEquals("ukuran $size, $n kata", renderer.box(i, Size(540f, 960f)).h, renderer.box(i, Size(1080f, 1920f)).h / 2, size * 0.4f)
        }
    }

    @Test fun `gambar layer untuk GPU berisi penuh dengan tepi kosong`() {
        val p = testScene("x")
        val items = p.itemsAt("root", 0).associateBy { it.layer.id }
        val canvas = Size(540f, 960f)
        val renderer = Renderer(Assets())
        val box = renderer.picture(p, items.getValue("box"), canvas, 4)
        assertEquals(540 * 0.8f + 8, box.width.toFloat(), 1f); assertEquals(960 * 0.08f + 8, box.height.toFloat(), 1f)
        assertEquals("tepinya tembus", 0, box.getPixel(1, 1) ushr 24)
        for ((x, y) in listOf(6 to 6, box.width - 7 to box.height - 7, box.width / 2 to box.height / 2)) assertEquals(0xCC, box.getPixel(x, y) ushr 24)
        val title = renderer.picture(p, items.getValue("title"), canvas, 4)
        val white = (0 until title.width).sumOf { x -> (0 until title.height).count { y -> title.getPixel(x, y) == -1 } }
        assertTrue("hurufnya tergambar, $white piksel putih", white > 100)
    }
}
