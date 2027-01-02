package id.arunika.citra

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import id.arunika.citra.core.PropGroup
import id.arunika.citra.core.SECOND
import id.arunika.citra.core.seconds
import org.junit.Assert.assertEquals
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
        s.clearSelection(); s.panel = Panel.LAYERS; shot("55-landscape-layer"); s.panel = Panel.IMPORT; shot("56-landscape-impor")
    }
    @Test fun `isian dan editan tetap ada saat HP diputar`() {
        fun turn(to: String) { RuntimeEnvironment.setQualifiers(to); ui.activityRule.scenario.recreate(); ui.waitForIdle() }
        tap("New project"); ui.onNodeWithText("Project 4").performTextReplacement("Liburan"); tap("60")
        turn("w411dp-h891dp-port-420dpi"); ui.onNodeWithText("Liburan").assertExists(); tap("Create project"); assertEquals("Liburan" to 60, app.editor!!.project.let { it.name to it.fps })
        app.back(); ui.waitForIdle(); val s = reels(); s.pick("Beach morning"); s.panel = Panel.TRANSFORM
        turn("w891dp-h411dp-land-420dpi"); assertEquals(s, ui.activity.app.editor); assertEquals("Beach morning", s.selected?.name); ui.onNodeWithText("Transform").assertExists()
    }
    @Test fun lebar() { app.open(app.projects[2]); app.editor!!.seek(6 * SECOND); shot("57-landscape-16-9") }
    @Test fun layarLain() {
        shot("58-landscape-proyek"); tap("New project"); shot("59-landscape-buat"); app.back(); tap("Settings"); shot("60-landscape-pengaturan"); app.back()
        app.open(app.projects[0]); app.go(Screen.EXPORT); shot("61-landscape-export")
    }
}
