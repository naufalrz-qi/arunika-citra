package id.arunika.citra

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import id.arunika.citra.core.PropGroup
import id.arunika.citra.core.SECOND
import id.arunika.citra.core.Spot
import id.arunika.citra.core.Track
import id.arunika.citra.core.seconds
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Config(qualifiers = "w891dp-h411dp-land-420dpi")
class LandscapeTest : Shots() {
    private fun reels(): EditorState { app.open(app.projects.first { it.name == "Beach reel" }); return app.editor!!.also { it.seek(seconds(2.5)) } }
    private fun EditorState.pick(name: String) = select(comp.all.first { it.name == name }.id)

    @Test fun editor() { val s = reels(); shot("50-landscape"); s.pick("Morning beach"); shot("51-landscape-klip"); s.panel = Panel.SPEED; shot("52-landscape-speed") }
    @Test fun panel() {
        val s = reels(); s.pick("Beach morning"); s.panel = Panel.TEXT; shot("53-landscape-teks")
        s.seek(seconds(0.8)); s.keyGroup = PropGroup.POSITION; s.panel = Panel.KEYFRAME; shot("54-landscape-keyframe")
        s.panel = Panel.MOTION; shot("63-landscape-animasi"); s.panel = Panel.TILT; shot("64-landscape-miring"); s.pick("Morning beach"); s.panel = Panel.FILTER; shot("65-landscape-filter")
        s.panel = Panel.TRACK; shot("208-landscape-tracking-kotak"); s.track = Track("s-pantai", List(30) { Spot(3 * SECOND + it * SECOND / 30, 0.4f, 0.4f, 0.2f, 0.12f) }, lost = true); shot("209-landscape-tracking-hasil")
        s.clearSelection(); s.panel = Panel.LAYERS; shot("55-landscape-layer"); s.panel = Panel.IMPORT; shot("56-landscape-impor")
    }
    @Test fun `isian dan editan tetap ada saat HP diputar`() {
        fun turn(to: String) { RuntimeEnvironment.setQualifiers(to); ui.activityRule.scenario.recreate(); ui.waitForIdle() }
        tap("New project"); ui.onNodeWithText("Project 4").performTextReplacement("Liburan"); tap("60")
        turn("w411dp-h891dp-port-420dpi"); ui.onNodeWithText("Liburan").assertExists(); tap("Create project"); assertEquals("Liburan" to 60, app.editor!!.project.let { it.name to it.fps })
        app.back(); ui.waitForIdle(); val s = reels(); s.pick("Beach morning"); s.panel = Panel.TRANSFORM
        turn("w891dp-h411dp-land-420dpi"); assertEquals(s, ui.activity.app.editor); assertEquals("Beach morning", s.selected?.name); ui.onNodeWithText("Transform").assertExists()
    }
    /** Keyboard menutup lebih dari setengah layar yang rebah. Dulu preview-nya dan kolom ketiknya sampai kehabisan tempat. */
    @Test fun `mengetik teks dengan keyboard terbuka`() {
        val s = reels()
        fun stage() = ui.onNodeWithContentDescription("Preview").fetchSemanticsNode().size
        tap("Text"); val before = stage()
        ui.runOnUiThread {
            val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, (300 * ui.density.density).toInt())).build()
            WindowInspector.getGlobalWindowViews().forEach { ViewCompat.dispatchApplyWindowInsets(it, insets) }
        }
        ui.waitForIdle(); 
        // captureToImage memotret jendela di belakang dialog, jadi dialognya digambar langsung.
        WindowInspector.getGlobalWindowViews().last().let { v ->
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); ui.runOnUiThread { v.draw(Canvas(b)) }
            File("build/layar/62-landscape-ketik.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertEquals("Editor tidak ikut menyempit", before, stage())
        // Dialognya sendiri menyusut sampai tinggal yang tidak tertutup keyboard.
        RuntimeEnvironment.setQualifiers("w800dp-h130dp-land-420dpi"); ui.activityRule.scenario.recreate(); ui.waitForIdle()
        val field = ui.onNode(hasSetTextAction())
        assertTrue("Kolomnya ${field.fetchSemanticsNode().size}", field.fetchSemanticsNode().size.height >= 48 * ui.density.density)
        field.performTextReplacement("Halo\ndunia"); tap("Save")
        assertEquals("Halo\ndunia", s.selected?.text?.text)
    }
    @Test fun lebar() { app.open(app.projects[2]); app.editor!!.seek(6 * SECOND); shot("57-landscape-16-9") }
    @Test fun layarLain() {
        shot("58-landscape-proyek"); tap("New project"); shot("59-landscape-buat"); app.back(); tap("Settings"); shot("60-landscape-pengaturan"); app.back()
        app.open(app.projects[0]); app.go(Screen.EXPORT); shot("61-landscape-export")
    }
}
