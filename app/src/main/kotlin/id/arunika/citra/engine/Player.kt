package id.arunika.citra.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.net.Uri
import android.opengl.EGLSurface
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import id.arunika.citra.core.Mixer
import id.arunika.citra.core.Project
import id.arunika.citra.core.RATE
import id.arunika.citra.core.SAMPLE
import id.arunika.citra.core.strands
import id.arunika.citra.render.Assets
import id.arunika.citra.render.Renderer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val BLOCK = 1024

private val SOUND = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()

/** Mengirim campuran suara ke speaker mulai [from], dan memberi tahu [clock] kapan suaranya benar-benar keluar. */
private class Speaker(private val mixer: Mixer, private val from: Long, private val clock: SoundClock, private val log: (String) -> Unit) {
    @Volatile private var stopping = false
    @Volatile private var track: AudioTrack? = null

    init { thread(name = "sound", priority = Thread.MAX_PRIORITY) { work() } }

    /** Suaranya langsung berhenti. Sisanya dibereskan thread suara sendiri. */
    fun stop() { stopping = true; runCatching { track?.pause() } }

    private fun work() {
        try { play() } catch (e: Throwable) {
            if (stopping) return
            // Tanpa suara pun gambarnya tetap jalan, memakai jam HP.
            log("$e"); clock.hear((clock.at(System.nanoTime()) - from) / SAMPLE, System.nanoTime())
        } finally {
            track?.let { if (it.underrunCount > 0) log("ran dry ${it.underrunCount} times"); it.release() }
            mixer.release()
        }
    }

    private fun play() {
        val format = AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
        // Cadangan 0,3 detik, supaya membuka file klip berikutnya tidak terdengar putus.
        val bytes = maxOf(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT), RATE * 4 * 3 / 10)
        val out = AudioTrack.Builder().setAudioAttributes(SOUND).setAudioFormat(format).setBufferSizeInBytes(bytes).setTransferMode(AudioTrack.MODE_STREAM).build()
        track = out
        val mix = FloatArray(BLOCK * 2)
        val pcm = ShortArray(BLOCK * 2)
        val stamp = AudioTimestamp()
        var at = from / SAMPLE
        var began = 0L
        var asked = 0L
        while (!stopping) {
            mix.fill(0f); mixer.mix(mix, at, BLOCK); toPcm(mix, pcm, mix.size); at += BLOCK
            var done = 0
            while (done < pcm.size && !stopping) {
                val n = out.write(pcm, done, pcm.size - done, if (began > 0) AudioTrack.WRITE_BLOCKING else AudioTrack.WRITE_NON_BLOCKING)
                check(n >= 0) { "AudioTrack error $n" }
                done += n
                // Diisi penuh dulu baru diputar, supaya langsung berbunyi.
                if (began == 0L && done < pcm.size) { out.play(); began = System.nanoTime() }
            }
            val now = System.nanoTime()
            // Awalnya catatan waktunya belum stabil, jadi lebih sering ditanyakan.
            if (began == 0L || clock.running && now - asked < if (now - began < 2_000_000_000) 100_000_000 else 1_000_000_000) continue
            if (out.getTimestamp(stamp) && stamp.framePosition > 0) { clock.hear(stamp.framePosition, stamp.nanoTime); asked = now }
            // Sebagian perangkat tidak punya catatan waktu. Posisi ini kurang teliti, tetapi selalu ada.
            else if (now - began > 500_000_000) { clock.hear(out.playbackHeadPosition.toLong(), now); asked = now }
        }
    }
}

/**
 * Pemutar di editor: gambar dari GPU di thread sendiri, dan suara lewat AudioTrack. Gambar mengikuti jam suara.
 * Semua fungsi umumnya dipanggil dari thread tampilan. [onInterrupted] dipanggil saat telepon masuk atau aplikasi lain memutar suara.
 */
class Player(context: Context, private val assets: Assets, private val log: (what: String, detail: String) -> Unit, private val onInterrupted: () -> Unit) {
    private class Scene(val project: Project, val compId: String, val at: Long)

    /** Yang terlihat di layar sudah berasal dari GPU. Selama belum, editor memakai gambar diam. */
    var live by mutableStateOf(false); private set
    /** Jumlah video yang tertahan karena decoder-nya gagal atau habis. */
    var stuck by mutableIntStateOf(0); private set

    private val app = context.applicationContext
    private val sounds = app.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(SOUND).setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener { if (it < 0) { pause(); onInterrupted() } }.build()

    @Volatile private var scene: Scene? = null
    @Volatile private var clock: SoundClock? = null
    @Volatile private var leaving = false
    private var speaker: Speaker? = null
    /** Waktu frame terakhir yang dikirim ke layar selama diputar. Dibaca dan ditulis di dalam kunci ini. */
    private var drawn: Long? = null

    // Hanya dipakai di thread GPU. Renderer-nya sendiri, karena cat untuk menggambar teks tidak boleh dipakai dua thread sekaligus.
    private val renderer = Renderer(assets)
    private var threads: Pair<HandlerThread, HandlerThread>? = null
    private lateinit var gpu: Handler
    private var gl: Gl? = null
    private var window: EGLSurface? = null
    private var compositor: Compositor? = null
    private var videos: Videos? = null
    private var mixer: Mixer? = null
    private var playing: Scene? = null
    private var last = 0L
    private var still: Pair<String, Long>? = null
    private var frames = 0
    private var skipped = 0L

    /** Tempat menggambar, atau null kalau hilang. Untuk yang hilang ditunggu, karena Android melarang menggambar setelahnya. */
    fun surface(surface: Surface?, width: Int = 0, height: Int = 0) {
        if (surface == null) {
            pause()
            if (threads == null) return
            leaving = true
            val done = CountDownLatch(1)
            // Decoder ikut dilepas supaya aplikasi lain bisa memakainya, tetapi itu tidak perlu ditunggu.
            if (gpu.post { leave(); done.countDown(); free() }) done.await(3, TimeUnit.SECONDS)
            leaving = false
            return
        }
        if (threads == null) {
            threads = HandlerThread("player", Process.THREAD_PRIORITY_DISPLAY).apply { start() } to HandlerThread("frames").apply { start() }
            gpu = Handler(threads!!.first.looper)
        }
        gpu.post { guarded { attach(surface, width, height) } }
    }

    fun close() {
        surface(null)
        val (a, b) = threads ?: return
        gpu.post { compositor?.release(); gl?.release(); b.quitSafely() }
        a.quitSafely()
    }

    /** Isi editor berubah. Selama diputar hanya proyeknya yang diikuti, karena posisinya mengikuti suara. */
    fun show(p: Project, compId: String, at: Long) {
        scene = Scene(p, compId, at)
        if (threads != null && clock == null) { gpu.removeCallbacks(refresh); gpu.post(refresh) }
    }

    /** False kalau suara HP sedang dipakai, misalnya untuk telepon. */
    fun play(p: Project, compId: String, at: Long): Boolean {
        pause()
        drawn = null
        if (!live) return true
        if (sounds.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        val s = Scene(p, compId, at)
        val c = SoundClock(at)
        scene = s; synchronized(this) { drawn = at; clock = c }
        gpu.post { guarded { begin(s, c) } }
        return true
    }

    /** Posisi yang sedang terdengar, atau null kalau pemutar ini tidak sedang memutar. */
    fun position(): Long? = clock?.at(System.nanoTime())

    /** Berhenti, lalu mengembalikan waktu gambar yang tertinggal di layar. Null kalau pemutar ini belum pernah memutar. */
    fun pause(): Long? = synchronized(this) {
        if (clock != null) { clock = null; speaker?.stop(); speaker = null; sounds.abandonAudioFocusRequest(focus) }
        drawn
    }

    private fun guarded(work: () -> Unit) = try { work() } catch (e: Throwable) {
        log("error", "preview: $e ${e.stackTrace.take(3).joinToString(" < ")}")
        pause(); runCatching { leave(); free() }; Unit
    }

    private fun attach(surface: Surface, width: Int, height: Int) {
        window?.let { gl!!.drop(it); window = null }
        val g = gl ?: Gl().also { gl = it }
        window = g.window(surface).also(g::use)
        if (compositor?.width != width || compositor?.height != height) { compositor?.release(); compositor = null; compositor = Compositor(width, height, renderer) }
        if (videos == null) videos = Videos(app, assets, Handler(threads!!.second.looper)) { m, e -> log("error", "can't play ${m.id}: $e") }
        refresh.run()
    }

    private fun leave() { live = false; window?.let { gl!!.drop(it) }; window = null }
    private fun free() { still = null; videos?.release(); videos = null }

    /** Menggambar frame di posisi playhead saat tidak diputar. */
    private val refresh = Runnable {
        val s = scene
        if (s != null && clock == null) guarded { rest(s) }
    }

    private fun rest(s: Scene) {
        val v = videos ?: return
        val here = s.compId to s.at
        val n = s.at / s.project.frame
        if (here != still) { v.moved(n); still = here }
        // Ditunggu sampai jadi, walaupun playhead sudah pindah lagi. Kalau tidak, gambarnya tidak pernah berubah selama digeser.
        while (!v.show(s.project, s.compId, n, 100_000_000)) if (leaving) return
        draw(s, s.at); present(System.nanoTime())
        v.ahead(s.project, s.compId, n)
        stuck = v.stuck
        if (v.stuck > 0) { gpu.removeCallbacks(refresh); gpu.postDelayed(refresh, 1_000) }
    }

    private fun draw(s: Scene, t: Long) = compositor!!.run { draw(s.project, s.compId, t, videos!!); show(width, height) }
    private fun present(atNs: Long) { gl!!.present(window!!, atNs); if (!live) live = true }

    private fun begin(s: Scene, c: SoundClock) {
        if (clock !== c || window == null) return
        // Gambar pertama siap dulu, supaya suara tidak mendahuluinya.
        rest(s)
        val m = Mixer(s.project.strands(s.compId), { media, from -> AudioSource(from) { it.setDataSource(app, Uri.parse(media.uri), null) } }) { media, e -> log("error", "can't hear ${media.id}: $e") }
        synchronized(this) {
            if (clock !== c) return
            speaker = Speaker(m, s.at, c) { log("error", "sound $it") }
        }
        mixer = m; playing = s; last = s.at / s.project.frame; frames = 0; skipped = 0
        step(c)
    }

    /** Satu frame, lalu dijadwalkan lagi. Dengan begitu pesan lain, misalnya layar yang hilang, tetap dapat giliran. */
    private fun step(c: SoundClock) {
        val s = scene ?: return
        if (clock !== c || window == null) return logPlayed()
        if (s.project !== playing?.project) { mixer!!.strands = s.project.strands(s.compId); playing = s }
        val f = s.project.frame
        val now = System.nanoTime()
        // Frame yang sudah lewat satu giliran penuh dilompati.
        val n = maxOf(last + 1, c.at(now) / f)
        val early = c.due(n * f) - now - 2 * 1_000_000_000L / s.project.fps
        val over = n * f >= s.project.durationOf(s.project.composition(s.compId))
        if (!c.running || over || early > 0) { gpu.postDelayed({ guarded { step(c) } }, if (!c.running || over) 5 else early / 1_000_000 + 1); return }
        val v = videos!!
        v.show(s.project, s.compId, n, 100_000_000)
        if (stuck != v.stuck) stuck = v.stuck
        draw(s, n * f)
        // Setelah [pause] mengembalikan frame terakhir, tidak boleh ada frame lain yang menyusul ke layar.
        synchronized(this) {
            if (clock !== c) return logPlayed()
            present(c.due(n * f)); drawn = n * f
        }
        skipped += n - last - 1; frames++; last = n
        v.ahead(s.project, s.compId, n)
        gpu.post { guarded { step(c) } }
    }

    private fun logPlayed() { if (frames > 0) log("play", "$frames frames, $skipped skipped"); frames = 0; still = null }
}
