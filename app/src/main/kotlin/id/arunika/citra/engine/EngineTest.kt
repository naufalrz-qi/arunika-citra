package id.arunika.citra.engine

import android.app.ActivityManager
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodecList
import android.media.MediaFormat
import android.opengl.GLES30
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.Process
import android.provider.MediaStore
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import id.arunika.citra.BuildConfig
import id.arunika.citra.core.LayerType
import id.arunika.citra.core.Project
import id.arunika.citra.render.Assets
import id.arunika.citra.render.Renderer
import java.io.File
import java.nio.ByteBuffer
import java.time.Instant
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs

const val PREVIEW_WIDTH = 540
const val PREVIEW_HEIGHT = 960

/**
 * Tahap 0 di PRD: membuat video uji, memutarnya, meng-export-nya, lalu memeriksa hasilnya, semuanya di HP ini.
 * Laporan ditulis ke file sebelum setiap tahap, jadi kalau aplikasinya mati mendadak, tahap terakhirnya tetap ketahuan.
 */
class EngineTest(context: Context) {
    private class Stopped : Exception()

    private val app = context.applicationContext
    private val renderer = Renderer(Assets())
    private val saved = File(app.filesDir, "engine.txt")
    private val folder = File(app.cacheDir, "engine")
    private val clip = File(folder, "clip.mp4")
    private val proxy = File(folder, "proxy.mp4")
    private val result = File(folder, "export.mp4")
    private var worker: Thread? = null
    @Volatile private var stopping = false

    /** Tahap yang sedang jalan, atau null kalau tes tidak sedang berjalan. */
    var stage by mutableStateOf<String?>(null); private set
    var progress by mutableFloatStateOf(0f); private set
    var report by mutableStateOf(saved.takeIf { it.exists() }?.readText()); private set
    var canSave by mutableStateOf(false); private set

    fun start(surface: Surface) {
        if (stage != null) return
        stopping = false; canSave = false; stage = "Starting"
        worker = thread(name = "engine") { run(surface) }
    }

    /** Menunggu sebentar, karena surface tidak boleh hilang selagi masih digambari. */
    fun stop() { stopping = true; worker?.join(3_000) }

    fun close() { stop(); folder.deleteRecursively() }

    private fun run(surface: Surface) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
        val lines = mutableListOf(runCatching(::phone).getOrElse { "Phone details unavailable: $it" })
        val callbacks = HandlerThread("frames").apply { start() }
        val memory = MemoryWatch(app)
        var gl: Gl? = null

        fun publish() { report = lines.joinToString("\n").also(saved::writeText) }
        fun step(name: String, body: () -> List<String>) {
            stage = name; progress = 0f
            lines += "\n$name: started"; publish()
            memory.reset()
            val began = System.nanoTime()
            val found = try { body() } catch (e: Stopped) { throw e } catch (e: Throwable) {
                listOf("FAIL  $e", e.stackTrace.take(8).joinToString("\n") { "  at $it" })
            }
            lines[lines.lastIndex] = "\n$name, ${(System.nanoTime() - began) / 1_000_000_000} s, heat ${heat()}"
            lines += found; publish()
        }

        try {
            folder.deleteRecursively(); folder.mkdirs()
            val handler = Handler(callbacks.looper)
            step("Setup") {
                check(folder.usableSpace > 500_000_000) { "Free up at least 500 MB of storage first" }
                gl = Gl()
                listOf("GPU: ${GLES30.glGetString(GLES30.GL_RENDERER)}, ${GLES30.glGetString(GLES30.GL_VERSION)}")
            }
            val g = gl
            if (g != null) {
                step("Make 1080p test video") { makeClip(g) }
                step("Make 540p proxy") { listOf(render(g, plain(), proxy, PREVIEW_WIDTH, PREVIEW_HEIGHT, 4_000_000, handler)) }
                step("Preview") { preview(g, surface, handler, memory) + memory.line(500) }
                step("Export 1080p") { listOf(render(g, testScene(clip.path), result, 1080, 1920, 10_000_000, handler)) + memory.line(600) }
                canSave = result.length() > 0
                step("Check test video") { inspect(g, clip, 10 * TEST_FPS, handler) }
                step("Check export") { inspect(g, result, TEST_FRAMES, handler) }
            }
        } catch (e: Stopped) {
            lines += "Stopped before it finished."
        } finally {
            memory.stop(); callbacks.quitSafely(); runCatching { gl?.release() }
            clip.delete(); proxy.delete()
            publish(); stage = null
        }
    }

    private fun tick(frame: Int, total: Int) {
        if (stopping) throw Stopped()
        if (frame % 15 == 0) progress = frame.toFloat() / total
    }

    /** Hanya video paling bawah tanpa apa pun di atasnya, untuk membuat proxy. */
    private fun plain(): Project = testScene(clip.path).let { p ->
        p.copy(compositions = listOf(p.root.copy(mainTrack = p.root.mainTrack.map { it.copy(volume = 1f) }, layers = emptyList())))
    }

    private fun write(gl: Gl, file: File, w: Int, h: Int, bitRate: Int, draw: (Int) -> Unit, sound: (Long, FloatArray) -> Unit): String {
        val began = System.nanoTime()
        val out = Exporter(gl, file, w, h, TEST_FPS, bitRate)
        try {
            out.begin()
            val block = RATE / TEST_FPS
            val mix = FloatArray(block * 2)
            val pcm = ShortArray(block * 2)
            for (n in 0 until TEST_FRAMES) {
                tick(n, TEST_FRAMES)
                draw(n); out.send(n)
                mix.fill(0f); sound(n.toLong() * block, mix); toPcm(mix, pcm, mix.size)
                out.sound(pcm, block)
            }
            gl.finish(); out.finish()
        } finally { out.release() }
        val fps = TEST_FRAMES / ((System.nanoTime() - began) / 1e9)
        return "Encoder ${out.name}, ${number(fps)} frames per second, ${file.length() / 1_000_000} MB"
    }

    private fun makeClip(gl: Gl): List<String> {
        val pattern = Program(VERTEX, TEST_PATTERN)
        try {
            return listOf(write(gl, clip, 1080, 1920, 12_000_000, { n ->
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0); GLES30.glViewport(0, 0, 1080, 1920); GLES30.glDisable(GLES30.GL_BLEND)
                whole(pattern, 1080f, 1920f, SAME)
                GLES30.glUniform1i(pattern["uFrame"], n)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            }) { at, mix -> for (i in 0 until mix.size / 2) { val s = beep(at + i) / 32768f; mix[i * 2] = s; mix[i * 2 + 1] = s } })
        } finally { pattern.release() }
    }

    private fun whole(s: Program, w: Float, h: Float, matrix: FloatArray) {
        s.use()
        GLES30.glUniform2f(s["uCanvas"], w, h); GLES30.glUniform4f(s["uBox"], w / 2, h / 2, w, h)
        GLES30.glUniform2f(s["uTurn"], 1f, 0f); GLES30.glUniform1f(s["uPad"], 0f)
        GLES30.glUniformMatrix4fv(s["uTex"], 1, false, matrix, 0)
    }

    private fun <T> withScene(p: Project, w: Int, h: Int, handler: Handler, body: (Compositor, Map<String, VideoSource>) -> T): T {
        val videos = LinkedHashMap<String, VideoSource>()
        val c = Compositor(w, h, renderer)
        try {
            for (l in p.root.all) if (l.type == LayerType.VIDEO) videos[l.id] = VideoSource(p.media(l.mediaId)!!.uri, handler)
            return body(c, videos)
        } finally { videos.values.forEach(VideoSource::release); c.release() }
    }

    private fun render(gl: Gl, p: Project, file: File, w: Int, h: Int, bitRate: Int, handler: Handler): String = withScene(p, w, h, handler) { c, videos ->
        val sounds = ArrayList<Pair<AudioSource, Float>>()
        try {
            for (l in p.root.all) if (l.type == LayerType.VIDEO) sounds += AudioSource(p.media(l.mediaId)!!.uri) to l.volume
            write(gl, file, w, h, bitRate, { n -> c.draw(p, "root", n * p.frame, videos); c.show(w, h) }) { at, mix ->
                for ((s, gain) in sounds) s.mix(mix, at, mix.size / 2, gain)
            }
        } finally { sounds.forEach { it.first.release() } }
    }

    private fun preview(gl: Gl, surface: Surface, handler: Handler, memory: MemoryWatch): List<String> = withScene(testScene(proxy.path), PREVIEW_WIDTH, PREVIEW_HEIGHT, handler) { c, videos ->
        val p = testScene(proxy.path)
        val window = gl.window(surface)
        try {
            gl.use(window)
            // Frame pertama selalu lambat karena shader dan teks baru disiapkan. Pemutar sungguhan melakukannya sebelum tombol putar ditekan.
            c.draw(p, "root", 0, videos); c.show(PREVIEW_WIDTH, PREVIEW_HEIGHT); gl.finish()
            val warmUp = c.waitedNs
            val pace = Pace(System.nanoTime() + 200_000_000, TEST_FRAMES, TEST_FPS)
            val times = ArrayList<Long>(TEST_FRAMES)
            while (true) {
                val n = pace.next(System.nanoTime()) ?: break
                tick(n, TEST_FRAMES)
                if (n == TEST_FRAMES / 2) memory.askSystem()
                // Boleh menyiapkan sampai 2 frame lebih awal, supaya satu frame yang berat tidak langsung terlihat patah.
                val early = pace.due(n) - 2_000_000_000L / TEST_FPS - System.nanoTime()
                if (early > 0) Thread.sleep(early / 1_000_000, (early % 1_000_000).toInt())
                val began = System.nanoTime()
                c.draw(p, "root", n * p.frame, videos); gl.finish()
                times += System.nanoTime() - began
                // Bagian ini bisa ikut menunggu giliran layar, jadi tidak masuk hitungan waktu per frame.
                c.show(PREVIEW_WIDTH, PREVIEW_HEIGHT); gl.finish()
                pace.ready(n, System.nanoTime())
                gl.present(window, pace.due(n))
            }
            fun ms(ns: Long) = number(ns / 1e6)
            listOf(
                verdict(pace.late <= TEST_FRAMES / 20, "${pace.late} of $TEST_FRAMES frames late (max ${TEST_FRAMES / 20}), ${pace.skipped} of them skipped"),
                "Frame time: ${ms(percentile(times, 0.5))} ms typical, ${ms(percentile(times, 0.95))} ms at 95%, ${ms(times.max())} ms worst, limit ${ms(1_000_000_000L / TEST_FPS)} ms",
                "Waiting for decoders: ${ms((c.waitedNs - warmUp) / times.size)} ms per frame. Decoder ${videos.values.first().name}",
            )
        } finally { gl.drop(window) }
    }

    /** Membaca ulang [frames] frame pertama sebuah file: nomor framenya, lalu jarak setiap kilat ke bunyinya. */
    private fun inspect(gl: Gl, file: File, frames: Int, handler: Handler): List<String> {
        val reader = Program(VERTEX, layerShader(video = true))
        val page = Page(STRIP_CELLS, 1)
        val video = VideoSource(file.path, handler)
        val flashes = ArrayList<Long>()
        var wrong = 0
        var first = ""
        try {
            val cells = ByteArray(STRIP_CELLS * 4)
            val buffer = ByteBuffer.allocateDirect(cells.size)
            val crop = floatArrayOf(STRIP[2], 0f, 0f, 0f, 0f, STRIP[3], 0f, 0f, 0f, 0f, 1f, 0f, STRIP[0], STRIP[1], 0f, 1f)
            val matrix = FloatArray(16)
            for (n in 0 until frames) {
                tick(n, frames)
                // Tengah frame, supaya pembulatan waktu tidak menggeser hasilnya.
                video.request((2L * n + 1) * 1_000_000 / (2 * TEST_FPS)); video.latch()
                page.bind(); GLES30.glDisable(GLES30.GL_BLEND)
                android.opengl.Matrix.multiplyMM(matrix, 0, video.matrix, 0, crop, 0)
                whole(reader, STRIP_CELLS.toFloat(), 1f, matrix)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(VIDEO_TEXTURE, video.texture)
                GLES30.glUniform1f(reader["uAlpha"], 1f)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
                buffer.clear()
                GLES30.glReadPixels(0, 0, STRIP_CELLS, 1, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buffer)
                buffer.get(cells)
                val seen = frameNumber(cells)
                if (seen != n) { if (wrong++ == 0) first = ". First: frame $n shows $seen" }
                if (isFlash(cells)) flashes += video.shownUs
            }
        } finally { video.release(); page.release(); reader.release() }

        val delays = soundDelays(flashes, onsets(mono(file, frames / TEST_FPS)))
        val heard = delays.filterNotNull()
        val worst = heard.maxByOrNull { abs(it) } ?: 0
        val expected = frames / TEST_FPS
        return listOf(
            verdict(wrong == 0, "$wrong of $frames frames wrong$first"),
            verdict(
                heard.size == expected && abs(worst) <= 40_000,
                "Sound is ${number(percentile(heard, 0.5) / 1e3)} ms late, worst ${number(worst / 1e3)} ms (max 40, minus means early). ${heard.size} of $expected beeps matched",
            ),
        )
    }

    private fun mono(file: File, seconds: Int): FloatArray {
        val source = AudioSource(file.path)
        try {
            val all = FloatArray(seconds * RATE)
            val part = FloatArray(RATE * 2)
            for (s in 0 until seconds) {
                part.fill(0f); source.mix(part, s.toLong() * RATE, RATE, 1f)
                for (i in 0 until RATE) all[s * RATE + i] = part[i * 2]
            }
            return all
        } finally { source.release() }
    }

    /** Menyalin hasil export ke galeri. Android 10 ke atas tidak butuh izin untuk file buatan aplikasi sendiri. */
    fun saveToGallery() {
        val video = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "Arunika Citra engine test.mp4"); put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Arunika Citra"); put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val store = app.contentResolver
        val uri = checkNotNull(store.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), video)) { "The gallery refused the file" }
        try {
            store.openOutputStream(uri)!!.use { out -> result.inputStream().use { it.copyTo(out) } }
            store.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) { store.delete(uri, null, null); throw e }
        canSave = false
    }

    private fun heat() = when (app.getSystemService(PowerManager::class.java).currentThermalStatus) {
        PowerManager.THERMAL_STATUS_NONE -> "normal"; PowerManager.THERMAL_STATUS_LIGHT -> "light"; PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
        else -> "severe"
    }

    private fun phone(): String {
        val ram = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isHardwareAccelerated && !it.isAlias }.flatMap { c ->
            c.supportedTypes.filter { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) || it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true) }
                .map { "${c.name}: up to ${c.getCapabilitiesForType(it).maxSupportedInstances} at once" }
        }
        return "Arunika Citra ${BuildConfig.VERSION_NAME} engine test\n${Instant.now()} (UTC)\n" +
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${ram / 1_000_000} MB RAM\n${codecs.joinToString("\n")}"
    }
}

private fun number(x: Double) = String.format(Locale.US, "%.1f", x)
private fun verdict(pass: Boolean, text: String) = (if (pass) "PASS  " else "FAIL  ") + text

/**
 * Mencatat pemakaian memori tertinggi setiap detik. Angka yang boleh dibaca aplikasi sendiri bisa tidak mencakup memori grafis.
 * Karena itu selisihnya diambil dari angka sistem, yang oleh Android hanya diperbarui sekitar 5 menit sekali.
 */
private class MemoryWatch(context: Context) {
    private val manager = context.getSystemService(ActivityManager::class.java)
    @Volatile private var peakKb = 0
    @Volatile private var running = true
    @Volatile private var asked = false
    @Volatile private var hiddenKb = 0
    @Volatile private var seen = "not measured"

    init {
        thread(name = "memory", priority = Thread.MIN_PRIORITY) {
            val info = Debug.MemoryInfo()
            while (running) {
                Debug.getMemoryInfo(info)
                peakKb = maxOf(peakKb, info.totalPss)
                if (asked) {
                    asked = false
                    val system = manager.getProcessMemoryInfo(intArrayOf(Process.myPid())).first()
                    hiddenKb = (graphics(system) - graphics(info)).coerceAtLeast(0)
                    seen = "${graphics(info) / 1000} MB by the app, ${graphics(system) / 1000} MB by Android"
                }
                runCatching { Thread.sleep(1_000) }
            }
        }
    }

    private fun graphics(m: Debug.MemoryInfo) = m.getMemoryStat("summary.graphics")?.toIntOrNull() ?: 0

    fun reset() { peakKb = 0 }
    /** Meminta angka sistem satu kali. Panggil selagi video sedang diputar. */
    fun askSystem() { asked = true }
    fun stop() { running = false }

    fun line(maxMb: Int): String {
        val total = (peakKb + hiddenKb) / 1000
        return verdict(total <= maxMb, "Memory peaked at $total MB (max $maxMb), graphics during preview: $seen")
    }
}
