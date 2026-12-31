package id.arunika.citra

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import id.arunika.citra.core.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration

/** Yang dilakukan pengguna dibandingkan dengan yang benar-benar ada di disk. */
class StorageTest : Shots() {
    private val s get() = app.editor!!
    private fun json(p: Project, name: String = "project.json") = File(app.files.folder(p.id), name)
    private fun saved(id: String) = (app.files.open(id) as? Opened.Ready)?.project
    private fun Project.timeless() = copy(updatedAt = 0)
    /** Memajukan jam aplikasi. Penulisannya sendiri di thread lain, jadi ditunggu lewat [written]. */
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun saves() = EventLog.read(ui.activity).lines().count { " save: " in it }
    /** Ditunggu lewat catatan kejadian. Di Windows, file yang sedang dibaca test tidak bisa diganti oleh aplikasi. */
    private fun written(work: () -> Unit) { val before = saves(); work(); until("tersimpan") { saves() > before } }
    private fun reels() { app.open(app.projects[0]); s.seek(SECOND); ui.waitForIdle() }

    /** Aplikasi yang dibuka lagi setelah ditutup paksa: tidak ada yang tersisa selain isi disk. */
    private fun reopened(): AppModel = AppModel(ui.activity.application).also { a -> until("aplikasi terbuka lagi") { !a.loading } }

    @Test fun `edit terakhir tersimpan 0,3 detik kemudian dan ada lagi setelah ditutup paksa`() {
        reels(); val id = s.project.id; val before = json(s.project).readText()
        s.split(); s.select(s.comp.mainTrack[0].id); s.delete()
        pass(290); Thread.sleep(100); assertEquals("Belum waktunya", before, json(s.project).readText())
        written { pass(20) }
        val again = reopened().projects.first { it.id == id }
        assertEquals(s.project.timeless(), again.timeless()); assertTrue("Waktu ubahnya ikut maju", again.updatedAt > s.project.updatedAt)
        assertEquals("Versi sebelumnya jadi cadangan", before, json(s.project, "project.backup.json").readText())
    }

    @Test fun `gestur panjang tetap tersimpan sebelum 1 detik`() {
        reels(); s.select(s.comp.mainTrack[0].id); val id = s.project.id
        val from = SystemClock.uptimeMillis(); var i = 0
        // Jari bergerak setiap 20 ms sampai hampir 1 detik, jadi tidak pernah ada jeda 0,3 detik.
        written { while (SystemClock.uptimeMillis() - from < 920) { s.liveSelected { it.copy(x = 0.5f + ++i / 1000f) }; pass(20) } }
        val took = SystemClock.uptimeMillis() - from; assertTrue("$took ms", took <= 1000)
        assertTrue("Yang tersimpan editan dari tengah gestur", saved(id)!!.root.mainTrack[0].x in 0.51f..0.5f + i / 1000f)
        assertEquals("Belum menjadi langkah undo", 0, s.history.past.size)
        written { repeat(3) { s.liveSelected { it.copy(x = 0.9f) }; pass(50) }; s.done(); pass(300) }
        assertEquals("Akhir gestur", 0.9f, saved(id)!!.root.mainTrack[0].x)
    }

    @Test fun `undo juga tersimpan, dan tanpa edit tidak ada yang ditulis`() {
        reels(); val id = s.project.id; val original = s.project; val file = json(original); val before = file.lastModified() to file.readText()
        s.seek(2 * SECOND); s.select(s.comp.mainTrack[1].id); pass(2000); app.back(); app.leave()
        assertEquals(before, file.lastModified() to file.readText())
        written { reels(); s.split(); pass(300) }; assertEquals(4, saved(id)!!.root.mainTrack.size)
        written { s.undo(); pass(300) }; assertEquals(original.timeless(), saved(id)!!.timeless())
    }

    @Test fun `ditinggalkan sebelum 0,3 detik pun tersimpan`() {
        reels(); s.split()
        ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(4, saved(app.projects[0].id)!!.root.mainTrack.size)
    }

    @Test fun `buat, ganti nama, duplikat, dan hapus berlaku di disk`() {
        fun disk() = reopened().projects.map { it.name }
        tap("New project"); ui.onNode(hasSetTextAction()).performTextReplacement("Baru"); tap("Create project"); val id = s.project.id; tap("Back to projects")
        app.leave(); assertEquals("Baru", saved(id)?.name)
        app.rename(app.projects[0], " Nama lain "); app.duplicate(app.projects[0]); app.delete(app.projects.first { it.name == "Beach reel" }.id); app.leave()
        assertEquals(setOf("Nama lain", "Nama lain copy", "Animated title", "Event recap"), disk().toSet())
        assertEquals("Yang terakhir diubah di atas", "Nama lain", disk().first { it != "Nama lain copy" })
        val copy = app.projects[1]; app.open(copy); s.add(textLayer("Hanya di salinan", 0), main = false); app.back(); app.leave()
        assertEquals(listOf(0, 1), listOf(id, copy.id).map { saved(it)!!.root.layers.size })
    }

    @Test fun `gambar dan font dimuat lagi, dan gambar yang hilang ditandai`() {
        reels(); val font = File(System.getProperty("robolectric.nativeruntime.fontdir")!!).listFiles()!!.first { it.name == "DroidSansMono.ttf" }
        val (path, file) = app.files.newFont(s.project.id)
        val added = app.assets.readFont(ui.activity.contentResolver, Uri.fromFile(font), path, file)
        val photo = File(ui.activity.cacheDir, "foto.png").apply { writeBytes(File(Uri.parse(SAMPLE_IMAGES[0].uri).path!!).readBytes()) }
        val (media, bitmap) = app.assets.readImage(ui.activity.contentResolver, Uri.fromFile(photo)); app.assets.bitmaps[media.uri] = bitmap
        s.run { it.copy(fonts = it.fonts + added) }; s.add(textLayer("Font sendiri", 0, style = TextStyle("", added.id)), main = false); s.add(s.project.layerFrom(media), main = true, media)
        val id = s.project.id; app.back(); app.duplicate(app.projects[0]); app.leave()

        val again = reopened(); val p = again.projects.first { it.id == id }; val copy = again.projects.first { it.name == "Beach reel copy" }
        assertTrue("Font terpasang", again.assets.typeface(added.id) != android.graphics.Typeface.DEFAULT)
        for (x in listOf(p, copy)) assertTrue("Font ada di folder ${x.name}", File(again.files.folder(x.id), added.path).exists())
        until("gambar kecil untuk daftar") { again.assets.bitmaps[media.uri]?.width == 256 }
        again.open(p); until("gambar penuh di editor") { again.assets.bitmaps[media.uri]?.width == 1920 }
        assertEquals(emptyList<Media>(), again.editor!!.project.missingMedia()); again.back(); again.leave()

        until("tidak ada lagi yang membaca fotonya") { photo.delete() }; val lost = reopened(); lost.open(lost.projects.first { it.id == id }); until("ditandai hilang") { lost.editor!!.project.missingMedia().isNotEmpty() }
        assertTrue(lost.editor!!.project.missingMedia().single().name.endsWith("foto.png")); assertFalse("Bukan langkah undo", lost.editor!!.history.canUndo)
        assertTrue("Font aslinya tidak dipakai lagi", file.exists() && lost.assets.typeface(added.id) != android.graphics.Typeface.DEFAULT)
    }

    /** Sama seperti pemilih foto: gambarnya datang lewat content provider milik aplikasi lain. */
    class Gallery : ContentProvider() {
        override fun onCreate() = true
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(File(Uri.parse(SAMPLE_IMAGES[0].uri).path!!), ParcelFileDescriptor.MODE_READ_ONLY)
        override fun getType(uri: Uri) = "image/png"
        override fun query(uri: Uri, a: Array<String>?, b: String?, c: Array<String>?, d: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, a: String?, b: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, a: String?, b: Array<String>?) = 0
    }

    @Test fun `izin baca foto diminta bertahan`() {
        Robolectric.buildContentProvider(Gallery::class.java).create("galeri.uji")
        val uri = Uri.parse("content://galeri.uji/foto/1"); val resolver = ui.activity.contentResolver
        val (media, _) = app.assets.readImage(resolver, uri); assertTrue(app.assets.keepAccess(resolver, uri))
        assertEquals(uri.toString(), media.uri); assertEquals(listOf(uri), resolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri })
    }

    @Test fun `gagal menyimpan diberitahukan, lalu dicoba lagi`() {
        reels(); val id = s.project.id; val blocked = File(json(s.project).path + ".tmp").apply { mkdirs() }.also { File(it, "isi").writeText("") }
        s.split(); pass(300); until("pesan gagal") { s.message?.contains("couldn't be saved") == true }; shot("81-gagal-simpan")
        app.back(); shot("82-gagal-simpan-daftar"); ui.onNodeWithText("couldn't be saved", substring = true).assertExists()
        assertEquals(3, saved(id)!!.root.mainTrack.size); blocked.deleteRecursively()
        app.leave(); until("pesan hilang") { app.problem == null }; assertEquals(4, saved(id)!!.root.mainTrack.size)
    }

    @Test fun `catatan kejadian berisi buka, simpan, export, dan error, lalu bisa dibagikan`() {
        reels(); s.split(); pass(300); app.leave(); tap("Export"); tap("Start simulated export"); ui.mainClock.advanceTimeBy(8000); ui.waitForIdle(); app.back(); app.back()
        app.go(Screen.SETTINGS); ui.waitForIdle(); ui.onNodeWithText("Share log").performScrollTo(); shot("83-pengaturan-catatan"); tap("Share log")
        val text = shadowOf(ui.activity).nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!.getStringExtra(Intent.EXTRA_TEXT)!!
        println(text)
        for (what in listOf("start", "open", "save", "export")) assertTrue("$what tidak ada", Regex("""(?m)^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d+Z $what: """).containsMatchIn(text))
        assertFalse("Nama proyek tidak ikut dicatat", "Beach reel" in text)
        repeat(3000) { app.log("save", "baris $it ".repeat(6)) }
        EventLog.read(ui.activity).let { assertTrue("${it.length}", it.length in 40_000..110_000 && "baris 2999" in it) }
    }
}

/** HP yang berisi satu proyek rusak yang punya cadangan, satu yang rusak total, dan satu dari versi yang lebih baru. */
class BrokenFilesTest : Shots() {
    private val good = sampleProjects()
    private fun file(p: Project, name: String) = File(ui.activity.filesDir, "projects/${p.id}/$name")
    private lateinit var newer: File

    override fun before() {
        install(good); install(good.map { it.copy(name = "Versi baru") })
        val folder = File(org.robolectric.RuntimeEnvironment.getApplication().filesDir, "projects")
        File(folder, "${good[0].id}/project.json").run { writeText(readText().take(500)) }
        for (name in listOf("project.json", "project.backup.json")) File(folder, "${good[1].id}/$name").writeText("")
        newer = File(folder, "${good[2].id}/project.json").apply { writeText("""{"schemaVersion":2,"name":"Event recap"}""") }
    }

    @Test fun `cadangan dibuka dan waktunya terlihat`() {
        shot("80-daftar-rusak"); assertEquals(listOf(good[0]), app.projects); val time = id.arunika.citra.ui.moment(good[0].updatedAt)
        ui.onNodeWithText("Using the backup from $time", substring = true).assertExists()
        tap("Beach reel"); assertTrue(app.editor!!.message!!, app.editor!!.message!!.contains(time)); shot("80b-cadangan-dibuka")
        app.editor!!.let { it.seek(SECOND); it.split() }; app.back(); app.leave(); until("tersimpan lagi") { app.restored.isEmpty() }
        assertEquals("Cadangan yang baik tidak tertimpa file rusak", good[0], decodeProject(file(good[0], "project.backup.json").readText()))
        assertEquals(1, app.projects.size); ui.onNodeWithText("Using the backup", substring = true).assertDoesNotExist()
    }

    @Test fun `versi lebih baru ditolak dan filenya tidak berubah`() {
        val before = newer.readText() to newer.lastModified()
        ui.onNodeWithText("Update the app to open it", substring = true).assertExists(); tap("Event recap"); assertEquals(Screen.PROJECTS, app.screen)
        ui.onNodeWithContentDescription("Delete Event recap").assertDoesNotExist(); app.leave()
        assertEquals(before, newer.readText() to newer.lastModified())
    }

    @Test fun `yang rusak total bisa dihapus`() {
        ui.onNodeWithContentDescription("Delete Damaged project").assertIsEnabled(); tap("Delete Damaged project"); tap("Delete project"); app.leave()
        assertFalse(file(good[1], "project.json").parentFile!!.exists()); assertEquals(1, app.unreadable.size); assertNotNull(app.files.open(good[0].id))
    }
}

class EmptyPhoneTest : Shots() {
    override fun before() = Unit

    @Test fun `daftar kosong mengajak membuat proyek`() {
        ui.onNodeWithText("No projects yet").assertExists(); shot("00-kosong"); tap("New project"); tap("Create project"); assertEquals(1, app.projects.size)
    }
}
