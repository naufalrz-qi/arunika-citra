package id.arunika.citra

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Test

/** Ukuran kanvas bebas: dalam piksel atau rasio, saat membuat proyek maupun sesudahnya. */
class CanvasFlowTest : Shots() {
    private fun type(label: String, value: String) { ui.onNode(hasText(label) and hasSetTextAction()).performTextReplacement(value); ui.waitForIdle() }
    private val size get() = app.editor!!.project.let { it.width to it.height }

    @Test fun `proyek baru dengan rasio bebas`() {
        tap("New project"); tap("Custom"); type("Width", "21"); ui.onNodeWithText("Create project").assertIsNotEnabled()
        type("Height", "9"); shot("70-rasio-bebas"); tap("Create project"); assertEquals(2520 to 1080, size)
    }

    @Test fun `ukuran kanvas diganti setelah proyek jadi`() {
        app.open(app.projects[0]); val s = app.editor!!; s.seek(id.arunika.citra.core.seconds(2.5)); ui.waitForIdle()
        tap("Settings"); shot("71-pengaturan-proyek"); tap("Canvas size"); ui.onNodeWithText("Apply canvas size").assertIsNotEnabled()
        tap("16:9"); ui.onNodeWithText("Apply canvas size").assertIsEnabled(); tap("Custom"); type("Width", "5"); type("Height", "x"); ui.onNodeWithText("Apply canvas size").assertIsNotEnabled()
        type("Width", "2560"); type("Height", "1440"); shot("72-ganti-kanvas"); tap("Apply canvas size"); assertEquals(2560 to 1440, size)
        tap("Back"); shot("73-kanvas-baru"); tap("Export"); ui.onNodeWithText("MP4, 2560 × 1440, 30 fps").assertExists(); shot("74-export-kanvas"); tap("Back")
        tap("Undo"); assertEquals(1080 to 1920, size); tap("Export"); ui.onNodeWithText("Canvas size").assertDoesNotExist()
    }
}
