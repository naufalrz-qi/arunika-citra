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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.viewinterop.AndroidView
import id.arunika.citra.EditorState
import id.arunika.citra.core.DrawItem
import id.arunika.citra.core.LayerType
import id.arunika.citra.core.Prop
import id.arunika.citra.core.PropGroup
import id.arunika.citra.core.SMOOTH_VIDEO_LIMIT
import id.arunika.citra.core.group
import id.arunika.citra.core.itemOf
import id.arunika.citra.core.itemsAt
import id.arunika.citra.core.setValue
import id.arunika.citra.core.valueAt
import id.arunika.citra.engine.Player
import id.arunika.citra.engine.smallSize
import id.arunika.citra.render.Renderer
import id.arunika.citra.ui.Citra
import kotlin.math.abs

private const val GUIDE = 0.012f

/**
 * Gambar pada posisi playhead. Layer yang dipilih bisa digeser, dicubit, dan diputar langsung.
 * Ketukan memilih layer teratas di bawah jari.
 */
@Composable
fun PreviewView(s: EditorState, renderer: Renderer, player: Player, modifier: Modifier = Modifier) = Box(modifier.background(Citra.Surround), Alignment.Center) {
    val p = s.project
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
                        if (moved && from != null) {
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
                            it.layer.type != LayerType.ADJUSTMENT && renderer.box(it, canvas).contains(down.position, 8.dp.toPx())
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
            withTransform({ translate(b.cx, b.cy); rotate(b.rotation, Offset.Zero) }) {
                val pad = 2.dp.toPx()
                val at = Offset(-b.w / 2 - pad, -b.h / 2 - pad)
                val area = Size(b.w + pad * 2, b.h + pad * 2)
                drawRect(Color.Black.copy(alpha = 0.5f), at, area, style = Stroke(3.5.dp.toPx()))
                drawRect(Citra.Bright, at, area, style = Stroke(1.5.dp.toPx()))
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
