package id.arunika.citra.editor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import id.arunika.citra.EditorState
import id.arunika.citra.Panel
import id.arunika.citra.core.*
import id.arunika.citra.render.Renderer
import id.arunika.citra.render.loudest
import id.arunika.citra.ui.Citra
import id.arunika.citra.ui.Icons
import id.arunika.citra.ui.clock
import id.arunika.citra.ui.shortSeconds
import kotlin.math.abs
import kotlin.math.roundToInt

private val RULER = 28.dp
/** Angka waktu ada di atas garis ini, dan playhead mulai di bawahnya, jadi angkanya tidak tertutup. */
private val HEAD = 16.dp
private val MAIN = 56.dp
private val ROW = 36.dp
private val HANDLE = 22.dp
/** Track utama sebagai petunjuk saat satu layer sedang diedit. */
val SLIM = 28.dp
/** Blok yang diangkat sedikit lebih tinggi. */
private const val LIFTED = 1.08f
/** Latar baris, supaya setiap baris tetap terlihat walaupun isinya sedang di luar layar. */
private val LANE = Color(0xFF1F1F1F)
/** Baris yang akan dimasuki klip yang sedang dibawa. */
private val TARGET = Color(0xFF4A4A4A)
private val MISSING = Color(0xFF6B4040)
private val RULER_STEPS = listOf(0.1, 0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 30.0, 60.0, 300.0)

/** Mengubah waktu menjadi posisi. Playhead selalu di tengah, dan timeline yang bergeser di bawahnya. */
@Stable
private class Scale(val s: EditorState, val density: Float) {
    var width by mutableFloatStateOf(0f)
    var carried by mutableStateOf<Carried?>(null)
    var sorting by mutableStateOf<Sorting?>(null)
    val perSecond: Float get() = s.zoom * density
    fun px(t: Long): Float = (t.toDouble() / SECOND * perSecond).toFloat()
    fun time(px: Float): Long = (px.toDouble() / perSecond * SECOND).toLong()
    fun x(t: Long): Float = width / 2 + px(t - s.playhead)

    /** Blok digambar sampai sedikit di luar layar, supaya sudut bulatnya tidak terlihat di tepi. */
    private val margin: Float get() = 16 * density
    fun left(start: Long): Float = maxOf(x(start), -margin)
    fun right(end: Long): Float = minOf(x(end), width + margin)
    /** Lebar bagian kiri blok yang tidak digambar karena ada di luar layar. */
    fun hidden(start: Long): Float = left(start) - x(start)
    val snapRange: Long get() = time(9 * density)

    /** Arah gulir selama jari menahan klip di tepi layar: -1 ke kiri, 1 ke kanan, 0 diam. */
    var side by mutableIntStateOf(0)
        private set
    /** Seberapa dalam jari masuk ke tepi, 0 sampai 1. */
    var depth = 0f
        private set
    /** Menggulir sejauh sekian piksel. Hasilnya false kalau sudah mentok. */
    var pull: (Float) -> Boolean = { false }
        private set

    /** Dipanggil setiap jari bergerak. Jari yang sejak awal ada di tepi baru menggulir kalau memang digeser ke arah itu. */
    fun reach(finger: Float, moved: Float, pull: (Float) -> Boolean) {
        val zone = 48 * density
        val near = if (moved < 0) finger else width - finger
        depth = (1 - near / zone).coerceIn(0.15f, 1f)
        this.pull = pull
        side = if (near > zone || abs(moved) < 8 * density) 0 else if (moved < 0) -1 else 1
    }

    fun glide(px: Float): Float { val from = s.playhead; s.glide(from + time(px)); return px(s.playhead - from) }

    fun rest() { side = 0; carried = null; sorting = null }
}

/** Blok yang sedang dibawa, [down] piksel dari baris asalnya. Kalau dilepas, mulainya di [start]. [to] null berarti tetap di barisnya. */
private class Carried(val id: String, val start: Long, val down: Float, val to: Target?)

private sealed interface Target {
    data object Main : Target
    /** Bergabung ke baris yang sudah ada. */
    class Join(val row: String) : Target
    /** Baris baru di batas ke-[line], dihitung menjauh dari track utama. */
    class Between(val line: Int) : Target
}

/**
 * Klip [id] di track utama sedang diurutkan. Semua klip menjadi kotak selebar [tile], supaya klip yang panjang pun bisa dibawa
 * dari ujung ke ujung. [left] adalah tepi kiri deretannya.
 */
private class Sorting(val id: String, val tile: Float, val left: Float, val finger: Float) {
    fun x(id: String, place: Float): Float = if (id == this.id) finger - tile / 2 else left + place * tile
}

/** Hanya bagian yang terlihat yang diukur. Klip panjang bisa ratusan ribu piksel, melebihi batas ukuran Compose. */
private fun Modifier.span(scale: Scale, start: Long, length: Long, tile: () -> Float? = { null }): Modifier = layout { block, space ->
    val slot = tile()
    val left = (slot ?: scale.left(start)).roundToInt()
    val width = if (slot != null) scale.sorting!!.tile.roundToInt() else (scale.right(start + length).roundToInt() - left).coerceAtLeast(0)
    val placed = block.measure(Constraints.fixed(width, space.maxHeight))
    layout(space.maxWidth, space.maxHeight) { placed.place(left, 0) }
}

@Composable
fun TimelineView(s: EditorState, renderer: Renderer, compact: Boolean, modifier: Modifier = Modifier) {
    val density = LocalDensity.current.density
    val scale = remember(s, density) { Scale(s, density) }
    val scroll = rememberScrollState()
    val c = s.comp
    val fps = s.project.fps
    val shown = if (compact) s.selected else null

    Box(
        modifier.fillMaxWidth().background(Citra.Surround).clipToBounds().onSizeChanged { scale.width = it.width.toFloat() }
            .pointerInput(s) {
                // Cubit diperiksa lebih dulu dari klip di dalamnya, supaya dua jari selalu berarti zoom.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.changes.count { it.pressed } >= 2) {
                            s.zoom = (s.zoom * e.calculateZoom()).coerceIn(6f, 600f)
                            e.changes.forEach { if (it.positionChange() != Offset.Zero) it.consume() }
                        }
                    } while (e.changes.any { it.pressed })
                }
            }
            .scrollable(rememberScrollableState { delta ->
                val before = s.playhead
                s.playing = false
                s.seek(before - scale.time(delta))
                if (s.playhead == before) 0f else delta
            }, Orientation.Horizontal)
            .pointerInput(s) { detectTapGestures { if (!s.multiSelect) { s.clearSelection(); if (s.panel == Panel.MARKER) s.panel = null } } },
    ) {
        Column {
            Ruler(s, scale)
            if (shown != null) {
                Row(Modifier.padding(top = 6.dp)) { TrackRow(if (c.isMain(shown.id)) MAIN else ROW + 8.dp) { LayerBlock(s, scale, renderer, shown, c.isMain(shown.id), alone = true); Handles(s, scale, shown, c.isMain(shown.id)) } }
                // Klip di track utama ikut terlihat, supaya jelas layer ini ada di atas bagian video yang mana.
                if (!c.isMain(shown.id) && c.mainTrack.isNotEmpty()) TrackRow(SLIM) { for (l in c.mainTrack) key(l.id) { Ghost(s, scale, renderer, l) } }
            } else Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                Spacer(Modifier.height(6.dp))
                val (pictures, sounds) = c.rows.partition { it.first().isVisual }
                for (row in pictures.asReversed()) key(row.first().rowId) { LayerRow(s, scale, renderer, row) }
                TrackRow(MAIN, Modifier.zIndex(if (scale.carried == null) 0f else 0.5f), Citra.Raised) {
                    for (l in c.mainTrack) key(l.id) { LayerBlock(s, scale, renderer, l, true) }
                    for ((i, l) in c.mainTrack.withIndex()) c.mainTrack.getOrNull(i + 1)?.let { key(l.id) { TransitionButton(s, scale, l, it, c.endOf(l.id, fps)) } }
                    for (l in c.mainTrack) key(l.id) { Handles(s, scale, l, true) }
                    if (c.mainTrack.isEmpty()) EmptyTrack(scale)
                    scale.carried?.let { held ->
                        val line = (held.to as? Target.Between)?.line ?: return@let
                        val y = if (c.find(held.id)?.isVisual == true) ROW * -line else MAIN + ROW * line
                        Box(Modifier.offset(y = y - 2.5.dp).fillMaxWidth().height(2.dp).background(Citra.Bright))
                    }
                }
                for (row in sounds) key(row.first().rowId) { LayerRow(s, scale, renderer, row) }
                Spacer(Modifier.height(10.dp))
            }
        }
        KeepMainVisible(s, scroll)
        EdgeScroll(scale)
        s.snapLine?.let { t -> Box(Modifier.offset { IntOffset(scale.x(t).roundToInt(), 0) }.width(1.dp).fillMaxHeight().background(Citra.Bright)) }
        // Tepi gelapnya membuat garis tetap terlihat di atas klip yang warnanya terang.
        Box(Modifier.align(Alignment.TopCenter).unlessSorting(scale, 0f).padding(top = HEAD).width(4.dp).fillMaxHeight().background(Citra.Surround.copy(alpha = 0.55f)).padding(horizontal = 1.dp).background(Citra.Sun))
        Canvas(Modifier.align(Alignment.TopCenter).unlessSorting(scale, 0f).offset(y = HEAD - 1.dp).size(13.dp, 11.dp)) {
            drawPath(Path().apply { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height * 0.45f); lineTo(size.width / 2, size.height); lineTo(0f, size.height * 0.45f); close() }, Citra.Sun)
        }
    }
}

/** Satu baris layer bebas, berisi satu klip atau lebih. */
@Composable
private fun LayerRow(s: EditorState, scale: Scale, renderer: Renderer, row: List<Layer>) {
    val held = scale.carried
    val target = (held?.to as? Target.Join)?.row == row.first().rowId
    TrackRow(ROW, Modifier.zIndex(if (row.any { it.id == held?.id }) 1f else 0f).unlessSorting(scale, 0.3f), if (target) TARGET else LANE) {
        for (l in row) key(l.id) { LayerBlock(s, scale, renderer, l, false) }
        for (l in row) s.comp.next(l.id, s.project.fps)?.let { key(l.id) { TransitionButton(s, scale, l, it, it.start) } }
        for (l in row) key(l.id) { Handles(s, scale, l, false) }
        Away(s, scale, row)
    }
}

/** Klip yang hanya dilihat, tidak bisa disentuh. */
@Composable
private fun Ghost(s: EditorState, scale: Scale, renderer: Renderer, l: Layer) {
    val fps = s.project.fps
    val start = s.comp.startOf(l.id, fps)
    val media = s.project.media(l.mediaId)
    Box(Modifier.span(scale, start, l.duration(fps)).padding(end = 1.dp).clip(RoundedCornerShape(4.dp)).alpha(0.7f).background(if (media?.missing == true) MISSING else Citra.of(l.type))) {
        BlockArt(s, scale, renderer, l, media, start, l.duration(fps), waves = false)
    }
}

/** Track utama ada di bawah semua layer. Kalau layernya banyak, geser supaya track utama langsung terlihat. */
@Composable
private fun KeepMainVisible(s: EditorState, scroll: ScrollState) =
    LaunchedEffect(s.compId, scroll.maxValue) { if (s.selection.isEmpty() && scroll.maxValue in 1 until Int.MAX_VALUE) scroll.scrollTo(scroll.maxValue) }

@Composable
private fun TrackRow(height: Dp, modifier: Modifier = Modifier, lane: Color = Color.Transparent, content: @Composable BoxScope.() -> Unit) =
    Box(modifier.fillMaxWidth().height(height).padding(vertical = 1.5.dp).background(lane), content = content)

/** Yang letaknya menurut waktu diredupkan selama klip diurutkan, karena deretan kotaknya tidak menurut waktu. */
private fun Modifier.unlessSorting(scale: Scale, alpha: Float) = graphicsLayer { if (scale.sorting != null) this.alpha = alpha }

/** Penunjuk di tepi baris kalau semua klipnya ada di luar layar: yang terdekat di kiri dan di kanan. Ketuk untuk menuju ke sana. */
@Composable
private fun BoxScope.Away(s: EditorState, scale: Scale, row: List<Layer>) {
    val fps = s.project.fps
    val near by remember(scale, row, fps) { derivedStateOf {
        val edge = 20 * scale.density
        val before = row.filter { scale.x(it.start + it.duration(fps)) < edge }
        val after = row.filter { scale.x(it.start) > scale.width - edge }
        if (before.size + after.size < row.size) null to null else before.lastOrNull() to after.firstOrNull()
    } }
    if (row.any { it.id == scale.carried?.id }) return
    near.first?.let { Pointer(s, it, -1) }
    near.second?.let { Pointer(s, it, 1) }
}

@Composable
private fun BoxScope.Pointer(s: EditorState, l: Layer, side: Int) {
    Row(
        Modifier.align(if (side < 0) Alignment.CenterStart else Alignment.CenterEnd).fillMaxHeight().widthIn(max = 150.dp).clickable { s.playing = false; s.seek(l.start) }
            .semantics { contentDescription = "Go to ${typeName(l.type)} ${l.name}" }.padding(horizontal = 6.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        if (side < 0) Icon(Icons.Prev, null, Modifier.size(14.dp), tint = Citra.Dim)
        Icon(typeIcon(l.type), null, Modifier.size(16.dp), tint = Citra.of(l.type))
        Text(l.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelSmall, color = Citra.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (side > 0) Icon(Icons.Next, null, Modifier.size(14.dp), tint = Citra.Dim)
    }
}

/** Jari yang menahan klip di tepi layar menggulir timeline, makin lama makin cepat. */
@Composable
private fun EdgeScroll(scale: Scale) {
    val side = scale.side
    if (side != 0) LaunchedEffect(side) {
        val first = withFrameNanos { it }
        var last = first
        do {
            val more = withFrameNanos { now ->
                val speed = (300 + 300 * (now - first) / 1e9f).coerceAtMost(1500f) * scale.depth * scale.density
                scale.pull(side * speed * (now - last) / 1e9f).also { last = now }
            }
        } while (more)
    }
}

@Composable
private fun EmptyTrack(scale: Scale) = Box(
    Modifier.offset { IntOffset(scale.x(0).roundToInt(), 0) }.fillMaxHeight().width(260.dp).background(Citra.Control, RoundedCornerShape(4.dp)).padding(horizontal = 12.dp), Alignment.CenterStart,
) { Text("Main track is empty", style = MaterialTheme.typography.labelMedium, color = Citra.Bright) }

@Composable
private fun Ruler(s: EditorState, scale: Scale) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    Box(
        Modifier.fillMaxWidth().height(RULER).background(Citra.Base).pointerInput(s) { detectTapGestures { s.seekFrame(s.playhead + scale.time(it.x - scale.width / 2)) } },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val step = RULER_STEPS.first { it * scale.perSecond > 58.dp.toPx() || it == RULER_STEPS.last() }
            val from = ((s.playhead - scale.time(scale.width / 2)).toDouble() / SECOND / step).toInt().coerceAtLeast(0)
            val to = ((s.playhead + scale.time(scale.width / 2)).toDouble() / SECOND / step).toInt() + 1
            for (i in from..to) {
                val t = seconds(i * step)
                val x = scale.x(t)
                drawLine(Citra.Dim, Offset(x, size.height - 6.dp.toPx()), Offset(x, size.height), 1.dp.toPx())
                val label = if (step >= 1) clock(t) else shortSeconds(t)
                measurer.measure(label, style).let { drawText(it, Citra.Dim, Offset(x - it.size.width / 2, 1.dp.toPx())) }
            }
        }
        for (m in s.comp.markers) key(m.id) {
            Box(
                Modifier.offset { IntOffset((scale.x(m.time) - 14.dp.toPx()).roundToInt(), 0) }.width(28.dp).fillMaxHeight()
                    .clickable(onClickLabel = "Edit marker") { s.clearSelection(); s.markerId = m.id; s.panel = Panel.MARKER; s.seek(m.time) }
                    .semantics { contentDescription = "Marker ${m.name}" },
                Alignment.BottomCenter,
            ) { Box(Modifier.padding(bottom = 1.dp).size(11.dp).rotate(45f).background(Color(m.color), RoundedCornerShape(2.dp))) }
        }
    }
}

/** Satu klip atau layer. Ketuk untuk memilih, tahan lalu geser untuk memindahkan, juga ke baris lain. [alone] berarti yang lain sedang tidak terlihat. */
@Composable
private fun LayerBlock(s: EditorState, scale: Scale, renderer: Renderer, l: Layer, main: Boolean, alone: Boolean = false) {
    val fps = s.project.fps
    val carried = scale.carried?.takeIf { it.id == l.id }
    val start = carried?.start ?: s.comp.startOf(l.id, fps)
    val length = l.duration(fps)
    val picked = l.id in s.selection
    val media = s.project.media(l.mediaId)
    val haptic = LocalHapticFeedback.current
    var lifted by remember { mutableStateOf(false) }
    val color = if (media?.missing == true) MISSING else Citra.of(l.type)
    val onColor = if (media?.missing == true) Citra.Alert else Citra.OnColor
    val sorted by remember(scale, main) { derivedStateOf { main && scale.sorting != null } }
    val place by animateFloatAsState(if (main) s.comp.mainTrack.indexOfFirst { it.id == l.id }.toFloat() else 0f, label = "urutan")

    Box(
        Modifier.zIndex(if (lifted) 1f else 0f).span(scale, start, length) { if (main) scale.sorting?.x(l.id, place) else null }
            .graphicsLayer { if (lifted) { scaleY = LIFTED; shadowElevation = 8.dp.toPx(); translationY = carried?.takeIf { it.to != null }?.down ?: 0f } }
            .padding(end = 1.dp).clip(RoundedCornerShape(4.dp)).background(color)
            .alpha(if (l.hidden) 0.45f else 1f)
            .clickable(remember { MutableInteractionSource() }, null) { s.select(l.id) }
            .semantics { contentDescription = "${typeName(l.type)} ${l.name}, ${shortSeconds(length)}"; selected = picked }
            // Klip utama yang terlihat sendirian tidak punya tetangga untuk bertukar tempat.
            .then(if (main && alone) Modifier else Modifier.pointerInput(l.id, main) {
                // Posisi jari saat menekan, jarak geserannya, dan jarak timeline yang bergulir di bawahnya.
                var press = 0f
                var moved = 0f
                var glided = 0f
                var down = 0f
                var from = 0L
                var grab = 0L
                var place0 = 0
                var tile = 0f
                var left = 0f
                fun carry() {
                    val now = s.comp.find(l.id) ?: return
                    val finger = grab + scale.time(moved + glided)
                    val raw = from + scale.time(moved + glided)
                    val target = if (alone) null else s.target(now, raw.coerceAtLeast(0), down.toDp(), scale.time(27 * scale.density))
                    if (main && target == null) {
                        scale.carried = null; s.snapLine = null
                        scale.sorting = Sorting(l.id, tile, left, press + moved)
                        s.live { it.moveClip(s.compId, l.id, ((press + moved - left) / tile).toInt().coerceAtLeast(0)) }
                        return
                    }
                    scale.sorting = null
                    val points = s.project.snapPoints(s.compId, l.id, listOf(s.now))
                    val a = snap(raw, points, scale.snapRange)
                    val b = snap(raw + now.duration(fps), points, scale.snapRange)
                    val to = when { a != raw -> a; b != raw + now.duration(fps) -> b - now.duration(fps); else -> raw }
                    s.snapLine = if (a != raw) a else if (to != raw) b else null
                    // Klip yang punya tetangga baru berpindah saat dilepas, supaya tetangganya tidak terdorong ke sana kemari selama dibawa.
                    s.live { p -> if (main || p.composition(s.compId).layers.any { it.rowId == now.rowId && it.id != l.id }) p else p.moveLayer(s.compId, l.id, to) }
                    if (target == Target.Main) s.snapLine = s.comp.mainTrack.take(s.project.dropIndex(s.compId, l.id, finger)).sumOf { it.duration(fps) }
                    scale.carried = Carried(l.id, to.coerceAtLeast(0), down, target)
                }
                /** Menggulir deretan kotak, sampai kotak pertama atau terakhirnya terlihat utuh. */
                fun slide(px: Float): Boolean {
                    val gap = 12 * scale.density
                    val before = left
                    left = if (px < 0) maxOf(left, minOf(left - px / 2, gap)) else minOf(left, maxOf(left - px / 2, scale.width - gap - tile * s.comp.mainTrack.size))
                    return left != before
                }
                detectDragGesturesAfterLongPress(
                    onDragStart = { at ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (!s.multiSelect) s.select(l.id)
                        s.playing = false; moved = 0f; glided = 0f; down = 0f; lifted = true
                        from = s.comp.startOf(l.id, fps); grab = from + scale.time(at.x + scale.hidden(from)); press = scale.left(from) + at.x
                        val clips = s.comp.mainTrack
                        if (main) {
                            place0 = clips.indexOfFirst { it.id == l.id }
                            // Kotaknya mengecil kalau perlu, supaya sebanyak mungkin klip terlihat tanpa menggulir.
                            tile = minOf(press / (place0 + 0.5f), (scale.width - press) / (clips.size - place0 - 0.5f)).coerceIn(36 * scale.density, 60 * scale.density)
                            left = press - (place0 + 0.5f) * tile
                            scale.sorting = Sorting(l.id, tile, left, press)
                        }
                    },
                    onDrag = { change, drag ->
                        change.consume(); moved += drag.x; down += drag.y * LIFTED
                        carry()
                        scale.reach(press + moved, moved) { px ->
                            val more = if (scale.sorting != null) slide(px) else scale.glide(px).also { glided += it } != 0f
                            if (more) carry()
                            more
                        }
                    },
                    onDragEnd = {
                        scale.carried?.let { c ->
                            s.live { p ->
                                when (c.to) {
                                    null -> p.moveLayer(s.compId, l.id, c.start)
                                    Target.Main -> p.toMain(s.compId, l.id, grab + scale.time(moved + glided))
                                    is Target.Join -> p.place(s.compId, l.id, c.start, c.to.row)
                                    is Target.Between -> p.place(s.compId, l.id, c.start, null, p.composition(s.compId).indexAt(c.to.line, l))
                                }
                            }
                        }
                        // Timeline menuju klip yang baru dipindah, karena tempat barunya bisa jauh di luar layar.
                        if (scale.sorting != null && s.comp.mainTrack.indexOfFirst { it.id == l.id } != place0) s.seek(s.comp.startOf(l.id, fps))
                        scale.rest(); lifted = false; s.done()
                    },
                    onDragCancel = { scale.rest(); lifted = false; s.cancel() },
                )
            }),
    ) {
        BlockArt(s, scale, renderer, l, media, start, length, sorted = sorted)
        if (!sorted) Marks(s, scale, l, media, start)
        // Nama tetap terlihat di tepi kiri layar selama klipnya digulir. Saat keyframe diedit, tempatnya dipakai tanda keyframe.
        if (!picked || s.panel != Panel.KEYFRAME) Row(Modifier.offset { IntOffset(if (sorted) 0 else (-scale.left(start)).coerceAtLeast(0f).roundToInt(), 0) }.fillMaxHeight().padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (l.locked) Icon(Icons.Lock, "Locked", Modifier.size(15.dp).padding(end = 3.dp), tint = onColor)
            if (l.hidden) Icon(Icons.EyeOff, "Hidden", Modifier.size(16.dp).padding(end = 3.dp), tint = onColor)
            val label = l.name + (if (l.speedPercent != 100) "  ${l.speedPercent / 100f}x" else "")
            // Jenisnya dikenali dari ikon juga, bukan dari warna saja. Di blok yang sempit hanya ikonnya yang muat.
            val wide = scale.px(length) > 60 * scale.density
            val art = l.type == LayerType.VIDEO || l.type == LayerType.IMAGE || l.type == LayerType.AUDIO
            Row(
                if (art) Modifier.align(Alignment.Bottom).padding(bottom = 3.dp).background(color, RoundedCornerShape(3.dp)).padding(horizontal = 4.dp) else Modifier,
                Arrangement.spacedBy(if (art) 4.dp else 6.dp), Alignment.CenterVertically,
            ) {
                Icon(typeIcon(l.type), null, Modifier.size(if (art) 14.dp else 18.dp), tint = onColor)
                if (!sorted && (wide || !art)) Text(label, style = if (art) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium, color = onColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        s.proxies[l.mediaId]?.takeIf { it < 1f }?.let { Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(it).height(3.dp).background(Citra.Sun)) }
        if (picked) Box(Modifier.fillMaxSize().border(2.dp, Citra.Bright, RoundedCornerShape(4.dp)))
    }
}

/** Gagang trim dan tanda keyframe layer terpilih. Dipasang paling akhir supaya tidak tertutup klip sebelahnya. */
@Composable
private fun Handles(s: EditorState, scale: Scale, l: Layer, main: Boolean) {
    if (l.id !in s.selection || s.multiSelect || scale.carried?.id == l.id || main && scale.sorting != null) return
    val start = s.comp.startOf(l.id, s.project.fps)
    val length = l.duration(s.project.fps)
    KeyMarks(s, scale, l, start, length)
    if (!l.locked) { TrimHandle(s, scale, l, start, true, main); TrimHandle(s, scale, l, start + length, false, main) }
}

/**
 * Tujuan blok yang digeser sejauh [down] dan akan mulai di [start], atau null kalau tetap di barisnya.
 * Layer bergambar ada di atas track utama, dan suara di bawahnya.
 */
private fun EditorState.target(l: Layer, start: Long, down: Dp, slack: Long): Target? {
    if (l.locked) return null
    val rows = comp.rows.filter { it.first().isVisual == l.isVisual }
    val own = rows.indexOfFirst { row -> row.any { it.id == l.id } }
    // Jarak jari dari tepi track utama ke arah barisnya.
    val away = (if (own < 0) MAIN / -2 else ROW * (own + 0.5f)) + if (l.isVisual) -down else down
    // Jari yang sedikit naik saat mengurutkan klip belum berarti ingin memindahkannya ke atas.
    if (own < 0 && away < 10.dp) return null
    if (own >= 0 && l.isVisual && away < (-8).dp && project.fitsMain(l)) return Target.Main
    if (own >= 0 && abs(away / ROW - own - 0.5f) < 0.6f) return null
    val place = (away / ROW).coerceIn(0f, rows.size.toFloat())
    // Di tengah baris berarti bergabung, kalau memang ada tempat. Di dekat batasnya berarti membuat baris baru di sana.
    val over = rows.getOrNull(place.toInt())
    if (over != null && place % 1 in 0.2f..0.8f && project.fitsRow(compId, l.id, over.first().rowId, start, slack)) return Target.Join(over.first().rowId)
    return Target.Between(place.roundToInt()).takeIf { own < 0 || rows[own].size > 1 || (it.line != own && it.line != own + 1) }
}

/** Batas baris ke-[line] menjadi urutan di daftar layer tanpa [l], yang juga memuat jenis baris lainnya. */
private fun Composition.indexAt(line: Int, l: Layer): Int {
    val beyond = rows.filter { it.first().isVisual == l.isVisual }.getOrNull(line)?.firstOrNull { it.id != l.id }
    val rest = layers.filter { it.id != l.id }
    return if (beyond == null) rest.size else rest.indexOfFirst { it.id == beyond.id }
}

@Composable
private fun TrimHandle(s: EditorState, scale: Scale, l: Layer, at: Long, left: Boolean, main: Boolean) {
    val edge by rememberUpdatedState(at)
    Box(
        Modifier.offset { IntOffset((scale.x(at) - if (left) HANDLE.toPx() else 0f).roundToInt(), 0) }.width(HANDLE).fillMaxHeight()
            .semantics { contentDescription = if (left) "Drag start of ${l.name}" else "Drag end of ${l.name}" }
            .pointerInput(l.id, left) {
                var press = 0f
                var moved = 0f
                var glided = 0f
                var from = 0L
                var points = emptyList<Long>()
                fun trim() {
                    val raw = from + scale.time(moved + glided)
                    // Tepi kiri klip utama selalu merapat, jadi tidak ada titik yang bisa ditempeli.
                    val to = if (main && left) raw else snap(raw, points, scale.snapRange)
                    s.snapLine = to.takeIf { it != raw }
                    s.live { if (left) it.trimStart(s.compId, l.id, to - from) else it.trimEnd(s.compId, l.id, to - from) }
                }
                detectHorizontalDragGestures(
                    // Titik tempelnya dicatat sekali di awal, karena posisi klip lain berubah selama tepinya ditarik.
                    onDragStart = {
                        moved = 0f; glided = 0f; from = edge; s.playing = false; points = s.project.snapPoints(s.compId, l.id, listOf(s.now))
                        press = scale.x(from) + it.x - if (left) HANDLE.toPx() else 0f
                    },
                    onDragEnd = { scale.rest(); s.done() },
                    onDragCancel = { scale.rest(); s.cancel() },
                ) { change, drag ->
                    change.consume(); moved += drag
                    trim()
                    scale.reach(press + moved, moved) { px ->
                        // Awal klip utama tetap di tempatnya, jadi cukup potongannya yang bertambah tanpa menggulir timeline.
                        val step = if (main && left) px else scale.glide(px)
                        glided += step; trim()
                        step != 0f
                    }
                }
            },
        if (left) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.width(13.dp).fillMaxHeight().background(Citra.Bright, if (left) RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp) else RoundedCornerShape(topEnd = 5.dp, bottomEnd = 5.dp)), Alignment.Center) {
            Box(Modifier.width(2.dp).fillMaxHeight(0.4f).background(Citra.OnColor, RoundedCornerShape(1.dp)))
        }
    }
}

/** Tanda keyframe. Saat panel keyframe terbuka, tandanya bisa digeser untuk memindahkan waktunya. */
@Composable
private fun KeyMarks(s: EditorState, scale: Scale, l: Layer, start: Long, length: Long) {
    val editing = s.panel == Panel.KEYFRAME
    val times = if (editing) l.keyTimes(s.keyGroup) else l.keyframes.map { it.time }.distinct()
    // Gerakan dari auto tracking bisa punya keyframe di setiap frame. Yang terlalu rapat baru terlihat saat timeline-nya diperbesar.
    val gap = ((if (editing) 8f else 14f) / s.zoom * SECOND).toLong()
    var last = -gap
    for ((i, t) in times.withIndex()) {
        // Keyframe di luar potongan disembunyikan, dan muncul lagi saat klip dipanjangkan.
        if (t < 0 || t > length || t - last < gap) continue
        last = t
        val frame = l.keyFrame(t, s.project.fps)
        val on = editing && s.playheadOnSelected && s.local == frame
        val drag = if (!editing || l.locked) Modifier else Modifier.pointerInput(l.id, s.keyGroup, i) {
            var total = 0f
            var from = 0L
            detectHorizontalDragGestures(
                onDragStart = { total = 0f; from = s.selected?.keyTimes(s.keyGroup)?.getOrNull(i) ?: 0 },
                onDragEnd = { s.done() }, onDragCancel = { s.cancel() },
            ) { change, d ->
                change.consume(); total += d
                val group = s.keyGroup
                val base = s.comp.find(l.id) ?: return@detectHorizontalDragGestures
                val all = base.keyTimes(group)
                val low = (all.getOrNull(i - 1)?.plus(s.project.frame) ?: 0L).coerceAtLeast(0)
                val high = (all.getOrNull(i + 1)?.minus(s.project.frame) ?: Long.MAX_VALUE).coerceAtMost(base.duration(s.project.fps) - s.project.frame)
                val to = roundToFrame(from + scale.time(total), s.project.fps)
                if (low <= high) s.live { p -> p.change(s.compId, l.id) { it.moveKey(group, from, to.coerceIn(low, high)) } }
            }
        }
        Box(
            Modifier.offset { IntOffset((scale.x(start + t) - 14.dp.toPx()).roundToInt(), 0) }.width(28.dp).fillMaxHeight()
                .then(if (editing) Modifier.clickable(remember { MutableInteractionSource() }, null) { s.seek(start + frame) }.semantics { contentDescription = "Keyframe ${shortSeconds(t)}" } else Modifier).then(drag),
            if (editing) Alignment.Center else Alignment.BottomCenter,
        ) {
            val d = if (editing) 13.dp else 8.dp
            Box(Modifier.padding(bottom = if (editing) 0.dp else 2.dp).size(d).rotate(45f).background(if (on) Citra.Sun else Citra.Bright, RoundedCornerShape(1.dp)).border(1.dp, Citra.OnColor, RoundedCornerShape(1.dp)))
        }
    }
}

@Composable
private fun TransitionButton(s: EditorState, scale: Scale, left: Layer, right: Layer, at: Long) {
    val fps = s.project.fps
    // Tempatnya dipakai gagang trim selama salah satu klipnya dipilih. Transisi tetap ada di bilah alat.
    if (!s.multiSelect && (left.id in s.selection || right.id in s.selection) || scale.sorting != null) return
    if (minOf(scale.px(left.duration(fps)), scale.px(right.duration(fps))) < 44 * scale.density) return
    val t = s.comp.transitions.find { it.leftId == left.id }
    Box(
        Modifier.offset { IntOffset((scale.x(at) - 17.dp.toPx()).roundToInt(), 0) }.width(34.dp).fillMaxHeight()
            .clickable(remember { MutableInteractionSource() }, null) { s.select(left.id); s.panel = Panel.TRANSITION; s.seek(at) }
            .semantics { contentDescription = "Transition after ${left.name}" },
        Alignment.Center,
    ) {
        Box(Modifier.size(22.dp).background(if (t == null) Citra.Raised else Citra.Bright, RoundedCornerShape(5.dp)).border(1.dp, Citra.OnColor, RoundedCornerShape(5.dp)), Alignment.Center) {
            Icon(if (t == null) Icons.Plus else Icons.Transition, null, Modifier.size(14.dp), tint = if (t == null) Citra.Bright else Citra.OnColor)
        }
    }
}

/** Isi blok: cuplikan gambar untuk klip, gelombang untuk suara. */
@Composable
private fun BlockArt(s: EditorState, scale: Scale, renderer: Renderer, l: Layer, media: Media?, start: Long, length: Long, waves: Boolean = true, sorted: Boolean = false) {
    val peaks = renderer.assets.waves[media?.uri]?.takeIf { waves && media?.missing == false }
    if (l.type == LayerType.AUDIO && peaks != null) Canvas(Modifier.fillMaxSize()) { waveform(scale, l, peaks, start, length, s.project.fps, Citra.OnColor.copy(alpha = 0.35f), size.height) }
    if ((l.type != LayerType.VIDEO && l.type != LayerType.IMAGE) || media == null || media.missing) return
    Canvas(Modifier.fillMaxSize()) {
        val aspect = if (media.height == 0) 1f else media.width.toFloat() / media.height
        if (sorted) {
            // Satu gambar memenuhi kotaknya.
            val whole = maxOf(size.width, size.height * aspect).let { Size(it, it / aspect) }
            return@Canvas translate((size.width - whole.width) / 2, (size.height - whole.height) / 2) { with(renderer) { if (media.type == MediaType.VIDEO) still(media, l.sourceAt(0), whole) else media(media, whole) } }
        }
        val tile = Size((size.height * aspect).coerceAtLeast(12f), size.height)
        visible(scale, start, tile.width) { x ->
            translate(x, 0f) { with(renderer) { if (media.type == MediaType.VIDEO) still(media, l.sourceAt(scale.time(x + tile.width / 2).coerceIn(0, length)), tile) else media(media, tile) } }
        }
        if (peaks != null) waveform(scale, l, peaks, start, length, s.project.fps, Color.White.copy(alpha = 0.55f), 13.dp.toPx())
    }
}

/** Ketukan musik atau pergantian scene yang ditandai. */
@Composable
private fun Marks(s: EditorState, scale: Scale, l: Layer, media: Media?, start: Long) {
    val marks = remember(l, media, s.project.fps) { s.project.marksOf(l) }
    if (marks.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
        var last = -1f
        for (t in marks) {
            val x = scale.x(t - l.start + start) - scale.left(start)
            // Saat timeline diperkecil, tanda yang terlalu rapat dilewati.
            if (x < 0 || x > size.width || last >= 0 && x - last < 5.dp.toPx()) continue
            fun line(color: Color, width: Float) = drawRect(color, Offset(x - width / 2, 0f), Size(width, size.height))
            // Di atas gambar video, garis putihnya diberi tepi gelap supaya selalu terlihat.
            if (l.type == LayerType.VIDEO) { line(Color.Black.copy(alpha = 0.6f), 4.dp.toPx()); line(Color.White, 2.dp.toPx()) } else line(Citra.OnColor, 1.5.dp.toPx())
            last = x
        }
    }
}

/** Memanggil [draw] untuk setiap potongan yang terlihat. Posisinya dihitung dari awal klip, bukan dari tepi layar. */
private inline fun DrawScope.visible(scale: Scale, start: Long, step: Float, draw: (Float) -> Unit) {
    val skip = scale.hidden(start)
    var x = (skip / step).toInt() * step
    translate(-skip, 0f) { while (x < skip + size.width) { draw(x); x += step } }
}

/** Gelombang suara dari filenya. Tingginya ikut volume dan fade. */
private fun DrawScope.waveform(scale: Scale, l: Layer, peaks: ByteArray, start: Long, length: Long, fps: Int, color: Color, height: Float) {
    val step = 3.dp.toPx()
    visible(scale, start, step) { x ->
        val local = scale.time(x).coerceIn(0, length)
        val v = loudest(peaks, l.sourceAt(local), l.sourceAt(scale.time(x + step).coerceIn(0, length)))
        val h = (height * 0.9f * v * l.gainAt(local, fps).coerceAtMost(1.1f)).coerceAtLeast(1f)
        drawRect(color, Offset(x, (height - h) / 2), Size(1.6.dp.toPx(), h))
    }
}

fun typeIcon(t: LayerType): ImageVector = when (t) {
    LayerType.VIDEO -> Icons.Video
    LayerType.IMAGE -> Icons.Image
    LayerType.AUDIO -> Icons.Music
    LayerType.TEXT -> Icons.Text
    LayerType.SHAPE -> Icons.Shape
    LayerType.LINE -> Icons.Line
    LayerType.ADJUSTMENT -> Icons.Color
    LayerType.COMPOSITION -> Icons.Group
}

fun typeName(t: LayerType): String = when (t) {
    LayerType.VIDEO -> "Video"
    LayerType.IMAGE -> "Image"
    LayerType.AUDIO -> "Music"
    LayerType.TEXT -> "Text"
    LayerType.SHAPE -> "Shape"
    LayerType.LINE -> "Line"
    LayerType.ADJUSTMENT -> "Adjustment"
    LayerType.COMPOSITION -> "Composition"
}
