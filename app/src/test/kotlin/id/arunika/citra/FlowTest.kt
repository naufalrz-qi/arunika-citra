package id.arunika.citra

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import id.arunika.citra.core.*
import id.arunika.citra.engine.Export
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Memakai aplikasi seperti pengguna: hanya lewat ketukan, ketikan, dan gestur. */
class FlowTest : Shots() {
    private val s get() = app.editor!!
    private fun len(l: Layer) = l.duration(s.project.fps).toDouble() / SECOND
    private fun tool(label: String) { ui.onNodeWithText(label).performScrollTo(); tap(label) }
    private fun touch(label: String, block: androidx.compose.ui.test.TouchInjectionScope.() -> Unit) { ui.onNodeWithContentDescription(label).performTouchInput(block); ui.waitForIdle() }

    @Test fun `alur utama dari proyek baru sampai export`() {
        tap("New project"); tap("16:9"); tap("60"); tap("Create project")
        assertEquals(1920 to 60, s.project.width to s.project.fps)
        ui.onNodeWithText("Export").assertIsNotEnabled()
        tap("Import"); shot("16b-impor-video"); tap("Music"); shot("16c-impor-musik"); tap("Close panel")
        // Klip contoh dimasukkan langsung. Pemilih filenya diuji di MediaTest.
        val m = SAMPLE_VIDEOS[2]; s.add(listOf(m), main = true); s.clearSelection()
        // Di komputer tidak ada GPU, jadi proxy-nya pasti gagal. Preview tetap memakai file asli.
        until("proxy yang gagal dilewati") { "can't make a proxy" in EventLog.read(ui.activity) && s.proxies.isEmpty() }
        s.proxies[m.id] = 0.4f; ui.waitForIdle()
        ui.onNodeWithText("Preparing video 40%").assertExists(); s.proxies.clear(); ui.waitForIdle()
        assertEquals(1, s.comp.mainTrack.size)
        s.seek(4 * SECOND); tap("Split at playhead")
        assertEquals(listOf(4.0, 21.0), s.comp.mainTrack.map(::len))
        s.select(s.comp.mainTrack[1].id); ui.waitForIdle()
        tool("Speed"); tap("2x"); assertEquals(200, s.comp.mainTrack[1].speedPercent); tap("Close panel")
        s.select(s.comp.mainTrack[0].id); ui.waitForIdle(); tool("Transition"); tap("Fade to black")
        assertEquals(TransitionType.FADE_BLACK, s.comp.transitions.single().type); tap("Close panel"); tap("Deselect")
        tap("Text"); ui.onNode(hasSetTextAction()).performTextInput("Halo dunia"); tap("Save"); tap("Close panel")
        assertEquals("Halo dunia", s.selected!!.text!!.text)
        tool("Keyframe"); tool("Opacity"); tap("Add keyframe"); s.seek(s.playhead + SECOND); ui.waitForIdle(); ui.onNodeWithText("Add keyframe").performScrollTo(); tap("Add keyframe")
        assertEquals(2, s.selected!!.keyTimes(PropGroup.OPACITY).size)
        s.seek(s.playhead - SECOND / 2); ui.waitForIdle(); ui.onNodeWithText("Ease out").performScrollTo(); tap("Ease out"); shot("40-alur-keyframe")
        assertEquals(Curve.EaseOut, s.selected!!.track(Prop.OPACITY)[0].curve)
        tap("Close panel"); tap("Deselect"); tap("Export"); shot("41-alur-export")
        // Di komputer tidak ada encoder, jadi export-nya pasti gagal. Yang berhasil diuji di ExportTest.
        tap("Start export"); serve(); until("export berakhir") { Export.current?.running == false }; tap("Back")
        repeat(30) { s.undo() }; assertTrue("Undo sampai kosong", s.comp.all.isEmpty())
    }

    private fun reels(at: Double = 2.5) { app.open(app.projects[0]); s.seek(seconds(at)); ui.waitForIdle() }

    @Test fun `tarik gagang untuk trim, satu gestur satu undo`() {
        reels(); tap("Video Morning beach, 5 s"); val before = s.project
        touch("Drag end of Morning beach") { swipe(center, center - Offset(200f, 0f), 300) }
        val now = len(s.comp.mainTrack[0]); assertTrue("Panjang $now", now in 3.0..4.5)
        assertEquals(0L, s.comp.mainTrack[0].duration(30) % s.project.frame)
        assertEquals(1, s.history.past.size); s.undo(); assertEquals(before, s.project)
        touch("Drag start of Morning beach") { swipe(center, center + Offset(150f, 0f), 300) }
        assertTrue(s.comp.mainTrack[0].sourceIn > SECOND); assertEquals(1, s.history.past.size)
    }

    @Test fun `tahan lalu geser memindahkan layer dan mengurutkan klip`() {
        reels(); val start = s.comp.layers.first { it.name == "Beach morning" }.start
        touch("Text Beach morning, 4 s") { down(center); advanceEventTime(700); repeat(20) { moveBy(Offset(10f, 0f)); advanceEventTime(16) }; up() }
        assertTrue(s.comp.layers.first { it.name == "Beach morning" }.start > start); assertEquals(1, s.history.past.size)
        s.clearSelection(); s.seek(5 * SECOND); ui.waitForIdle()
        touch("Video Morning beach, 5 s") { down(centerRight - Offset(60f, 0f)); advanceEventTime(700); repeat(20) { moveBy(Offset(9f, 0f)); advanceEventTime(16) }; up() }
        assertEquals(listOf("City street", "Morning beach", "Coffee"), s.comp.mainTrack.map { it.name }); assertEquals(2, s.history.past.size)
    }

    @Test fun `klip paling akhir bisa langsung dibawa ke paling awal`() {
        // Setiap klip jauh lebih lebar dari layar.
        reels(); s.zoom = 300f; s.seek(12 * SECOND); s.clearSelection(); ui.waitForIdle(); val before = s.project
        touch("Video Coffee, 4 s") { down(Offset(300f, centerY)); advanceEventTime(700); moveBy(Offset.Zero) }; shot("43-urutkan-klip")
        assertEquals("Menahan saja belum mengubah apa pun", before, s.project)
        touch("Video Coffee, 4 s") { repeat(20) { moveBy(Offset(-14f, 0f)); advanceEventTime(16) } }; shot("44-urutkan-ke-awal")
        touch("Video Coffee, 4 s") { up() }
        assertEquals(listOf("Coffee", "Morning beach", "City street"), s.comp.mainTrack.map { it.name }); assertEquals(1, s.history.past.size)
        assertEquals("Timeline ikut ke tempat barunya", 0L, s.playhead); s.undo(); assertEquals(before, s.project)
    }

    @Test fun `klip yang ditahan di tepi layar menggulir timeline`() {
        reels(); s.seek(10 * SECOND); ui.waitForIdle(); val name = "Coffee first"; val start = s.comp.layers.first { it.name == name }.start; val at = s.playhead
        val dp = ui.activity.resources.displayMetrics.density; val node = ui.onNodeWithContentDescription("Text $name", substring = true)
        ui.mainClock.autoAdvance = false
        node.performTouchInput { down(center); advanceEventTime(700); moveBy(Offset.Zero) }; ui.mainClock.advanceTimeBy(50)
        // Jari berhenti di tepi kiri, lalu hanya ditahan.
        val x = node.fetchSemanticsNode().let { it.positionInRoot.x + it.size.width / 2 }
        node.performTouchInput { repeat(20) { moveBy(Offset((12 * dp - x) / 20, 0f)); advanceEventTime(16) } }; ui.mainClock.advanceTimeBy(50)
        val moved = s.comp.layers.first { it.name == name }.start; ui.mainClock.advanceTimeBy(1000)
        assertTrue("Ikut mundur selama ditahan", s.comp.layers.first { it.name == name }.start < moved - SECOND); assertTrue(moved < start); assertTrue(s.playhead < at - SECOND)
        ui.mainClock.autoAdvance = true; ui.waitForIdle(); assertEquals("Berhenti di awal", 0L, s.playhead)
        node.performTouchInput { up() }; ui.waitForIdle(); assertEquals(1, s.history.past.size); s.undo(); assertEquals(start, s.comp.layers.first { it.name == name }.start)
    }

    @Test fun `tepi klip yang ditahan di tepi layar terus memotong`() {
        reels(); s.seek(12 * SECOND); s.zoom = 150f; ui.waitForIdle(); tap("Video Coffee, 4 s"); val before = len(s.comp.mainTrack[2])
        val dp = ui.activity.resources.displayMetrics.density; val node = ui.onNodeWithContentDescription("Drag end of Coffee"); val x = node.fetchSemanticsNode().positionInRoot.x
        ui.mainClock.autoAdvance = false
        node.performTouchInput { down(center); repeat(20) { moveBy(Offset((8 * dp - x) / 20, 0f)); advanceEventTime(16) } }; ui.mainClock.advanceTimeBy(50)
        val held = len(s.comp.mainTrack[2]); ui.mainClock.advanceTimeBy(500); val later = len(s.comp.mainTrack[2])
        assertTrue("$before, $held, $later", held < before - 2 && later < held - 0.3)
        ui.mainClock.autoAdvance = true; node.performTouchInput { up() }; ui.waitForIdle(); assertEquals(1, s.history.past.size); assertTrue(s.playhead <= s.duration)
    }

    @Test fun `baris yang isinya di luar layar punya penunjuk ke sana`() {
        reels(0.0); s.zoom = 100f; ui.waitForIdle(); tap("Go to Text Coffee first"); assertEquals(s.comp.layers.first { it.name == "Coffee first" }.start, s.playhead)
    }

    @Test fun `klip digeser ke baris lain jadi layer dan kembali ke track utama`() {
        reels(); s.clearSelection(); val names = { s.comp.layers.filter { it.type != LayerType.AUDIO }.map { it.name } }
        val before = names(); val dp = ui.activity.resources.displayMetrics.density
        fun androidx.compose.ui.test.TouchInjectionScope.carry(dx: Float, dy: Float) {
            down(center); advanceEventTime(700); repeat(20) { moveBy(Offset(dx * dp / 20, dy * dp / 20)); advanceEventTime(16) }
        }
        // Naik satu setengah baris: di atas layer paling bawah.
        touch("Video Morning beach, 5 s") { carry(30f, -58f) }; shot("40-bawa-ke-layer")
        assertEquals("Belum berubah sebelum dilepas", 3, s.comp.mainTrack.size)
        touch("Video Morning beach, 5 s") { up() }
        assertEquals(listOf("City street", "Coffee"), s.comp.mainTrack.map { it.name })
        assertEquals(listOf(before[0], "Morning beach") + before.drop(1), names()); assertEquals(1, s.history.past.size)
        val start = s.comp.layers.first { it.name == "Morning beach" }.start; assertTrue("Mulai $start", start > 0)
        shot("41-klip-jadi-layer")
        // Turun satu baris: di bawah semua layer, tetapi masih di atas track utama.
        touch("Video Morning beach, 5 s") { carry(0f, 42f); up() }
        assertEquals(listOf("Morning beach") + before, names()); assertEquals(2, s.history.past.size)
        touch("Video Morning beach, 5 s") { carry(0f, 40f); up() }
        assertEquals(before, names()); assertEquals(3, s.comp.mainTrack.size); assertEquals(3, s.history.past.size)
        // Teks tidak bisa masuk track utama.
        touch("Text Beach morning, 4 s") { carry(0f, 200f); up() }
        assertEquals("Beach morning", names().first()); assertEquals(3, s.comp.mainTrack.size)
    }

    @Test fun `opacity diatur langsung di panel keyframe`() {
        reels(0.0); s.select(s.comp.mainTrack[0].id); ui.waitForIdle(); tool("Keyframe"); tool("Opacity"); shot("55-keyframe-kosong")
        fun set(v: String) { tap("${(s.selected!!.valueAt(Prop.OPACITY, s.local) * 100).toInt()}%"); ui.onNode(hasSetTextAction()).performTextReplacement(v); tap("Apply") }
        // Nilai pertama dan kedua langsung menjadi keyframe, tanpa menekan Add keyframe.
        set("0"); assertEquals(1, s.selected!!.keyTimes(PropGroup.OPACITY).size); ui.onNodeWithText("One keyframe is set", substring = true).assertExists()
        s.seek(2 * SECOND); ui.waitForIdle(); set("80"); shot("56-keyframe-opacity")
        val l = s.selected!!; assertEquals(listOf(0L, 2 * SECOND), l.keyTimes(PropGroup.OPACITY)); assertEquals(0.4f, l.valueAt(Prop.OPACITY, SECOND), 0.001f)
        // Kurvanya sudah terlihat walaupun playhead masih di keyframe terakhir.
        ui.onNodeWithText("Ease in-out").performScrollTo(); tap("Ease in-out"); assertEquals(Curve.EaseInOut, s.selected!!.track(Prop.OPACITY)[0].curve)
        s.undo(); s.undo(); s.undo(); assertTrue("Satu perubahan satu undo", s.selected!!.keyframes.isEmpty())
    }

    @Test fun `transisi diarahkan dan diatur flow-nya`() {
        reels(5.0); s.select(s.comp.mainTrack[0].id); s.panel = Panel.TRANSITION; ui.waitForIdle()
        fun now() = s.comp.transitions.first { it.leftId == s.selected!!.id }
        tool("Wipe"); tap("Up"); shot("57-transisi-wipe"); assertEquals(TransitionType.WIPE to Direction.UP, now().let { it.type to it.direction })
        tap("Motion"); ui.onNodeWithText("Whip pan").performScrollTo(); tap("Whip pan"); shot("58-transisi-whip"); assertEquals(0.5f, now().blur); assertEquals("Arahnya tetap", Direction.UP, now().direction)
        tap("Flow"); assertEquals(Curve.EaseInOut, now().flow); tap("Ease in"); shot("59-transisi-flow"); assertEquals(Curve.EaseIn, now().curve)
        val steps = s.history.past.size
        ui.onNodeWithContentDescription("Speed graph, drag its two handles").performTouchInput { down(Offset(width * 0.45f, height * 0.75f)); moveBy(Offset(0f, -40f)); moveBy(Offset(0f, -40f)); up() }; ui.waitForIdle()
        assertTrue("${now().curve}", now().curve != Curve.EaseIn); assertEquals("Satu geseran satu undo", steps + 1, s.history.past.size)
        tap("Effect"); tap("Glitch"); assertEquals("Flow tetap dipakai", TransitionType.GLITCH, now().type); assertNotNull(now().curve); tap("None"); assertTrue(s.comp.transitions.none { it.leftId == s.selected!!.id })
        tap("Flow"); ui.onNodeWithText("Choose a transition first", substring = true).assertExists()
    }

    @Test fun `lirik jadi teks, lalu dibetulkan`() {
        reels(0.0); val l = s.comp.layers.first { it.type == LayerType.AUDIO }; val m = s.project.media(l.mediaId)!!; val layers = s.comp.layers.size
        // Di komputer tidak ada pengenal katanya, jadi alasannya harus terlihat. Hasilnya diisi langsung di bawah.
        s.select(l.id); ui.waitForIdle(); tool("Lyrics"); until("gagal mendengarkan") { s.message != null }; assertNull(s.panel); s.message = null
        val words = listOf(0.5 to "Play away can hide", 2.5 to "Wondering how could I", 4.5 to "Let it get this way", 8.0 to "Through all the pain")
        val heard = words.flatMap { (at, row) -> row.split(" ").mapIndexed { i, w -> Heard(seconds(at + i * 0.3), (if (i == 0) "\n" else " ") + w) } }
        s.learn(m.uri) { it.copy(lyrics = Lyrics(l.sourceIn, l.sourceOut, heard)) }; s.run { p -> p.change(s.compId, l.id) { it.copy(lyricMarks = true) } }; ui.waitForIdle()
        tool("Lyrics"); shot("63-lirik"); ui.onNodeWithText("4 lines heard", substring = true).assertExists()
        tap("Add as text"); assertEquals("Added 4 lines of text.", s.message); assertEquals(layers + 4, s.comp.layers.size); s.message = null
        tap("Edit lyrics")
        // Lirik yang panjang digulung di dalam kolomnya, jadi tombolnya tetap terlihat.
        ui.onNode(hasSetTextAction()).performTextReplacement("la la la\n".repeat(80)); ui.onNodeWithText("Save").assertIsDisplayed()
        ui.onNode(hasSetTextAction()).performTextReplacement("Lay awake at night\nWondering how could I\nLet it get this way\nThrough all the pain"); tap("Save")
        assertEquals("Updated 4 lines of text.", s.message); assertEquals("Lay awake at night", s.comp.layers.first { it.captionOf == l.id }.text!!.text); s.message = null
        ui.onNodeWithText("Update text").assertExists(); s.seek(3 * SECOND); s.panel = null; ui.waitForIdle(); shot("65-lirik-di-timeline")
        tap("Undo"); assertEquals("Play away can hide", s.comp.layers.first { it.captionOf == l.id }.text!!.text); tap("Undo"); assertEquals(layers, s.comp.layers.size)
    }

    @Test fun `scene ditandai lalu dipotong`() {
        reels(0.0); val l = s.comp.mainTrack[0]; val m = s.project.media(l.mediaId)!!; val clips = s.comp.mainTrack.size
        // Di komputer tidak ada GPU, jadi pencariannya pasti gagal dan alasannya harus terlihat. Hasilnya diisi langsung di bawah.
        s.select(l.id); ui.waitForIdle(); tool("Scenes"); until("gagal mencari") { s.message != null }; assertTrue(s.message!!, "couldn't be read" in s.message!!); assertNull(s.panel); s.message = null
        s.learn(m.uri) { it.copy(scenes = listOf(1.2, 2.7, 3.6).map(::seconds)) }; s.run { p -> p.change(s.compId, l.id) { it.copy(sceneMarks = true) } }; ui.waitForIdle()
        tool("Scenes"); shot("60-scene"); ui.onNodeWithText("3 scene changes in this clip", substring = true).assertExists()
        tap("Split at every scene"); assertEquals("Split into 4 clips.", s.message); assertEquals(clips + 3, s.comp.mainTrack.size); s.message = null; s.panel = null; shot("61-scene-dipotong")
        s.undo(); assertEquals(clips, s.comp.mainTrack.size); assertEquals(3, s.project.media(l.mediaId)!!.scenes!!.size)
    }

    @Test fun `layer yang dipotong tetap sebaris, lalu diberi transisi`() {
        reels(); val rows = s.comp.rows.size; tap("Text Beach morning, 4 s"); tap("Split at playhead"); tap("Deselect")
        assertEquals("Tidak ada baris baru", rows, s.comp.rows.size); val (a, b) = s.comp.rows.first { it.size == 2 }; shot("45-layer-dipotong")
        tap("Transition after Beach morning"); tap("Motion"); tap("Zoom in, motion blur"); shot("46-transisi-layer")
        assertEquals(Transition(a.id, b.id, TransitionType.ZOOM_IN, SECOND / 2, 0.5f, 0.5f), s.comp.transitions.last())
        tap("Zoom out"); assertEquals(TransitionType.ZOOM_OUT to 0f, s.comp.transitions.last().let { it.type to it.blur })
        tap("None"); assertEquals("Transisi di track utama tetap ada", 1, s.comp.transitions.size)
    }

    @Test fun `klip digabung ke baris layer lain dan dikeluarkan lagi`() {
        reels(9.0); s.zoom = 40f; s.clearSelection(); ui.waitForIdle(); val dp = ui.activity.resources.displayMetrics.density
        fun row(name: String) = s.comp.rows.indexOfFirst { r -> r.any { it.name == name } }
        val rows = s.comp.rows.size; val start = s.comp.layers.first { it.name == "Coffee first" }.start
        fun carry(dy: Float) = touch("Text Coffee first, 2.8 s") { down(center); advanceEventTime(700); repeat(20) { moveBy(Offset(0f, dy * dp / 20)); advanceEventTime(16) } }
        carry(36f); shot("47-gabung-baris"); assertEquals("Belum berubah sebelum dilepas", rows, s.comp.rows.size)
        touch("Text Coffee first, 2.8 s") { up() }
        assertEquals(rows - 1, s.comp.rows.size); assertEquals(row("Beach morning"), row("Coffee first")); assertEquals(start, s.comp.layers.first { it.name == "Coffee first" }.start)
        shot("48-satu-baris"); carry(-40f); touch("Text Coffee first, 2.8 s") { up() }
        assertEquals(rows, s.comp.rows.size); assertEquals(rows - 1, row("Coffee first")); assertEquals(2, s.history.past.size)
    }

    @Test fun `efek dinyalakan, diatur, dan digabung`() {
        reels(); tap("Video Morning beach, 5 s"); tool("Effects"); tap("Camera"); tap("Shake"); tap("Digital"); tap("Glitch"); shot("49-efek")
        assertEquals(listOf(Effect(EffectType.SHAKE), Effect(EffectType.GLITCH)), s.selected!!.effects)
        tap("Camera"); tap("Shake"); assertEquals(listOf(EffectType.GLITCH), s.selected!!.effects.map { it.type }); assertEquals(3, s.history.past.size)
    }

    @Test fun `tombol pindah track dan pisah suara`() {
        reels(); tap("Video Morning beach, 5 s"); tool("To layer")
        assertEquals("Morning beach", s.comp.layers.first().name); assertEquals(0L, s.selected!!.start)
        tool("To main track"); assertEquals("Morning beach", s.comp.mainTrack.first().name)
        tool("Detach audio"); assertEquals("Morning beach audio", s.selected!!.name); assertEquals(LayerType.AUDIO, s.selected!!.type)
        shot("42-suara-dipisah"); assertEquals(0f, s.comp.mainTrack.first().volume)
        tap("Video Morning beach, 5 s"); ui.onNodeWithText("Detach audio").assertDoesNotExist()
    }

    @Test fun `geser timeline memindahkan playhead dan cubit mengubah zoom`() {
        reels(); val t = s.playhead; val z = s.zoom
        touch("Music Morning acoustic, 45 s") { swipe(Offset(500f, centerY), Offset(300f, centerY), 200) }
        assertTrue(s.playhead > t); assertNull(s.selected)
        touch("Music Morning acoustic, 45 s") { pinch(Offset(450f, 20f), Offset(300f, 20f), Offset(550f, 20f), Offset(700f, 20f), 300) }
        assertTrue("Zoom ${s.zoom}", s.zoom > z * 1.5f)
    }

    @Test fun `geser dan cubit layer di preview`() {
        reels(); val w = ui.onNodeWithContentDescription("Preview").fetchSemanticsNode().size
        touch("Preview") { click(Offset(w.width * 0.5f, w.height * 0.235f)) }
        assertEquals("Beach morning", s.selected?.name)
        touch("Preview") { swipe(Offset(w.width * 0.5f, w.height * 0.24f), Offset(w.width * 0.5f, w.height * 0.6f), 300) }
        val y = s.selected!!.valueAt(Prop.Y, s.local); assertTrue("Y $y", y > 0.5f); assertEquals(1, s.history.past.size)
        touch("Preview") { pinch(center - Offset(50f, 0f), center - Offset(150f, 0f), center + Offset(50f, 0f), center + Offset(150f, 0f), 300) }
        assertTrue("Skala ${s.selected!!.scale}", s.selected!!.scale > 1.5f); assertEquals(2, s.history.past.size)
        touch("Preview") { click(Offset(w.width * 0.5f, w.height * 0.9f)) }; assertEquals("Morning beach", s.selected?.name)
    }

    @Test fun `grafik kurva dan tanda keyframe bisa digeser`() {
        reels(0.8); tap("Text Beach morning, 4 s"); s.keyGroup = PropGroup.OPACITY; s.panel = Panel.KEYFRAME; ui.waitForIdle()
        ui.onNodeWithContentDescription("Speed graph, drag its two handles").performScrollTo(); ui.waitForIdle()
        touch("Speed graph, drag its two handles") { swipe(Offset(width * 0.42f, height * 0.74f), Offset(width * 0.3f, height * 0.05f), 300) }
        val c = s.selected!!.track(Prop.OPACITY)[0].curve as Curve.Bezier; assertTrue("Pegangan $c", c.y1 > 1f); assertEquals(1, s.history.past.size)
        touch("Keyframe 0.6 s") { swipe(center, center + Offset(90f, 0f), 300) }
        assertTrue(s.selected!!.keyTimes(PropGroup.OPACITY).last() > seconds(0.7)); assertEquals(2, s.history.past.size)
    }

    @Test fun `gabung, masuk, lalu undo mengembalikan ke timeline luar`() {
        reels(); tap("Multi-select"); tap("Video Morning beach, 5 s"); s.select(s.comp.mainTrack[2].id); ui.waitForIdle(); tap("Group")
        assertTrue(s.message!!.contains("next to each other")); shot("42-tolak-gabung")
        s.select(s.comp.mainTrack[2].id); s.select(s.comp.mainTrack[1].id); ui.waitForIdle(); tap("Group"); tap("Open")
        assertEquals(2, s.path.size); assertEquals(2, s.comp.mainTrack.size)
        tap("Import"); tap("Composition"); ui.onAllNodes(hasText("Composition 1")).onLast().performClick(); ui.waitForIdle(); assertTrue(s.message!!.contains("inside itself")); shot("43-tolak-diri-sendiri")
        tap("Undo"); assertEquals("Kembali ke timeline yang masih ada", 1, s.path.size); assertEquals(3, s.comp.mainTrack.size)
    }

    @Test fun `tombol kembali menutup panel, pilihan, composition, lalu editor`() {
        app.open(app.projects[1]); s.open(s.comp.layers.last().compositionId!!); s.select(s.comp.layers[0].id); s.panel = Panel.TRANSFORM; ui.waitForIdle()
        fun back() { ui.activity.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
        back(); assertNull(s.panel); assertNotNull(s.selected); back(); assertNull(s.selected); back(); assertEquals(1, s.path.size); back(); assertNull(app.editor)
    }

    @Test fun `file hilang menahan export sampai diganti`() {
        app.open(app.projects[2]); s.select(s.comp.mainTrack[2].id); ui.waitForIdle(); tap("Export"); ui.onNodeWithText("Start export").assertIsNotEnabled(); tap("Back")
        tap("Choose file"); ui.onNodeWithText("“Opening speech.mp4” is no longer where it was. Choose a replacement file.").assertExists(); ui.onNodeWithText("From phone").assertExists()
        s.runEdit { it.relink("s-hilang", SAMPLE_VIDEOS[3]) }; ui.waitForIdle()
        assertTrue(s.message!!.contains("is shorter")); tap("Export"); ui.onNodeWithText("Start export").assertIsEnabled()
    }

    @Test fun `putar berhenti di akhir`() { reels(12.5); tap("Play"); ui.mainClock.advanceTimeBy(1500); ui.waitForIdle(); assertEquals(s.duration, s.playhead); assertTrue(!s.playing) }

    @Test fun `kelola proyek dan editan tetap ada saat layar dibuat ulang`() {
        reels(); s.select(s.comp.mainTrack[0].id); s.delete(); s.clearSelection(); app.back(); ui.waitForIdle()
        assertEquals(2, app.projects[0].root.mainTrack.size)
        tap("Menu Beach reel"); tap("Duplicate"); assertEquals("Beach reel copy", app.projects[1].name)
        tap("Menu Beach reel copy"); tap("Delete"); tap("Delete project"); assertEquals(3, app.projects.size)
        ui.activityRule.scenario.recreate(); ui.waitForIdle(); assertEquals("Tidak hilang saat layar dibuat ulang", 2, ui.activity.app.projects[0].root.mainTrack.size)
    }
}
