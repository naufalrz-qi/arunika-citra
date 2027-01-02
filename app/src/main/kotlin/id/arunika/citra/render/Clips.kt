package id.arunika.citra.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import id.arunika.citra.core.EditRejected
import id.arunika.citra.core.Media
import id.arunika.citra.core.MediaType
import id.arunika.citra.core.SECOND
import id.arunika.citra.core.fromMicros
import id.arunika.citra.core.newId
import id.arunika.citra.core.toMicros
import id.arunika.citra.engine.AudioSource
import id.arunika.citra.engine.canPlay
import java.io.File
import java.io.OutputStream
import java.util.UUID

/** File yang baru dipilih dan bisa dipakai. [note] berisi hal yang tetap perlu diketahui pengguna. */
data class Picked(val media: Media, val picture: ImageBitmap? = null, val note: String? = null)

private const val POSTER_SIDE = 1080
/** Sedikit di atas tinggi klip utama di layar HP biasa. */
private const val STRIP_HEIGHT = 120
const val STRIP_COLUMNS = 8
const val PEAKS_PER_SECOND = 50

/** Banyaknya gambar kecil sepanjang video: satu per detik, paling banyak 40. */
fun stripFrames(duration: Long): Int = (duration / SECOND).toInt().coerceIn(1, 40)

private val MediaFormat.mime: String get() = getString(MediaFormat.KEY_MIME).orEmpty()

/**
 * Aturan menerima file video atau musik, dari daftar track-nya. Ukurannya sudah mengikuti arah rekaman: video tegak
 * disimpan HP sebagai gambar rebah beserta sudut putarnya. [fileUs] dipakai kalau track-nya tidak mencatat durasi.
 */
fun describe(type: MediaType, name: String, uri: String, tracks: List<MediaFormat>, playable: (String) -> Boolean, fileUs: () -> Long): Picked {
    val video = type == MediaType.VIDEO
    val fix = if (video) "Convert it to MP4 (H.264), then try again." else "Convert it to MP3 or M4A, then try again."
    if (tracks.isEmpty()) throw EditRejected("“$name” can't be read. It's damaged, or this phone doesn't know its format. $fix")
    val own = tracks.filter { it.mime.startsWith(if (video) "video/" else "audio/") }
    if (own.isEmpty()) throw EditRejected(if (video) "“$name” has no video in it. Choose another file." else "“$name” has no sound in it. Choose another file.")
    val main = own.find { playable(it.mime) } ?: throw EditRejected("“$name” can't be used because this phone can't play its format, ${own[0].mime}. $fix")
    val us = main.getLong(MediaFormat.KEY_DURATION, 0).takeIf { it > 0 } ?: fileUs()
    if (us <= 0) throw EditRejected("“$name” can't be used because its length can't be read. $fix")
    if (!video) return Picked(Media(newId(), type, name, uri, fromMicros(us), hasAudio = true))

    val width = main.getInteger(MediaFormat.KEY_WIDTH, 0)
    val height = main.getInteger(MediaFormat.KEY_HEIGHT, 0)
    if (width <= 0 || height <= 0) throw EditRejected("“$name” can't be used because its picture size can't be read. $fix")
    val turned = main.getInteger(MediaFormat.KEY_ROTATION, 0) % 180 != 0
    val sounds = tracks.filter { it.mime.startsWith("audio/") }
    val heard = sounds.any { playable(it.mime) }
    val hdr = main.mime == MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION ||
        main.getInteger(MediaFormat.KEY_COLOR_TRANSFER, 0) in listOf(MediaFormat.COLOR_TRANSFER_ST2084, MediaFormat.COLOR_TRANSFER_HLG)
    val notes = listOfNotNull(
        if (hdr) "“$name” is an HDR video, so its colors may look different here." else null,
        if (sounds.isNotEmpty() && !heard) "This phone can't play the sound in “$name”, so it was added without sound." else null,
    )
    val media = Media(newId(), type, name, uri, fromMicros(us), if (turned) height else width, if (turned) width else height, heard)
    return Picked(media, note = notes.joinToString(" ").ifEmpty { null })
}

/** Video atau musik yang baru dipilih. Untuk video, satu gambarnya langsung dibaca sebagai bukti bahwa HP ini bisa memutarnya. */
internal fun Assets.readClip(context: Context, type: MediaType, uri: Uri): Picked {
    val name = displayName(context.contentResolver, uri)
    val tracks = try {
        val file = MediaExtractor()
        try { file.setDataSource(context, uri, null); List(file.trackCount) { file.getTrackFormat(it) } } finally { file.release() }
    } catch (e: Exception) { emptyList() }
    val found = describe(type, name, uri.toString(), tracks, ::canPlay) {
        runCatching { frames(context, uri.toString()) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() * 1000 } }.getOrDefault(0)
    }
    if (type != MediaType.VIDEO) return found
    val picture = try { poster(context, found.media, POSTER_SIDE) } catch (e: Exception) {
        throw EditRejected("“$name” can't be used because this phone couldn't read a picture from it. Convert it to MP4 (H.264), then try again.")
    }
    return found.copy(picture = picture)
}

/** Melempar kalau filenya sudah dihapus, dipindah, atau izinnya dicabut. */
internal fun checkThere(context: Context, uri: String) = context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")!!.close()

private fun <T> frames(context: Context, uri: String, read: (MediaMetadataRetriever) -> T): T =
    MediaMetadataRetriever().use { it.setDataSource(context, Uri.parse(uri)); read(it) }

/** Satu gambar yang mewakili video ini. Arahnya sudah benar, karena Android memutarnya sesuai catatan di file. */
internal fun Assets.poster(context: Context, m: Media, maxSide: Int): ImageBitmap = kept(
    File(clipCache(context, m.uri), "poster.jpg"), { image(context, it, maxSide) }, { p, out -> p.writeJpeg(out) },
) {
    val side = minOf(POSTER_SIDE, maxOf(m.width, m.height))
    frames(context, m.uri) { checkNotNull(it.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side)) { "No picture" } }.asImageBitmap()
}

/**
 * Gambar kecil sepanjang video, disusun [STRIP_COLUMNS] per baris dalam satu gambar.
 * ponytail: diambil dari frame kunci terdekat supaya cepat, jadi bisa meleset beberapa detik di video yang jarang punya frame kunci.
 */
internal fun Assets.strip(context: Context, m: Media, alive: () -> Unit): ImageBitmap = kept(
    File(clipCache(context, m.uri), "strip.jpg"), { image(context, it, Int.MAX_VALUE) }, { p, out -> p.writeJpeg(out) },
) {
    val n = stripFrames(m.duration)
    val w = (STRIP_HEIGHT * m.width / m.height).coerceIn(1, STRIP_HEIGHT * 4)
    val sheet = Bitmap.createBitmap(w * STRIP_COLUMNS, STRIP_HEIGHT * ((n + STRIP_COLUMNS - 1) / STRIP_COLUMNS), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(sheet)
    val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    frames(context, m.uri) { file ->
        var last: Bitmap? = null
        for (i in 0 until n) {
            alive()
            last = file.getScaledFrameAtTime(toMicros(m.duration) * (2 * i + 1) / (2 * n), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, w, STRIP_HEIGHT) ?: last ?: continue
            val x = i % STRIP_COLUMNS * w
            val y = i / STRIP_COLUMNS * STRIP_HEIGHT
            canvas.drawBitmap(last, null, Rect(x, y, x + w, y + STRIP_HEIGHT), smooth)
        }
        checkNotNull(last) { "No pictures" }
    }
    sheet.asImageBitmap()
}

/** Puncak suara sepanjang file, [PEAKS_PER_SECOND] angka per detik. */
internal fun wave(context: Context, m: Media, alive: () -> Unit): ByteArray = kept(File(clipCache(context, m.uri), "wave"), { it.readBytes() }, { p, out -> out.write(p) }) {
    val source = AudioSource { it.setDataSource(context, Uri.parse(m.uri), null) }
    try { source.peaks(PEAKS_PER_SECOND, (m.duration * PEAKS_PER_SECOND / SECOND).toInt() + 1, alive) } finally { source.release() }
}

/** Waktu setiap ketukan musik di file ini. */
internal fun beats(context: Context, m: Media, alive: () -> Unit): List<Long> {
    val source = AudioSource { it.setDataSource(context, Uri.parse(m.uri), null) }
    try { return source.beats(alive) } finally { source.release() }
}

/** Puncak suara tertinggi di antara dua waktu sumber, 0 sampai 1. */
fun loudest(peaks: ByteArray, from: Long, to: Long): Float {
    val a = (from * PEAKS_PER_SECOND / SECOND).toInt().coerceAtLeast(0)
    val b = (to * PEAKS_PER_SECOND / SECOND).toInt().coerceAtLeast(a)
    var top = 0
    for (i in a..minOf(b, peaks.lastIndex)) top = maxOf(top, peaks[i].toInt() and 0xFF)
    return top / 255f
}

/** Tempat menyimpan gambar kecil dan gelombang satu file. Boleh dihapus kapan saja, karena bisa dibuat lagi dari file aslinya. */
internal fun clipCache(context: Context, uri: String) = File(context.cacheDir, "media/${UUID.nameUUIDFromBytes(uri.toByteArray())}")

/** Proxy hanya untuk video yang lebih besar dari 720p. */
internal val Media.needsProxy: Boolean get() = type == MediaType.VIDEO && !missing && minOf(width, height) > 720
internal fun proxyFile(context: Context, uri: String) = File(clipCache(context, uri), "proxy.mp4")
internal fun proxyFiles(context: Context): List<File> = File(context.cacheDir, "media").listFiles().orEmpty().map { File(it, "proxy.mp4") }.filter { it.exists() }

/** Memakai simpanan di [file]. Kalau belum ada atau rusak, dibuat lagi. Gagal menyimpan, misalnya karena HP penuh, tidak menggagalkan hasilnya. */
private fun <T> kept(file: File, load: (File) -> T, save: (T, OutputStream) -> Unit, make: () -> T): T {
    if (file.exists()) runCatching { return load(file) }
    val made = make()
    runCatching {
        file.parentFile!!.mkdirs()
        // Lewat file sementara, supaya yang terputus di tengah tidak dianggap jadi.
        val temp = File.createTempFile(file.name, null, file.parentFile)
        try { temp.outputStream().use { save(made, it) }; temp.renameTo(file) } finally { temp.delete() }
    }
    return made
}

private fun Assets.image(context: Context, file: File, maxSide: Int) = loadImage(context.contentResolver, Uri.fromFile(file).toString(), maxSide)
private fun ImageBitmap.writeJpeg(out: OutputStream) = check(asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 85, out))
