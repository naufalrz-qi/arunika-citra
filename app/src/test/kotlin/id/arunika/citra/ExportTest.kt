package id.arunika.citra

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ServiceInfo
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore.MediaColumns
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import id.arunika.citra.core.ExportPreset
import id.arunika.citra.core.MediaType
import id.arunika.citra.core.SECOND
import id.arunika.citra.engine.Export
import id.arunika.citra.engine.ExportFailed
import id.arunika.citra.engine.Render
import id.arunika.citra.engine.fileName
import id.arunika.citra.render.THUMB_SIDE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.LocalDateTime
import java.util.concurrent.Semaphore

/** Galeri HP tiruan: satu baris dan satu file untuk setiap uri. */
class PhoneGallery : ContentProvider() {
    override fun onCreate() = true
    private fun file(uri: Uri) = File(context!!.cacheDir, "galeri-${uri.lastPathSegment}")
    override fun insert(uri: Uri, values: ContentValues?): Uri = Uri.withAppendedPath(uri, "${++last}").also { rows[it] = ContentValues(values) }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor { check(uri in rows); return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.parseMode(mode)) }
    override fun update(uri: Uri, values: ContentValues?, a: String?, b: Array<String>?): Int { rows[uri]?.putAll(values) ?: return 0; written = file(uri).readText(); return 1 }
    override fun delete(uri: Uri, a: String?, b: Array<String>?): Int = if (rows.remove(uri) != null) { file(uri).delete(); 1 } else 0
    override fun query(uri: Uri, a: Array<String>?, b: String?, c: Array<String>?, d: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    companion object { val rows = LinkedHashMap<Uri, ContentValues>(); var written = ""; private var last = 0 }
}

/** Dari tombol Export sampai file di galeri. Encoder hanya ada di HP, jadi di sini gambarnya diganti dengan tulisan biasa. */
class ExportTest : Shots() {
    private val s get() = app.editor!!
    private val device get() = RuntimeEnvironment.getApplication()
    private val notes get() = shadowOf(device.getSystemService(NotificationManager::class.java)).allNotifications
    private fun Notification.says(key: String) = extras.getCharSequence(key).toString()
    private val gate = Semaphore(0)

    /** Berhenti di 40% sampai [gate] dibuka. */
    private val writing: Render = { _, _, _, _, file, alive ->
        FileOutputStream(file).write("separuh".toByteArray())
        for (i in 0..99) { if (i == 41) gate.acquire(); alive(i / 100f) }
        FileOutputStream(file).write(" selesai".toByteArray()); "encoder uji"
    }

    override fun before() {
        super.before(); PhoneGallery.rows.clear(); PhoneGallery.written = ""
        Robolectric.buildContentProvider(PhoneGallery::class.java).create("media")
    }

    private fun begin(preset: ExportPreset = ExportPreset.P1080_30, render: Render = writing) {
        app.open(app.projects[0]); app.go(Screen.EXPORT); Export.start(device, s.project, preset, app.assets, Long.MAX_VALUE, render)
    }
    private fun waiting() = until("40%") { (Export.current?.progress ?: 0f) >= 0.4f && gate.hasQueuedThreads() }
    private fun ended() = until("export berakhir") { Export.current?.running != true }
    private fun log() = EventLog.read(ui.activity)

    @Test fun `berhasil masuk galeri, dan baru terlihat setelah selesai`() {
        begin(); val before = s.project; val saved = File(app.files.folder(before.id), "project.json").readText()
        val service = serve(); waiting()
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING, service.foregroundServiceType)
        val row = PhoneGallery.rows.values.single(); assertEquals("Belum terlihat aplikasi lain", 1, row.getAsInteger(MediaColumns.IS_PENDING))
        assertTrue("${PhoneGallery.rows.keys}", "video/media" in "${PhoneGallery.rows.keys.single()}")
        assertEquals("Movies/Arunika Citra" to "video/mp4", row.getAsString(MediaColumns.RELATIVE_PATH) to row.getAsString(MediaColumns.MIME_TYPE))
        assertTrue(row.getAsString(MediaColumns.DISPLAY_NAME), Regex("Beach reel .+\\.mp4").matches(row.getAsString(MediaColumns.DISPLAY_NAME)))
        val note = shadowOf(service).lastForegroundNotification
        assertEquals("Exporting “Beach reel”", note.says(Notification.EXTRA_TITLE)); assertEquals("Cancel", note.actions.single().title)
        ui.onNodeWithText("Exporting 1080p 30 fps, 40%").assertExists(); shot("62-export-berjalan")

        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
        assertTrue("Kembali tidak menghentikan export", Export.current!!.running); assertEquals(Screen.EXPORT, app.screen)

        gate.release(); ended()
        assertEquals(0, row.getAsInteger(MediaColumns.IS_PENDING)); assertEquals("separuh selesai", PhoneGallery.written)
        ui.onNodeWithText("Export complete").assertExists(); ui.onNodeWithText("“Beach reel” is in Movies/Arunika Citra on this phone.").assertExists(); shot("63-export-selesai")
        assertEquals("Hasilnya sudah terlihat di layar", 0, notes.size); assertTrue(shadowOf(service).isStoppedBySelf); assertTrue("encoder uji" in log())
        tap("Back to editor"); assertEquals(Screen.EDITOR, app.screen); assertNull(Export.current)
        assertEquals("Proyek tidak berubah", before, s.project); assertEquals(saved, File(app.files.folder(before.id), "project.json").readText())
    }

    @Test fun `dibatalkan dari layar atau notifikasi, file setengah jadi dihapus`() {
        for (fromNote in listOf(false, true)) {
            begin(); val before = s.project; val service = serve(); waiting(); assertEquals(1, PhoneGallery.rows.size)
            if (fromNote) { val cancel = shadowOf(shadowOf(service).lastForegroundNotification.actions.single().actionIntent).savedIntent; ui.runOnUiThread { service.onStartCommand(cancel, 0, 2) } }
            else { tap("Cancel"); ui.onNodeWithText("Cancelling…").assertExists() }
            gate.release(); ended()
            assertTrue("File dihapus", PhoneGallery.rows.isEmpty()); assertFalse(File(device.filesDir, "export.txt").exists()); assertEquals(0, notes.size)
            ui.onNodeWithText("Start export").assertIsEnabled(); assertEquals(before, s.project); assertTrue("cancelled at 4" in log())
            tap("Back"); app.back(); ui.waitForIdle()
        }
    }

    @Test fun `gagal di tengah, file setengah jadi dihapus dan alasannya terlihat`() {
        begin { _, _, _, _, file, alive -> FileOutputStream(file).write(1); alive(0.5f); throw IOException("ENOSPC") }
        val before = s.project; serve(); ended()
        assertTrue(PhoneGallery.rows.isEmpty()); assertEquals(before, s.project); assertTrue("ENOSPC" in log())
        ui.onNodeWithText("The export stopped because of an error. Close other apps, check your free storage, and try again.").assertExists(); ui.onNodeWithText("Start export").assertIsEnabled(); shot("64-export-gagal")
        tap("Back"); assertEquals(Screen.EDITOR, app.screen); tap("Export"); ui.onNodeWithText("The export stopped", substring = true).assertDoesNotExist()
        // Nama file pengguna boleh tampil di layar, tetapi tidak boleh masuk catatan.
        Export.start(device, s.project, ExportPreset.P720_30, app.assets, Long.MAX_VALUE) { _, _, _, _, _, _ -> throw ExportFailed("“rahasia.mp4” can't be read.", IOException("EACCES")) }
        serve(); ended(); ui.onNodeWithText("“rahasia.mp4” can't be read.").assertExists(); assertTrue("EACCES" in log()); assertFalse("rahasia" in log())
    }

    @Test fun `ruang kurang ditolak sebelum mulai, dengan kekurangannya dalam MB`() {
        app.open(app.projects[0]); app.go(Screen.EXPORT); val need = ExportPreset.P1080_60.estimatedBytes(s.project) * 12 / 10
        Export.start(device, s.project, ExportPreset.P1080_60, app.assets, need - 7_500_000); ui.waitForIdle()
        ui.onNodeWithText("Not enough free storage. Free up 8 MB more, then try again.").assertExists(); shot("65-export-ruang-kurang")
        assertTrue(PhoneGallery.rows.isEmpty()); assertNull("Layanan tidak dimulai", shadowOf(device).nextStartedService)
        Export.start(device, s.project, ExportPreset.P1080_60, app.assets, need); assertTrue("Pas cukup", Export.current!!.running); assertNotNull(shadowOf(device).nextStartedService)
    }

    @Test fun `audio saja masuk folder musik`() {
        begin(ExportPreset.AUDIO); gate.release(); serve(); ended(); val (uri, row) = PhoneGallery.rows.entries.single()
        assertTrue("$uri", "audio/media" in "$uri"); assertEquals("Music/Arunika Citra", row.getAsString(MediaColumns.RELATIVE_PATH)); assertTrue(row.getAsString(MediaColumns.DISPLAY_NAME).endsWith(".m4a"))
    }

    @Test fun `export yang masih jalan terlihat lagi setelah aplikasi dibuka ulang`() {
        begin(); serve(); waiting(); app.back(); app.back(); ui.waitForIdle(); assertNull(app.editor)
        ui.onNodeWithText("Exporting 1080p 30 fps, 40%").assertExists()
        gate.release(); ended(); tap("Done"); ui.onNodeWithText("New project").assertExists()
    }

    @Test fun `file dari export yang terputus dihapus saat aplikasi dibuka lagi`() {
        val left = device.contentResolver.insert(Uri.parse("content://media/external_primary/video/media"), ContentValues())!!; File(device.filesDir, "export.txt").writeText("$left")
        AppModel(device).also { a -> until("terbuka lagi") { !a.loading } }
        assertTrue(PhoneGallery.rows.isEmpty()); assertFalse(File(device.filesDir, "export.txt").exists())
    }

    @Test fun `izin notifikasi baru diminta saat export dimulai`() {
        shadowOf(device).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.open(app.projects[0]); app.go(Screen.EXPORT); ui.waitForIdle(); assertNull(shadowOf(ui.activity).lastRequestedPermission)
        tap("Start export"); assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(ui.activity).lastRequestedPermission.requestedPermissions.toList())
    }

    /** Tanpa encoder dan GPU, mesin yang sebenarnya pasti gagal. Yang diuji: gagalnya rapi sampai ke layar. */
    @Test fun `mesin sungguhan yang gagal tetap membersihkan file`() {
        app.open(app.projects[0]); tap("Export"); ui.onNodeWithText("Start export").assertIsEnabled(); tap("Start export"); serve(); ended()
        assertNotNull(Export.current!!.problem); println(Export.current!!.problem); assertTrue("File dihapus", PhoneGallery.rows.isEmpty()); assertTrue(log(), Regex("error: \\S+ P1080_30 export: ").containsMatchIn(log()))
    }

    @Test fun `gambar untuk export dari file asli, bukan proxy`() {
        val video = s0().media.first { it.type == MediaType.VIDEO }; app.assets.proxies[video.uri] = "proxy.mp4"
        val copy = app.assets.originals(); assertTrue(copy.proxies.isEmpty()); assertEquals(app.assets.bitmaps.toMap(), copy.bitmaps.toMap())
        app.assets.bitmaps.clear(); assertTrue("Tidak ikut kosong", copy.bitmaps.values.any { maxOf(it.width, it.height) > THUMB_SIDE })
    }
    private fun s0() = app.projects[0]

    @Test fun `nama file aman untuk penyimpanan`() {
        val at = LocalDateTime.of(2026, 1, 2, 3, 4, 5)
        assertEquals("a b  c 2026-01-02 03.04.05.mp4", fileName("..a/b:?c. ", "mp4", at)); assertEquals("Video 2026-01-02 03.04.05.m4a", fileName("  ", "m4a", at))
        assertTrue(fileName("x".repeat(500), "mp4", at).length < 100)
    }

    @Test fun `file hilang tetap menahan export`() {
        app.open(app.projects[2]); app.go(Screen.EXPORT); ui.waitForIdle(); ui.onNodeWithText("Start export").assertIsNotEnabled(); assertTrue(s.duration > SECOND)
    }
}
