package id.arunika.citra.engine

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.compose.ui.geometry.Size
import id.arunika.citra.Screen
import id.arunika.citra.Shots
import id.arunika.citra.core.itemsAt
import id.arunika.citra.render.Assets
import id.arunika.citra.render.Renderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
