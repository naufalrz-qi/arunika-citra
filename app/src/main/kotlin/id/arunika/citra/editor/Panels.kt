package id.arunika.citra.editor

import android.app.Application
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import id.arunika.citra.AppModel
import id.arunika.citra.EditorState
import id.arunika.citra.Panel
import id.arunika.citra.core.*
import id.arunika.citra.fitted
import id.arunika.citra.keyGroups
import id.arunika.citra.layerFrom
import id.arunika.citra.render.BUILT_IN_FONTS
import id.arunika.citra.render.HEAVIEST_FONT
import id.arunika.citra.shapeLayer
import id.arunika.citra.ui.*
import id.arunika.citra.withMedia
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PanelHost(app: AppModel, s: EditorState, panel: Panel, modifier: Modifier) = Column(modifier.fillMaxWidth().background(Citra.Raised)) {
    val l = s.selected
    Row(Modifier.fillMaxWidth().height(46.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title(panel), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (panel == Panel.COLOR && l != null) KeyToggle(s, l, PropGroup.ADJUSTMENT)
        IconAction(Icons.Check, "Close panel") { s.panel = null }
    }
    // Setiap jenis panel punya posisi gulir sendiri.
    key(panel) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 12.dp), Arrangement.spacedBy(4.dp)) {
            when (panel) {
                Panel.IMPORT -> ImportPanel(app, s)
                Panel.SHAPES -> ShapesPanel(s)
                Panel.LAYERS -> LayersPanel(s)
                Panel.MARKER -> MarkerPanel(s)
                else -> if (l != null) {
                    if (l.locked && panel != Panel.TRACK) Note("This layer is locked. Unlock it in the layer list to edit it.", color = Citra.Alert)
                    val animates = panel == Panel.KEYFRAME || l.keyframes.isNotEmpty() && (panel == Panel.TRANSFORM || panel == Panel.TILT || panel == Panel.COLOR || panel == Panel.AUDIO)
                    if (animates && !s.playheadOnSelected) Note("The playhead is outside this layer. Move it inside to edit keyframes.", color = Citra.Alert)
                    when (panel) {
                        Panel.SPEED -> SpeedPanel(s, l)
                        Panel.TRANSITION -> TransitionPanel(s, l)
                        Panel.AUDIO -> AudioPanel(s, l)
                        Panel.TEXT -> TextPanel(app, s, l)
                        Panel.SHAPE -> ShapePanel(s, l)
                        Panel.TRANSFORM -> TransformPanel(s, l)
                        Panel.KEYFRAME -> KeyframePanel(s, l)
                        Panel.COLOR -> ColorPanel(s, l)
                        Panel.EFFECTS -> EffectsPanel(s, l)
                        Panel.MOTION -> MotionPanel(s, l)
                        Panel.TILT -> TiltPanel(s, l)
                        Panel.FILTER -> FilterPanel(app, s, l)
                        Panel.HD -> HdPanel(s, l)
                        Panel.BEATS -> BeatsPanel(app, s, l)
                        Panel.LYRICS -> LyricsPanel(app, s, l)
                        Panel.SCENES -> ScenesPanel(app, s, l)
                        Panel.TRACK -> TrackPanel(app, s, l)
                        Panel.MASK -> MaskPanel(s, l)
                        Panel.CHROMA -> ChromaPanel(s, l)
                        Panel.RELINK -> RelinkPanel(app, s, l)
                        else -> Unit
                    }
                }
            }
        }
    }
}

private fun title(p: Panel) = when (p) {
    Panel.IMPORT -> "Import"
    Panel.SHAPES -> "Add shape"
    Panel.SPEED -> "Speed"
    Panel.TRANSITION -> "Transition to next clip"
    Panel.AUDIO -> "Audio"
    Panel.TEXT -> "Text"
    Panel.SHAPE -> "Shape style"
    Panel.TRANSFORM -> "Transform"
    Panel.KEYFRAME -> "Keyframe"
    Panel.COLOR -> "Color"
    Panel.EFFECTS -> "Effects"
    Panel.MOTION -> "Animation"
    Panel.TILT -> "3D and perspective"
    Panel.FILTER -> "Filters"
    Panel.HD -> "Auto HD"
    Panel.BEATS -> "Beats"
    Panel.LYRICS -> "Lyrics"
    Panel.SCENES -> "Scenes"
    Panel.TRACK -> "Auto tracking"
    Panel.MASK -> "Mask"
    Panel.CHROMA -> "Chroma key"
    Panel.LAYERS -> "Layers"
    Panel.MARKER -> "Marker"
    Panel.RELINK -> "Choose a replacement"
}

/** Menambah atau menghapus keyframe di playhead. Kuning penuh berarti ada keyframe tepat di titik ini. */
@Composable
fun KeyToggle(s: EditorState, l: Layer, group: PropGroup) {
    val at = l.keyAt(group, s.local, s.project.fps).takeIf { s.playheadOnSelected }
    val on = at != null
    val label = if (on) "Remove ${groupName(group).lowercase()} keyframe" else "Add ${groupName(group).lowercase()} keyframe"
    IconAction(if (on) Icons.KeyframeOn else Icons.Keyframe, label, Modifier.size(40.dp), enabled = s.playheadOnSelected && !l.locked, tint = if (on || l.isAnimated(group)) Citra.Sun else Citra.Dim) {
        val t = s.local
        s.editSelected { if (at != null) it.removeKey(group, at) else it.addKey(group, t) }
    }
}

fun groupName(g: PropGroup) = when (g) {
    PropGroup.POSITION -> "Position"
    PropGroup.SIZE -> "Size"
    PropGroup.ROTATION -> "Rotation"
    PropGroup.OPACITY -> "Opacity"
    PropGroup.TILT -> "Tilt"
    PropGroup.VOLUME -> "Volume"
    PropGroup.ADJUSTMENT -> "Color"
}

/** Nama, rentang slider, rentang yang boleh diketik, satuan, dan pengali untuk ditampilkan. */
private class Dial(val name: String, val range: ClosedFloatingPointRange<Float>, val typed: ClosedFloatingPointRange<Float> = range, val unit: String = "%", val factor: Float = 100f)

private val DIALS = mapOf(
    Prop.X to Dial("Position X", 0f..100f, -400f..500f), Prop.Y to Dial("Position Y", 0f..100f, -400f..500f),
    Prop.SCALE to Dial("Scale", 5f..300f, 0f..1000f), Prop.WIDTH to Dial("Width", 1f..200f, 1f..800f), Prop.HEIGHT to Dial("Height", 1f..200f, 1f..800f),
    Prop.ROTATION to Dial("Rotation", -180f..180f, -3600f..3600f, "°", 1f), Prop.OPACITY to Dial("Opacity", 0f..100f), Prop.VOLUME to Dial("Volume", 0f..200f),
    Prop.TILT_X to Dial("Tilt up, down", -80f..80f, -3600f..3600f, "°", 1f), Prop.TILT_Y to Dial("Tilt left, right", -80f..80f, -3600f..3600f, "°", 1f),
    Prop.BRIGHTNESS to Dial("Brightness", -100f..100f, unit = "", factor = 1f), Prop.CONTRAST to Dial("Contrast", -100f..100f, unit = "", factor = 1f),
    Prop.SATURATION to Dial("Saturation", -100f..100f, unit = "", factor = 1f), Prop.TEMPERATURE to Dial("Temperature", -100f..100f, unit = "", factor = 1f),
    Prop.HUE to Dial("Hue", -180f..180f, unit = "°", factor = 1f),
)

/**
 * Baris angka untuk satu properti. Nilai yang ditampilkan adalah nilai di playhead. [group] menambahkan tombol keyframe di ujungnya,
 * dan [keyed] membuat setiap perubahan langsung menjadi keyframe.
 */
@Composable
internal fun PropRow(s: EditorState, l: Layer, prop: Prop, group: PropGroup? = null, keyed: Boolean = false) {
    val d = DIALS.getValue(prop)
    val t = s.keyTime(prop.group)
    NumberRow(
        d.name, l.valueAt(prop, t) * d.factor, d.range, d.unit, typeRange = d.typed,
        trailing = { if (group != null) KeyToggle(s, l, group) else Box(Modifier.size(if (keyed) 6.dp else 40.dp)) },
        onChange = { v -> s.liveSelected { (if (keyed && !it.isAnimated(prop.group)) it.addKey(prop.group, t) else it).setValue(prop, t, v / d.factor) } }, onDone = { s.done() },
        enabled = if (keyed) s.playheadOnSelected else s.canEdit(prop.group),
    )
}

@Composable
private fun TransformPanel(s: EditorState, l: Layer) {
    if (l.type != LayerType.ADJUSTMENT) {
        ChoiceRow {
            Act("Center", enabled = s.canEdit(PropGroup.POSITION)) { val t = s.keyTime(PropGroup.POSITION); s.editSelected { it.setValue(Prop.X, t, 0.5f).setValue(Prop.Y, t, 0.5f) } }
            val m = s.project.media(l.mediaId)
            val fits = when { m != null -> s.project.fitted(m) to s.project.fitted(m, fill = true); l.type == LayerType.COMPOSITION -> (1f to 1f) to (1f to 1f); else -> null }
            fun size(v: Pair<Float, Float>) { val t = s.keyTime(PropGroup.SIZE); s.editSelected { it.setValue(Prop.WIDTH, t, v.first).setValue(Prop.HEIGHT, t, v.second).setValue(Prop.SCALE, t, 1f) } }
            if (fits != null) { Act("Fit", enabled = s.canEdit(PropGroup.SIZE)) { size(fits.first) }; Act("Fill", enabled = s.canEdit(PropGroup.SIZE)) { size(fits.second) } }
            Act("Straighten", enabled = s.canEdit(PropGroup.ROTATION)) { val t = s.keyTime(PropGroup.ROTATION); s.editSelected { it.setValue(Prop.ROTATION, t, 0f) } }
        }
        PropRow(s, l, Prop.SCALE, group = PropGroup.SIZE)
        PropRow(s, l, Prop.X, group = PropGroup.POSITION)
        PropRow(s, l, Prop.Y)
        PropRow(s, l, Prop.ROTATION, group = PropGroup.ROTATION)
    }
    PropRow(s, l, Prop.OPACITY, group = PropGroup.OPACITY)
    for (p in listOf(Prop.WIDTH, Prop.HEIGHT)) if (l.has(p)) PropRow(s, l, p)
}

/** Tinggi teks dan garis mengikuti isinya. */
private fun Layer.has(p: Prop) = when (p) {
    Prop.WIDTH -> type != LayerType.ADJUSTMENT
    Prop.HEIGHT -> type != LayerType.ADJUSTMENT && type != LayerType.TEXT && type != LayerType.LINE
    else -> true
}

@Composable
private fun KeyframePanel(s: EditorState, l: Layer) {
    val groups = l.keyGroups()
    if (s.keyGroup !in groups) s.keyGroup = groups.first()
    val group = s.keyGroup
    val all = l.keyTimes(group)
    val times = all.filter { it in 0..l.duration(s.project.fps) }.map { l.keyFrame(it, s.project.fps) }.distinct()
    val start = s.comp.startOf(l.id, s.project.fps)
    val local = s.local
    val at = l.keyAt(group, local, s.project.fps).takeIf { s.playheadOnSelected }
    val on = at != null
    ChoiceRow { for (g in groups) PageTab(groupName(g), g == group, icon = if (l.isAnimated(g)) Icons.KeyframeOn else null) { s.keyGroup = g } }
    // Mengubah nilainya di sini langsung membuat keyframe, jadi tidak perlu pindah ke panel lain.
    for (p in group.props) if (l.has(p)) key(p) { PropRow(s, l, p, keyed = true) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        val before = times.lastOrNull { it < local }
        val after = times.firstOrNull { it > local }
        IconAction(Icons.Prev, "Previous keyframe", enabled = before != null) { s.seek(start + before!!) }
        Act(if (on) "Remove keyframe" else "Add keyframe", Modifier.weight(1f), if (on) Icons.KeyframeOn else Icons.Keyframe, enabled = !l.locked && s.playheadOnSelected) {
            s.editSelected { if (at != null) it.removeKey(group, at) else it.addKey(group, local) }
        }
        IconAction(Icons.Next, "Next keyframe", enabled = after != null) { s.seek(start + after!!) }
    }
    if (all.size < 2) return Note(
        if (all.isEmpty()) "1. Set the value at the start. 2. Move the playhead. 3. Set the value again. The motion in between is automatic."
        else "One keyframe is set. Now move the playhead and change the value above to create motion.",
    )
    // Tepat di keyframe terakhir, yang ditampilkan kurva menuju ke sana.
    val i = all.indexOfLast { it <= (at ?: local) }.coerceIn(0, all.size - 2)
    val from = all[i]
    Flow(
        l.keyframes.first { it.prop in group.props && it.time == from }.curve, listOf("Hold" to Curve.Hold), (local - from).toFloat() / (all[i + 1] - from),
        onPick = { c -> s.editSelected { it.setCurve(group, from, c) } }, onChange = { c -> s.liveSelected { it.setCurve(group, from, c) } }, onDone = { s.done() },
    )
}

/** Cepat lambatnya satu gerakan: pilihan jadi dan grafiknya. */
@Composable
internal fun Flow(curve: Curve, more: List<Pair<String, Curve>>, progress: Float, onPick: (Curve) -> Unit, onChange: (Curve) -> Unit, onDone: () -> Unit) {
    ChoiceRow {
        for ((name, c) in listOf("Linear" to Curve.Linear, "Ease in" to Curve.EaseIn, "Ease out" to Curve.EaseOut, "Ease in-out" to Curve.EaseInOut) + more) Choice(name, curve == c) { onPick(c) }
    }
    CurveEditor(curve, progress, Modifier.fillMaxWidth().height(118.dp).padding(horizontal = 16.dp), onChange, onDone)
}

@Composable
private fun SpeedPanel(s: EditorState, l: Layer) {
    fun set(v: Int) = s.run { it.setSpeed(s.compId, l.id, v) }
    ChoiceRow { for (v in listOf(10, 25, 50, 100, 150, 200, 400)) Choice("${v / 100f}x".replace(".0x", "x"), l.speedPercent == v) { set(v) } }
    NumberRow("Speed", l.speedPercent.toFloat(), 10f..400f, "%", onChange = { v -> s.live { it.setSpeed(s.compId, l.id, v.toInt()) } }, onDone = { s.done() })
    Note("New length: ${shortSeconds(l.duration(s.project.fps))}. The pitch changes too.")
    if (l.type != LayerType.VIDEO) return
    Text("Smooth motion", Modifier.padding(start = 16.dp, top = 6.dp), style = MaterialTheme.typography.labelLarge)
    ChoiceRow {
        for ((v, name) in listOf(Smooth.OFF to "Off", Smooth.BLEND to "Blend frames", Smooth.FLOW to "Optical flow")) Choice(name, l.smooth == v) { s.editSelected { it.copy(smooth = v) } }
        if (l.smooth != Smooth.OFF && s.project.fps < 60 && 60 % s.project.fps == 0) Act("Switch project to 60 fps") { s.run { it.withFps(60) }; s.message = "This project now plays and exports at 60 fps." }
    }
    Note(
        when (l.smooth) {
            Smooth.OFF -> "Fills in the missing frames in slow motion, or when a 30 fps video plays in a 60 fps project."
            Smooth.BLEND -> "Mixes the two nearest frames. Light to play, but fast motion looks doubled."
            Smooth.FLOW -> "Works out where things moved and draws the frames in between. Heavier to play, and very fast motion can look wavy. Try Blend frames there."
        },
    )
}

@Composable
private fun TransitionPanel(s: EditorState, l: Layer) {
    val right = s.comp.next(l.id, s.project.fps) ?: return Note("No clip follows this one directly, so there is nothing to blend into.")
    val now = s.comp.transitions.find { it.leftId == l.id }
    val max = s.project.maxTransition(l, right)
    fun Project.with(t: Transition) = setTransition(s.compId, l.id, t.type, t.duration, t.strength, t.blur, t.curve, t.direction)
    fun live(t: Transition) = s.live { it.with(t) }
    // Setelah dipilih, transisinya langsung diputar sebentar.
    fun peek() = s.comp.transitions.find { it.leftId == l.id }?.let { t -> s.comp.endOf(l.id, s.project.fps).let { s.peek((it - t.duration / 2 - SECOND / 4).coerceAtLeast(0), it + t.duration / 2 + SECOND / 4) } }
    var page by rememberSaveable(l.id) { mutableStateOf(TRANSITIONS.firstOrNull { (_, list) -> now != null && list.any { it.second == now.type } }?.first ?: "Basic") }
    ChoiceRow { for (name in TRANSITIONS.map { it.first } + "Flow") PageTab(name, name == page) { page = name } }
    if (page == "Flow") {
        if (now == null) return Note("Choose a transition first. Then you can set how it speeds up and slows down here.")
        val from = s.comp.endOf(l.id, s.project.fps) - now.duration / 2
        return Flow(
            now.flow, emptyList(), (s.now - from).toFloat() / now.duration,
            onPick = { c -> s.run { it.with(now.copy(curve = c)) } }, onChange = { c -> live(now.copy(curve = c)) }, onDone = { s.done() },
        )
    }
    ChoiceRow {
        for ((name, type, blur) in TRANSITIONS.first { it.first == page }.second) Choice(name, now?.type == type && (type?.zooms != true || now!!.blur > 0f == blur > 0f)) {
            // Yang sudah diatur tetap dipakai selama jenis setelannya sama.
            val strength = now?.strength?.takeIf { type != null && now.type.zooms == type.zooms && now.type.moves == type.moves } ?: 0.5f
            s.run { it.setTransition(s.compId, l.id, type, now?.duration ?: minOf(SECOND / 2, max), strength, blur, now?.curve, now?.direction ?: Direction.LEFT) }
            if (type != null) peek()
        }
    }
    if (now == null) return Note("Up to ${shortSeconds(max)}, half of the shorter clip. The project length stays the same.")
    if (now.type.aims) ChoiceRow { for (d in Direction.entries) Choice(d.name.lowercase().replaceFirstChar(Char::uppercase), now.direction == d) { s.run { it.with(now.copy(direction = d)) } } }
    NumberRow(
        "Duration", now.duration.toFloat() / SECOND, 0.1f..(max.toFloat() / SECOND).coerceAtLeast(0.2f), " s", 1,
        onChange = { v -> live(now.copy(duration = seconds(v.toDouble()))) }, onDone = { s.done() },
    )
    val dial = when (now.type) {
        TransitionType.CROSSFADE, TransitionType.FADE_BLACK, TransitionType.FADE_WHITE, TransitionType.SLIDE, TransitionType.COVER, TransitionType.UNCOVER, TransitionType.FLIP, TransitionType.CUBE -> null
        TransitionType.ZOOM_IN, TransitionType.ZOOM_OUT -> "Zoom"
        TransitionType.WHIP -> "Distance"
        TransitionType.SPIN -> "Turn"
        else -> if (now.type.reveal != null) "Soft edge" else "Strength"
    }
    if (dial != null) NumberRow(dial, now.strength * 100, 5f..100f, "%", onChange = { v -> live(now.copy(strength = v / 100)) }, onDone = { s.done() })
    if (now.type.moves) NumberRow("Motion blur", now.blur * 100, 0f..100f, "%", onChange = { v -> live(now.copy(blur = v / 100)) }, onDone = { s.done() })
}

/** Beberapa efek bisa menyala sekaligus, dan setiap efek yang menyala punya setelannya sendiri. */
@Composable
private fun EffectsPanel(s: EditorState, l: Layer) {
    var page by rememberSaveable { mutableStateOf("Presets") }
    ChoiceRow { for (name in listOf("Presets") + EFFECTS.map { it.first }) PageTab(name, name == page) { page = name } }
    ChoiceRow {
        // Auto HD punya panel sendiri, jadi tidak ikut diganti di sini.
        val own = l.effects.filter { it.type != EffectType.HD }
        if (page == "Presets") for ((name, set) in EFFECT_PRESETS) Choice(name, own == set) { s.editSelected { x -> x.copy(effects = x.effects.filter { it.type == EffectType.HD } + if (own == set) emptyList() else set) } }
        else for ((type, name) in EFFECTS.first { it.first == page }.second) {
            val on = l.effects.any { it.type == type }
            Choice(name, on) { s.editSelected { it.withEffect(type, if (on) null else Effect(type)) } }
        }
    }
    for ((type, name) in EFFECTS.flatMap { it.second }) {
        val e = l.effects.find { it.type == type } ?: continue
        fun live(new: Effect) = s.liveSelected { it.withEffect(type, new) }
        key(type) {
            Text(name, Modifier.padding(start = 16.dp, top = 6.dp), style = MaterialTheme.typography.labelLarge)
            NumberRow("Strength", e.amount * 100, 1f..100f, "%", onChange = { v -> live(e.copy(amount = v / 100)) }, onDone = { s.done() })
            if (type in MOVING) NumberRow("Speed", e.speed * 100, 25f..300f, "%", onChange = { v -> live(e.copy(speed = v / 100)) }, onDone = { s.done() })
        }
    }
    when {
        l.type == LayerType.ADJUSTMENT -> Note("Changes everything below this layer.")
        l.effects.none { it.type != EffectType.HD } -> Note("Tap an effect to turn it on. You can combine several.")
    }
}

@Composable
private fun AudioPanel(s: EditorState, l: Layer) {
    if (s.project.media(l.mediaId)?.hasAudio == false) return Note("This clip has no audio.")
    PropRow(s, l, Prop.VOLUME, group = PropGroup.VOLUME)
    val max = (l.duration(s.project.fps).toFloat() / SECOND / 2).coerceIn(0.2f, 10f)
    fun ticks(v: Float) = roundToFrame(seconds(v.toDouble()), s.project.fps)
    NumberRow("Fade in", l.fadeIn.toFloat() / SECOND, 0f..max, " s", 1, trailing = { Box(Modifier.size(40.dp)) }, onChange = { v -> s.liveSelected { it.copy(fadeIn = ticks(v)) } }, onDone = { s.done() })
    NumberRow("Fade out", l.fadeOut.toFloat() / SECOND, 0f..max, " s", 1, trailing = { Box(Modifier.size(40.dp)) }, onChange = { v -> s.liveSelected { it.copy(fadeOut = ticks(v)) } }, onDone = { s.done() })
}

/** Jarak antar tanda, dalam setengah ketukan. */
private val BEAT_STEPS = listOf("Off" to 0, "Half" to 1, "Every beat" to 2, "Every 2" to 4, "Every 4" to 8)

@Composable
private fun BeatsPanel(app: AppModel, s: EditorState, l: Layer) {
    val m = s.project.media(l.mediaId) ?: return
    val beats = m.beats
    if (m.missing) return Note("This sound's file is missing. Choose it again first.")
    if (beats == null) {
        LaunchedEffect(m.id, app.searching == null) { app.findBeats(m, l.id) }
        return Note("Listening for the beat…")
    }
    if (beats.size < 2) return Note("No steady beat was found in this sound. You can still add markers by hand with the flag button.")
    ChoiceRow { for ((name, step) in BEAT_STEPS) Choice(name, l.beatStep == step) { s.editSelected { it.copy(beatStep = step, beatShift = 0) } } }
    if (l.beatStep > 0) {
        if (l.beatStep > 1) NumberRow(
            "Shift", l.beatShift.mod(l.beatStep) / 2f, 0f..(l.beatStep - 1) / 2f, if (l.beatShift.mod(l.beatStep) == 2) " beat" else " beats", 1,
            onChange = { v -> s.liveSelected { it.copy(beatShift = (v * 2).roundToInt()) } }, onDone = { s.done() },
        )
        ChoiceRow(Modifier.padding(top = 4.dp)) { Act("Move cuts to the beat", icon = Icons.Beat, enabled = s.comp.mainTrack.size > 1) { s.runEdit { it.cutsToBeats(s.compId, l.id) } } }
    }
    val bpm = 60.0 * SECOND * (beats.size - 1) / (beats.last() - beats.first())
    Note("About ${bpm.roundToInt()} beats per minute. Clips and edges you drag snap to the marks.")
}

@Composable
private fun LyricsPanel(app: AppModel, s: EditorState, l: Layer) {
    val m = s.project.media(l.mediaId) ?: return
    val lyrics = m.lyrics
    var again by rememberSaveable(l.id) { mutableStateOf(false) }
    var writing by rememberSaveable(l.id) { mutableStateOf(false) }
    if (m.missing) return Note("This sound's file is missing. Choose it again first.")
    if (lyrics == null || again) {
        LaunchedEffect(m.id, app.searching == null) { if (app.searching == null) app.findLyrics(m, l) }
        // Hasilnya objek baru, jadi yang berubah berarti sudah selesai didengarkan.
        val before = remember { lyrics }
        if (lyrics !== before) again = false
        return Note("Listening to the words${if (app.searched > 0) "… ${(app.searched * 100).roundToInt()}%" else "…"} This can take a few minutes. You can close this panel and keep editing, but keep the app open.")
    }
    // Klip yang dipanjangkan bisa punya bagian yang belum didengar. Tidak langsung didengarkan lagi, supaya lirik yang sudah dibetulkan tidak hilang.
    val whole = lyrics.from <= l.sourceIn && lyrics.to >= l.sourceOut
    val found = s.project.lyricsIn(l).size
    val made = s.comp.layers.any { it.captionOf == l.id }
    ChoiceRow {
        if (found > 0) Act(if (made) "Update text" else "Add as text", icon = Icons.Text) { s.runEdit { it.captions(s.compId, l.id) } }
        if (lyrics.lines.isNotEmpty()) Act("Edit lyrics", icon = Icons.Lyrics) { writing = true }
        if (found > 0) Choice("Show marks", l.lyricMarks) { s.editSelected { it.copy(lyricMarks = !it.lyricMarks) } }
        if (!whole || found == 0) Act("Listen again") { again = true }
    }
    Note(
        when {
            !whole -> "Part of this clip hasn't been heard yet. Listening again replaces the lyrics you have now."
            found == 0 -> "No words were found in this clip."
            else -> "${count(found, "line")} heard. Some words will be wrong. Fix them in Edit lyrics, or paste the right lyrics there. The timing stays."
        },
    )
    if (writing) AskDialog("Edit lyrics", lyrics.lines.joinToString("\n") { it.text }, "Save", hint = "one line of lyrics per row", singleLine = false, onDismiss = { writing = false }) { v ->
        s.runEdit { it.retext(s.compId, l.id, v) }; writing = false
    }
}

@Composable
private fun ScenesPanel(app: AppModel, s: EditorState, l: Layer) {
    val m = s.project.media(l.mediaId) ?: return
    if (m.missing) return Note("This video's file is missing. Choose it again first.")
    if (m.scenes == null) {
        LaunchedEffect(m.id, app.searching == null) { app.findScenes(m, l.id) }
        return Note("Looking for scene changes… ${(app.searched * 100).roundToInt()}%")
    }
    val found = s.project.marksOf(l.copy(sceneMarks = true)).size
    if (found == 0) return Note("No scene change was found in this clip. Only straight cuts are found, not slow fades.")
    ChoiceRow {
        Choice("Show marks", l.sceneMarks, icon = Icons.Scenes) { s.editSelected { it.copy(sceneMarks = !it.sceneMarks) } }
        Act("Split at every scene", icon = Icons.Split, enabled = !l.locked) { s.runEdit { it.splitAtScenes(s.compId, l.id) } }
    }
    Note("${count(found, "scene change")} in this clip. Clips and edges you drag snap to the marks. Slow fades between scenes aren't found.")
}

@Composable
private fun TrackPanel(app: AppModel, s: EditorState, l: Layer) {
    val m = s.project.media(l.mediaId) ?: return
    if (m.missing) return Note("This video's file is missing. Choose it again first.")
    if (app.following) {
        Note("Following the object… ${(app.searched * 100).roundToInt()}%. You can close this panel and keep editing. Playing the preview pauses it.")
        return ChoiceRow { Act("Stop here") { app.stopFollowing() } }
    }
    val track = s.tracked
    val box = s.marking
    if (box != null) {
        Note("Go to a moment where the object is clear, then put the box tightly around it. Drag a corner to resize it.")
        ChoiceRow {
            Act("Follow from here", icon = Icons.Track, enabled = s.playheadOnSelected && app.searching == null) { s.playing = false; app.follow(m, l, box.copy(time = l.sourceAt(s.local))) }
            if (track != null) Act("Cancel") { s.mark = null }
        }
        if (!s.playheadOnSelected) Note("The playhead is outside this clip. Move it inside first.", color = Citra.Alert)
        return
    }
    track!!
    val start = s.comp.startOf(l.id, s.project.fps)
    val end = start + l.duration(s.project.fps)
    val until = start + (track.to - l.sourceIn) * 100 / l.speedPercent
    if (track.spots.size < 2) Note("The object was lost right away. Mark it again at another moment, or choose something with clearer edges.", color = Citra.Alert)
    else Note("Followed until ${timecode(until.coerceIn(start, end), s.project.fps)}${if (track.lost) ", then the object went out of sight. To continue, mark it again further on." else "."}", color = if (track.lost) Citra.Alert else Citra.Dim)
    val layers = s.comp.layers.filter { it.id != l.id && it.isVisual && it.type != LayerType.ADJUSTMENT && it.start < end && it.start + it.duration(s.project.fps) > start }
    if (layers.isNotEmpty()) ChoiceRow { for (x in layers) Choice(x.name, s.follows(x), icon = typeIcon(x.type), enabled = !x.locked) { s.follow(x.id) } }
    Note(
        when {
            layers.isEmpty() -> "Add text, a shape, or another layer over this clip, then come back here to attach it. The result stays until you close this project."
            layers.any { s.follows(it) } -> "It follows the object now. Drag in the preview to change where it sits."
            else -> "Tap a layer to make it follow the object, from where it sits now. This replaces its position keyframes."
        },
    )
    ChoiceRow {
        Choice("Resize with object", s.followSize) { s.followSize(!s.followSize) }
        Act("Mark again here", enabled = s.playheadOnSelected) { s.mark = track.at(l.sourceAt(s.local)) ?: track.spots.last() }
        Act("New object") { s.track = null; s.mark = null }
    }
}

@Composable
private fun TextPanel(app: AppModel, s: EditorState, l: Layer) {
    val t = l.text ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var writing by rememberSaveable(l.id) { mutableStateOf(t.text == "New text") }
    fun edit(f: (TextStyle) -> TextStyle) = s.editSelected { it.copy(text = f(it.text!!)) }
    fun live(f: (TextStyle) -> TextStyle) = s.liveSelected { it.copy(text = f(it.text!!)) }
    var presets by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            try {
                val font = withContext(Dispatchers.IO) {
                    val (path, file) = app.files.newFont(s.project.id)
                    app.assets.readFont(context.contentResolver, uri, path, file)
                }
                s.run { p -> p.copy(fonts = p.fonts + font).change(s.compId, l.id) { it.copy(text = it.text!!.copy(font = font.id)) } }
            } catch (e: EditRejected) { s.message = e.reason }
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(6.dp)).background(Citra.Control)
            .clickable(role = Role.Button, onClickLabel = "Edit text") { writing = true }.padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(t.text, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("Edit", style = MaterialTheme.typography.labelLarge, color = Citra.Sun)
    }
    if (writing) AskDialog("Edit text", if (t.text == "New text") "" else t.text, "Save", singleLine = false, onDismiss = { writing = false }) { v ->
        s.editSelected { it.copy(name = v.trim().lineSequence().first().take(24), text = it.text!!.copy(text = v.trim())) }; writing = false
    }
    ChoiceRow(Modifier.padding(top = 4.dp)) { PageTab("Style", !presets) { presets = false }; PageTab("Presets", presets) { presets = true } }
    if (presets) return TextPresets(app, s, l)
    ChoiceRow {
        for (f in BUILT_IN_FONTS) FontChoice(app, f.id, f.label, t.font == f.id) { edit { it.copy(font = f.id) } }
        for (f in s.project.fonts) FontChoice(app, f.id, f.name, t.font == f.id) { edit { it.copy(font = f.id) } }
        Act("Add font", icon = Icons.Plus) { picker.launch(arrayOf("*/*")) }
    }
    ChoiceRow(Modifier.padding(top = 4.dp)) {
        Choice("Bold", t.bold, enabled = t.font != HEAVIEST_FONT, look = SpanStyle(fontWeight = FontWeight.Black)) { edit { it.copy(bold = !it.bold) } }
        Choice("Italic", t.italic, look = SpanStyle(fontStyle = FontStyle.Italic)) { edit { it.copy(italic = !it.italic) } }
        Choice("Underline", t.underline, look = SpanStyle(textDecoration = TextDecoration.Underline)) { edit { it.copy(underline = !it.underline) } }
    }
    NumberRow("Size", t.size * 1000, 10f..300f, trailing = {}, onChange = { v -> live { it.copy(size = v / 1000) } }, onDone = { s.done() })
    Swatches(t.color) { c -> edit { it.copy(color = c!!) } }
    ChoiceRow(Modifier.padding(top = 4.dp)) {
        for ((a, name, icon) in listOf(Triple(TextAlign.LEFT, "Left", Icons.AlignLeft), Triple(TextAlign.CENTER, "Center", Icons.AlignCenter), Triple(TextAlign.RIGHT, "Right", Icons.AlignRight))) {
            Choice(name, t.align == a, icon = icon) { edit { it.copy(align = a) } }
        }
    }
    NumberRow("Outline", t.strokeWidth * 1000, 0f..20f, trailing = {}, onChange = { v -> live { it.copy(strokeWidth = v / 1000) } }, onDone = { s.done() })
    if (t.strokeWidth > 0) Swatches(t.strokeColor) { c -> edit { it.copy(strokeColor = c!!) } }
    NumberRow("Spacing", t.spacing * 100, -40f..40f, "%", typeRange = -40f..100f, trailing = {}, onChange = { v -> live { it.copy(spacing = v / 100) } }, onDone = { s.done() })
    NumberRow("Shadow", t.shadow * 100, 0f..100f, "%", trailing = {}, onChange = { v -> live { it.copy(shadow = v / 100) } }, onDone = { s.done() })
    if (t.shadow > 0) {
        NumberRow("Distance", t.shadowShift * 100, 0f..100f, "%", trailing = {}, onChange = { v -> live { it.copy(shadowShift = v / 100) } }, onDone = { s.done() })
        Swatches(t.shadowColor) { c -> edit { it.copy(shadowColor = c!!) } }
    }
    Note("Background"); Swatches(t.background, allowNone = true) { c -> edit { it.copy(background = c) } }
}

@Composable
private fun FontChoice(app: AppModel, id: String, label: String, on: Boolean, onClick: () -> Unit) = Box(
    Modifier.clip(RoundedCornerShape(6.dp)).background(if (on) Citra.Bright else Citra.Control).clickable(role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
) { Text(label, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily(app.assets.typeface(id)), color = if (on) Citra.OnColor else Citra.Bright, maxLines = 1) }

private val KINDS = listOf(Triple(ShapeKind.RECT, "Rectangle", Icons.Rect), Triple(ShapeKind.ELLIPSE, "Ellipse", Icons.Ellipse), Triple(ShapeKind.TRIANGLE, "Triangle", Icons.Triangle))

@Composable
private fun ShapesPanel(s: EditorState) = Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 12.dp), Arrangement.SpaceEvenly) {
    for ((kind, name, icon) in KINDS + Triple(ShapeKind.LINE, "Line", Icons.Line)) Tool(icon, name) { s.add(s.project.shapeLayer(kind, s.now), Panel.SHAPE) }
}

@Composable
private fun ShapePanel(s: EditorState, l: Layer) {
    val g = l.shape ?: return
    val line = g.kind == ShapeKind.LINE
    fun edit(f: (ShapeStyle) -> ShapeStyle) = s.editSelected { it.copy(shape = f(it.shape!!)) }
    if (!line) {
        ChoiceRow { for ((kind, name, icon) in KINDS) Choice(name, g.kind == kind, icon = icon) { s.editSelected { it.copy(name = name, shape = g.copy(kind = kind)) } } }
        Note("Fill color"); Swatches(g.fill, allowNone = true) { c -> edit { it.copy(fill = c) } }
    }
    NumberRow(if (line) "Thickness" else "Outline", g.strokeWidth * 1000, (if (line) 1f else 0f)..80f, trailing = {}, onChange = { v -> s.liveSelected { it.copy(shape = it.shape!!.copy(strokeWidth = v / 1000)) } }, onDone = { s.done() })
    if (line || g.strokeWidth > 0) Swatches(g.strokeColor) { c -> edit { it.copy(strokeColor = c!!) } }
}

@Composable
private fun ColorPanel(s: EditorState, l: Layer) {
    var perColor by rememberSaveable { mutableStateOf(false) }
    ChoiceRow {
        PageTab("Basic", !perColor) { perColor = false }
        PageTab("HSL", perColor) { perColor = true }
        Box(Modifier.size(10.dp))
        // Kalau klip sumber punya keyframe, yang disalin adalah nilai di playhead.
        val value = l.adjustmentAt(s.local)
        Act("Copy", icon = Icons.Copy) { s.clipboard = value; s.message = "Color copied. Select another clip, then tap Paste." }
        Act("Paste", icon = Icons.Paste, enabled = s.clipboard != null) { s.clipboard?.let { c -> s.editSelected { it.withAdjustment(c) } } }
        Act("Reset") { s.editSelected { it.withAdjustment(Adjustment(filter = it.adjustment.filter, filterAmount = it.adjustment.filterAmount)) } }
        Act("Apply to all") { s.run { it.applyAdjustmentToAll(s.compId, value, l.id) }; s.message = "Color copied to every video and image clip in this timeline." }
    }
    if (perColor) BandRows(s, l) else {
        for (p in PropGroup.ADJUSTMENT.props) PropRow(s, l, p)
    }
}

private val BAND_COLORS = mapOf(
    ColorBand.RED to 0xFFE53935, ColorBand.ORANGE to 0xFFF08A24, ColorBand.YELLOW to 0xFFEBD834, ColorBand.GREEN to 0xFF3DBB4A,
    ColorBand.AQUA to 0xFF2EC4C4, ColorBand.BLUE to 0xFF3357E6, ColorBand.PURPLE to 0xFF8A3BE6, ColorBand.MAGENTA to 0xFFE03BDE,
)

/** HSL: pilih satu warna, lalu ganti hue-nya, hilangkan warnanya, atau ubah terangnya. */
@Composable
private fun BandRows(s: EditorState, l: Layer) {
    var band by rememberSaveable { mutableStateOf(ColorBand.RED) }
    val name = band.name.lowercase().replaceFirstChar(Char::uppercase)
    val shift = l.adjustment.bands[band] ?: BandShift()
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.SpaceBetween) {
        for ((b, color) in BAND_COLORS) Box(
            Modifier.size(38.dp).clip(CircleShape).clickable(role = Role.RadioButton) { band = b }
                .semantics { contentDescription = b.name.lowercase().replaceFirstChar(Char::uppercase); selected = b == band }
                .border(2.dp, if (b == band) Citra.Bright else Color.Transparent, CircleShape).padding(5.dp).background(Color(color), CircleShape),
            Alignment.Center,
        ) {
            // Titik di tengah memperlihatkan hasilnya, jadi terlihat warna mana yang sudah diubah.
            if (b in l.adjustment.bands) Box(Modifier.size(16.dp).background(Color(l.adjustment.shiftColor(color.toInt())), CircleShape).border(1.5.dp, Citra.Raised, CircleShape))
        }
    }
    @Composable fun row(label: String, value: Float, set: (Float) -> BandShift) = NumberRow(
        label, value, -100f..100f, trailing = { Box(Modifier.size(40.dp)) }, onDone = { s.done() },
        onChange = { v -> s.liveSelected { it.copy(adjustment = it.adjustment.withBand(band, set(v.roundToInt().toFloat()))) } },
    )
    row("Hue", shift.hue) { shift.copy(hue = it) }
    row("Saturation", shift.saturation) { shift.copy(saturation = it) }
    row("Lightness", shift.lightness) { shift.copy(lightness = it) }
    Note("Only changes $name. Saturation -100 removes it. HSL has no keyframes.")
}

@Composable
private fun MaskPanel(s: EditorState, l: Layer) {
    val m = l.mask
    // Layer yang sudah memakai layer ini sebagai mask tidak ditawarkan, supaya tidak saling menunjuk.
    val sources = s.comp.layers.filter { it.id != l.id && it.isVisual && it.type != LayerType.ADJUSTMENT && it.mask?.sourceLayerId != l.id }.sortedByDescending { it.type == LayerType.TEXT }
    fun live(f: (Mask) -> Mask) = s.liveSelected { it.copy(mask = it.mask?.let(f)) }
    ChoiceRow {
        Choice("None", m == null) { s.editSelected { it.copy(mask = null) } }
        for ((shape, name) in listOf(MaskShape.RECT to "Rectangle", MaskShape.ELLIPSE to "Ellipse", MaskShape.SPLIT to "Split line")) {
            Choice(name, m?.shape == shape) { s.editSelected { it.copy(mask = (it.mask ?: Mask(shape)).copy(shape = shape, sourceLayerId = null)) } }
        }
        Choice("Text or layer", m?.shape == MaskShape.LAYER, enabled = sources.isNotEmpty()) {
            s.editSelected { it.copy(mask = Mask(MaskShape.LAYER, sources.first().id, inverted = it.mask?.inverted ?: false)) }
        }
    }
    if (m == null) return Note(if (sources.isEmpty()) "Add text or a shape first to use it as a mask." else "A mask sets which part of the layer is visible.")
    ChoiceRow(Modifier.padding(top = 4.dp)) {
        Choice("Invert", m.inverted) { s.editSelected { it.copy(mask = m.copy(inverted = !m.inverted)) } }
        if (m.shape == MaskShape.LAYER) for (x in sources) Choice(x.name, m.sourceLayerId == x.id) { s.editSelected { it.copy(mask = m.copy(sourceLayerId = x.id)) } }
    }
    if (m.shape == MaskShape.LAYER) return Note("The source layer isn't shown on its own. Select it in the timeline to move the mask.")
    @Composable
    fun row(name: String, v: Float, range: ClosedFloatingPointRange<Float>, unit: String = "%", k: Float = 100f, f: (Mask, Float) -> Mask) =
        NumberRow(name, v * k, range, unit, trailing = {}, onChange = { x -> live { f(it, x / k) } }, onDone = { s.done() })
    row("Feather", m.feather, 0f..100f) { a, v -> a.copy(feather = v) }
    row("Position X", m.x, 0f..100f) { a, v -> a.copy(x = v) }
    row("Position Y", m.y, 0f..100f) { a, v -> a.copy(y = v) }
    if (m.shape != MaskShape.SPLIT) {
        row("Width", m.width, 1f..150f) { a, v -> a.copy(width = v) }
        row("Height", m.height, 1f..150f) { a, v -> a.copy(height = v) }
    }
    row("Rotate", m.rotation, -180f..180f, "°", 1f) { a, v -> a.copy(rotation = v) }
}

@Composable
private fun ChromaPanel(s: EditorState, l: Layer) {
    val k = l.chromaKey
    ChoiceRow {
        Choice("Off", k == null) { s.editSelected { it.copy(chromaKey = null) } }
        for ((name, c) in listOf("Green" to 0xFF00B140, "Blue" to 0xFF1C4ED8)) Choice(name, k?.color == c) { s.editSelected { it.copy(chromaKey = (it.chromaKey ?: ChromaKey()).copy(color = c)) } }
    }
    if (k != null) {
        NumberRow("Tolerance", k.tolerance * 100, 0f..100f, "%", trailing = {}, onChange = { v -> s.liveSelected { it.copy(chromaKey = it.chromaKey?.copy(tolerance = v / 100)) } }, onDone = { s.done() })
        NumberRow("Feather", k.softness * 100, 0f..100f, "%", trailing = {}, onChange = { v -> s.liveSelected { it.copy(chromaKey = it.chromaKey?.copy(softness = v / 100)) } }, onDone = { s.done() })
    }
}

@Composable
private fun LayersPanel(s: EditorState) {
    val c = s.comp
    val rows = c.rows
    fun toggle(id: String, f: (Layer) -> Layer) = s.run { p -> p.edit(s.compId) { k -> k.mapLayers { if (it.id == id) f(it) else it } } }
    @Composable
    fun row(l: Layer, index: Int?) = Row(
        Modifier.fillMaxWidth().clickable { s.select(l.id) }.background(if (l.id in s.selection) Citra.Control else Citra.Raised).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).background(Citra.of(l.type), RoundedCornerShape(6.dp)), Alignment.Center) { Icon(typeIcon(l.type), null, Modifier.size(20.dp), tint = Citra.OnColor) }
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(l.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (index == null) "${typeName(l.type)} on main track" else typeName(l.type), style = MaterialTheme.typography.labelSmall, color = Citra.Dim)
        }
        if (index != null) {
            IconAction(Icons.Up, "Move ${l.name} up", enabled = index < rows.lastIndex) { s.run { it.restack(s.compId, l.id, index + 1) } }
            IconAction(Icons.Down, "Move ${l.name} down", enabled = index > 0) { s.run { it.restack(s.compId, l.id, index - 1) } }
        }
        IconAction(if (l.hidden) Icons.EyeOff else Icons.Eye, if (l.hidden) "Show ${l.name}" else "Hide ${l.name}", tint = if (l.hidden) Citra.Sun else Citra.Bright) { toggle(l.id) { it.copy(hidden = !it.hidden) } }
        IconAction(if (l.locked) Icons.Lock else Icons.Unlock, if (l.locked) "Unlock ${l.name}" else "Lock ${l.name}", tint = if (l.locked) Citra.Sun else Citra.Bright) { toggle(l.id) { it.copy(locked = !it.locked) } }
    }
    for (i in rows.indices.reversed()) for (l in rows[i]) key(l.id) { row(l, i) }
    for (l in c.mainTrack) key(l.id) { row(l, null) }
    if (c.all.isEmpty()) Note("No layers yet. Add one with Import, Text, or Shape.")
}

@Composable
private fun MarkerPanel(s: EditorState) {
    val m = s.comp.markers.find { it.id == s.markerId } ?: return
    var naming by rememberSaveable(m.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(m.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(timecode(m.time, s.project.fps), style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
        }
        Act("Rename") { naming = true }
    }
    Gap(4); Swatches(m.color) { c -> s.run { it.putMarker(s.compId, m.copy(color = c!!)) } }; Gap(4)
    ChoiceRow {
        Act("Move to playhead", enabled = m.time != s.now) { s.run { it.putMarker(s.compId, m.copy(time = s.now)) } }
        Act("Delete marker", icon = Icons.Trash) { s.run { it.removeMarker(s.compId, m.id) }; s.panel = null }
    }
    if (naming) AskDialog("Marker name", m.name, "Save", onDismiss = { naming = false }) { v -> s.run { it.putMarker(s.compId, m.copy(name = v.trim())) }; naming = false }
}

@Composable
private fun ImportPanel(app: AppModel, s: EditorState) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var main by rememberSaveable { mutableStateOf(true) }
    val pick = mediaPicker(app, s, many = true) { s.add(it, main) }
    ChoiceRow { for ((i, name) in listOf("Video", "Image", "Music", "Composition").withIndex()) PageTab(name, tab == i) { tab = i } }
    if (tab < 2) Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Text("Add to", Modifier.padding(end = 4.dp), style = MaterialTheme.typography.labelLarge, color = Citra.Dim)
        Choice("Main track", main) { main = true }; Choice("Layer", !main) { main = false }
    }
    when (tab) {
        0, 1 -> {
            val type = if (tab == 0) MediaType.VIDEO else MediaType.IMAGE
            ChoiceRow {
                IconCard(Icons.Plus, "From phone", "", Citra.Sun) { pick(type) }
                for (m in s.project.media.filter { it.type == type }) MediaCard(app, m) { s.add(listOf(m), main) }
            }
        }
        2 -> {
            ChoiceRow {
                IconCard(Icons.Plus, "From phone", "", Citra.Sun) { pick(MediaType.AUDIO) }
                for (m in s.project.media.filter { it.type == MediaType.AUDIO }) IconCard(Icons.Music, m.name.substringBeforeLast('.'), shortSeconds(m.duration)) { s.add(listOf(m), main) }
            }
        }
        3 -> {
            val list = s.project.compositions.filter { it.id != s.project.rootCompositionId }
            if (list.isEmpty()) Note("No compositions yet. Select clips or layers, then tap Group.")
            else ChoiceRow { for (c in list) IconCard(Icons.Group, c.name, shortSeconds(s.project.durationOf(c))) { s.insertComposition(c.id) } }
        }
    }
}

/** Membuka pemilih file HP, lalu membaca yang dipilih. Dengan [many], beberapa foto atau video bisa dipilih sekaligus. */
@Composable
private fun mediaPicker(app: AppModel, s: EditorState, many: Boolean, onPick: (List<Media>) -> Unit): (MediaType) -> Unit {
    val phone = app.getApplication<Application>()
    val done by rememberUpdatedState(onPick)
    // Tetap jalan walaupun panelnya ditutup, karena video panjang butuh beberapa saat untuk dibaca.
    fun read(type: MediaType, uris: List<Uri>) {
        if (uris.isNotEmpty()) app.viewModelScope.launch {
            val files = mutableListOf<Media>()
            val notes = mutableListOf<String>()
            for ((i, uri) in uris.withIndex()) {
                s.message = if (uris.size == 1) null else "Reading file ${i + 1} of ${uris.size}"
                val kept = app.assets.keepAccess(phone.contentResolver, uri)
                try {
                    val (m, picture, note) = withContext(Dispatchers.IO) { app.assets.read(phone, type, uri) }
                    if (app.editor !== s) return@launch
                    if (picture != null) app.assets.bitmaps[m.uri] = picture
                    s.markMissing(m.uri, false)
                    files += m
                    if (!kept) app.log("error", "${s.project.id} can't keep access to a file")
                    notes += listOfNotNull(note, if (kept) null else "“${m.name}” works now, but you may have to choose it again after the app closes.")
                } catch (e: EditRejected) { if (app.editor !== s) return@launch; notes += e.reason }
            }
            s.message = null
            if (files.isNotEmpty()) done(files)
            val more = if (notes.size > 2) "${notes.size - 2} more files also need attention." else null
            s.message = (listOf(s.message) + notes.take(2) + more).filterNotNull().joinToString(" ").ifEmpty { null }
            if (files.isNotEmpty()) app.loadMedia()
        }
    }
    @Composable
    fun gallery(type: MediaType) =
        if (many) rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { read(type, it) }
        else rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { read(type, listOfNotNull(it)) }
    val image = gallery(MediaType.IMAGE)
    val video = gallery(MediaType.VIDEO)
    val music = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { read(MediaType.AUDIO, listOfNotNull(it)) }
    return { type ->
        when (type) {
            MediaType.IMAGE -> image.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly, isOrderedSelection = true))
            // Klipnya masuk sesuai urutan memilihnya, kalau pemilih file di HP-nya mendukung.
            MediaType.VIDEO -> video.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly, isOrderedSelection = true))
            // Sebagian HP mencatat file OGG sebagai "application/ogg".
            MediaType.AUDIO -> music.launch(arrayOf("audio/*", "application/ogg"))
        }
    }
}

@Composable
private fun MediaCard(app: AppModel, m: Media, onClick: () -> Unit) = Column(Modifier.width(92.dp).clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick)) {
    Canvas(Modifier.fillMaxWidth().height(66.dp).clip(RoundedCornerShape(4.dp)).background(Citra.Surround)) {
        // Gambarnya memenuhi kartu dan kelebihannya terpotong, jadi video tegak tidak gepeng.
        val k = if (m.width == 0 || m.height == 0) 0f else maxOf(size.width / m.width, size.height / m.height)
        val area = if (k == 0f) size else Size(m.width * k, m.height * k)
        clipRect { translate((size.width - area.width) / 2, (size.height - area.height) / 2) { with(app.renderer) { media(m, area) } } }
    }
    CardLabel(m.name.substringBeforeLast('.'), if (m.duration > 0) shortSeconds(m.duration) else "")
}

@Composable
private fun IconCard(icon: ImageVector, name: String, detail: String, tint: Color = Citra.Bright, onClick: () -> Unit) = Column(Modifier.width(92.dp).clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick)) {
    Box(Modifier.fillMaxWidth().height(66.dp).background(Citra.Control, RoundedCornerShape(4.dp)), Alignment.Center) { Icon(icon, null, Modifier.size(28.dp), tint) }
    CardLabel(name, detail)
}

@Composable
internal fun CardLabel(name: String, detail: String) {
    Text(name, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(detail, style = MaterialTheme.typography.labelSmall, color = Citra.Dim)
}

@Composable
private fun RelinkPanel(app: AppModel, s: EditorState, l: Layer) {
    val lost = s.project.media(l.mediaId) ?: return
    Note("“${lost.name}” is no longer where it was. Choose a replacement file.")
    val pick = mediaPicker(app, s, many = false) { (m) ->
        s.panel = null
        s.runEdit { it.relink(lost.id, m) }
        if (s.message == null) s.message = "Replaced with ${m.name}."
    }
    ChoiceRow { IconCard(Icons.Plus, "From phone", "", Citra.Sun) { pick(lost.type) } }
}
