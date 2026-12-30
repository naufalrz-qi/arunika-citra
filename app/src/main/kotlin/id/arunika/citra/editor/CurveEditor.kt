package id.arunika.citra.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import id.arunika.citra.core.Curve
import id.arunika.citra.core.at
import id.arunika.citra.ui.Citra

private const val LOW = -0.55f
private const val HIGH = 1.55f

/**
 * Grafik satu jarak antara dua keyframe. Mendatar = waktu, tegak = nilai.
 * Ruang di atas dan bawah kotak dipakai saat pegangannya melewati nilai akhir (efek memantul).
 */
@Composable
fun CurveEditor(curve: Curve, progress: Float?, modifier: Modifier, onChange: (Curve) -> Unit, onDone: () -> Unit) {
    val current by rememberUpdatedState(curve)
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    fun toPx(x: Float, y: Float, size: Size, pad: Float) = Offset(pad + x * (size.width - 2 * pad), size.height * (HIGH - y) / (HIGH - LOW))

    Canvas(
        modifier.clip(RoundedCornerShape(6.dp)).background(Citra.Surround).semantics { contentDescription = "Grafik kecepatan, geser dua pegangannya" }
            .pointerInput(Unit) {
                val pad = 22.dp.toPx()
                var first = true
                var grab = Offset.Zero
                fun bezier() = current as? Curve.Bezier ?: Curve.Linear
                detectDragGestures(
                    onDragStart = { at ->
                        val b = bezier()
                        val p1 = toPx(b.x1, b.y1, size.toSize(), pad)
                        val p2 = toPx(b.x2, b.y2, size.toSize(), pad)
                        first = (at - p1).getDistance() <= (at - p2).getDistance()
                        // Pegangan tidak meloncat ke jari, jadi bisa digeser tanpa tertutup jari.
                        grab = (if (first) p1 else p2) - at
                    },
                    onDragEnd = { done() }, onDragCancel = { done() },
                ) { c, _ ->
                    c.consume()
                    val p = c.position + grab
                    val x = ((p.x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f)
                    val y = (HIGH - p.y / size.height * (HIGH - LOW)).coerceIn(LOW + 0.03f, HIGH - 0.03f)
                    val b = bezier()
                    change(if (first) b.copy(x1 = x, y1 = y) else b.copy(x2 = x, y2 = y))
                }
            },
    ) {
        val pad = 22.dp.toPx()
        fun px(x: Float, y: Float) = toPx(x, y, size, pad)
        val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx()))
        for (y in listOf(0f, 1f)) drawLine(Citra.Control, Offset(0f, px(0f, y).y), Offset(size.width, px(0f, y).y), 1.dp.toPx(), pathEffect = dash)
        val path = Path()
        for (i in 0..80) { val x = i / 80f; val o = px(x, curve.at(x.toDouble()).toFloat()); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
        drawPath(path, Citra.Bright, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        for (o in listOf(px(0f, 0f), px(1f, 1f))) drawRect(Citra.Bright, o - Offset(4.dp.toPx(), 4.dp.toPx()), Size(8.dp.toPx(), 8.dp.toPx()))
        if (curve is Curve.Bezier) for ((from, to) in listOf(px(0f, 0f) to px(curve.x1, curve.y1), px(1f, 1f) to px(curve.x2, curve.y2))) {
            drawLine(Citra.Dim, from, to, 1.5.dp.toPx())
            drawCircle(Citra.Surround, 10.dp.toPx(), to); drawCircle(Citra.Bright, 8.dp.toPx(), to)
        }
        if (progress != null && progress in 0f..1f) drawCircle(Citra.Sun, 5.dp.toPx(), px(progress, curve.at(progress.toDouble()).toFloat()))
    }
}
