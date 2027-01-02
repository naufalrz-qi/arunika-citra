package id.arunika.citra

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import id.arunika.citra.core.*
import id.arunika.citra.render.PEAKS_PER_SECOND
import id.arunika.citra.render.STRIP_COLUMNS
import id.arunika.citra.render.clipCache
import id.arunika.citra.render.describe
import id.arunika.citra.render.loudest
import id.arunika.citra.render.needsProxy
import id.arunika.citra.render.proxyFile
import id.arunika.citra.render.scene
import id.arunika.citra.render.stripFrames
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodec
import org.robolectric.shadows.ShadowMediaCodecList
import org.robolectric.shadows.ShadowMediaExtractor
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource

private const val AVC = MediaFormat.MIMETYPE_VIDEO_AVC
private const val AAC = MediaFormat.MIMETYPE_AUDIO_AAC

private fun picture(width: Int, height: Int, mime: String = AVC, seconds: Double = 12.0, turn: Int? = null, transfer: Int? = null) = MediaFormat.createVideoFormat(mime, width, height).apply {
    setLong(MediaFormat.KEY_DURATION, (seconds * 1e6).toLong())
    turn?.let { setInteger(MediaFormat.KEY_ROTATION, it) }; transfer?.let { setInteger(MediaFormat.KEY_COLOR_TRANSFER, it) }
}
private fun sound(mime: String = AAC, seconds: Double = 12.0, rate: Int = 8000) = MediaFormat.createAudioFormat(mime, rate, 1).apply { setLong(MediaFormat.KEY_DURATION, (seconds * 1e6).toLong()) }

/** Aturan menerima dan menolak file, dari daftar track-nya saja. */
@RunWith(RobolectricTestRunner::class)
class DescribeTest {
    private fun read(vararg tracks: MediaFormat, type: MediaType = MediaType.VIDEO, fileUs: Long = 0) =
        describe(type, "klip.mp4", "content://x", tracks.toList(), { it in listOf(AVC, AAC, MediaFormat.MIMETYPE_VIDEO_HEVC) }) { fileUs }
    private fun refused(vararg tracks: MediaFormat, type: MediaType = MediaType.VIDEO) =
        assertThrows(EditRejected::class.java) { read(*tracks, type = type) }.reason.also { println(it); assertTrue(it, "klip.mp4" in it) }

    @Test fun `ukuran mengikuti arah rekaman`() {
        // HP merekam tegak sebagai gambar rebah 1920 x 1080 yang harus diputar seperempat lingkaran.
        for ((turn, size) in listOf(null to (1920 to 1080), 0 to (1920 to 1080), 90 to (1080 to 1920), 180 to (1920 to 1080), 270 to (1080 to 1920)))
            assertEquals("Diputar $turn", size, read(picture(1920, 1080, turn = turn)).media.let { it.width to it.height })
        val m = read(picture(1920, 1080, turn = 90)).media; val p = newProject("Tegak", 1080, 1920, 30)
        assertEquals("Rekaman tegak memenuhi kanvas tegak", 1f to 1f, p.layerFrom(m).let { it.width to it.height })
    }

    @Test fun `durasi dan suara dibaca dari file`() {
        val m = read(picture(1280, 720, seconds = 12.5), sound()).media
        assertEquals(seconds(12.5), m.duration); assertTrue(m.hasAudio); assertFalse(read(picture(1280, 720)).media.hasAudio)
        assertEquals("Track tanpa durasi memakai durasi filenya", 7 * SECOND, read(picture(1280, 720, seconds = 0.0), fileUs = 7_000_000).media.duration)
        assertEquals("Rekaman 5 jam", 5 * 3600 * SECOND, read(picture(1280, 720, seconds = 18000.0)).media.duration)
        val music = read(sound(seconds = 180.0), type = MediaType.AUDIO).media
        assertEquals(180 * SECOND, music.duration); assertTrue(music.hasAudio); assertEquals(LayerType.AUDIO, newProject("x", 100, 100, 30).layerFrom(music).type)
    }

    @Test fun `HDR dan suara yang tidak bisa diputar diterima dengan peringatan`() {
        assertNull(read(picture(1920, 1080, transfer = MediaFormat.COLOR_TRANSFER_SDR_VIDEO), sound()).note)
        for (t in listOf(MediaFormat.COLOR_TRANSFER_HLG, MediaFormat.COLOR_TRANSFER_ST2084)) assertTrue("HDR video" in read(picture(1920, 1080, transfer = t)).note!!)
        val silent = read(picture(1920, 1080), sound("audio/ac3")); assertFalse(silent.media.hasAudio); assertTrue("without sound" in silent.note!!)
        val dolby = read(picture(1920, 1080, "video/dolby-vision"), picture(1920, 1080, MediaFormat.MIMETYPE_VIDEO_HEVC, turn = 90))
        assertEquals("Track kedua yang bisa diputar", 1080, dolby.media.width)
    }

    @Test fun `yang tidak bisa dipakai ditolak dengan nama dan alasannya`() {
        assertTrue("damaged" in refused()); assertTrue("no video" in refused(sound())); assertTrue("no sound" in refused(picture(10, 10), type = MediaType.AUDIO))
        assertTrue("video/av01" in refused(picture(1920, 1080, "video/av01"))); assertTrue("length" in refused(picture(1920, 1080, seconds = 0.0))); assertTrue("size" in refused(picture(0, 0)))
    }
}

/** Dari pemilih file sampai timeline. Decoder dan pembaca filenya tiruan, karena yang asli hanya ada di HP. */
class MediaTest : Shots() {
    private val s get() = app.editor!!
    private val context get() = org.robolectric.RuntimeEnvironment.getApplication()
    private fun held() = context.contentResolver.persistedUriPermissions.map { it.uri.toString() }
    private fun uri(name: String) = Uri.parse("content://galeri.uji/media/$name")
    private fun source(uri: Uri) = DataSource.toDataSource(context, uri, null)

    override fun before() {
        super.before(); Gallery.gone.clear()
        Robolectric.buildContentProvider(Gallery::class.java).create("galeri.uji")
        // Daftarnya disimpan sekali baca, dan sisa kerja test sebelumnya bisa sudah membacanya saat masih kosong.
        ShadowMediaCodecList.reset()
        for (mime in listOf(AVC, AAC)) {
            val format = if (mime == AVC) picture(1920, 1080) else sound()
            val able = MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(format).setProfileLevels(arrayOf(MediaCodecInfo.CodecProfileLevel())).apply { if (mime == AVC) setColorFormats(intArrayOf(1)) }.build()
            ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName("uji.$mime").setCapabilities(able).build())
        }
        ShadowMediaCodec.addDecoder(AAC, ShadowMediaCodec.CodecConfig(1 shl 20, 1 shl 20) { input, output -> output.put(input) })
    }

    /** Video di galeri HP. Isinya berubah sepanjang waktu, dan [turn] seperti yang dicatat kamera. */
    private fun film(name: String, seconds: Int, turn: Int, scene: String, vararg more: MediaFormat, transfer: Int? = null): Uri {
        val uri = uri(name); val (w, h) = if (turn % 180 == 0) 1920 to 1080 else 1080 to 1920
        ShadowMediaExtractor.addTrack(source(uri), picture(1920, 1080, seconds = seconds.toDouble(), turn = turn, transfer = transfer), ByteArray(0))
        for (f in more) ShadowMediaExtractor.addTrack(source(uri), f, tone(seconds))
        ShadowMediaMetadataRetriever.addScaledFrame(source(uri), -1, 1080, 1080, scene(scene, w * 1080 / 1920, h * 1080 / 1920).asAndroidBitmap())
        val n = stripFrames(seconds * SECOND)
        for (i in 0 until n) ShadowMediaMetadataRetriever.addScaledFrame(source(uri), seconds * 1_000_000L * (2 * i + 1) / (2 * n), 120 * w / h, 120, scene(scene, 120 * w / h, 120, i * 1f).asAndroidBitmap())
        return uri
    }

    /** Nada 100 Hz: setengah pertama keras, setengah kedua pelan. */
    private fun tone(seconds: Int): ByteArray = ByteBuffer.allocate(seconds * 16000).order(ByteOrder.nativeOrder()).apply {
        for (i in 0 until seconds * 8000) putShort((sin(2 * PI * 100 * i / 8000) * if (i < seconds * 4000) 32000 else 6400).toInt().toShort())
    }.array()

    /** Mengetuk "From phone", lalu memilih [uri] di pemilih file milik Android. */
    private fun pick(vararg uris: Uri): Intent {
        tap("From phone"); val asked = shadowOf(ui.activity).nextStartedActivityForResult.intent
        ui.activityRule.scenario.onActivity { shadowOf(it).receiveResult(asked, Activity.RESULT_OK, Intent().apply { clipData = ClipData.newRawUri(null, uris[0]).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } }; data = uris[0] }) }
        until("file dibaca") { s.panel == null || s.message != null }; until("gambar kecil dan gelombang") { !app.readingMedia }
        return asked
    }
    private fun choose(tab: String, vararg uris: Uri): Intent { s.clearSelection(); s.panel = Panel.IMPORT; ui.waitForIdle(); tap(tab); return pick(*uris) }
    private fun reopened(): AppModel = AppModel(context).also { a -> until("aplikasi terbuka lagi") { !a.loading } }

    @Test fun `beberapa video sekaligus masuk berurutan dalam satu undo`() {
        val a = film("satu.mp4", 4, 0, "contoh:pantai"); val b = film("dua.mp4", 5, 0, "contoh:kota"); val c = film("tiga.mp4", 6, 0, "contoh:kopi")
        app.create(newProject("Banyak", 1080, 1920, 30)); choose("Video", a, b, c); until("semua masuk") { s.panel == null }
        fun names() = s.comp.mainTrack.map { it.name }
        assertEquals(listOf("satu", "dua", "tiga"), names()); assertEquals(1, s.history.past.size); assertEquals(0L, s.playhead); assertNull(s.message)
        // Di tengah timeline, ketiganya masuk bersama setelah klip di playhead. File yang sama tidak dicatat dua kali.
        s.seek(seconds(3.0)); choose("Video", b, a); until("masuk lagi") { s.panel == null }
        assertEquals(listOf("satu", "dua", "satu", "dua", "tiga"), names()); assertEquals(3, s.project.media.size); assertEquals(4 * SECOND, s.playhead)
        s.undo(); s.undo(); assertTrue(s.comp.all.isEmpty())
        // Sebagai layer, satu file satu baris, mulai bergantian.
        s.panel = Panel.IMPORT; ui.waitForIdle(); tap("Layer"); pick(a, b); until("jadi layer") { s.panel == null }
        assertEquals(listOf(0L, 4 * SECOND), s.comp.layers.map { it.start }); assertEquals("Semuanya sebaris", 1, s.comp.rows.size)
    }

    @Test fun `rekaman tegak dan rebah, musik, lalu dibuka lagi`() {
        val tall = film("tegak.mp4", 12, 90, "contoh:pantai", sound()); val wide = film("rebah.mp4", 9, 0, "contoh:kota")
        app.create(newProject("Liburan", 1080, 1920, 30)); ui.waitForIdle()
        val asked = choose("Video", tall); assertEquals("video/*", asked.type); assertEquals(MediaStore.ACTION_PICK_IMAGES, asked.action); assertNull(s.message)
        choose("Video", wide); s.seek(0)
        val music = uri("lagu.m4a"); ShadowMediaExtractor.addTrack(source(music), sound(seconds = 30.0), tone(30))
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, choose("Music", music).action)

        val (a, b, c) = s.project.media
        assertEquals(listOf(1080 to 1920, 1920 to 1080), listOf(a, b).map { it.width to it.height }); assertEquals(listOf(true, false, true), listOf(a, b, c).map { it.hasAudio })
        assertEquals(listOf("tegak", "rebah"), s.comp.mainTrack.map { it.name }); assertEquals(30 * SECOND, s.comp.layers.single().duration(30))
        assertEquals(listOf(tall, wide, music).map { "$it" }, held())
        assertEquals("Video rebah muat di kanvas tegak tanpa gepeng", 0.3164f, s.comp.mainTrack[1].height, 0.001f)

        val strip = app.assets.strips[a.uri]!!; assertEquals("12 gambar tegak setinggi 120, 8 per baris", 67 * STRIP_COLUMNS to 240, strip.width to strip.height)
        for (m in listOf(a, c)) {
            val peaks = app.assets.waves[m.uri]!!; assertEquals((m.duration / SECOND).toInt() * PEAKS_PER_SECOND + 1, peaks.size)
            assertEquals("Setengah pertama keras", 0.98f, loudest(peaks, SECOND, 2 * SECOND), 0.02f); assertEquals("Setengah kedua pelan", 0.2f, loudest(peaks, m.duration * 3 / 4, m.duration * 3 / 4 + SECOND), 0.02f)
        }
        s.clearSelection(); s.seek(6 * SECOND); shot("90-video-tegak"); s.seek(16 * SECOND); shot("90b-video-rebah")
        s.panel = Panel.IMPORT; shot("91-impor-video"); tap("Music"); shot("91b-impor-musik")

        val project = s.project.id; app.back(); app.leave()
        // Simpanannya dipakai lagi, jadi videonya tidak perlu dibaca ulang.
        ShadowMediaMetadataRetriever.reset(); val again = reopened(); again.open(again.projects.first { it.id == project }); until("dibaca lagi") { !again.readingMedia }
        assertEquals(emptyList<Media>(), again.editor!!.project.missingMedia())
        assertEquals(setOf(a.uri, b.uri), again.assets.strips.keys.toSet()); assertEquals(setOf(a.uri, c.uri), again.assets.waves.keys.toSet()); assertEquals(1080, again.assets.bitmaps[b.uri]!!.width)
    }

    /** Ketukan pendek 120 kali per menit, mulai detik 0,3. */
    private fun clicks(seconds: Int): ByteArray = ByteBuffer.allocate(seconds * 16000).order(ByteOrder.nativeOrder()).apply {
        for (i in 0 until seconds * 8000) { val t = (i / 8000.0 - 0.3).let { if (it < 0) 9.0 else it % 0.5 }; putShort((sin(2 * PI * 180 * t) * 24000 * kotlin.math.exp(-t * 30)).toInt().toShort()) }
    }.array()

    @Test fun `ketukan musik ditandai dan potongan dipindah ke sana`() {
        app.create(newProject("Ketukan", 1080, 1920, 30)); choose("Video", film("satu.mp4", 20, 0, "contoh:pantai"), film("dua.mp4", 20, 0, "contoh:kota"), film("tiga.mp4", 20, 0, "contoh:kopi")); until("semua masuk") { s.panel == null }; s.seek(0)
        val music = uri("lagu.m4a"); ShadowMediaExtractor.addTrack(source(music), sound(seconds = 30.0), clicks(30)); choose("Music", music)
        // Potongannya sengaja tidak pas.
        for (l in s.comp.mainTrack) s.run { it.trimEnd(s.compId, l.id, seconds(-16.6)) }
        val song = s.comp.layers.single(); val steps = s.history.past.size; s.select(song.id); ui.waitForIdle(); tap("Beats"); until("ketukan ditemukan") { s.selected?.beatStep == 2 }; ui.waitForIdle()
        val marks = s.project.marksOf(s.selected!!); assertEquals(60.0, marks.size.toDouble(), 1.0); assertEquals(0.3, marks[0].toDouble() / SECOND, 0.034); assertEquals(0.5, (marks[10] - marks[0]) / 10.0 / SECOND, 0.004)
        ui.onNodeWithText("About 120 beats per minute", substring = true).assertExists(); shot("96-ketukan"); assertEquals("Satu langkah undo", steps + 1, s.history.past.size)
        ui.onNodeWithText("Move cuts to the beat").performScrollTo(); tap("Move cuts to the beat"); assertEquals("Moved 2 cuts to the beat.", s.message)
        for (l in s.comp.mainTrack.take(2)) assertTrue(s.comp.endOf(l.id, 30) in s.project.marksOf(s.selected!!))
        s.panel = null; s.message = null; shot("97-ketukan-timeline"); s.undo(); s.undo(); assertEquals(0, s.selected!!.beatStep); assertEquals("Ketukannya tetap dikenal", 60, s.project.media.last().beats!!.size)
        tap("Beats"); tap("Every 4"); shot("98-ketukan-jarang"); assertEquals(8, s.selected!!.beatStep); assertEquals(2.0, s.project.marksOf(s.selected!!).let { it[1] - it[0] }.toDouble() / SECOND, 0.04)
    }

    @Test fun `suara tanpa ketukan dijelaskan`() {
        app.create(newProject("Bicara", 1080, 1920, 30)); val voice = uri("suara.m4a"); ShadowMediaExtractor.addTrack(source(voice), sound(seconds = 10.0), tone(10)); choose("Music", voice)
        s.select(s.comp.layers.single().id); ui.waitForIdle(); tap("Beats"); until("selesai dicari") { s.project.media.single().beats != null }; ui.waitForIdle()
        ui.onNodeWithText("No steady beat was found", substring = true).assertExists(); assertEquals(0, s.selected!!.beatStep)
    }

    @Test fun `proxy yang sudah ada dipakai lagi, dan bisa dihapus dari Settings`() {
        val f = film("besar.mp4", 5, 0, "contoh:kota"); val proxy = proxyFile(ui.activity, "$f").apply { parentFile!!.mkdirs(); writeText("proxy") }
        app.create(newProject("Proxy", 1920, 1080, 30)); ui.waitForIdle(); choose("Video", f)
        until("proxy lama ditemukan") { app.assets.proxies["$f"] == proxy.path }
        assertTrue("video 720p tidak butuh proxy", s.project.media.single().needsProxy && !s.project.media.single().copy(width = 1280, height = 720).needsProxy)
        app.go(Screen.SETTINGS); ui.waitForIdle(); ui.onNodeWithText("Delete all proxies").performScrollTo(); tap("Delete all proxies")
        until("proxy terhapus") { !proxy.exists() }
        assertTrue(app.assets.proxies.isEmpty()); app.back(); ui.waitForIdle()
        assertFalse("tidak langsung dibuat lagi", "can't make a proxy" in EventLog.read(ui.activity))
    }

    @Test fun `file yang sama tidak dicatat dua kali`() {
        val f = film("sama.mp4", 5, 0, "contoh:kota"); app.create(newProject("Dobel", 1920, 1080, 30)); ui.waitForIdle()
        choose("Video", f); choose("Video", f); assertEquals(1, s.project.media.size); assertEquals(2, s.comp.mainTrack.size)
    }

    @Test fun `yang ditolak tidak mengubah proyek, dan HDR diberi peringatan`() {
        app.create(newProject("Tolak", 1080, 1920, 30)); ui.waitForIdle(); val before = s.project
        choose("Video", uri("rusak.avi")); assertTrue(s.message!!, "“rusak.avi” can't be read" in s.message!!); shot("92-tolak-video")
        val new = uri("baru.mkv"); ShadowMediaExtractor.addTrack(source(new), picture(1920, 1080, "video/av01"), ByteArray(0))
        choose("Video", new); assertTrue(s.message!!, "video/av01" in s.message!!)
        val blind = uri("gelap.mp4"); ShadowMediaExtractor.addTrack(source(blind), picture(1920, 1080), ByteArray(0))
        choose("Video", blind); assertTrue(s.message!!, "couldn't read a picture" in s.message!!); assertEquals(before, s.project)
        choose("Video", film("hdr.mp4", 5, 90, "contoh:panggung", transfer = MediaFormat.COLOR_TRANSFER_HLG)); assertTrue(s.message!!, "HDR video" in s.message!!); assertEquals(1, s.comp.mainTrack.size); shot("93-hdr")
    }

    @Test fun `video yang hilang ditandai, lalu diganti yang lebih pendek`() {
        val lost = film("hilang.mp4", 12, 90, "contoh:pantai", sound()); app.create(newProject("Hilang", 1080, 1920, 30)); ui.waitForIdle(); choose("Video", lost)
        val id = s.project.id; app.back(); Gallery.gone += lost; app.open(app.projects.first { it.id == id }); until("ditandai hilang") { s.project.missingMedia().isNotEmpty() }
        assertFalse("Bukan langkah undo", s.history.canUndo); s.select(s.comp.mainTrack[0].id); shot("94-video-hilang")
        tap("Choose file"); ui.onNodeWithText("“hilang.mp4” is no longer where it was. Choose a replacement file.").assertExists()
        pick(film("pengganti.mp4", 5, 0, "contoh:kota")); assertTrue(s.message!!, "is shorter" in s.message!!)
        val m = s.project.media.single(); assertEquals("pengganti.mp4", m.name); assertFalse(m.missing); assertEquals(5 * SECOND, s.comp.mainTrack[0].duration(30)); assertEquals(0.3164f, s.comp.mainTrack[0].height, 0.001f)
        shot("95-video-diganti"); s.undo(); assertEquals("hilang.mp4", s.project.missingMedia().single().name)
    }

    @Test fun `izin yang tidak dipakai proyek mana pun dilepas saat aplikasi dibuka`() {
        val keep = film("dipakai.mp4", 5, 0, "contoh:kota"); val drop = film("dihapus.mp4", 5, 0, "contoh:kota")
        app.create(newProject("Tetap", 1920, 1080, 30)); ui.waitForIdle(); choose("Video", keep); app.back()
        app.create(newProject("Dihapus", 1920, 1080, 30)); ui.waitForIdle(); choose("Video", drop); app.back(); ui.waitForIdle()
        app.delete(app.projects.first { it.name == "Dihapus" }.id); app.leave(); assertTrue(clipCache(context, "$drop").exists())
        reopened(); assertEquals(listOf("$keep"), held()); assertFalse(clipCache(context, "$drop").exists()); assertTrue(clipCache(context, "$keep").exists())
        // Satu proyek yang tidak terbaca bisa saja memakai file mana pun, jadi tidak ada izin yang dilepas.
        context.contentResolver.takePersistableUriPermission(drop, Intent.FLAG_GRANT_READ_URI_PERMISSION); File(context.filesDir, "projects/rusak").mkdirs(); File(context.filesDir, "projects/rusak/project.json").writeText("{")
        reopened(); assertEquals(setOf("$keep", "$drop"), held().toSet())
    }
}
