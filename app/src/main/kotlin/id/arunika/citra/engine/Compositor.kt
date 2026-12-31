package id.arunika.citra.engine

import android.opengl.GLES30
import android.opengl.GLUtils
import androidx.compose.ui.geometry.Size
import id.arunika.citra.core.Adjustment
import id.arunika.citra.core.ColorBand
import id.arunika.citra.core.DrawItem
import id.arunika.citra.core.LayerType
import id.arunika.citra.core.Mask
import id.arunika.citra.core.MaskShape
import id.arunika.citra.core.Project
import id.arunika.citra.core.Prop
import id.arunika.citra.core.SECOND
import id.arunika.citra.core.adjustmentAt
import id.arunika.citra.core.itemsAt
import id.arunika.citra.core.valueAt
import id.arunika.citra.render.Box
import id.arunika.citra.render.Renderer
import id.arunika.citra.render.colorMatrix
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Menumpuk semua layer satu composition di GPU. Preview dan export memakai kelas yang sama, hanya beda ukuran.
 * ponytail: composition bertumpuk, mask dari layer, dan chroma key belum digambar. Menyusul di Tahap 3 dan 4 PRD.
 */
class Compositor(val width: Int, val height: Int, private val renderer: Renderer) {
    private class Picture(val texture: Int, val pad: Float)

    private val canvas = Size(width.toFloat(), height.toFloat())
    private val still = Program(VERTEX, layerShader(video = false))
    private val video = Program(VERTEX, layerShader(video = true))
    private val pages = arrayOf(Page(width, height), Page(width, height))
    private var top = 0
    private val pictures = HashMap<Any, Picture>()
    private val color = FloatArray(9)
    private val bands = FloatArray(ColorBand.entries.size * 3)

    /** Total waktu menunggu decoder, untuk membedakan decoder yang lambat dari GPU yang lambat. */
    var waitedNs = 0L; private set

    fun draw(p: Project, compId: String, t: Long, videos: Map<String, VideoSource>) {
        val items = p.itemsAt(compId, t)
        val began = System.nanoTime()
        for (i in items) videos[i.layer.id]?.request(i.source * 1_000 / (SECOND / 1_000))
        for (i in items) videos[i.layer.id]?.latch()
        waitedNs += System.nanoTime() - began
        pages[top].bind()
        GLES30.glClearColor(0f, 0f, 0f, 1f); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_BLEND); GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        for (item in items) {
            val l = item.layer
            val alpha = l.valueAt(Prop.OPACITY, item.local) * item.alpha
            if (alpha <= 0f) continue
            when (l.type) {
                LayerType.VIDEO -> videos[l.id]?.let { quad(video, VIDEO_TEXTURE, it.texture, it.matrix, renderer.box(item, canvas), item, alpha) }
                LayerType.TEXT, LayerType.SHAPE, LayerType.LINE, LayerType.IMAGE -> {
                    val x = picture(p, item)
                    val pad = x.pad * l.valueAt(Prop.SCALE, item.local)
                    quad(still, GLES30.GL_TEXTURE_2D, x.texture, SAME, renderer.box(item, canvas), item, alpha, pad)
                }
                LayerType.ADJUSTMENT -> adjust(item, alpha)
                LayerType.COMPOSITION, LayerType.AUDIO -> Unit
            }
        }
    }

    /** Adjustment layer mengubah semua yang sudah digambar, jadi hasilnya ditulis ke lembar kedua. */
    private fun adjust(item: DrawItem, alpha: Float) {
        val from = pages[top].texture
        top = 1 - top
        pages[top].bind()
        // GPU HP tidak perlu memuat isi lama kalau lembarnya dibersihkan dulu.
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val full = Box(width / 2f, height / 2f, width.toFloat(), height.toFloat(), 0f)
        if (alpha < 1f || item.layer.mask != null) quad(still, GLES30.GL_TEXTURE_2D, from, FLIP, full, null, 1f)
        quad(still, GLES30.GL_TEXTURE_2D, from, FLIP, full, item, alpha)
    }

    /** Teks dan shape digambar sekali dengan ukuran asli, lalu dipakai terus selama isinya tidak berubah. */
    private fun picture(p: Project, item: DrawItem): Picture {
        val l = item.layer
        return pictures.getOrPut(listOf(l.text, l.shape, l.mediaId, l.width, l.height)) {
            val pad = 2 + ceil((l.text?.strokeWidth ?: 0f) * height + (l.shape?.strokeWidth ?: 0f) * width).toInt()
            val bitmap = renderer.picture(p, item.copy(layer = l.copy(scale = 1f, keyframes = emptyList())), canvas, pad)
            val texture = newTexture(GLES30.GL_TEXTURE_2D)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
            bitmap.recycle()
            Picture(texture, pad.toFloat())
        }
    }

    private fun quad(s: Program, target: Int, texture: Int, matrix: FloatArray, b: Box, item: DrawItem?, alpha: Float, pad: Float = 0f) {
        s.use()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(target, texture); GLES30.glUniform1i(s["uImage"], 0)
        val angle = Math.toRadians(b.rotation.toDouble())
        GLES30.glUniform2f(s["uCanvas"], width.toFloat(), height.toFloat())
        GLES30.glUniform4f(s["uBox"], b.cx, b.cy, b.w, b.h)
        GLES30.glUniform2f(s["uTurn"], cos(angle).toFloat(), sin(angle).toFloat())
        GLES30.glUniform1f(s["uPad"], pad)
        GLES30.glUniformMatrix4fv(s["uTex"], 1, false, matrix, 0)
        GLES30.glUniform1f(s["uAlpha"], alpha.coerceIn(0f, 1f))
        GLES30.glUniform1f(s["uBlack"], item?.black?.coerceIn(0f, 1f) ?: 0f)
        mask(s, item?.layer?.mask, b)
        color(s, item?.let { it.layer.adjustmentAt(it.local) })
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun mask(s: Program, m: Mask?, b: Box) {
        val kind = when (m?.shape) { MaskShape.RECT -> 1; MaskShape.ELLIPSE -> 2; MaskShape.SPLIT -> 3; MaskShape.LAYER, null -> 0 }
        GLES30.glUniform1i(s["uMask"], kind)
        if (kind == 0) return
        val angle = Math.toRadians(m!!.rotation.toDouble())
        GLES30.glUniform2f(s["uSize"], b.w, b.h)
        GLES30.glUniform4f(s["uMaskBox"], m.x, m.y, m.width, m.height)
        GLES30.glUniform2f(s["uMaskTurn"], cos(angle).toFloat(), sin(angle).toFloat())
        GLES30.glUniform1f(s["uFeather"], (m.feather * min(b.w, b.h) * 0.25f).coerceAtLeast(0.5f))
        GLES30.glUniform1i(s["uInvert"], if (m.inverted) 1 else 0)
    }

    private fun color(s: Program, a: Adjustment?) {
        val on = a != null && !a.isNeutral
        GLES30.glUniform1i(s["uAdjust"], if (on) 1 else 0)
        if (!on) return
        val m = colorMatrix(a)
        for (row in 0..2) for (column in 0..2) color[column * 3 + row] = m[row * 5 + column]
        GLES30.glUniformMatrix3fv(s["uColor"], 1, false, color, 0)
        GLES30.glUniform3f(s["uOffset"], m[4] / 255f, m[9] / 255f, m[14] / 255f)
        GLES30.glUniform1i(s["uShift"], if (a.shiftsColor) 1 else 0)
        if (!a.shiftsColor) return
        GLES30.glUniform1f(s["uHue"], a.hue)
        for ((i, band) in ColorBand.entries.withIndex()) {
            val x = a.bands[band]
            bands[i * 3] = x?.hue ?: 0f; bands[i * 3 + 1] = x?.saturation ?: 0f; bands[i * 3 + 2] = x?.lightness ?: 0f
        }
        GLES30.glUniform3fv(s["uBands"], ColorBand.entries.size, bands, 0)
    }

    /** Menyalin hasil [draw] ke layar atau encoder yang sedang aktif. */
    fun show(w: Int, h: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0); GLES30.glViewport(0, 0, w, h)
        GLES30.glDisable(GLES30.GL_BLEND); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        quad(still, GLES30.GL_TEXTURE_2D, pages[top].texture, FLIP, Box(width / 2f, height / 2f, width.toFloat(), height.toFloat(), 0f), null, 1f)
    }

    fun release() {
        pictures.values.forEach { dropTexture(it.texture) }
        pages.forEach(Page::release); still.release(); video.release()
    }
}
