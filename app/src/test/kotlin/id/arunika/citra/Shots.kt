package id.arunika.citra

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Menjalankan aplikasi di komputer tanpa emulator, lalu menyimpan tangkapan layar ke app/build/layar. */
@RunWith(RobolectricTestRunner::class)
abstract class Shots {

    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    val app get() = ui.activity.app

    fun shot(name: String) {
        ui.waitForIdle()
        val f = File("build/layar/$name.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { ui.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Piksel preview yang benar-benar tergambar di layar. */
    fun preview(): Bitmap { ui.waitForIdle(); return ui.onNodeWithContentDescription("Preview").captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false) }

    fun tap(label: String) { ui.onAllNodes(hasText(label).or(hasContentDescription(label))).onFirst().performClick(); ui.waitForIdle() }
}
