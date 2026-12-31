package id.arunika.citra.engine

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

const val RATE = 48_000

/**
 * Encoder AAC menambahkan sampel ini di depan suara, dan MediaMuxer tidak mencatatnya di file, jadi suaranya telat 42,7 milidetik.
 * ponytail: angka tetap, diukur di satu HP Android 15. Kalau Engine test di HP lain menunjukkan selisih, ukur jedanya per HP.
 */
const val AAC_DELAY = 2_048

/** Waktu sebuah paket AAC di dalam file, atau null kalau isinya hanya jeda awal tadi. */
fun soundTime(encoderUs: Long): Long? =
    (encoderUs - AAC_DELAY * 1_000_000L / RATE).let { if (it < -1_000) null else it.coerceAtLeast(0) }

/** Bip 1 kHz selama 60 milidetik di awal setiap detik. Dimulai dari puncak gelombang, supaya awalnya tegas. */
fun beep(sample: Long): Short {
    val i = (sample % RATE).toInt()
    return if (i >= RATE * 60 / 1000) 0 else (cos(2 * PI * 1000 * i / RATE) * 24_000).roundToInt().toShort()
}

/** Awal setiap bunyi yang didahului hening paling sedikit 0,3 detik, dalam nomor sampel. */
fun onsets(mono: FloatArray): List<Long> {
    val loud = (mono.maxOfOrNull { abs(it) } ?: 0f) * 0.4f
    if (loud < 0.01f) return emptyList()
    val found = mutableListOf<Long>()
    var last = -RATE.toLong()
    for (i in mono.indices) if (abs(mono[i]) >= loud) {
        if (i - last > RATE * 3 / 10) found += i.toLong()
        last = i.toLong()
    }
    return found
}

/** Menjumlahkan suara ke 16 bit. Yang melewati batas dipotong, bukan berputar jadi bunyi pecah. */
fun toPcm(mix: FloatArray, out: ShortArray, count: Int) {
    for (i in 0 until count) out[i] = (mix[i] * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
}

/** Suara satu file, dibaca berurutan. Posisinya mengikuti waktu di dalam file, bukan jumlah sampel yang keluar dari decoder. */
class AudioSource(open: (MediaExtractor) -> Unit) {
    constructor(path: String) : this({ it.setDataSource(path) })

    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var channels: Int
    private var rate: Int
    private var fed = false
    private var ended = false
    private var pcm = ShortArray(0)
    private var from = 0L
    private var count = 0

    init {
        open(extractor)
        val format = extractor.pick("audio/")
        rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()
    }

    /** Memuat potongan berikutnya. Mengembalikan false kalau filenya sudah habis. */
    private fun next(): Boolean {
        val limit = System.nanoTime() + 3_000_000_000L
        while (!ended) {
            check(System.nanoTime() < limit) { "${codec.name} gave no sound for 3 s" }
            while (!fed) {
                val i = codec.dequeueInputBuffer(0)
                if (i < 0) break
                val size = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                if (size < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                else { codec.queueInputBuffer(i, 0, size, extractor.sampleTime, 0); extractor.advance() }
            }
            val i = codec.dequeueOutputBuffer(info, 5_000)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = codec.outputFormat
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                val kind = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                check(kind == AudioFormat.ENCODING_PCM_16BIT) { "Unexpected PCM format $kind" }
            }
            if (i < 0) continue
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
            val shorts = info.size / 2
            if (shorts > 0) {
                val data = codec.getOutputBuffer(i)!!.position(info.offset).limit(info.offset + info.size) as java.nio.ByteBuffer
                if (pcm.size < shorts) pcm = ShortArray(shorts)
                data.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer().get(pcm, 0, shorts)
                // Waktu dibulatkan ke mikrodetik, jadi selisih kecil diabaikan supaya tidak ada celah satu sampel.
                val stated = info.presentationTimeUs * rate / 1_000_000
                val expected = from + count
                from = if (abs(stated - expected) <= 64) expected else stated
                count = shorts / channels
            }
            codec.releaseOutputBuffer(i, false)
            if (shorts > 0) return true
        }
        return false
    }

    /** Menambahkan [frames] sampel stereo mulai dari posisi [at] ke [into]. Panggil dengan [at] yang terus maju. */
    fun mix(into: FloatArray, at: Long, frames: Int, gain: Float) {
        check(rate == RATE) { "Only $RATE Hz audio for now" }
        var done = 0
        while (done < frames) {
            val want = at + done
            if (want >= from + count) { if (!next()) return; continue }
            if (want < from) { done += minOf((from - want).toInt(), frames - done); continue }
            val start = (want - from).toInt()
            val n = minOf(count - start, frames - done)
            for (i in 0 until n) for (side in 0..1) {
                val x = pcm[(start + i) * channels + if (channels > 1) side else 0]
                into[(done + i) * 2 + side] += x / 32768f * gain
            }
            done += n
        }
    }

    /**
     * Membaca seluruh file, lalu mengembalikan puncak suara dari 0 sampai 255 untuk setiap 1/[perSecond] detik.
     * [alive] dipanggil di sela pekerjaan dan boleh melempar untuk membatalkannya.
     */
    fun peaks(perSecond: Int, size: Int, alive: () -> Unit): ByteArray {
        val top = IntArray(size)
        while (next()) {
            alive()
            for (i in 0 until count) {
                val at = ((from + i) * perSecond / rate).toInt()
                if (at in 0 until size) for (c in 0 until channels) top[at] = maxOf(top[at], abs(pcm[i * channels + c].toInt()))
            }
        }
        return ByteArray(size) { (top[it] / 128).coerceAtMost(255).toByte() }
    }

    fun release() { runCatching { codec.stop() }; codec.release(); extractor.release() }
}
