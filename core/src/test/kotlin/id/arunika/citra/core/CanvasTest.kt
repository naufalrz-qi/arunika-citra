package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CanvasTest {
    @Test fun `angka besar dibaca sebagai piksel, angka kecil sebagai rasio`() {
        assertEquals(1440 to 2560, canvasSize("1440", "2560"))
        assertEquals("Sisi ganjil dibulatkan ke genap", 1082 to 720, canvasSize("1081", "720"))
        assertEquals(2520 to 1080, canvasSize("21", "9")); assertEquals(1080 to 1440, canvasSize("3", "4"))
        assertEquals(2582 to 1080, canvasSize("2,39", "1")); assertEquals(canvasSize("2.39", "1"), canvasSize("2,39", "1"))
        assertEquals("Rasio sangat lebar tetap di bawah batas", 3840 to 384, canvasSize("10", "1"))
        for ((w, h) in listOf("" to "9", "0" to "9", "16" to "1080", "100" to "2000", "4000" to "4000", "100" to "1", "1.2.3" to "1")) assertNull("$w x $h", canvasSize(w, h))
    }

    private val project = Project(
        "p", "p", 1080, 1920, 30, "root", listOf(Composition("root", "root", layers = listOf(
            Layer("v", LayerType.VIDEO, "v", sourceOut = SECOND, x = 0.25f, y = 0.75f, width = 1f, height = 0.316f),
            Layer("t", LayerType.TEXT, "t", sourceOut = SECOND, width = 0.9f, text = TextStyle("t", size = 0.06f, strokeWidth = 0.01f)),
            Layer("s", LayerType.SHAPE, "s", sourceOut = SECOND, width = 0.4f, height = 0.4f, shape = ShapeStyle(ShapeKind.RECT, strokeWidth = 0.02f))
                .addKey(PropGroup.POSITION, 0).setValue(Prop.X, SECOND / 2, 1f).addKey(PropGroup.SIZE, 0),
            Layer("a", LayerType.ADJUSTMENT, "a", sourceOut = SECOND, width = 1f, height = 1f),
        ))),
    )

    /** Kotak layer dalam piksel, dihitung dari tengah kanvas. */
    private fun Project.pixels(id: String, at: Long): List<Float> = compositions[0].layers.first { it.id == id }.let { l ->
        fun v(p: Prop) = l.valueAt(p, at)
        listOf((v(Prop.X) - 0.5f) * width, (v(Prop.Y) - 0.5f) * height, v(Prop.WIDTH) * width, v(Prop.HEIGHT) * height,
            (l.text?.size ?: 0f) * height, (l.text?.strokeWidth ?: 0f) * height, (l.shape?.strokeWidth ?: 0f) * width)
    }

    @Test fun `ganti kanvas memperkecil semua layer dengan skala yang sama`() {
        for ((w, h) in listOf(1920 to 1080, 1080 to 1080, 720 to 1280, 2520 to 1080, 2160 to 3840)) {
            val k = minOf(w / 1080f, h / 1920f)
            val q = project.resized(w, h)
            for (id in listOf("v", "t", "s")) for (t in listOf(0L, SECOND / 4, SECOND / 2))
                project.pixels(id, t).zip(q.pixels(id, t)).forEach { (a, b) -> assertEquals("$id di $w x $h", a * k, b, 0.5f) }
            assertEquals(1f to 1f, q.compositions[0].layers.first { it.id == "a" }.let { it.width to it.height })
        }
    }

    @Test fun `resolusi beda dengan rasio sama tidak mengubah layer`() =
        assertEquals(project.compositions, project.resized(2160, 3840).compositions)

    @Test fun `export ukuran kanvas memakai ukuran proyek apa adanya`() {
        val p = project.resized(2560, 1440)
        assertEquals(2560 to 1440, ExportPreset.CANVAS.size(p)); assertEquals(1920 to 1080, ExportPreset.P1080_30.size(p))
        assertEquals(ExportPreset.P1080_30.estimatedBytes(project), ExportPreset.CANVAS.estimatedBytes(project))
    }
}
