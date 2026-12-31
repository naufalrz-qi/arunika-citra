package id.arunika.citra.engine

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.opengl.Matrix
import android.os.Handler
import android.view.Surface
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * Memilih frame terakhir yang waktunya tidak melewati target. Untuk itu frame sesudahnya harus sudah terlihat,
 * jadi yang dipegang paling banyak dua: calon dan satu frame di depannya.
 */
class FramePicker(private val release: (index: Int, show: Boolean) -> Unit) {
    /** Waktu frame yang terakhir ditampilkan, menurut filenya. */
    var shownUs = 0L; private set
    private var held = NONE
    private var heldUs = 0L
    private var ahead = NONE
    private var aheadUs = 0L
    private var shown = false
    private var ended = false

    fun offer(index: Int, us: Long) { check(ahead == NONE); ahead = index; aheadUs = us }
    fun end() { ended = true }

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

/** Satu video yang dibuka: decoder yang menulis langsung ke texture GPU, tanpa lewat Bitmap. */
class VideoSource(path: String, callbacks: Handler) {
    val texture = newTexture(VIDEO_TEXTURE)
    /** Mengubah koordinat layer (y ke bawah) menjadi koordinat texture video. */
    val matrix = FloatArray(16)
    val name: String

    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val arrived = Semaphore(0)
    private val screen = SurfaceTexture(texture)
    private val surface = Surface(screen)
    private val info = MediaCodec.BufferInfo()
    private val turn = FloatArray(16)
    val shownUs: Long get() = picker.shownUs
    private var fed = false
    private var waiting = false
    private val picker = FramePicker { index, show -> codecRelease(index, show); if (show) waiting = true }

    init {
        screen.setOnFrameAvailableListener({ arrived.release() }, callbacks)
        extractor.setDataSource(path)
        val format = extractor.pick("video/")
        // Sejak Android 10, frame yang telat diambil dibuang diam-diam kalau tidak dilarang. Kunci ini resmi sejak Android 12.
        format.setInteger("allow-frame-drop", 0)
        codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        name = codec.name
        codec.configure(format, surface, null, 0)
        codec.start()
    }

    private fun codecRelease(index: Int, show: Boolean) = codec.releaseOutputBuffer(index, show)

    private fun feed() {
        while (!fed) {
            val i = codec.dequeueInputBuffer(0)
            if (i < 0) return
            val size = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
            if (size < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
            else { codec.queueInputBuffer(i, 0, size, extractor.sampleTime, 0); extractor.advance() }
        }
    }

    /** Meminta frame pada [us]. Panggil untuk semua video dulu, baru [latch], supaya decoder bekerja bersamaan. */
    fun request(us: Long) {
        val limit = System.nanoTime() + 3_000_000_000L
        feed()
        // Waktu di MP4 dibulatkan, jadi frame yang tepat bisa tercatat beberapa mikrodetik lebih lambat.
        while (!picker.settle(us + 1_000)) {
            val i = codec.dequeueOutputBuffer(info, 5_000)
            if (i >= 0) {
                if (info.size > 0) picker.offer(i, info.presentationTimeUs) else codec.releaseOutputBuffer(i, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) picker.end()
            }
            feed()
            check(System.nanoTime() < limit) { "$name gave no frame for 3 s at ${us / 1000} ms" }
        }
    }

    /** Memasang frame yang diminta ke texture. */
    fun latch() {
        if (!waiting) return
        check(arrived.tryAcquire(3, TimeUnit.SECONDS)) { "$name did not deliver its frame to the GPU" }
        screen.updateTexImage()
        screen.getTransformMatrix(turn)
        Matrix.multiplyMM(matrix, 0, turn, 0, FLIP, 0)
        waiting = false
    }

    fun release() {
        runCatching { codec.stop() }
        codec.release(); extractor.release(); surface.release(); screen.release(); dropTexture(texture)
    }
}

/** Membalik y, karena texture OpenGL dimulai dari bawah. */
val FLIP = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)
val SAME = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
