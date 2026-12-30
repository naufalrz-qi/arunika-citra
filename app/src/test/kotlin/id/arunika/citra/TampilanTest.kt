package id.arunika.citra

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class TampilanTest {
    @get:Rule val layar = createAndroidComposeRule<MainActivity>()

    @Test fun kosong() {
        val f = File("build/layar/kosong.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { layar.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
