package id.arunika.citra.engine

import android.content.Context
import android.media.MediaMuxer
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

private const val PROXY_BITS = 4_000_000
/** Ruang yang disisakan untuk aplikasi lain dan untuk proyeknya sendiri. */
private const val SPARE = 200_000_000L

/** Ukuran preview dan proxy: sisi pendeknya 540 piksel, dan selalu genap karena encoder menolak yang ganjil. */
fun smallSize(width: Int, height: Int): Pair<Int, Int> {
    val k = minOf(540f / minOf(width, height), 1920f / maxOf(width, height))
    fun even(v: Int) = ((v * k / 2).roundToInt() * 2).coerceAtLeast(2)
    return even(width) to even(height)
}

/** Penyimpanan HP tidak cukup untuk proxy. */
class NoSpace : IOException("Not enough free storage")

/**
 * Menyalin video [uri] ke [file] dengan sisi pendek 540 piksel dan tanpa suara. Waktu setiap frame tetap sama dengan aslinya.
 * [size] adalah ukuran videonya setelah diputar tegak, dan [durationUs] panjangnya. [alive] menerima kemajuannya di setiap frame,
 * boleh menahan sebentar, dan boleh melempar untuk membatalkan. Mengembalikan banyaknya frame.
 * ponytail: video 4K langsung dikecilkan empat kali, jadi garis tipis bisa bergerigi di preview. Kalau mengganggu, kecilkan dalam dua langkah.
 */
fun makeProxy(context: Context, uri: String, size: Pair<Int, Int>, durationUs: Long, file: File, alive: (Float) -> Unit): Int {
    file.parentFile!!.mkdirs()
    if (file.parentFile!!.usableSpace < SPARE + durationUs / 1_000_000 * PROXY_BITS / 8) throw NoSpace()
    val (w, h) = smallSize(size.first, size.second)
    // Lewat file sementara, supaya yang terputus di tengah tidak dianggap jadi.
    val temp = File(file.path + ".part")
    val callbacks = HandlerThread("proxy frames").apply { start() }
    var gl: Gl? = null
    var video: VideoSource? = null
    var out: Exporter? = null
    try {
        val g = Gl().also { gl = it }
        val v = VideoSource(context, uri, Handler(callbacks.looper)).also { video = it }
        val plain = Program(VERTEX, layerShader(video = true))
        check(v.next()) { "${v.name} found no frames" }
        val e = Exporter(g, MediaMuxer(temp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4), w, h, v.fps.coerceIn(1, 120), PROXY_BITS, sound = false, keyEvery = 0.5f).also { out = it }
        GLES30.glDisable(GLES30.GL_BLEND)
        fun send(ns: Long) {
            e.begin(); GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0); GLES30.glViewport(0, 0, w, h)
            plain.whole(w, h, v.matrix)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(VIDEO_TEXTURE, v.texture)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            e.send(ns)
        }
        // MediaMuxer menggeser frame pertama ke waktu 0. Kalau aslinya mulai belakangan, frame itu dikirim dua kali supaya sisanya tidak ikut bergeser.
        var last = -1L
        if (v.shownUs > 0) { send(0); last = 0 }
        var frames = 0
        do {
            alive((v.shownUs.toFloat() / durationUs.coerceAtLeast(1)).coerceIn(0f, 1f))
            if (v.shownUs > last) { send(v.shownUs * 1_000); last = v.shownUs; frames++ }
        } while (v.next())
        g.finish(); e.finish()
        e.release(); out = null
        check(temp.renameTo(file)) { "Can't rename the finished proxy" }
        return frames
    } finally {
        runCatching { out?.release() }; video?.release(); video?.join(); runCatching { gl?.release() }
        callbacks.quitSafely(); temp.delete()
    }
}
