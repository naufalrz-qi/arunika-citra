package id.arunika.citra

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.os.Looper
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
import id.arunika.citra.core.MediaType
import id.arunika.citra.engine.Export
import id.arunika.citra.engine.ExportService
import org.junit.Before
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File

/** Menjalankan aplikasi di komputer tanpa emulator, lalu menyimpan tangkapan layar ke app/build/layar. */
@RunWith(RobolectricTestRunner::class)
abstract class Shots {

    /** Isi HP sebelum aplikasi dibuka. Lewat disk, jadi setiap test juga melewati jalur simpan dan buka. */
    protected open fun before() = install(sampleProjects())

    @get:Rule(order = 0) val phone = object : ExternalResource() { override fun before() {
        // Export hidup di luar layar, jadi sisa test sebelumnya harus dibuang.
        Export.current?.finish(); Export.dismiss()
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        this@Shots.before()
    } }
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()
    val app get() = ui.activity.app

    @Before fun loaded() {
        app.assets.bitmaps += sampleScenes
        until("daftar proyek terbaca") { !app.loading && app.projects.flatMap { it.media }.all { it.type != MediaType.IMAGE || it.uri in app.assets.bitmaps } }
    }

    /** Menunggu pekerjaan di thread lain. Jam aplikasi tidak ikut maju. */
    fun until(what: String, done: () -> Boolean) {
        val limit = System.nanoTime() + 20_000_000_000L
        while (true) {
            shadowOf(Looper.getMainLooper()).idle(); ui.waitForIdle()
            if (done()) return
            check(System.nanoTime() < limit) { "Terlalu lama: $what\n" + EventLog.read(ui.activity).lines().takeLast(8).joinToString("\n") }
            Thread.sleep(5)
        }
    }

    /** Menjalankan layanan export yang baru dimulai. Robolectric hanya mencatatnya. */
    fun serve(): ExportService {
        var asked: Intent? = null
        until("layanan export dimulai") { asked = shadowOf(RuntimeEnvironment.getApplication()).nextStartedService; asked != null }
        return Robolectric.buildService(ExportService::class.java, asked).create().startCommand(0, 1).get()
    }

    /** Gambar dan gelombang dibuat di thread lain, jadi ditunggu supaya ikut terfoto. */
    fun shot(name: String) {
        until("media selesai dibaca") { !app.readingMedia }
        val f = File("build/layar/$name.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { ui.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Piksel preview yang benar-benar tergambar di layar. */
    fun preview(): Bitmap { ui.waitForIdle(); return ui.onNodeWithContentDescription("Preview").captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false) }

    fun tap(label: String) { ui.onAllNodes(hasText(label).or(hasContentDescription(label))).onFirst().performClick(); ui.waitForIdle() }
}
