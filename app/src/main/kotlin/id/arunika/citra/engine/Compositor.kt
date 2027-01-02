package id.arunika.citra.engine

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLUtils
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import id.arunika.citra.core.Adjustment
import id.arunika.citra.core.ChromaKey
import id.arunika.citra.core.ColorBand
import id.arunika.citra.core.DrawItem
import id.arunika.citra.core.EffectType
import id.arunika.citra.core.KEY_REACH
import id.arunika.citra.core.Layer
import id.arunika.citra.core.LayerType
import id.arunika.citra.core.Mask
import id.arunika.citra.core.MaskShape
import id.arunika.citra.core.Project
import id.arunika.citra.core.Prop
import id.arunika.citra.core.Reveal
import id.arunika.citra.core.adjustmentAt
import id.arunika.citra.core.clock
import id.arunika.citra.core.depthOf
import id.arunika.citra.core.effect
import id.arunika.citra.core.itemOf
import id.arunika.citra.core.itemsAt
import id.arunika.citra.core.valueAt
import id.arunika.citra.render.Box
import id.arunika.citra.render.Renderer
import id.arunika.citra.render.colorMatrix
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Sisi terpanjang gambar teks dan shape. Semua GPU dengan OpenGL ES 3 sanggup sebesar ini. */
private const val MAX_PICTURE = 2048f
private const val MAX_PICTURES = 32

/** Gambar digambar ulang hanya di kelipatan dua, jadi teks yang membesar pelan tidak dibuat ulang setiap frame. */
fun pictureScale(scale: Float): Float {
    var k = 1f
    while (k < scale) k *= 2
    while (k > 1f / 64 && k / 2 >= scale) k /= 2
    return k
}

/** Menumpuk semua layer di GPU. Preview dan export memakai kelas yang sama, hanya beda ukuran. */
class Compositor(val width: Int, val height: Int, private val renderer: Renderer) {
    /** [pad] adalah tepi kosongnya dalam piksel kanvas, saat layernya digambar dengan ukuran [scale]. */
    private class Picture(val texture: Int, val pad: Float, val scale: Float) { var used = 0 }

    private val canvas = Size(width.toFloat(), height.toFloat())
    private val full = Box(width / 2f, height / 2f, width.toFloat(), height.toFloat(), 0f)
    private val still = Program(VERTEX, layerShader(video = false))
    private val video = Program(VERTEX, layerShader(video = true))
    /** Shader efek jauh lebih panjang, jadi baru disiapkan saat ada yang memakainya. */
    private val stillFx = lazy { Program(VERTEX, layerShader(video = false, fx = true)) }
    private val videoFx = lazy { Program(VERTEX, layerShader(video = true, fx = true)) }
    /** Lembar yang sedang tidak dipakai. Jumlahnya hanya bertambah saat susunan composition-nya lebih dalam. */
    private val free = ArrayDeque<Page>()
    private var result: Page? = null
    private val pictures = HashMap<Any, Picture>()
    private var round = 0
    private val color = FloatArray(9)
    private val shape = FloatArray(9)
    private val amounts = FloatArray(EffectType.entries.size)
    private val times = FloatArray(EffectType.entries.size)
    private val bands = FloatArray(ColorBand.entries.size * 3)

    /** Hasil [draw] terakhir. Baris pertamanya ada di bawah, seperti semua texture OpenGL. */
    val texture: Int get() = result!!.texture

    /** Menggambar satu frame dengan gambar video yang sedang terpasang di [videos]. Video yang belum punya gambar memakai gambar diamnya. */
    fun draw(p: Project, compId: String, t: Long, videos: Videos) {
        result?.let(free::add)
        round++
        GLES30.glEnable(GLES30.GL_BLEND); GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        result = compose(p, compId, t, videos, "", 1f)
        if (pictures.size > MAX_PICTURES) pictures.values.removeAll { x -> (x.used != round).also { if (it) dropTexture(x.texture) } }
    }

    private fun sheet(opacity: Float): Page = (free.removeLastOrNull() ?: Page(width, height)).also {
        it.bind()
        // GPU HP tidak perlu memuat isi lama kalau lembarnya dibersihkan dulu.
        GLES30.glClearColor(0f, 0f, 0f, opacity); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
    }

    /** Composition dan mask digambar lebih dulu ke lembar sendiri. Meninggalkan lembar yang belum selesai mahal di GPU HP. */
    private fun compose(p: Project, compId: String, t: Long, videos: Videos, path: String, opacity: Float): Page {
        val items = p.itemsAt(compId, t).filter { alpha(it) > 0f }
        val inner = items.map { inside(p, it, videos, path) }
        val masks = items.map { i -> i.layer.mask?.takeIf { it.shape == MaskShape.LAYER }?.let { stencil(p, compId, it, t, videos, path) } }
        var page = sheet(opacity)
        for ((i, item) in items.withIndex()) {
            if (item.layer.type == LayerType.ADJUSTMENT) page = adjust(page, item, masks[i], opacity)
            else layer(p, item, videos, path, inner[i], masks[i])
        }
        for (used in inner + masks) if (used != null) free.add(used)
        return page
    }

    private fun alpha(item: DrawItem) = item.layer.valueAt(Prop.OPACITY, item.local) * item.alpha

    private fun inside(p: Project, item: DrawItem, videos: Videos, path: String): Page? =
        if (item.layer.type == LayerType.COMPOSITION) compose(p, item.layer.compositionId!!, item.source, videos, "$path${item.layer.id}/", 0f) else null

    /** Layer sumber mask di posisinya sendiri. Kalau sedang tidak tampil, lembarnya kosong. */
    private fun stencil(p: Project, compId: String, m: Mask, t: Long, videos: Videos, path: String): Page {
        val source = m.sourceLayerId?.let { p.itemOf(compId, it, t) }?.let { it.copy(layer = it.layer.copy(mask = null)) }
        val inner = source?.let { inside(p, it, videos, path) }
        val page = sheet(0f)
        if (source != null && alpha(source) > 0f) layer(p, source, videos, path, inner, null)
        inner?.let(free::add)
        return page
    }

    private fun layer(p: Project, item: DrawItem, videos: Videos, path: String, inner: Page?, mask: Page?) {
        val l = item.layer
        val calm = renderer.box(item, canvas)
        if (calm.w <= 0f || calm.h <= 0f) return
        val b = calm.moved(item)
        val m = p.media(l.mediaId)
        val source = if (l.type == LayerType.VIDEO && m?.missing == false) videos[path + l.id]?.takeIf { it.filled } else null
        val bitmap = if (m != null && !m.missing) renderer.assets.bitmaps[m.uri] else null
        val between = source?.between
        when {
            between != null -> quad(GLES30.GL_TEXTURE_2D, between.texture, FLIP, b, item, alpha(item), mask, size = Size(between.width.toFloat(), between.height.toFloat()))
            source != null -> quad(VIDEO_TEXTURE, source.texture, source.matrix, b, item, alpha(item), mask, size = m!!.let { Size(it.width.toFloat(), it.height.toFloat()) })
            inner != null -> quad(GLES30.GL_TEXTURE_2D, inner.texture, FLIP, b, item, alpha(item), mask)
            bitmap != null -> quad(GLES30.GL_TEXTURE_2D, image(bitmap).texture, SAME, b, item, alpha(item), mask, size = Size(bitmap.width.toFloat(), bitmap.height.toFloat()))
            l.type == LayerType.AUDIO || l.type == LayerType.ADJUSTMENT -> Unit
            else -> {
                val x = picture(p, item)
                quad(GLES30.GL_TEXTURE_2D, x.texture, SAME, b, item, alpha(item), mask, x.pad * l.valueAt(Prop.SCALE, item.local) / x.scale * b.w / calm.w)
            }
        }
    }

    /** Adjustment layer mengubah semua yang sudah digambar, jadi hasilnya ditulis ke lembar baru. */
    private fun adjust(from: Page, item: DrawItem, mask: Page?, opacity: Float): Page {
        val page = sheet(opacity)
        if (alpha(item) < 1f || item.layer.mask != null) quad(GLES30.GL_TEXTURE_2D, from.texture, FLIP, full, null, 1f)
        val own = item.layer.mask?.let { if (it.shape == MaskShape.LAYER) it else onCanvas(it, renderer.box(item, canvas)) }
        quad(GLES30.GL_TEXTURE_2D, from.texture, FLIP, full.moved(item), item.copy(layer = item.layer.copy(mask = own)), alpha(item), mask)
        free.add(from)
        return page
    }

    /** Mask di dalam kotak [b], ditulis ulang relatif terhadap seluruh kanvas. */
    private fun onCanvas(m: Mask, b: Box): Mask {
        val angle = Math.toRadians(b.rotation.toDouble())
        val dx = (m.x - 0.5f) * b.w
        val dy = (m.y - 0.5f) * b.h
        return m.copy(
            x = (b.cx + dx * cos(angle) - dy * sin(angle)).toFloat() / width, y = (b.cy + dx * sin(angle) + dy * cos(angle)).toFloat() / height,
            width = m.width * b.w / width, height = m.height * b.h / height, rotation = m.rotation + b.rotation, feather = m.feather * min(b.w, b.h) / min(width, height),
        )
    }

    private fun kept(key: Any, make: () -> Picture): Picture = pictures.getOrPut(key, make).also { it.used = round }

    /** Gambar dari HP dikirim ke GPU sekali, beserta versi kecilnya supaya tidak bergerigi saat diperkecil. */
    private fun image(bitmap: ImageBitmap): Picture = kept(bitmap) {
        val own = bitmap.asAndroidBitmap()
        // Gambar 16 bit tidak bisa dibuatkan versi kecil di semua GPU.
        val plain = if (own.config == Bitmap.Config.ARGB_8888) own else own.copy(Bitmap.Config.ARGB_8888, false)
        val texture = upload(plain)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR); GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        if (plain !== own) plain.recycle()
        Picture(texture, 0f, 1f)
    }

    private fun upload(bitmap: Bitmap): Int = newTexture(GLES30.GL_TEXTURE_2D).also { GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0) }

    /**
     * Teks, shape, dan tanda file hilang digambar sekali, lalu dipakai terus selama isinya tidak berubah.
     * Teks cukup dibesarkan, sedangkan tebal garis shape tidak ikut skala, jadi shape digambar ulang di setiap ukuran.
     */
    private fun picture(p: Project, item: DrawItem): Picture {
        val l = item.layer
        val now = l.valueAt(Prop.SCALE, item.local)
        // ponytail: teks yang hurufnya sedang bergerak digambar ulang di CPU setiap frame. Cukup cepat untuk animasi pendek. Kalau tersendat, simpan hurufnya satu per satu di GPU.
        if (item.letters != null) pictures.remove(l.id)?.let { dropTexture(it.texture) }
        val scale = if (l.text != null) pictureScale(now) else now
        val flat = l.copy(scale = scale, width = l.valueAt(Prop.WIDTH, item.local), height = l.valueAt(Prop.HEIGHT, item.local), keyframes = emptyList())
        return kept(if (item.letters != null) l.id else listOf(l.text, l.text?.let { renderer.assets.typeface(it.font) }, l.shape, l.mediaId, p.media(l.mediaId)?.missing, flat.width, flat.height, scale)) { paint(p, item, flat) }
    }

    private fun paint(p: Project, item: DrawItem, flat: Layer): Picture {
        val still = item.copy(layer = flat)
        // Yang terlalu besar untuk GPU digambar di kanvas yang lebih kecil, lalu dibesarkan.
        val k = renderer.box(still, canvas).let { min(1f, MAX_PICTURE / max(it.w, it.h)) }
        val pad = 2 + ceil((renderer.reach(item, canvas) * flat.scale + (flat.shape?.strokeWidth ?: 0f) * width) * k).toInt()
        val bitmap = renderer.picture(p, still, canvas * k, pad)
        return Picture(upload(bitmap), pad / k, flat.scale).also { bitmap.recycle() }
    }

    /** [size] adalah ukuran asli gambarnya, untuk efek yang melihat piksel aslinya. */
    private fun quad(target: Int, texture: Int, matrix: FloatArray, b: Box, item: DrawItem?, alpha: Float, stencil: Page? = null, pad: Float = 0f, size: Size = canvas) {
        val swept = item != null && (item.blur > 0f || item.sweepX != 0f || item.sweepY != 0f || item.sweepTurn != 0f)
        val fx = item != null && (swept || item.mirror || item.effects.any { it.type != EffectType.SHAKE && it.type != EffectType.PULSE && it.amount > 0f })
        val s = if (target == VIDEO_TEXTURE) (if (fx) videoFx.value else video) else if (fx) stillFx.value else still
        s.use()
        // Kedua sampler harus selalu menunjuk tempat yang berbeda, karena jenisnya bisa berbeda.
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, stencil?.texture ?: 0); GLES30.glUniform1i(s["uStencil"], 1)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(target, texture); GLES30.glUniform1i(s["uImage"], 0)
        val angle = Math.toRadians(b.rotation.toDouble())
        GLES30.glUniform2f(s["uCanvas"], width.toFloat(), height.toFloat())
        GLES30.glUniform4f(s["uBox"], b.cx, b.cy, b.w, b.h)
        GLES30.glUniform2f(s["uTurn"], cos(angle).toFloat(), sin(angle).toFloat())
        val warp = b.warp(depthOf(width.toFloat(), height.toFloat()))
        // OpenGL membaca matriks per kolom.
        if (warp != null) for (i in 0..8) shape[i % 3 * 3 + i / 3] = warp[i]
        GLES30.glUniformMatrix3fv(s["uWarp"], 1, false, if (warp != null) shape else LEVEL, 0)
        GLES30.glUniform1i(s["uEdge"], if (warp != null && !swept && item?.mirror != true) 1 else 0)
        GLES30.glUniform2f(s["uSize"], b.w, b.h)
        GLES30.glUniform1f(s["uPad"], pad)
        GLES30.glUniformMatrix4fv(s["uTex"], 1, false, matrix, 0)
        GLES30.glUniform1f(s["uAlpha"], alpha.coerceIn(0f, 1f))
        GLES30.glUniform1f(s["uBlack"], item?.black?.coerceIn(-1f, 1f) ?: 0f)
        reveal(s, item?.reveal)
        key(s, item?.layer?.chromaKey)
        mask(s, item?.layer?.mask, b)
        color(s, item?.let { it.layer.adjustmentAt(it.local) })
        GLES30.glUniform1f(s["uGrow"], 1f)
        if (fx) effects(s, item!!, swept, b, b.w + 2 * pad, b.h + 2 * pad, size)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun key(s: Program, k: ChromaKey?) {
        GLES30.glUniform1i(s["uKeyed"], if (k != null) 1 else 0)
        if (k == null) return
        val c = k.color.toInt()
        GLES30.glUniform3f(s["uKey"], (c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f)
        val from = k.tolerance * KEY_REACH
        GLES30.glUniform2f(s["uKeyRange"], from, from + (k.softness * KEY_REACH).coerceAtLeast(0.001f))
    }

    private fun mask(s: Program, m: Mask?, b: Box) {
        val kind = when (m?.shape) { MaskShape.RECT -> 1; MaskShape.ELLIPSE -> 2; MaskShape.SPLIT -> 3; MaskShape.LAYER -> 4; null -> 0 }
        GLES30.glUniform1i(s["uMask"], kind)
        if (kind == 0) return
        val angle = Math.toRadians(m!!.rotation.toDouble())
        GLES30.glUniform4f(s["uMaskBox"], m.x, m.y, m.width, m.height)
        GLES30.glUniform2f(s["uMaskTurn"], cos(angle).toFloat(), sin(angle).toFloat())
        GLES30.glUniform1f(s["uFeather"], (m.feather * min(b.w, b.h) * 0.25f).coerceAtLeast(0.5f))
        GLES30.glUniform1i(s["uInvert"], if (m.inverted) 1 else 0)
    }

    private fun reveal(s: Program, r: Reveal?) {
        GLES30.glUniform4f(s["uReveal"], r?.x?.toFloat() ?: 0f, r?.y?.toFloat() ?: 0f, r?.progress ?: 0f, if (r == null) 0f else if (r.hide) -1f else 1f)
        if (r != null) GLES30.glUniform2i(s["uShape"], r.shape.ordinal, if (r.local) 1 else 0)
        GLES30.glUniform1f(s["uSoft"], (r?.soft ?: 0f).coerceAtLeast(0.002f))
    }

    private fun effects(s: Program, item: DrawItem, swept: Boolean, b: Box, w: Float, h: Float, size: Size) {
        for (t in EffectType.entries) item.effect(t).let { amounts[t.ordinal] = it?.amount ?: 0f; times[t.ordinal] = (item.clock * (it?.speed ?: 1f)).mod(60.0).toFloat() }
        GLES30.glUniform1fv(s["uAmount"], amounts.size, amounts, 0); GLES30.glUniform1fv(s["uTime"], times.size, times, 0)
        val blur = maxOf(item.blur, amounts[EffectType.ZOOM_BLUR.ordinal] * 0.4f)
        // Tepi gambar yang tidak memenuhi kanvas ikut kabur ke luar kotaknya. Selain itu, yang di luar gambar diisi cerminannya.
        val soft = swept && !item.mirror
        // Arah gesernya dihitung di gambar yang belum diputar.
        val lean = Math.toRadians(-b.rotation.toDouble())
        val dx = item.sweepX * width
        val dy = item.sweepY * height
        val sweepX = ((dx * cos(lean) - dy * sin(lean)) / w).toFloat()
        val sweepY = ((dx * sin(lean) + dy * cos(lean)) / h).toFloat()
        // Cerminannya dibuat cukup luas untuk zoom, geseran, dan putaran terjauh. Yang di luar kanvas tidak digambar GPU.
        GLES30.glUniform1f(s["uGrow"], if (item.mirror) 9.1f else if (soft) 1 / (1 - blur / 2) + max(abs(sweepX), abs(sweepY)) + (if (item.sweepTurn != 0f) 0.8f else 0f) else 1f)
        GLES30.glUniform1i(s["uMirror"], if (soft) 0 else 1)
        GLES30.glUniform2f(s["uZoomBlur"], 1 - blur / 2, 1 + blur / 2)
        GLES30.glUniform2f(s["uSweep"], sweepX, sweepY); GLES30.glUniform1f(s["uSpin"], Math.toRadians(item.sweepTurn.toDouble()).toFloat())
        GLES30.glUniform2f(s["uArea"], w / height, h / height)
        // Satu langkah minimal satu piksel gambar asli, dan minimal satu piksel layar.
        GLES30.glUniform2f(s["uTexel"], 1 / size.width.coerceIn(1f, w), 1 / size.height.coerceIn(1f, h))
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
        quad(GLES30.GL_TEXTURE_2D, texture, FLIP, full, null, 1f)
    }

    fun release() {
        pictures.values.forEach { dropTexture(it.texture) }
        (free + listOfNotNull(result)).forEach(Page::release); still.release(); video.release()
        for (x in listOf(stillFx, videoFx)) if (x.isInitialized()) x.value.release()
    }
}
