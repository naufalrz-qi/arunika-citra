package id.arunika.citra

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import id.arunika.citra.core.EditRejected
import id.arunika.citra.render.Assets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/** File dari luar aplikasi: yang benar terbaca, yang rusak ditolak dengan menyebut namanya. */
@RunWith(RobolectricTestRunner::class)
class FilesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun file(name: String, write: (File) -> Unit) = Uri.fromFile(File(context.cacheDir, name).also(write))
    private val broken get() = file("rusak.bin") { it.writeText("bukan gambar, bukan font") }

    @Test fun `foto besar diperkecil tanpa mengubah rasionya`() {
        val uri = file("besar.png") { f -> f.outputStream().use { Bitmap.createBitmap(3000, 1500, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val (media, image) = Assets().readImage(context.contentResolver, uri)
        assertTrue(media.name, media.name.endsWith("besar.png"))
        assertEquals(2048 to 1024, media.width to media.height)
        assertEquals(2048 to 1024, image.width to image.height)
    }

    @Test fun `gambar rusak ditolak dengan namanya`() {
        val e = assertThrows(EditRejected::class.java) { Assets().readImage(context.contentResolver, broken) }
        assertTrue(e.reason, e.reason.contains("rusak.bin"))
    }

    @Test fun `font rusak ditolak dengan namanya`() {
        val file = File(context.cacheDir, "salinan")
        val e = assertThrows(EditRejected::class.java) { Assets().readFont(context.contentResolver, broken, "fonts/x", file) }
        assertTrue(e.reason, e.reason.contains("rusak.bin"))
    }
}
