package id.arunika.citra.engine

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGLSurface
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer

/** Menulis gambar dari GPU dan suara PCM menjadi satu file MP4 (H.264 dan AAC). */
class Exporter(private val gl: Gl, file: File, width: Int, height: Int, private val fps: Int, bitRate: Int) {
    private class Track(val codec: MediaCodec) { val info = MediaCodec.BufferInfo(); var id = -1; var ended = false }
    private class Early(val track: Track, val data: ByteBuffer, val info: MediaCodec.BufferInfo)

    private val video: Track
    private val audio: Track
    private val surface: Surface
    private val window: EGLSurface
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    /** Muxer baru boleh menerima data setelah kedua format diketahui. Yang datang lebih dulu ditahan di sini. */
    private var early: MutableList<Early>? = mutableListOf()
    private var samples = 0L
    val name: String

    init {
        val picture = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate); setInteger(MediaFormat.KEY_FRAME_RATE, fps); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            // Tanpa ini pemutar menebak sendiri, dan warnanya bisa bergeser di HP lain.
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        video = Track(MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC))
        name = video.codec.name
        video.codec.configure(picture, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        surface = video.codec.createInputSurface()
        window = gl.window(surface)
        val sound = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
        }
        audio = Track(MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC))
        audio.codec.configure(sound, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        video.codec.start(); audio.codec.start()
    }

    /** Mengarahkan OpenGL ke encoder. Panggil sebelum menggambar frame, lalu [send]. */
    fun begin() = gl.use(window)

    fun send(frame: Int) { gl.present(window, frame * 1_000_000_000L / fps); drain(video, 0); drain(audio, 0) }

    /** Menambahkan [frames] sampel stereo. */
    fun sound(pcm: ShortArray, frames: Int) {
        var done = 0
        val limit = System.nanoTime() + 5_000_000_000L
        while (done < frames) {
            check(System.nanoTime() < limit) { "Audio encoder accepted nothing for 5 s" }
            val i = audio.codec.dequeueInputBuffer(5_000)
            if (i < 0) { drain(audio, 0); continue }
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
                if (video.id >= 0 && audio.id >= 0) { muxer.start(); early!!.forEach { muxer.writeSampleData(it.track.id, it.data, it.info) }; early = null }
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
        video.codec.signalEndOfInputStream()
        // Mendorong keluar ujung suara yang masih tertahan di encoder.
        sound(ShortArray(AAC_DELAY * 2), AAC_DELAY)
        while (true) {
            val i = audio.codec.dequeueInputBuffer(5_000)
            if (i >= 0) { audio.codec.queueInputBuffer(i, 0, 0, samples * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }
            drain(audio, 0); wait("Audio encoder")
        }
        while (!video.ended || !audio.ended) { drain(video, 5_000); drain(audio, 5_000); wait("Encoder") }
        muxer.stop()
    }

    fun release() {
        gl.drop(window); surface.release()
        for (t in listOf(video, audio)) { runCatching { t.codec.stop() }; t.codec.release() }
        runCatching { muxer.release() }
    }
}
