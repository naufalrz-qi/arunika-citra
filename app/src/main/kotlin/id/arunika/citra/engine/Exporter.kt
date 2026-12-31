package id.arunika.citra.engine

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGLSurface
import android.view.Surface
import id.arunika.citra.core.AUDIO_BITS
import id.arunika.citra.core.RATE
import java.nio.ByteBuffer

/**
 * Menulis gambar dari GPU dan suara PCM lewat [muxer] menjadi satu file MP4 (H.264 dan AAC). Tanpa [gl], isinya suara saja.
 * [keyEvery] adalah jarak frame kunci dalam detik. [muxer] ikut dilepas di [release], juga kalau encoder-nya gagal dibuka.
 */
class Exporter(private val gl: Gl?, private val muxer: MediaMuxer, width: Int, height: Int, fps: Int, bitRate: Int, sound: Boolean = true, keyEvery: Float = 1f) {
    private class Track(val codec: MediaCodec) { val info = MediaCodec.BufferInfo(); var id = -1; var ended = false }
    private class Early(val track: Track, val data: ByteBuffer, val info: MediaCodec.BufferInfo)

    private var video: Track? = null
    private var audio: Track? = null
    private val tracks = ArrayList<Track>(2)
    private var surface: Surface? = null
    private var window: EGLSurface? = null
    /** Muxer baru boleh menerima data setelah semua format diketahui. Yang datang lebih dulu ditahan di sini. */
    private var early: MutableList<Early>? = mutableListOf()
    private var samples = 0L
    val name: String

    init {
        try {
            if (gl != null) {
                val picture = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitRate); setInteger(MediaFormat.KEY_FRAME_RATE, fps); setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, keyEvery)
                    // Tanpa ini pemutar menebak sendiri, dan warnanya bisa bergeser di HP lain.
                    setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                    setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                    setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                }
                val codec = encoder(MediaFormat.MIMETYPE_VIDEO_AVC, picture).also { video = it }.codec
                window = gl.window(codec.createInputSurface().also { surface = it })
            }
            if (sound) audio = encoder(MediaFormat.MIMETYPE_AUDIO_AAC, MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITS)
            })
            tracks.forEach { it.codec.start() }
            name = tracks.first().codec.name
        } catch (e: Throwable) { release(); throw e }
    }

    private fun encoder(mime: String, format: MediaFormat): Track =
        Track(MediaCodec.createEncoderByType(mime)).also { tracks += it; it.codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }

    /** Mengarahkan OpenGL ke encoder. Panggil sebelum menggambar frame, lalu [send]. */
    fun begin() = gl!!.use(window!!)

    /** Mengirim frame yang tampil pada [timeNs]. Waktunya harus selalu maju. */
    fun send(timeNs: Long) { gl!!.present(window!!, timeNs); for (t in tracks) drain(t, 0) }

    /** Menambahkan [frames] sampel stereo. */
    fun sound(pcm: ShortArray, frames: Int) {
        val audio = audio ?: return
        var done = 0
        val limit = System.nanoTime() + 5_000_000_000L
        while (done < frames) {
            check(System.nanoTime() < limit) { "Audio encoder accepted nothing for 5 s" }
            // Tanpa gambar, hanya di sini hasilnya diambil.
            drain(audio, 0)
            val i = audio.codec.dequeueInputBuffer(5_000)
            if (i < 0) continue
            val data = audio.codec.getInputBuffer(i)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
            val n = minOf(data.remaining() / 2, frames - done)
            data.put(pcm, done * 2, n * 2)
            audio.codec.queueInputBuffer(i, 0, n * 4, samples * 1_000_000 / RATE, 0)
            samples += n; done += n
        }
    }

    private fun drain(t: Track, waitUs: Long) {
        while (!t.ended) {
            val i = t.codec.dequeueOutputBuffer(t.info, waitUs)
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) return
            // Sebagian encoder mengumumkan formatnya lebih dari sekali, tetapi track hanya boleh ditambah satu kali.
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && t.id < 0) {
                t.id = muxer.addTrack(t.codec.outputFormat)
                if (tracks.all { it.id >= 0 }) { muxer.start(); early!!.forEach { muxer.writeSampleData(it.track.id, it.data, it.info) }; early = null }
            }
            if (i < 0) continue
            val data = t.codec.getOutputBuffer(i)!!
            val time = if (t === audio) soundTime(t.info.presentationTimeUs) else t.info.presentationTimeUs
            if (t.info.size > 0 && t.info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && time != null) {
                t.info.presentationTimeUs = time
                val waiting = early
                if (waiting == null) muxer.writeSampleData(t.id, data, t.info) else {
                    data.position(t.info.offset).limit(t.info.offset + t.info.size)
                    val copy = ByteBuffer.allocateDirect(t.info.size).put(data).apply { flip() } as ByteBuffer
                    waiting += Early(t, copy, MediaCodec.BufferInfo().apply { set(0, t.info.size, t.info.presentationTimeUs, t.info.flags) })
                }
            }
            if (t.info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) t.ended = true
            t.codec.releaseOutputBuffer(i, false)
        }
    }

    fun finish() {
        val limit = System.nanoTime() + 10_000_000_000L
        fun wait(what: String) = check(System.nanoTime() < limit) { "$what did not finish within 10 s" }
        video?.codec?.signalEndOfInputStream()
        // Mendorong keluar ujung suara yang masih tertahan di encoder.
        sound(ShortArray(AAC_DELAY * 2), AAC_DELAY)
        audio?.let { a ->
            while (true) {
                val i = a.codec.dequeueInputBuffer(5_000)
                if (i >= 0) { a.codec.queueInputBuffer(i, 0, 0, samples * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }
                drain(a, 0); wait("Audio encoder")
            }
        }
        while (tracks.any { !it.ended }) { for (t in tracks) drain(t, 5_000); wait("Encoder") }
        muxer.stop()
    }

    fun release() {
        window?.let { gl!!.drop(it) }; surface?.release()
        for (t in tracks) { runCatching { t.codec.stop() }; t.codec.release() }
        // Kalau penyimpanan penuh, yang pertama gagal sebelum filenya ditutup. Selama belum ditutup, ruangnya tidak kembali.
        runCatching { muxer.release() }.onFailure { runCatching { muxer.release() } }
    }
}
