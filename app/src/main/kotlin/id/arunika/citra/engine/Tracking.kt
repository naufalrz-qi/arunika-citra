package id.arunika.citra.engine

import android.content.Context
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import id.arunika.citra.core.Media
import id.arunika.citra.core.SECOND
import id.arunika.citra.core.Spot
import id.arunika.citra.core.TRACK_SIDE
import id.arunika.citra.core.Track
import id.arunika.citra.core.Tracker
import id.arunika.citra.core.fromMicros
import id.arunika.citra.core.toMicros
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Mengikuti objek di dalam kotak [mark] dari waktunya sampai [end], atau sampai [enough]. Null kalau isi kotaknya terlalu polos untuk dikenali.
 * Yang dibaca file aslinya, bukan proxy, supaya waktunya tepat sama dengan hasil export. [alive] seperti di [makeProxy].
 */
fun followObject(context: Context, m: Media, mark: Spot, end: Long, enough: () -> Boolean, alive: (Float) -> Unit): Track? {
    val callbacks = HandlerThread("tracking frames").apply { start() }
    val long = max(m.width, m.height).coerceAtLeast(1)
    val w = (m.width * TRACK_SIDE / long).coerceAtLeast(2)
    val h = (m.height * TRACK_SIDE / long).coerceAtLeast(2)
    val pixels = ByteBuffer.allocateDirect(w * h * 4)
    val tracker = Tracker(w, h, mark)
    val upright = FloatArray(16)
    var gl: Gl? = null
    var video: VideoSource? = null
    try {
        gl = Gl()
        val v = VideoSource(context, m.uri, Handler(callbacks.looper)).also { video = it }
        val plain = Program(VERTEX, layerShader(video = true))
        val page = Page(w, h)
        GLES30.glDisable(GLES30.GL_BLEND)
        var at = mark.time
        var seen = Long.MIN_VALUE
        while (at < end && !enough()) {
            alive(((at - mark.time).toFloat() / (end - mark.time)).coerceIn(0f, 1f))
            val ready = v.latch(toMicros(at), 5_000_000_000L)
            v.error?.let { throw it }
            check(ready) { "${v.name} gave no picture at ${toMicros(at) / 1000} ms" }
            // Dilangkahi lebih rapat daripada jarak framenya, supaya tidak ada frame yang terlewat.
            at += SECOND / v.fps.coerceIn(60, 240)
            if (v.shownUs == seen) continue
            seen = v.shownUs
            // OpenGL membaca dari baris terbawah, jadi gambarnya dibalik.
            Matrix.multiplyMM(upright, 0, v.matrix, 0, FLIP, 0)
            page.bind(); plain.whole(w, h, upright)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(VIDEO_TEXTURE, v.texture)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            pixels.rewind(); GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            val more = tracker.add(fromMicros(seen), ByteArray(pixels.capacity()).also { pixels.rewind(); pixels.get(it) })
            if (!tracker.clear) return null
            if (!more) break
        }
        gl.finish()
        return tracker.result(m.id)
    } finally {
        video?.release(); video?.join(); runCatching { gl?.release() }
        callbacks.quitSafely()
    }
}
