package id.arunika.citra.editor

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.viewinterop.AndroidView
import id.arunika.citra.EditorState
import id.arunika.citra.Panel
import id.arunika.citra.core.DrawItem
import id.arunika.citra.core.LayerType
import id.arunika.citra.core.Prop
import id.arunika.citra.core.Spot
import id.arunika.citra.core.onCanvas
import id.arunika.citra.core.PropGroup
import id.arunika.citra.core.SMOOTH_VIDEO_LIMIT
import id.arunika.citra.core.group
import id.arunika.citra.core.itemOf
import id.arunika.citra.core.itemsAt
import id.arunika.citra.core.setValue
import id.arunika.citra.core.valueAt
import id.arunika.citra.core.withCorner
import id.arunika.citra.engine.Player
import id.arunika.citra.engine.smallSize
import id.arunika.citra.render.Renderer
import id.arunika.citra.ui.Citra
import kotlin.math.abs

private const val GUIDE = 0.012f

/** Kotak tracking paling kecil, dalam bagian dari sisi pendek videonya. */
private const val SMALLEST = 0.06f
/** Jarak terdekat gagang kotak tracking dari tengahnya, supaya objek kecil tidak tertutup. */
private val GRIP = 30.dp

/**
 * Gambar pada posisi playhead. Layer yang dipilih bisa digeser, dicubit, dan diputar langsung.
 * Ketukan memilih layer teratas di bawah jari.
 */
@Composable
fun PreviewView(s: EditorState, renderer: Renderer, player: Player, following: Boolean, modifier: Modifier = Modifier) = Box(modifier.background(Citra.Surround), Alignment.Center) {
    val p = s.project
    val busy by rememberUpdatedState(following)
    var guideX by remember { mutableStateOf(false) }
    var guideY by remember { mutableStateOf(false) }
    val ratio = p.width.toFloat() / p.height
    val place = Modifier.padding(8.dp).aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 1.2f)
    val (w, h) = smallSize(p.width, p.height)
    LaunchedEffect(s, player) {
        snapshotFlow { listOf(s.project, s.compId, s.playing, if (s.playing) 0L else s.shown, renderer.assets.loaded) }.collect { player.show(s.project, s.compId, s.shown) }
    }
    AndroidView(
        { c ->
            SurfaceView(c).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) = Unit
                    override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) = player.surface(h.surface, width, height)
                    override fun surfaceDestroyed(h: SurfaceHolder) = player.surface(null)
                })
            }
        },
        place, update = { it.holder.setFixedSize(w, h); it.keepScreenOn = s.playing },
    )
    // Tepi kanvas tetap terlihat walaupun gambarnya hitam.
    Spacer(place.drawBehind { val w = 1.dp.toPx(); drawRect(Citra.Control, Offset(-w / 2, -w / 2), Size(size.width + w, size.height + w), style = Stroke(w)) })
    // Lapisan di atas gambarnya: bingkai pilihan, garis bantu, dan semua gestur.
    Canvas(
        place.clipToBounds()
            .semantics { contentDescription = "Preview" }
            .pointerInput(s) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val canvas = size.toSize()
                    val id = s.selected?.takeIf { it.isVisual && s.playheadOnSelected && it.type != LayerType.ADJUSTMENT }?.id
                    val from = id?.let { s.comp.find(it) }
                    if (from != null && s.panel == Panel.TILT && !from.locked) {
                        val b = s.project.itemOf(s.compId, id, s.shown)?.let { renderer.box(it, canvas) }
                        val i = b?.let { (0..3).minByOrNull { i -> b.corner(i, canvas)?.let { (it - down.position).getDistance() } ?: Float.MAX_VALUE } }
                        if (i != null && ((b.corner(i, canvas) ?: Offset.Infinite) - down.position).getDistance() < 28.dp.toPx()) {
                            // Selisih jari dan sudutnya dipertahankan, supaya sudutnya tidak melompat saat disentuh.
                            val gap = b.corner(i, canvas)!! - down.position
                            do {
                                val e = awaitPointerEvent()
                                val at = b.inside(e.changes[0].position + gap, canvas, bent = false)
                                if (at != null && e.changes[0].positionChanged()) s.liveSelected { it.withCorner(i, at.x / b.w - (i % 2 - 0.5f), at.y / b.h - (i / 2 - 0.5f)) }
                                e.changes.forEach { it.consume() }
                            } while (e.changes.any { it.pressed })
                            s.done()
                            return@awaitEachGesture
                        }
                    }
                    val mark = s.marking.takeIf { s.panel == Panel.TRACK }
                    if (from != null && mark != null) {
                        val m = s.project.media(from.mediaId)!!
                        val b = s.project.itemOf(s.compId, id, s.shown)?.let { renderer.box(it, canvas) }
                        fun place(at: Offset) = b?.inside(at, canvas)?.let { Offset(it.x / b.w + 0.5f, it.y / b.h + 0.5f) }
                        val corners = s.cornersOf(mark, canvas)
                        val touched = place(down.position)
                        if (busy || corners == null || touched == null) { do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed }); return@awaitEachGesture }
                        val grips = corners.grips(GRIP.toPx())
                        val i = (0..3).minBy { (grips[it] - down.position).getDistance() }
                        val near = (grips[i] - down.position).getDistance()
                        // Kotak kecil tetap bisa digeser dari tengahnya, walaupun gagangnya juga dekat dengan jari.
                        val resize = near < 26.dp.toPx() && near < (grips.reduce(Offset::plus) / 4f - down.position).getDistance()
                        val (sx, sy) = (i % 2 * 2 - 1) to (i / 2 * 2 - 1)
                        val (ox, oy) = mark.x - sx * mark.w / 2 to mark.y - sy * mark.h / 2
                        val least = SMALLEST * minOf(m.width, m.height)
                        var dragged = false
                        do {
                            val e = awaitPointerEvent()
                            val now = e.changes[0].position
                            if ((now - down.position).getDistance() > viewConfiguration.touchSlop) dragged = true
                            val by = place(now)?.minus(touched)
                            if (dragged && by != null) s.mark = if (resize) {
                                val w = (sx * (mark.x + sx * mark.w / 2 + by.x - ox)).coerceAtMost(if (sx > 0) 1 - ox else ox).coerceAtLeast(least / m.width)
                                val h = (sy * (mark.y + sy * mark.h / 2 + by.y - oy)).coerceAtMost(if (sy > 0) 1 - oy else oy).coerceAtLeast(least / m.height)
                                mark.copy(x = ox + sx * w / 2, y = oy + sy * h / 2, w = w, h = h)
                            } else mark.movedTo(mark.x + by.x, mark.y + by.y)
                            e.changes.forEach { it.consume() }
                        } while (e.changes.any { it.pressed })
                        // Ketukan langsung memindahkan kotaknya ke sana.
                        if (!dragged) s.mark = mark.movedTo(touched.x, touched.y)
                        return@awaitEachGesture
                    }
                    val times = PropGroup.entries.associateWith(s::keyTime)
                    fun time(prop: Prop) = times.getValue(prop.group)
                    var pan = Offset.Zero
                    var zoom = 1f
                    var turn = 0f
                    var moved = false
                    do {
                        val e = awaitPointerEvent()
                        pan += e.calculatePan(); zoom *= e.calculateZoom(); turn += e.calculateRotation()
                        if (!moved && (pan.getDistance() > viewConfiguration.touchSlop || abs(zoom - 1) > 0.04f || abs(turn) > 4f)) moved = true
                        // Di panel tracking yang digeser adalah layer yang mengikuti objeknya, bukan klip yang berisi objeknya.
                        if (moved && s.panel == Panel.TRACK) s.moveFollower(pan.x / canvas.width, pan.y / canvas.height)
                        else if (moved && from != null) {
                            fun start(prop: Prop) = from.valueAt(prop, time(prop))
                            var x = start(Prop.X) + pan.x / canvas.width
                            var y = start(Prop.Y) + pan.y / canvas.height
                            guideX = abs(x - 0.5f) < GUIDE; guideY = abs(y - 0.5f) < GUIDE
                            if (guideX) x = 0.5f
                            if (guideY) y = 0.5f
                            var angle = start(Prop.ROTATION) + turn
                            val near = Math.round(angle / 90f) * 90f
                            if (abs(angle - near) < 3f) angle = near
                            s.liveSelected {
                                var l = it
                                if (pan != Offset.Zero) l = l.setValue(Prop.X, time(Prop.X), x).setValue(Prop.Y, time(Prop.Y), y)
                                if (zoom != 1f) l = l.setValue(Prop.SCALE, time(Prop.SCALE), start(Prop.SCALE) * zoom)
                                if (turn != 0f) l = l.setValue(Prop.ROTATION, time(Prop.ROTATION), angle)
                                l
                            }
                        }
                        if (moved) e.changes.forEach { if (it.positionChanged()) it.consume() }
                    } while (e.changes.any { it.pressed })
                    guideX = false; guideY = false
                    if (moved) s.done() else {
                        val hit = s.project.itemsAt(s.compId, s.shown).lastOrNull {
                            it.layer.type != LayerType.ADJUSTMENT && renderer.box(it, canvas).contains(down.position, canvas, 8.dp.toPx())
                        }
                        if (hit != null) s.select(hit.layer.id) else if (!s.multiSelect) s.clearSelection()
                    }
                }
            },
    ) {
        if (!player.live) { drawRect(Color.Black); with(renderer) { drawFrame(s.project, s.compId, s.shown) } }
        if (!s.playing) for (id in s.selection) {
            val item: DrawItem = s.project.itemOf(s.compId, id, s.shown) ?: continue
            if (!item.layer.isVisual || item.layer.type == LayerType.ADJUSTMENT) continue
            val b = renderer.box(item, size)
            val corners = (0..3).map { b.corner(it, size, 2.dp.toPx()) ?: return@Canvas }
            val frame = Path().apply { corners[0].let { moveTo(it.x, it.y) }; for (i in listOf(1, 3, 2)) lineTo(corners[i].x, corners[i].y); close() }
            drawPath(frame, Color.Black.copy(alpha = 0.5f), style = Stroke(3.5.dp.toPx()))
            drawPath(frame, Citra.Bright, style = Stroke(1.5.dp.toPx()))
            if (s.panel == Panel.TILT && !item.layer.locked) for (c in corners) { drawCircle(Color.Black.copy(alpha = 0.5f), 10.dp.toPx(), c); drawCircle(Citra.Sun, 8.dp.toPx(), c) }
        }
        if (s.panel == Panel.TRACK && s.playheadOnSelected) {
            val mark = s.marking
            val corners = (mark ?: s.selected?.let { l -> s.tracked?.at(l.sourceAt(s.local)) })?.let { s.cornersOf(it, size) }
            if (corners != null) {
                val box = Path().apply { corners[0].let { moveTo(it.x, it.y) }; for (i in listOf(1, 3, 2)) lineTo(corners[i].x, corners[i].y); close() }
                drawPath(box, Color.Black.copy(alpha = 0.5f), style = Stroke(4.dp.toPx()))
                drawPath(box, Citra.Sun, style = Stroke(2.dp.toPx()))
                if (mark != null && !busy) for (c in corners.grips(GRIP.toPx())) { drawCircle(Color.Black.copy(alpha = 0.5f), 8.dp.toPx(), c); drawCircle(Citra.Sun, 6.dp.toPx(), c) }
            }
        }
        val line = 1.dp.toPx()
        if (guideX) drawLine(Citra.Sun, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), line)
        if (guideY) drawLine(Citra.Sun, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), line)
    }
    val chip = Modifier.background(Citra.Base.copy(alpha = 0.88f), RoundedCornerShape(4.dp)).padding(horizontal = 10.dp, vertical = 5.dp)
    val warning = when {
        player.live && player.stuck > 0 -> "${if (player.stuck == 1) "1 video" else "${player.stuck} videos"} can't play right now, last frame shown"
        s.videosNow > SMOOTH_VIDEO_LIMIT -> "${s.videosNow} videos at once, preview may stutter"
        else -> null
    }
    if (warning != null) Text(
        warning, Modifier.align(Alignment.TopCenter).padding(top = 14.dp).then(chip), style = MaterialTheme.typography.labelMedium, color = Citra.Alert,
    )
    if (s.duration == 0L) Text("Tap Import to add\nyour first clip", textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
}

/** Kotaknya tetap berpusat di dalam gambar. */
private fun Spot.movedTo(x: Float, y: Float) = copy(x = x.coerceIn(0f, 1f), y = y.coerceIn(0f, 1f))

/** Gagang di setiap sudut, paling dekat [least] dari tengahnya. */
private fun List<Offset>.grips(least: Float): List<Offset> { val middle = reduce(Offset::plus) / 4f; return map { c -> middle + (c - middle) * (least / (c - middle).getDistance().coerceAtLeast(0.1f)).coerceAtLeast(1f) } }

/** Keempat sudut [spot] di preview: kiri atas, kanan atas, kiri bawah, kanan bawah. */
private fun EditorState.cornersOf(spot: Spot, canvas: Size): List<Offset>? {
    val l = selected ?: return null
    return (0..3).map { i ->
        val (x, y) = project.onCanvas(l, local, spot.x + (i % 2 - 0.5f) * spot.w, spot.y + (i / 2 - 0.5f) * spot.h) ?: return null
        Offset(x * canvas.width / project.width, y * canvas.height / project.height)
    }
}
