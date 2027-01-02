package id.arunika.citra.render

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.Typeface
import android.icu.text.BreakIterator
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toComposeRect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import id.arunika.citra.core.Adjustment
import id.arunika.citra.core.ChromaKey
import id.arunika.citra.core.ColorShifter
import id.arunika.citra.core.DrawItem
import id.arunika.citra.core.Filter
import id.arunika.citra.core.Layer
import id.arunika.citra.core.LayerType
import id.arunika.citra.core.Mask
import id.arunika.citra.core.MaskShape
import id.arunika.citra.core.Media
import id.arunika.citra.core.Project
import id.arunika.citra.core.Prop
import id.arunika.citra.core.Letters
import id.arunika.citra.core.MotionType
import id.arunika.citra.core.Reveal
import id.arunika.citra.core.RevealShape
import id.arunika.citra.core.depthOf
import id.arunika.citra.core.inverse
import id.arunika.citra.core.through
import id.arunika.citra.core.warp
import id.arunika.citra.core.ShapeKind
import id.arunika.citra.core.ShapeStyle
import id.arunika.citra.core.TextAlign
import id.arunika.citra.core.TextStyle
import id.arunika.citra.core.adjustmentAt
import id.arunika.citra.core.itemOf
import id.arunika.citra.core.itemsAt
import id.arunika.citra.core.keep
import id.arunika.citra.core.shake
import id.arunika.citra.core.valueAt
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/** Kotak sebuah layer di kanvas, dalam piksel. */
data class Box(
    val cx: Float, val cy: Float, val w: Float, val h: Float, val rotation: Float,
    val tiltX: Float = 0f, val tiltY: Float = 0f, val corners: List<Float> = emptyList(), val hinge: Boolean = false,
) {
    /** Lihat [warp]. [depth] adalah jarak kamera di kanvasnya. */
    fun warp(depth: Float): FloatArray? = warp(w, h, tiltX, tiltY, corners, depth, hinge)

    fun contains(p: Offset, canvas: Size, slop: Float = 0f): Boolean {
        val at = inside(p, canvas) ?: return false
        return abs(at.x) <= w / 2 + slop && abs(at.y) <= h / 2 + slop
    }

    /** Titik [p] di kanvas menjadi jarak dari tengah layer, sebelum diputar dan dimiringkan. Dengan [bent] false, geseran sudutnya tidak dihitung. */
    fun inside(p: Offset, canvas: Size, bent: Boolean = true): Offset? {
        val a = Math.toRadians(-rotation.toDouble())
        val dx = p.x - cx
        val dy = p.y - cy
        val flat = Offset((dx * Math.cos(a) - dy * Math.sin(a)).toFloat(), (dx * Math.sin(a) + dy * Math.cos(a)).toFloat())
        val m = (if (bent) this else copy(corners = emptyList())).warp(depthOf(canvas.width, canvas.height)) ?: return flat
        return inverse(m)?.let { through(it, flat.x, flat.y) }?.let { (x, y) -> Offset(x, y) }
    }

    /** Letak sudut ke-[i] di kanvas: kiri atas, kanan atas, kiri bawah, kanan bawah. Null kalau ada di belakang kamera. */
    fun corner(i: Int, canvas: Size, pad: Float = 0f): Offset? {
        val x = (i % 2 - 0.5f) * (w + 2 * pad)
        val y = (i / 2 - 0.5f) * (h + 2 * pad)
        val m = warp(depthOf(canvas.width, canvas.height))
        val (u, v) = if (m == null) x to y else through(m, x, y) ?: return null
        val a = Math.toRadians(rotation.toDouble())
        return Offset((cx + u * Math.cos(a) - v * Math.sin(a)).toFloat(), (cy + u * Math.sin(a) + v * Math.cos(a)).toFloat())
    }

    /** Kotaknya setelah digoyang efek shake dan dibesarkan transisi. Bingkai pilihan di preview tidak ikut, supaya tetap bisa dipegang. */
    fun moved(item: DrawItem): Box {
        val s = item.shake()
        val k = item.zoom * (s?.zoom ?: 1f)
        return copy(
            cx = cx + (s?.x ?: 0f) * w, cy = cy + (s?.y ?: 0f) * h, w = w * k, h = h * k, rotation = rotation + item.turn + (s?.turn ?: 0f),
            tiltX = tiltX + item.tiltX, tiltY = tiltY + item.tiltY, hinge = item.hinge,
        )
    }
}

private const val MAX_SHIFT_PIXELS = 600_000f
private val SAMPLE = listOf(Color(0xFF274B7A), Color(0xFF5FA3C7), Color(0xFFE9C48F), Color(0xFFC9694A), Color(0xFF4C7A45))
/** Pengganti saat tidak ada yang perlu dipotong. */
private val NOTHING = Reveal(0, 0, 0f, 0f, hide = false, RevealShape.BLOCKS)

class Renderer(val assets: Assets) {
    private data class TextKey(val style: TextStyle, val width: Int, val px: Float, val font: Typeface)
    private val layouts = LruCache<TextKey, StaticLayout>(64)
    private val shifters = LruCache<Adjustment, ColorShifter>(4)
    private val keyed = LruCache<Pair<ImageBitmap, ChromaKey>, ImageBitmap>(4)

    private fun layout(style: TextStyle, width: Float, px: Float): StaticLayout {
        val font = assets.typeface(style.font)
        val key = TextKey(style, width.toInt().coerceAtLeast(1), px, font)
        layouts.get(key)?.let { return it }
        // Tanpa LINEAR, lebar huruf dibulatkan menurut ukurannya, jadi baris di preview bisa patah di kata yang berbeda dari hasil export.
        val paint = TextPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.SUBPIXEL_TEXT_FLAG or AndroidPaint.LINEAR_TEXT_FLAG).apply {
            val face = (if (style.bold) Typeface.BOLD else 0) or (if (style.italic) Typeface.ITALIC else 0)
            // Font yang tidak punya versi tebal atau miring ditebalkan dan dimiringkan oleh Android.
            typeface = Typeface.create(font, face); isUnderlineText = style.underline
            textSize = px.coerceAtLeast(1f); letterSpacing = style.spacing
        }
        val align = when (style.align) {
            TextAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }
        return StaticLayout.Builder.obtain(style.text, 0, style.text.length, paint, key.width)
            .setAlignment(align).setIncludePad(false).build().also { layouts.put(key, it) }
    }

    fun box(item: DrawItem, canvas: Size): Box {
        val l = item.layer
        fun v(p: Prop) = l.valueAt(p, item.local)
        val scale = v(Prop.SCALE)
        val w = v(Prop.WIDTH) * canvas.width * scale
        val h = l.text?.let { layout(it, w, it.size * canvas.height * scale).height.toFloat() } ?: (v(Prop.HEIGHT) * canvas.height * scale)
        return Box((v(Prop.X) + item.slide) * canvas.width, (v(Prop.Y) + item.rise) * canvas.height, w, h, v(Prop.ROTATION), v(Prop.TILT_X), v(Prop.TILT_Y), l.corners)
    }

    /**
     * Isi satu layer teks, shape, atau gambar untuk diunggah ke GPU, dengan tepi kosong [pad] piksel.
     * Rotasi, opacity, mask, dan warna tidak ikut, karena itu dikerjakan GPU.
     */
    fun picture(p: Project, item: DrawItem, canvas: Size, pad: Int): Bitmap {
        val b = box(item, canvas)
        val image = ImageBitmap(ceil(b.w).toInt().coerceAtLeast(1) + 2 * pad, ceil(b.h).toInt().coerceAtLeast(1) + 2 * pad)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(image.width.toFloat(), image.height.toFloat())) {
            translate(pad + b.w / 2, pad + b.h / 2) { content(p, item, Rect(-b.w / 2, -b.h / 2, b.w / 2, b.h / 2), canvas) }
        }
        return image.asAndroidBitmap()
    }

    /** Sejauh apa teks bisa keluar dari kotaknya karena garis tepi, bayangan, latar, dan animasi hurufnya, sebelum dikalikan skalanya. */
    fun reach(item: DrawItem, canvas: Size): Float {
        val s = item.layer.text ?: return 0f
        val still = s.strokeWidth + s.size * (s.shadow * 1.1f + (if (s.shadow > 0f) s.shadowShift * 0.3f else 0f) + (if (s.background != null) 0.35f else 0f))
        val moving = item.letters?.let { if (it.type == MotionType.SPREAD) item.layer.valueAt(Prop.WIDTH, item.local) * canvas.width * 0.3f else s.size * canvas.height } ?: 0f
        return still * canvas.height + moving
    }

    /**
     * Menggambar satu frame composition memenuhi [canvas].
     * ponytail: dari semua efek, di sini hanya shake dan pulse yang digambar, dan transisi digambar tanpa motion blur, cermin, tepi lembut, dan bentuk yang rumit. Jalur ini hanya untuk gambar kecil di daftar proyek
     * dan preview yang mesin videonya belum siap. Yang lain ada di shader.
     */
    fun DrawScope.drawFrame(p: Project, compId: String, t: Long, canvas: Size = size) =
        drawItems(p, compId, p.itemsAt(compId, t), t, canvas)

    private fun DrawScope.drawItems(p: Project, compId: String, items: List<DrawItem>, t: Long, canvas: Size) {
        val k = items.indexOfLast { it.layer.type == LayerType.ADJUSTMENT }
        if (k < 0) return items.forEach { drawItem(p, compId, it, t, canvas) }
        // Adjustment layer mengubah semua yang ada di bawahnya, jadi yang di bawah digambar ke satu lembar dulu.
        val below = items.take(k)
        val adj = items[k]
        val alpha = adj.layer.valueAt(Prop.OPACITY, adj.local)
        val adjustment = adj.layer.adjustmentAt(adj.local)
        val all = Rect(Offset.Zero, canvas)
        if (alpha >= 1f && adj.layer.mask == null) {
            adjusted(all, 1f, adjustment) { drawItems(p, compId, below, t, canvas) }
        } else {
            drawItems(p, compId, below, t, canvas)
            sheet(all, alpha = alpha) {
                adjusted(all, 1f, adjustment) { drawItems(p, compId, below, t, canvas) }
                adj.layer.mask?.let { m ->
                    if (m.shape == MaskShape.LAYER) cutWithLayer(p, compId, m, t, canvas)
                    else transformed(box(adj, canvas)) { b -> cutWithShape(m, b) }
                }
            }
        }
        items.drop(k + 1).forEach { drawItem(p, compId, it, t, canvas) }
    }

    private fun DrawScope.drawItem(p: Project, compId: String, item: DrawItem, t: Long, canvas: Size, asMask: Boolean = false) {
        val r = item.reveal?.takeIf { !it.local } ?: return drawWhole(p, compId, item, t, canvas, asMask)
        val shown = opened(r, Rect(Offset.Zero, canvas)) ?: return drawWhole(p, compId, if (r.hide) item else item.copy(alpha = item.alpha * r.progress), t, canvas, asMask)
        clipPath(shown, if (r.hide) ClipOp.Difference else ClipOp.Intersect) { drawWhole(p, compId, item, t, canvas, asMask) }
    }

    /** Bagian [area] yang sudah terbuka, atau null untuk bentuk yang hanya ada di shader. */
    private fun opened(r: Reveal, area: Rect): Path? = when (r.shape) {
        RevealShape.CIRCLE -> Path().apply { addOval(Rect(area.center, Offset(area.width, area.height).getDistance() / 2 * r.progress)) }
        RevealShape.LINE -> Path().apply {
            val size = Size(if (r.x == 0) area.width else area.width * r.progress, if (r.y == 0) area.height else area.height * r.progress)
            addRect(Rect(Offset(if (r.x < 0) area.right - size.width else area.left, if (r.y < 0) area.bottom - size.height else area.top), size))
        }
        else -> null
    }

    private fun DrawScope.drawWhole(p: Project, compId: String, item: DrawItem, t: Long, canvas: Size, asMask: Boolean) {
        val l = item.layer
        val mask = if (asMask) null else l.mask
        if (mask?.shape == MaskShape.LAYER) {
            // Mask dari layer lain dipasang di ruang kanvas, jadi posisinya mengikuti layer sumber, bukan layer ini.
            sheet(Rect(Offset.Zero, canvas)) {
                drawBody(p, item, null, canvas)
                cutWithLayer(p, compId, mask, t, canvas)
            }
        } else drawBody(p, item, mask, canvas)
    }

    /** Urutan tetap: chroma key, adjustment, mask, posisi dan rotasi, opacity. */
    private fun DrawScope.drawBody(p: Project, item: DrawItem, mask: Mask?, canvas: Size) {
        val l = item.layer
        val alpha = l.valueAt(Prop.OPACITY, item.local) * item.alpha
        if (alpha <= 0f) return
        val adjustment = l.adjustmentAt(item.local)
        transformed(box(item, canvas), item, canvas) { b ->
            val bounds = b.inflate((l.shape?.strokeWidth ?: 0f) * canvas.width + reach(item, canvas) * l.valueAt(Prop.SCALE, item.local))
            val open = item.reveal?.takeIf { it.local }
            opened(open ?: NOTHING, bounds)?.takeIf { open != null }?.let { drawContext.canvas.clipPath(it, if (open!!.hide) ClipOp.Difference else ClipOp.Intersect) }
            val plain = alpha >= 1f && adjustment.isNeutral && mask == null
            val body: DrawScope.() -> Unit = {
                content(p, item, b, canvas)
                mask?.let { cutWithShape(it, b) }
            }
            if (plain) body() else adjusted(bounds, alpha, adjustment, body)
            if (item.black != 0f) drawRect(if (item.black > 0f) Color.Black else Color.White, b.topLeft, b.size, alpha = abs(item.black).coerceAtMost(1f))
        }
    }

    private inline fun DrawScope.transformed(b: Box, item: DrawItem? = null, canvas: Size = size, crossinline draw: DrawScope.(Rect) -> Unit) = withTransform({
        val m = if (item == null) b else b.moved(item)
        translate(m.cx, m.cy); rotate(m.rotation, Offset.Zero)
        m.warp(depthOf(canvas.width, canvas.height))?.let { w ->
            // Compose menulis matriksnya 4 x 4 per kolom.
            transform(Matrix(floatArrayOf(w[0], w[3], 0f, w[6], w[1], w[4], 0f, w[7], 0f, 0f, 1f, 0f, w[2], w[5], 0f, w[8])))
        }
        if (m.w != b.w && b.w > 0f) scale(m.w / b.w, m.w / b.w, Offset.Zero)
    }) { draw(Rect(-b.w / 2, -b.h / 2, b.w / 2, b.h / 2)) }

    private inline fun DrawScope.sheet(bounds: Rect, alpha: Float = 1f, filter: ColorFilter? = null, blend: BlendMode = BlendMode.SrcOver, body: DrawScope.() -> Unit) {
        val canvas = drawContext.canvas
        canvas.saveLayer(bounds, Paint().apply { this.alpha = alpha.coerceIn(0f, 1f); colorFilter = filter; blendMode = blend })
        body()
        canvas.restore()
    }

    /**
     * Menggambar [body] dengan warna yang sudah diatur. Hue dan HSL dihitung per piksel, lalu sisanya lewat matriks warna.
     * ponytail: dihitung di CPU dengan batas [MAX_SHIFT_PIXELS], jadi gambarnya sedikit lebih lembut. Ganti dengan shader saat mesin video ada.
     */
    private fun DrawScope.adjusted(bounds: Rect, alpha: Float, a: Adjustment, body: DrawScope.() -> Unit) {
        val filter = if (a.isNeutral) null else colorFilter(a)
        if (!a.shiftsColor) return sheet(bounds, alpha, filter, body = body)
        val area = bounds.intersect(drawContext.canvas.nativeCanvas.clipBounds.toComposeRect())
        if (area.isEmpty) return
        val k = minOf(1f, sqrt(MAX_SHIFT_PIXELS / (area.width * area.height)))
        val w = ceil(area.width * k).toInt()
        val h = ceil(area.height * k).toInt()
        val image = ImageBitmap(w, h)
        CanvasDrawScope().draw(this, layoutDirection, Canvas(image), Size(w.toFloat(), h.toFloat())) {
            withTransform({ scale(w / area.width, h / area.height, Offset.Zero); translate(-area.left, -area.top) }) { body() }
        }
        val pixels = IntArray(w * h)
        val bitmap = image.asAndroidBitmap()
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val key = Adjustment(hue = a.hue, bands = a.bands)
        (shifters.get(key) ?: ColorShifter(key).also { shifters.put(key, it) }).apply(pixels)
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        withTransform({ translate(area.left, area.top); scale(area.width / w, area.height / h, Offset.Zero) }) {
            drawImage(image, alpha = alpha.coerceIn(0f, 1f), colorFilter = filter)
        }
    }

    private fun DrawScope.cutWithLayer(p: Project, compId: String, mask: Mask, t: Long, canvas: Size) =
        sheet(Rect(Offset.Zero, canvas), blend = if (mask.inverted) BlendMode.DstOut else BlendMode.DstIn) {
            mask.sourceLayerId?.let { p.itemOf(compId, it, t) }?.let { drawItem(p, compId, it, t, canvas, asMask = true) }
        }

    private fun DrawScope.cutWithShape(m: Mask, b: Rect) = sheet(b.inflate(4f), blend = if (m.inverted) BlendMode.DstOut else BlendMode.DstIn) {
        val r = Rect(Offset(b.left + (m.x - m.width / 2) * b.width, b.top + (m.y - m.height / 2) * b.height), Size(m.width * b.width, m.height * b.height))
        withTransform({ rotate(m.rotation, r.center) }) {
            val path = Path().apply {
                when (m.shape) {
                    MaskShape.ELLIPSE -> addOval(r)
                    // Garis pembagi menampilkan sisi atasnya, jadi dibuat jauh lebih besar dari layer.
                    MaskShape.SPLIT -> max(b.width, b.height).let { far -> addRect(Rect(r.center.x - far * 3, r.center.y - far * 6, r.center.x + far * 3, r.center.y)) }
                    else -> addRect(r)
                }
            }
            val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                val blur = m.feather * minOf(b.width, b.height) * 0.25f
                if (blur > 0.5f) maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            }
            drawContext.canvas.nativeCanvas.drawPath(path.asAndroidPath(), paint)
        }
    }

    private fun DrawScope.content(p: Project, item: DrawItem, b: Rect, canvas: Size) {
        val l = item.layer
        when (l.type) {
            LayerType.VIDEO, LayerType.IMAGE -> translate(b.left, b.top) { media(p.media(l.mediaId), b.size, l.chromaKey) }
            LayerType.TEXT -> l.text?.let { text(it, b, canvas, l.valueAt(Prop.SCALE, item.local), item.letters) }
            LayerType.SHAPE, LayerType.LINE -> l.shape?.let { shape(it, b, canvas) }
            LayerType.COMPOSITION -> translate(b.left, b.top) {
                scale(b.width / canvas.width, b.height / canvas.height, Offset.Zero) {
                    clipRect(0f, 0f, canvas.width, canvas.height) { drawFrame(p, l.compositionId!!, item.source, canvas) }
                }
            }
            LayerType.ADJUSTMENT, LayerType.AUDIO -> Unit
        }
    }

    fun DrawScope.media(m: Media?, area: Size, key: ChromaKey? = null) = clipRect(0f, 0f, area.width, area.height) {
        val bitmap = m?.let { assets.bitmaps[it.uri] }?.let { if (key == null) it else cut(it, key) }
        when {
            m == null || m.missing -> missing(m?.name ?: "", area)
            bitmap != null -> drawImage(bitmap, dstOffset = IntOffset.Zero, dstSize = IntSize(area.width.toInt() + 1, area.height.toInt() + 1))
            // Gambarnya masih dibaca dari file.
            else -> drawRect(Color(0xFF5A5A5A), size = area)
        }
    }

    /** Membuang warna latar. Gambar besar dikecilkan dulu ke [MAX_SHIFT_PIXELS], karena ini dihitung di CPU. */
    private fun cut(image: ImageBitmap, key: ChromaKey): ImageBitmap = keyed.get(image to key) ?: run {
        val own = image.asAndroidBitmap()
        val k = minOf(1f, sqrt(MAX_SHIFT_PIXELS / (own.width.toFloat() * own.height)))
        val small = Bitmap.createScaledBitmap(own, (own.width * k).toInt().coerceAtLeast(1), (own.height * k).toInt().coerceAtLeast(1), true)
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        for (i in pixels.indices) pixels[i] = pixels[i].let { c -> ((c ushr 24) * key.keep(c)).toInt() shl 24 or (c and 0xFFFFFF) }
        Bitmap.createBitmap(pixels, small.width, small.height, Bitmap.Config.ARGB_8888).asImageBitmap().also { keyed.put(image to key, it) }
    }

    /** Gambar kecil dari sekitar waktu sumber [at]. Selama belum jadi, yang dipakai gambar utama videonya. */
    fun DrawScope.still(m: Media, at: Long, area: Size) {
        val strip = assets.strips[m.uri] ?: return media(m, area)
        val n = stripFrames(m.duration)
        val i = (at * n / m.duration.coerceAtLeast(1)).toInt().coerceIn(0, n - 1)
        val cell = IntSize(strip.width / STRIP_COLUMNS, strip.height / ((n + STRIP_COLUMNS - 1) / STRIP_COLUMNS))
        // Lebihnya satu piksel tertutup gambar berikutnya, jadi tidak ada garis di sambungannya.
        drawImage(strip, IntOffset(i % STRIP_COLUMNS * cell.width, i / STRIP_COLUMNS * cell.height), cell, IntOffset.Zero, IntSize(area.width.toInt() + 1, area.height.toInt() + 1))
    }

    private fun DrawScope.missing(name: String, area: Size) {
        drawRect(Color(0xFF3A2A2A), size = area)
        val step = minOf(area.width, area.height) * 0.12f
        var x = -area.height
        while (x < area.width) {
            drawLine(Color(0xFF553636), Offset(x, area.height), Offset(x + area.height, 0f), step * 0.3f); x += step
        }
        val px = minOf(area.width, area.height) * 0.06f
        if (px < 7f) return
        val paint = TextPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply { textSize = px; color = 0xFFFFB4AB.toInt(); textAlign = AndroidPaint.Align.CENTER }
        drawContext.canvas.nativeCanvas.drawText("Missing file", area.width / 2, area.height / 2, paint)
        drawContext.canvas.nativeCanvas.drawText(name, area.width / 2, area.height / 2 + px * 1.4f, paint)
    }

    /** Contoh tulisan untuk kartu pilihan: satu baris di tengah. */
    fun DrawScope.sample(s: TextStyle) {
        val canvas = Size(size.width, size.height * 0.3f / s.size)
        val h = layout(s, size.width, s.size * canvas.height).height
        text(s, Rect(0f, (size.height - h) / 2, size.width, (size.height + h) / 2), canvas, 1f, null)
    }

    /** Contoh filter untuk kartu pilihan: gambar [m] memenuhi kartunya, atau gradasi warna kalau belum ada gambar. */
    fun DrawScope.filtered(m: Media?, f: Filter?) = sheet(Rect(Offset.Zero, size), filter = f?.let { colorFilter(Adjustment(filter = it)) }) {
        val k = if (m == null || m.width == 0 || m.height == 0) 0f else max(size.width / m.width, size.height / m.height)
        if (k == 0f || m!!.uri !in assets.bitmaps) drawRect(Brush.linearGradient(SAMPLE))
        else translate((size.width - m.width * k) / 2, (size.height - m.height * k) / 2) { media(m, Size(m.width * k, m.height * k)) }
    }

    private fun DrawScope.text(s: TextStyle, b: Rect, canvas: Size, scale: Float, letters: Letters?) {
        val px = s.size * canvas.height * scale
        val layout = layout(s, b.width, px)
        val native = drawContext.canvas.nativeCanvas
        native.save()
        native.translate(b.left, b.top)
        val paint = layout.paint
        fun pass(style: AndroidPaint.Style, color: Long, shade: Boolean) {
            paint.style = style; paint.color = color.toInt()
            if (shade) (s.shadowShift * px * 0.2f).let { paint.setShadowLayer(s.shadow * px * 0.6f, it, it, s.shadowColor.toInt()) } else paint.clearShadowLayer()
            if (letters == null) layout.draw(native) else letters(native, layout, letters, px)
        }
        s.background?.let { box(native, layout, it, px, letters) }
        if (s.strokeWidth > 0f) {
            paint.strokeJoin = AndroidPaint.Join.ROUND; paint.strokeWidth = s.strokeWidth * canvas.height * scale * 2
            pass(AndroidPaint.Style.STROKE, s.strokeColor, s.shadow > 0f)
        }
        pass(AndroidPaint.Style.FILL, s.color, s.shadow > 0f && s.strokeWidth <= 0f)
        paint.clearShadowLayer()
        native.restore()
    }

    /** Kotak membulat di belakang setiap baris, selebar tulisannya. Selama hurufnya muncul, kotaknya ikut memudar. */
    private fun box(canvas: android.graphics.Canvas, layout: StaticLayout, color: Long, px: Float, letters: Letters?) {
        val shown = letters?.let { l -> (if (l.leaving) 1 - l.time else l.time).let { (it * 3).coerceAtMost(1f) } } ?: 1f
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply { this.color = color.toInt(); alpha = (alpha * shown).toInt() }
        for (i in 0 until layout.lineCount) if (layout.getLineWidth(i) > 0f) canvas.drawRoundRect(
            layout.getLineLeft(i) - px * 0.3f, layout.getLineTop(i) - px * 0.08f, layout.getLineRight(i) + px * 0.3f, layout.getLineBottom(i) + px * 0.08f, px * 0.18f, px * 0.18f, paint,
        )
    }

    /** Menggambar teks sepotong demi sepotong di tempat yang sama dengan susunan biasanya, lalu menggerakkan setiap potongan. */
    private fun letters(canvas: android.graphics.Canvas, layout: StaticLayout, a: Letters, px: Float) {
        val text = layout.text.toString()
        val paint = layout.paint
        val solid = paint.alpha
        val parts = pieces(layout, text, words = a.type == MotionType.WORDS)
        for ((i, part) in parts.withIndex()) {
            val (from, to) = part
            val away = a.away(i, parts.size)
            val p = away.coerceIn(0f, 1f)
            if (p >= 1f) continue
            val line = layout.getLineForOffset(from)
            val width = paint.measureText(text, from, to)
            val rtl = layout.isRtlCharAt(from)
            val x = layout.getPrimaryHorizontal(from) - if (rtl) width else 0f
            val cx = x + width / 2
            val cy = layout.getLineBaseline(line) - px * 0.35f
            paint.alpha = (solid * when (a.type) { MotionType.TYPEWRITER -> 1f; MotionType.LETTER_POP -> ((1 - p) * 3).coerceAtMost(1f); else -> 1 - p }).toInt()
            canvas.save()
            val side = if (a.leaving) 1 else -1
            canvas.translate(cx, cy)
            when (a.type) {
                MotionType.WORDS -> canvas.translate(0f, px * 0.5f * away * -side)
                MotionType.LETTERS -> canvas.translate(a.direction.x * side * px * 0.8f * away, a.direction.y * side * px * 0.8f * away)
                MotionType.LETTER_POP -> (1 - away).coerceAtLeast(0.01f).let { canvas.scale(it, it) }
                MotionType.LETTER_SPIN -> { canvas.rotate(120f * side * away); (1 - 0.5f * p).let { canvas.scale(it, it) } }
                MotionType.SPREAD -> canvas.translate((cx - layout.width / 2f) * 0.6f * away, 0f)
                else -> Unit
            }
            canvas.drawTextRun(text, from, to, layout.getLineStart(line), layout.getLineEnd(line), -width / 2, px * 0.35f, rtl, paint)
            canvas.restore()
        }
        paint.alpha = solid
    }

    /** Batas setiap huruf atau kata yang terlihat. Kata yang patah ke baris berikutnya dihitung dua. */
    private fun pieces(layout: StaticLayout, text: String, words: Boolean): List<Pair<Int, Int>> {
        val cuts = if (words) BreakIterator.getWordInstance() else BreakIterator.getCharacterInstance()
        cuts.setText(text)
        val all = mutableListOf<Pair<Int, Int>>()
        for (line in 0 until layout.lineCount) {
            val end = layout.getLineEnd(line)
            var from = layout.getLineStart(line)
            while (from < end) {
                val to = cuts.following(from).let { if (it == BreakIterator.DONE) end else minOf(it, end) }
                val last = all.lastOrNull()
                // Tanda baca menempel ke kata di depannya.
                if (words && last != null && last.second == from && text.substring(from, to).none { it.isLetterOrDigit() || it.isWhitespace() }) all[all.lastIndex] = last.first to to
                else if (text.substring(from, to).isNotBlank()) all += from to to
                from = to
            }
        }
        return all
    }

    private fun DrawScope.shape(s: ShapeStyle, b: Rect, canvas: Size) {
        val width = s.strokeWidth * canvas.width
        if (s.kind == ShapeKind.LINE) {
            drawLine(Color(s.strokeColor), Offset(b.left, 0f), Offset(b.right, 0f), width.coerceAtLeast(1f), StrokeCap.Round)
            return
        }
        val path = Path().apply {
            when (s.kind) {
                ShapeKind.ELLIPSE -> addOval(b)
                ShapeKind.TRIANGLE -> { moveTo(b.center.x, b.top); lineTo(b.right, b.bottom); lineTo(b.left, b.bottom); close() }
                else -> addRect(b)
            }
        }
        s.fill?.let { drawPath(path, Color(it)) }
        if (width > 0f) drawPath(path, Color(s.strokeColor), style = Stroke(width, join = StrokeJoin.Round))
    }
}

/** Setiap nilai berkisar -100 sampai 100, dan 0 berarti tidak berubah. Hue dan HSL tidak bisa dihitung dengan matriks. */
fun colorFilter(a: Adjustment): ColorFilter = ColorFilter.colorMatrix(ColorMatrix(colorMatrix(a)))

/** Matriks 4 x 5 yang dipakai bersama oleh preview ini dan mesin video. Kolom terakhir dalam skala 0 sampai 255. */
fun colorMatrix(a: Adjustment): FloatArray {
    val s = 1 + a.saturation / 100f
    val r = 0.213f * (1 - s); val g = 0.715f * (1 - s); val b = 0.072f * (1 - s)
    val c = 1 + a.contrast / 100f
    val offset = 127.5f * (1 - c) + a.brightness * 1.275f
    val warm = c * (1 + a.temperature * 0.003f)
    val cool = c * (1 - a.temperature * 0.003f)
    val m = floatArrayOf(
        (r + s) * warm, g * warm, b * warm, 0f, offset,
        r * c, (g + s) * c, b * c, 0f, offset,
        r * cool, g * cool, (b + s) * cool, 0f, offset,
        0f, 0f, 0f, 1f, 0f,
    )
    // Filter dihitung sesudahnya: matriksnya dikalikan di depan.
    val f = a.filter?.matrix(a.filterAmount) ?: return m
    return FloatArray(20) { i ->
        val row = i / 5
        val k = i % 5
        if (row == 3) m[i] else (0..2).sumOf { (f[row * 4 + it] * m[it * 5 + k]).toDouble() }.toFloat() + if (k == 4) f[row * 4 + 3] * 255 else 0f
    }
}
