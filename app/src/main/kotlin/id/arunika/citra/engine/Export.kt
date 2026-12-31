package id.arunika.citra.engine

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaMuxer
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import id.arunika.citra.EventLog
import id.arunika.citra.core.ExportPreset
import id.arunika.citra.core.Media
import id.arunika.citra.core.MediaType
import id.arunika.citra.core.Mixer
import id.arunika.citra.core.Project
import id.arunika.citra.core.RATE
import id.arunika.citra.core.frameTicks
import id.arunika.citra.core.missingBytes
import id.arunika.citra.core.strands
import id.arunika.citra.render.Assets
import id.arunika.citra.render.MAX_IMAGE_SIDE
import id.arunika.citra.render.Renderer
import id.arunika.citra.render.THUMB_SIDE
import java.io.File
import java.io.FileDescriptor
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Gagal dengan pesan yang boleh dibaca pengguna: penyebabnya dan cara memperbaikinya. */
class ExportFailed(message: String, cause: Throwable? = null) : Exception(message, cause)

typealias Render = (Context, Project, ExportPreset, Assets, FileDescriptor, alive: (Float) -> Unit) -> String

/**
 * Satu export, dari dimulai sampai hasilnya dilihat pengguna. Disimpan di luar layar, karena tetap jalan saat layarnya ditutup.
 * Yang di-export adalah salinan proyek saat tombolnya ditekan, jadi proyeknya sendiri tidak pernah disentuh.
 */
class Export private constructor(val project: Project, val preset: ExportPreset, private val assets: Assets, private val render: Render) {
    private class Stopped : Exception()

    var progress by mutableFloatStateOf(0f); private set
    var running by mutableStateOf(true); private set
    var stopping by mutableStateOf(false); private set
    /** Folder hasilnya, kalau berhasil. */
    var saved by mutableStateOf<String?>(null); private set
    /** Alasan gagal, untuk pengguna. Kosong juga setelah [running] berakhir berarti dibatalkan. */
    var problem by mutableStateOf<String?>(null); private set
    @Volatile private var reason: String? = null

    /** Berhenti di frame berikutnya. [reason] diisi kalau bukan pengguna yang membatalkan. */
    fun cancel(reason: String? = null) { this.reason = reason; stopping = true }

    /** Mengerjakan export di thread ini sampai selesai, gagal, atau batal. [step] dipanggil setiap kemajuannya bertambah 1%. */
    internal fun work(context: Context, step: (Float) -> Unit) {
        val began = System.nanoTime()
        fun log(what: String, detail: String) = EventLog.add(context, what, "${project.id} ${preset.name} $detail")
        fun alive(done: Float) {
            if (stopping) throw Stopped()
            if (done - progress >= 0.01f) { progress = done; step(done) }
        }
        log("export", "started")
        try {
            val audio = preset == ExportPreset.AUDIO
            var encoder = ""
            val folder = intoGallery(context, fileName(project.name, if (audio) "m4a" else "mp4"), audio) {
                encoder = render(context, project, preset, assets, it, ::alive)
                alive(1f)
            }
            saved = folder
            log("export", "finished in ${(System.nanoTime() - began) / 1_000_000_000} s, $encoder")
        } catch (e: Stopped) {
            problem = reason
            log("export", "cancelled at ${(progress * 100).toInt()}%${if (reason != null) " by Android" else ""}")
        } catch (e: Throwable) {
            // Pesan untuk pengguna memuat nama file, dan itu tidak boleh masuk catatan.
            val cause = if (e is ExportFailed) e.cause ?: e.javaClass.simpleName else e
            log("error", "export: $cause ${e.stackTrace.take(3).joinToString(" < ")}")
            problem = (e as? ExportFailed)?.message ?: "The export stopped because of an error. Close other apps, check your free storage, and try again."
        }
    }

    internal fun finish() { running = false; if (saved == null && problem == null && current === this) current = null }

    internal fun fail(message: String) { problem = message; finish() }

    companion object {
        var current by mutableStateOf<Export?>(null); private set

        /** [free] adalah ruang kosong di penyimpanan galeri. */
        fun start(context: Context, p: Project, preset: ExportPreset, assets: Assets, free: Long = context.getExternalFilesDir(null)?.usableSpace ?: 0, render: Render = ::renderProject) {
            if (current?.running == true) return
            val job = Export(p, preset, assets.originals(), render)
            current = job
            val missing = missingBytes(preset.estimatedBytes(p), free)
            if (missing > 0) {
                EventLog.add(context, "error", "${p.id} ${preset.name} export: $missing bytes short")
                return job.fail("Not enough free storage. Free up ${(missing + 999_999) / 1_000_000} MB more, then try again.")
            }
            try { context.startForegroundService(Intent(context, ExportService::class.java)) } catch (e: RuntimeException) { job.refused(context, e) }
        }

        /** Hasil atau pesan gagalnya sudah dilihat. */
        fun dismiss() { if (current?.running == false) current = null }
    }

    /** Android menolak layanan latar depan, misalnya karena jatah 6 jam per hari sudah habis. */
    internal fun refused(context: Context, e: RuntimeException) {
        EventLog.add(context, "error", "${project.id} export refused: $e")
        fail("Android didn't allow the export to start. Keep the app open and try again.")
    }
}

private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss")

/** Waktunya ikut di nama, karena Android menolak nama yang sama setelah sekitar 30 file. */
internal fun fileName(project: String, extension: String, now: LocalDateTime = LocalDateTime.now()): String {
    val safe = project.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").trim(' ', '.').take(60)
    return "${safe.ifEmpty { "Video" }} ${STAMP.format(now)}.$extension"
}

/** Alamat file yang sedang ditulis, supaya tetap bisa dihapus kalau aplikasinya mati di tengah export. */
private fun unfinished(context: Context) = File(context.filesDir, "export.txt")

/** Menghapus file setengah jadi dari export yang terputus karena aplikasinya mati. */
fun discardUnfinished(context: Context) {
    val note = unfinished(context)
    if (Export.current?.running == true || !note.exists()) return
    runCatching { context.contentResolver.delete(Uri.parse(note.readText()), null, null) }
    note.delete()
}

/**
 * Membuat file di galeri, lalu mengisinya lewat [fill]. Aplikasi lain baru bisa melihatnya setelah selesai, dan kalau [fill] gagal filenya dihapus.
 * Ditulis langsung di tempatnya, jadi tidak butuh ruang dua kali. Android 10 ke atas tidak butuh izin untuk file buatan sendiri.
 */
fun intoGallery(context: Context, name: String, audio: Boolean, fill: (FileDescriptor) -> Unit): String {
    val folder = if (audio) "Music/Arunika Citra" else "Movies/Arunika Citra"
    val values = ContentValues().apply {
        put(MediaColumns.DISPLAY_NAME, name); put(MediaColumns.MIME_TYPE, if (audio) "audio/mp4" else "video/mp4")
        put(MediaColumns.RELATIVE_PATH, folder); put(MediaColumns.IS_PENDING, 1)
    }
    val store = context.contentResolver
    val note = unfinished(context)
    val table = if (audio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val uri = checkNotNull(store.insert(table, values)) { "The gallery refused the file" }
    try {
        note.writeText("$uri")
        checkNotNull(store.openFileDescriptor(uri, "rw")) { "The gallery gave no file" }.use { fill(it.fileDescriptor) }
        check(store.update(uri, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null) > 0) { "The file is gone from the gallery" }
        note.delete()
    } catch (e: Throwable) {
        runCatching { store.delete(uri, null, null); note.delete() }
        throw e
    }
    return folder
}

/** Selama ini decoder yang gagal dicoba lagi, karena bisa saja baru dilepas oleh preview atau dipakai aplikasi lain sebentar. */
private const val PATIENCE_NS = 10_000_000_000L

/**
 * Menggambar dan mencampur seluruh proyek ke [file]. Videonya dari file asli, karena [assets] tidak memuat proxy.
 * [alive] menerima kemajuannya di setiap frame, dan boleh melempar untuk membatalkan. Mengembalikan nama encoder-nya.
 */
fun renderProject(context: Context, p: Project, preset: ExportPreset, assets: Assets, file: FileDescriptor, alive: (Float) -> Unit): String {
    fun unreadable(m: Media, e: Throwable): Nothing = throw ExportFailed("“${m.name}” can't be read. Check that the file is still on this phone, or replace the clip, then try again.", e)
    val root = p.rootCompositionId
    val fps = preset.fps(p)
    val frame = frameTicks(fps)
    val total = ((p.duration + frame - 1) / frame).toInt()
    val (w, h) = preset.size(p)
    val callbacks = HandlerThread("export frames").apply { start() }
    val failed = HashMap<Media, Throwable>()
    val sound = Mixer(p.strands(root), { m, from -> AudioSource(from) { it.setDataSource(context, Uri.parse(m.uri), null) } }) { m, e -> unreadable(m, e) }
    var gl: Gl? = null
    var videos: Videos? = null
    var canvas: Compositor? = null
    var out: Exporter? = null
    try {
        if (preset != ExportPreset.AUDIO) {
            // Yang sudah ada bisa jadi versi kecil untuk daftar proyek, atau belum selesai dibaca.
            for (m in p.usedMedia()) if (m.type == MediaType.IMAGE && (assets.bitmaps[m.uri]?.let { maxOf(it.width, it.height) } ?: 0) <= THUMB_SIDE) {
                assets.bitmaps[m.uri] = try { assets.loadImage(context.contentResolver, m.uri, MAX_IMAGE_SIDE) } catch (e: Exception) { unreadable(m, e) }
            }
            gl = Gl()
            videos = Videos(context, assets, Handler(callbacks.looper), fps) { m, e -> failed[m] = e }
            canvas = Compositor(w, h, Renderer(assets))
        }
        out = try { Exporter(gl, MediaMuxer(file, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4), w, h, fps, preset.bitRate(p).toInt()) } catch (e: Exception) {
            throw ExportFailed(if (gl == null) "This phone couldn't start its audio encoder. Close other apps and try again." else "This phone couldn't make a $w × $h video. Close other video apps, or choose a smaller size.", e)
        }
        if (videos != null) out.begin()
        val block = RATE / fps
        val mix = FloatArray(block * 2)
        val pcm = ShortArray(block * 2)
        for (n in 0L until total) {
            alive(n.toFloat() / total)
            if (videos != null && canvas != null) {
                val limit = System.nanoTime() + PATIENCE_NS
                while (!videos.show(p, root, n, 1_000_000_000L) || videos.stuck > 0) {
                    alive(0f)
                    if (System.nanoTime() > limit) failed.entries.firstOrNull()?.let { (m, e) -> unreadable(m, e) } ?: error("${videos.name} gave no picture for frame $n")
                    if (videos.stuck > 0) Thread.sleep(100)
                }
                failed.clear()
                canvas.draw(p, root, n * frame, videos); canvas.show(w, h)
                out.send(n * 1_000_000_000L / fps)
                videos.ahead(p, root, n)
            }
            mix.fill(0f); sound.mix(mix, n * block, block); toPcm(mix, pcm, mix.size)
            out.sound(pcm, block)
        }
        gl?.finish(); out.finish()
        return out.name
    } finally {
        sound.release(); runCatching { out?.release() }; videos?.release(); runCatching { canvas?.release() }; runCatching { gl?.release() }
        callbacks.quitSafely()
    }
}
