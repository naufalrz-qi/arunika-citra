package id.arunika.citra.engine

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.opengl.Matrix
import android.os.Handler
import android.view.Surface
import kotlin.concurrent.thread

/**
 * Memilih frame terakhir yang waktunya tidak melewati target. Untuk itu frame sesudahnya harus sudah terlihat,
 * jadi yang dipegang paling banyak dua: calon dan satu frame di depannya.
 */
class FramePicker(private val release: (index: Int, show: Boolean) -> Unit) {
    /** Waktu frame yang terakhir ditampilkan, menurut filenya. */
    @Volatile var shownUs = 0L; private set
    private var held = NONE
    private var heldUs = 0L
    private var ahead = NONE
    private var aheadUs = 0L
    private var shown = false
    private var ended = false

    val finished: Boolean get() = ended

    fun offer(index: Int, us: Long) { check(ahead == NONE); ahead = index; aheadUs = us }
    fun end() { ended = true }

    /** Menampilkan satu frame tanpa memilih. */
    fun pass(index: Int, us: Long) { release(index, true); shownUs = us; shown = true }

    /** Setelah pindah posisi. Frame yang masih dipegang sudah diambil kembali oleh decoder. */
    fun reset() { held = NONE; ahead = NONE; shown = false; ended = false }

    /** Mengembalikan false kalau masih butuh frame berikutnya dari decoder. */
    fun settle(targetUs: Long): Boolean {
        while (ahead != NONE && aheadUs <= targetUs) {
            if (held != NONE) release(held, false)
            held = ahead; heldUs = aheadUs; ahead = NONE
            if (!ended) return false
        }
        if (ahead == NONE && !ended) return false
        // Sebelum frame pertama, frame pertama itu yang ditampilkan.
        if (held == NONE && !shown && ahead != NONE) { held = ahead; heldUs = aheadUs; ahead = NONE }
        if (held != NONE) { release(held, true); shownUs = heldUs; held = NONE; shown = true }
        return true
    }

    private companion object { const val NONE = -1 }
}

/** HP ini punya decoder untuk jenis [mime], misalnya "video/hevc". */
fun canPlay(mime: String): Boolean =
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c -> !c.isEncoder && c.supportedTypes.any { it.equals(mime, ignoreCase = true) } }

/** Memilih track pertama jenis [kind] yang bisa diputar. Rekaman Dolby Vision bisa berisi dua track video, dan tidak semua HP bisa memutar yang pertama. */
fun MediaExtractor.pick(kind: String): MediaFormat {
    val track = (0 until trackCount).first { i -> getTrackFormat(i).getString(MediaFormat.KEY_MIME)!!.let { it.startsWith(kind) && canPlay(it) } }
    selectTrack(track)
    return getTrackFormat(track)
}

/** Lompatan maju sejauh ini lebih cepat dicari dari frame kunci terdekat daripada diputar sampai ketemu. */
private const val JUMP_US = 1_000_000L
private const val LOST_NS = 250_000_000L

/**
 * Satu video yang dibuka. Decoder-nya punya thread sendiri dan menulis langsung ke texture GPU, tanpa lewat Bitmap,
 * jadi frame berikutnya bisa disiapkan selagi yang sekarang digambar. Selain itu semuanya dipanggil dari thread GPU.
 */
class VideoSource(context: Context, val file: String, callbacks: Handler) {
    val texture = newTexture(VIDEO_TEXTURE)
    /** Mengubah koordinat layer (y ke bawah) menjadi koordinat texture video. */
    val matrix = FloatArray(16)
    /** Sudah ada gambar di [texture]. Gambar itu tetap ada walaupun decoder-nya kemudian gagal. */
    var filled = false; private set
    @Volatile var name = "decoder"; private set
    @Volatile var fps = 30; private set
    /** Alasan decoder ini berhenti, misalnya karena semua decoder di HP sedang terpakai. */
    @Volatile var error: Throwable? = null; private set
    /** Waktu frame terakhir menurut filenya. */
    val shownUs: Long get() = picker.shownUs

    private val app = context.applicationContext
    private val screen = SurfaceTexture(texture)
    private val surface = Surface(screen)
    private val turn = FloatArray(16)
    /** Waktu yang gambarnya sedang terpasang di [texture]. */
    private var current = NONE
    private var taken = 0

    // Dipakai bersama dua thread, selalu di dalam kunci [door].
    private val door = Object()
    private var wanted = NONE
    private var done = NONE
    private var doneNs = 0L
    private var rendered = 0
    private var arrived = 0
    private var closed = false

    // Hanya dipakai thread decoder.
    private val extractor = MediaExtractor()
    private lateinit var format: MediaFormat
    private lateinit var codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var touched = false
    private var answered = false
    private var fed = false
    @Volatile private var stepped = false
    private var lastUs = 0L
    private var seenUs = 0L
    private val picker = FramePicker(::give)

    init { screen.setOnFrameAvailableListener({ synchronized(door) { arrived++; door.notifyAll() } }, callbacks) }

    /** Dimulai paling akhir, supaya tidak ada gambar yang datang sebelum pendengarnya terpasang. */
    private val worker = thread(name = "decoder", priority = Thread.MAX_PRIORITY) { work() }

    private fun give(index: Int, show: Boolean) {
        if (show) synchronized(door) { rendered++ }
        codec.releaseOutputBuffer(index, show)
    }

    /** Meminta frame pada [us] tanpa menunggu. Gambar yang sedang terpasang tidak berubah sampai [latch]. */
    fun prepare(us: Long) {
        // Setelah dijeda, frame sesudahnya biasanya sudah telanjur disiapkan. Itu tidak perlu diulang.
        if (us != current) synchronized(door) { if (wanted != us) { wanted = us; door.notifyAll() } }
    }

    /** Memasang frame pada [us] ke texture. False kalau belum siap dalam [waitNs]. Sementara itu gambar yang lama tetap terpasang. */
    fun latch(us: Long, waitNs: Long): Boolean {
        if (us == current) return true
        prepare(us)
        val limit = System.nanoTime() + waitNs
        var ready: Boolean
        var fresh: Int
        synchronized(door) {
            while (true) {
                val now = System.nanoTime()
                // Android bisa saja membuang satu frame tanpa kabar. Jangan sampai ditunggu selamanya.
                if (done == us && arrived < rendered && now - doneNs > LOST_NS) rendered = arrived
                ready = done == us && arrived >= rendered
                val left = (limit - now) / 1_000_000
                if (ready || error != null || left <= 0) break
                door.wait(minOf(left, 50))
            }
            fresh = arrived - taken; taken = arrived
        }
        repeat(fresh) { screen.updateTexImage() }
        if (fresh > 0) { screen.getTransformMatrix(turn); Matrix.multiplyMM(matrix, 0, turn, 0, FLIP, 0); filled = true }
        current = if (ready) us else NONE
        return ready
    }

    /** Memasang frame berikutnya, apa pun waktunya. False kalau videonya sudah habis. Dipakai saat seluruh file dibaca berurutan. */
    fun next(): Boolean {
        synchronized(door) { wanted = NEXT; done = NONE; door.notifyAll() }
        current = NONE
        val more = latch(NEXT, 10_000_000_000L)
        error?.let { throw it }
        check(more) { "$name gave no frame for 10 s" }
        current = NONE
        return stepped
    }

    fun release() {
        synchronized(door) { closed = true; door.notifyAll() }
        dropTexture(texture)
    }

    /** Menunggu decoder-nya benar-benar dilepas. */
    fun join() = worker.join(2_000)

    private fun work() {
        try {
            extractor.setDataSource(app, Uri.parse(file), null)
            format = extractor.pick("video/")
            fps = runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE, 30) }.getOrDefault(30)
            // Sejak Android 10, frame yang telat diambil dibuang diam-diam kalau tidak dilarang. Kunci ini resmi sejak Android 12.
            format.setInteger("allow-frame-drop", 0)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            name = codec.name
            begin()
            while (true) {
                val us = synchronized(door) {
                    while (!closed && wanted == done) door.wait()
                    if (closed) return
                    wanted
                }
                if (us == NEXT) step() else show(us)
                synchronized(door) { done = us; doneNs = System.nanoTime(); door.notifyAll() }
            }
        } catch (e: Throwable) {
            synchronized(door) { if (!closed) error = e; door.notifyAll() }
        } finally {
            if (::codec.isInitialized) { runCatching { codec.stop() }; codec.release() }
            extractor.release()
            // Setelah gagal pun gambar terakhirnya masih dipakai, jadi tempatnya baru dilepas bersama [release].
            synchronized(door) { while (!closed) door.wait() }
            surface.release(); screen.release()
        }
    }

    private fun begin() { codec.configure(format, surface, null, 0); codec.start(); answered = false }

    private fun feed() {
        while (!fed) {
            val i = codec.dequeueInputBuffer(0)
            if (i < 0) return
            touched = true
            val size = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
            if (size < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
            else { codec.queueInputBuffer(i, 0, size, extractor.sampleTime, 0); extractor.advance() }
        }
    }

    private fun seek(us: Long) {
        extractor.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        if (touched) {
            // Sebelum ada jawaban pertama, flush ikut membuang data pembuka yang dibutuhkan decoder.
            if (answered) codec.flush() else { codec.stop(); begin() }
        }
        touched = false; fed = false; seenUs = us; picker.reset()
    }

    /** Mengambil keluaran decoder berikutnya, kalau sudah ada. */
    private fun take(use: (index: Int) -> Unit) {
        val i = codec.dequeueOutputBuffer(info, 5_000)
        if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED || i >= 0) answered = true
        if (i >= 0) {
            if (info.size > 0) { seenUs = info.presentationTimeUs; use(i) } else codec.releaseOutputBuffer(i, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) picker.end()
        }
        feed()
    }

    private fun show(us: Long) {
        if (us < lastUs && us < picker.shownUs || us > maxOf(lastUs, seenUs) + JUMP_US) seek(us)
        lastUs = us
        val limit = System.nanoTime() + 3_000_000_000L
        feed()
        // Waktu di MP4 dibulatkan, jadi frame yang tepat bisa tercatat beberapa mikrodetik lebih lambat.
        while (!picker.settle(us + 1_000)) {
            take { picker.offer(it, info.presentationTimeUs) }
            check(System.nanoTime() < limit) { "$name gave no frame for 3 s at ${us / 1000} ms" }
        }
    }

    private fun step() {
        val limit = System.nanoTime() + 5_000_000_000L
        feed()
        stepped = false
        while (!stepped && !picker.finished) {
            take { picker.pass(it, info.presentationTimeUs); stepped = true }
            check(System.nanoTime() < limit) { "$name gave no frame for 5 s" }
        }
    }

    private companion object { const val NONE = Long.MIN_VALUE; const val NEXT = Long.MAX_VALUE }
}

/** Membalik y, karena texture OpenGL dimulai dari bawah. */
val FLIP = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)
val SAME = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
