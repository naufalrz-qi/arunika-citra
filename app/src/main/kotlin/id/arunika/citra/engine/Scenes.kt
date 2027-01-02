package id.arunika.citra.engine

import android.content.Context
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import id.arunika.citra.core.SCENE_HEIGHT
import id.arunika.citra.core.SCENE_WIDTH
import id.arunika.citra.core.SceneFinder
import id.arunika.citra.core.fromMicros
import java.nio.ByteBuffer

/**
 * Waktu setiap pergantian scene di video [uri]. Seluruh frame dibaca, lalu dikecilkan oleh GPU.
 * Yang dibaca file aslinya, bukan proxy, supaya waktunya tepat sama dengan hasil export. [alive] seperti di [makeProxy].
 */
fun findScenes(context: Context, uri: String, durationUs: Long, alive: (Float) -> Unit): List<Long> {
    val callbacks = HandlerThread("scene frames").apply { start() }
    val pixels = ByteBuffer.allocateDirect(SCENE_WIDTH * SCENE_HEIGHT * 4)
    val finder = SceneFinder()
    var gl: Gl? = null
    var video: VideoSource? = null
    try {
        gl = Gl()
        val v = VideoSource(context, uri, Handler(callbacks.looper)).also { video = it }
        val plain = Program(VERTEX, layerShader(video = true))
        val page = Page(SCENE_WIDTH, SCENE_HEIGHT)
        GLES30.glDisable(GLES30.GL_BLEND)
        while (v.next()) {
            alive((v.shownUs.toFloat() / durationUs.coerceAtLeast(1)).coerceIn(0f, 1f))
            page.bind(); plain.whole(SCENE_WIDTH, SCENE_HEIGHT, v.matrix)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(VIDEO_TEXTURE, v.texture)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            pixels.rewind(); GLES30.glReadPixels(0, 0, SCENE_WIDTH, SCENE_HEIGHT, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            finder.add(fromMicros(v.shownUs), ByteArray(pixels.capacity()).also { pixels.rewind(); pixels.get(it) })
        }
        gl.finish()
        return finder.cuts()
    } finally {
        video?.release(); video?.join(); runCatching { gl?.release() }
        callbacks.quitSafely()
    }
}
