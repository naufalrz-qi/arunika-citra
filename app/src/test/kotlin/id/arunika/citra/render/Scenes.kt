package id.arunika.citra.render

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Gambar pengganti isi klip contoh, karena test tidak punya file video. */
fun scene(uri: String, width: Int, height: Int, t: Float = 2.5f): ImageBitmap = ImageBitmap(width, height).also { image ->
    val size = Size(width.toFloat(), height.toFloat())
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), size) { drawScene(uri, size.width, size.height, t) }
}

private fun wave(t: Float, period: Float, phase: Float = 0f) = sin((t / period + phase) * 2 * PI).toFloat()

private fun DrawScope.drawScene(uri: String, w: Float, h: Float, t: Float) = when (uri) {
    "contoh:pantai" -> beach(w, h, t)
    "contoh:kota" -> city(w, h, t)
    "contoh:panggung" -> stage(w, h, t)
    "contoh:kopi" -> coffee(w, h, t)
    "contoh:hijau" -> greenScreen(w, h, t)
    "contoh:gunung" -> mountain(w, h)
    else -> error("Tidak ada klip contoh $uri")
}

private fun DrawScope.beach(w: Float, h: Float, t: Float) {
    val horizon = h * 0.56f
    drawRect(Brush.verticalGradient(listOf(Color(0xFF41518A), Color(0xFFC98BA0), Color(0xFFF9CF8B)), 0f, horizon), size = Size(w, horizon))
    val r = minOf(w, h) * 0.13f
    drawCircle(Color(0xFFFFF0C2), r, Offset(w * 0.5f, horizon + r * 0.6f - (t * 0.02f).coerceAtMost(0.35f) * h))
    drawRect(Brush.verticalGradient(listOf(Color(0xFF6E88B5), Color(0xFF2B4A72)), horizon, h), Offset(0f, horizon), Size(w, h - horizon))
    for (i in 0..6) {
        val y = horizon + (h - horizon) * (0.06f + i * 0.13f)
        val half = w * (0.05f + i * 0.035f) * (1 + 0.25f * wave(t, 2.6f, i * 0.21f))
        val cx = w * 0.5f + w * 0.03f * wave(t, 3.1f, i * 0.37f)
        drawRoundRect(Color(0xFFFCE3AE).copy(alpha = 0.75f - i * 0.08f), Offset(cx - half, y), Size(half * 2, h * 0.008f), CornerRadius(h * 0.004f))
    }
    val sand = Path().apply {
        moveTo(0f, h); lineTo(0f, h * 0.9f)
        quadraticTo(w * 0.5f, h * (0.86f + 0.012f * wave(t, 4f)), w, h * 0.93f); lineTo(w, h); close()
    }
    drawPath(sand, Color(0xFFD9B98C))
}

private fun DrawScope.city(w: Float, h: Float, t: Float) {
    drawRect(Brush.verticalGradient(listOf(Color(0xFF22284F), Color(0xFF6A5486)), 0f, h), size = Size(w, h))
    fun row(count: Int, base: Float, height: Float, speed: Float, color: Color, seed: Int) {
        val bw = w / count
        val shift = (t * speed * w) % (bw * 5)
        for (i in -1..count + 5) {
            val k = Math.floorMod(i * 7 + seed, 5)
            val top = h * (base - height * (0.45f + k * 0.14f))
            val x = i * bw - shift
            drawRect(color, Offset(x, top), Size(bw * 0.92f, h - top))
            for (r in 0..5) for (c in 0..1) if ((r * 3 + c + k) % 3 != 0) {
                drawRect(Color(0xFFFFDF9B).copy(alpha = 0.8f), Offset(x + bw * (0.2f + c * 0.36f), top + h * (0.03f + r * 0.055f)), Size(bw * 0.14f, h * 0.02f))
            }
        }
    }
    row(7, 0.8f, 0.45f, 0.02f, Color(0xFF3B3D6B), 1)
    row(5, 0.86f, 0.5f, 0.05f, Color(0xFF282A50), 3)
    drawRect(Color(0xFF17182C), Offset(0f, h * 0.86f), Size(w, h * 0.14f))
    for (i in 0..4) {
        val x = ((i * 0.23f + t * (0.16f + i * 0.03f)) % 1.2f - 0.1f) * w
        drawRoundRect(if (i % 2 == 0) Color(0xFFFFE9B8) else Color(0xFFFF7D7D), Offset(x, h * (0.89f + (i % 2) * 0.05f)), Size(w * 0.1f, h * 0.012f), CornerRadius(h))
    }
}

private fun DrawScope.stage(w: Float, h: Float, t: Float) {
    drawRect(Color(0xFF1B1530), size = Size(w, h))
    val colors = listOf(Color(0xFFE86FA6), Color(0xFF6FA8F5), Color(0xFFF7D070), Color(0xFF9D7BE8))
    for (i in 0..3) {
        val x = w * (0.14f + i * 0.24f)
        rotate(26f * wave(t, 3.2f, i * 0.27f), Offset(x, 0f)) {
            val beam = Path().apply { moveTo(x - w * 0.012f, 0f); lineTo(x + w * 0.012f, 0f); lineTo(x + w * 0.16f, h); lineTo(x - w * 0.16f, h); close() }
            drawPath(beam, Brush.verticalGradient(listOf(colors[i].copy(alpha = 0.85f), colors[i].copy(alpha = 0.05f)), 0f, h * 0.9f))
        }
    }
    val bounce = abs(wave(t, 1f)) * h * 0.015f
    person(w * 0.5f, h * 0.8f - bounce, minOf(w, h) * 0.34f, Color(0xFF0C0916), t)
    for (i in 0..11) {
        val x = w * (i + 0.5f) / 12
        drawCircle(Color(0xFF0C0916), w * 0.055f, Offset(x, h * 0.95f - abs(wave(t, 1f, i * 0.17f)) * h * 0.02f))
    }
    drawRect(Color(0xFF0C0916), Offset(0f, h * 0.95f), Size(w, h * 0.05f))
}

private fun DrawScope.person(x: Float, feet: Float, s: Float, color: Color, t: Float) {
    val stroke = Stroke(s * 0.13f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    drawCircle(color, s * 0.13f, Offset(x, feet - s * 0.95f))
    val swing = wave(t, 1.4f) * s * 0.12f
    drawPath(Path().apply {
        moveTo(x, feet - s * 0.72f); lineTo(x, feet - s * 0.38f)
        moveTo(x - s * 0.3f, feet - s * 0.85f + swing); lineTo(x - s * 0.17f, feet - s * 0.62f); lineTo(x, feet - s * 0.7f)
        lineTo(x + s * 0.17f, feet - s * 0.62f); lineTo(x + s * 0.3f, feet - s * 0.85f - swing)
        moveTo(x - s * 0.15f, feet); lineTo(x, feet - s * 0.38f); lineTo(x + s * 0.15f, feet)
    }, color, style = stroke)
}

private fun DrawScope.coffee(w: Float, h: Float, t: Float) {
    drawRect(Color(0xFF8C6A55), size = Size(w, h))
    for (i in 0..7) drawRect(Color(0xFF7D5D4A), Offset(0f, h * i / 8), Size(w, h * 0.006f))
    val r = minOf(w, h) * 0.3f
    val c = Offset(w * 0.5f, h * 0.52f)
    drawCircle(Color(0xFF5F4536), r * 1.42f, c + Offset(r * 0.08f, r * 0.1f))
    drawCircle(Color(0xFFE9E4DC), r * 1.4f, c)
    drawCircle(Color(0xFFFAF8F4), r, c)
    drawCircle(Color(0xFF6B3F25), r * 0.86f, c)
    rotate(t * 40f, c) {
        for (i in 0..2) drawArc(Color(0xFFE9C9A0), i * 120f, 85f, false, c - Offset(r * (0.28f + i * 0.16f), r * (0.28f + i * 0.16f)), Size(r * (0.56f + i * 0.32f), r * (0.56f + i * 0.32f)), style = Stroke(r * 0.08f))
    }
}

private fun DrawScope.greenScreen(w: Float, h: Float, t: Float) {
    drawRect(Color(0xFF00B140), size = Size(w, h))
    person(w * (0.5f + 0.06f * wave(t, 2.8f)), h * 0.88f, minOf(w * 1.3f, h) * 0.62f, Color(0xFFF2AE72), t)
}

private fun DrawScope.mountain(w: Float, h: Float) {
    drawRect(Brush.verticalGradient(listOf(Color(0xFFA9D3E8), Color(0xFFF3E6CC)), 0f, h * 0.7f), size = Size(w, h))
    fun ridge(color: Color, vararg p: Pair<Float, Float>) = drawPath(Path().apply {
        moveTo(0f, h); p.forEach { (x, y) -> lineTo(w * x, h * y) }; lineTo(w, h); close()
    }, color)
    ridge(Color(0xFF8CA7BC), 0f to 0.55f, 0.22f to 0.34f, 0.42f to 0.52f, 0.66f to 0.26f, 1f to 0.56f)
    ridge(Color(0xFF55788A), 0f to 0.68f, 0.3f to 0.5f, 0.55f to 0.66f, 0.8f to 0.48f, 1f to 0.62f)
    ridge(Color(0xFF34574F), 0f to 0.8f, 0.35f to 0.7f, 0.7f to 0.8f, 1f to 0.72f)
}
