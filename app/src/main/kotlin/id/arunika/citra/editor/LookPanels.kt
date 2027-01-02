package id.arunika.citra.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import id.arunika.citra.AppModel
import id.arunika.citra.EditorState
import id.arunika.citra.core.*
import id.arunika.citra.ui.*

/** Nama, jenis, dan motion blur awal setiap transisi, dibagi per halaman. */
internal val TRANSITIONS = listOf(
    "Basic" to listOf(
        Triple("None", null, 0f), Triple("Dissolve", TransitionType.CROSSFADE, 0f), Triple("Fade to black", TransitionType.FADE_BLACK, 0f), Triple("Fade to white", TransitionType.FADE_WHITE, 0f),
        Triple("Grain dissolve", TransitionType.GRAIN, 0f), Triple("Blur", TransitionType.BLUR, 0f), Triple("Slide", TransitionType.SLIDE, 0f),
        Triple("Cover", TransitionType.COVER, 0f), Triple("Uncover", TransitionType.UNCOVER, 0f), Triple("Wipe", TransitionType.WIPE, 0f),
    ),
    "Shapes" to listOf(
        Triple("None", null, 0f), Triple("Circle", TransitionType.CIRCLE, 0f), Triple("Diamond", TransitionType.DIAMOND, 0f), Triple("Doors", TransitionType.DOORS, 0f),
        Triple("Blinds", TransitionType.BLINDS, 0f), Triple("Clock", TransitionType.CLOCK, 0f), Triple("Blocks", TransitionType.BLOCKS, 0f),
    ),
    "Motion" to listOf(
        Triple("None", null, 0f), Triple("Zoom in", TransitionType.ZOOM_IN, 0f), Triple("Zoom out", TransitionType.ZOOM_OUT, 0f),
        Triple("Zoom in, motion blur", TransitionType.ZOOM_IN, 0.5f), Triple("Zoom out, motion blur", TransitionType.ZOOM_OUT, 0.5f),
        Triple("Whip pan", TransitionType.WHIP, 0.5f), Triple("Spin", TransitionType.SPIN, 0.5f), Triple("3D flip", TransitionType.FLIP, 0f), Triple("3D cube", TransitionType.CUBE, 0f),
    ),
    "Effect" to listOf(
        Triple("None", null, 0f), Triple("Light leak", TransitionType.LIGHT, 0f), Triple("Glow", TransitionType.GLOW, 0f), Triple("Shake", TransitionType.SHAKE, 0f),
        Triple("Glitch", TransitionType.GLITCH, 0f), Triple("Chromatic", TransitionType.CHROMATIC, 0f), Triple("Retro film", TransitionType.FILM, 0f), Triple("VHS", TransitionType.VHS, 0f),
        Triple("Pixelate", TransitionType.PIXELATE, 0f), Triple("Zoom blur", TransitionType.ZOOM_BLUR, 0f), Triple("Wave", TransitionType.WAVE, 0f),
        Triple("Swirl", TransitionType.SWIRL, 0f), Triple("Kaleidoscope", TransitionType.KALEIDOSCOPE, 0f),
    ),
)

internal val EFFECTS = listOf(
    "Camera" to listOf(EffectType.SHAKE to "Shake", EffectType.PULSE to "Pulse", EffectType.ZOOM_BLUR to "Zoom blur", EffectType.BLUR to "Blur", EffectType.FISHEYE to "Fisheye"),
    "Light" to listOf(EffectType.GLOW to "Glow", EffectType.LIGHT to "Light leak", EffectType.FLASH to "Flash", EffectType.VIGNETTE to "Vignette"),
    "Retro" to listOf(EffectType.FILM to "Retro film", EffectType.VHS to "VHS", EffectType.CRT to "Old TV", EffectType.GRAIN to "Grain"),
    "Digital" to listOf(EffectType.GLITCH to "Glitch", EffectType.CHROMATIC to "Chromatic aberration", EffectType.PIXELATE to "Pixelate"),
    "Distort" to listOf(EffectType.WAVE to "Wave", EffectType.SWIRL to "Swirl", EffectType.MIRROR to "Mirror", EffectType.TILE to "Tile", EffectType.KALEIDOSCOPE to "Kaleidoscope"),
    "Art" to listOf(EffectType.HALFTONE to "Halftone", EffectType.POSTER to "Poster", EffectType.SKETCH to "Sketch", EffectType.NEGATIVE to "Negative"),
)
internal val MOVING = setOf(
    EffectType.SHAKE, EffectType.GLITCH, EffectType.FILM, EffectType.VHS, EffectType.PULSE, EffectType.LIGHT, EffectType.FLASH, EffectType.WAVE, EffectType.CRT,
)

/** Gabungan beberapa efek sekali ketuk. Setelah itu setiap efeknya tetap bisa diatur. */
internal val EFFECT_PRESETS = listOf(
    "Dream" to listOf(Effect(EffectType.GLOW, 0.7f), Effect(EffectType.VIGNETTE, 0.3f)),
    "Old cinema" to listOf(Effect(EffectType.FILM, 0.8f), Effect(EffectType.VIGNETTE, 0.6f)),
    "Camcorder" to listOf(Effect(EffectType.VHS, 0.6f), Effect(EffectType.GRAIN, 0.3f)),
    "Arcade" to listOf(Effect(EffectType.CRT, 0.8f), Effect(EffectType.PIXELATE, 0.1f), Effect(EffectType.CHROMATIC, 0.2f)),
    "Beat drop" to listOf(Effect(EffectType.PULSE, 0.7f), Effect(EffectType.CHROMATIC, 0.4f), Effect(EffectType.FLASH, 0.3f)),
    "Earthquake" to listOf(Effect(EffectType.SHAKE, 1f, 1.5f), Effect(EffectType.ZOOM_BLUR, 0.3f)),
    "Broken signal" to listOf(Effect(EffectType.GLITCH, 0.8f), Effect(EffectType.VHS, 0.5f), Effect(EffectType.CHROMATIC, 0.4f)),
    "Golden hour" to listOf(Effect(EffectType.LIGHT, 0.6f, 0.5f), Effect(EffectType.GLOW, 0.4f)),
    "Comic" to listOf(Effect(EffectType.POSTER, 0.5f), Effect(EffectType.HALFTONE, 0.6f)),
    "Trippy" to listOf(Effect(EffectType.WAVE, 0.4f, 0.6f), Effect(EffectType.CHROMATIC, 0.6f), Effect(EffectType.GLOW, 0.4f)),
    "Nightmare" to listOf(Effect(EffectType.SHAKE, 0.3f, 0.6f), Effect(EffectType.GRAIN, 0.6f), Effect(EffectType.VIGNETTE, 0.9f), Effect(EffectType.CHROMATIC, 0.3f)),
)

private val MOTIONS = listOf(
    MotionType.TYPEWRITER to "Typewriter", MotionType.WORDS to "Word by word", MotionType.LETTERS to "Letter by letter", MotionType.LETTER_POP to "Letter pop", MotionType.LETTER_SPIN to "Letter spin",
    MotionType.SPREAD to "Spread", MotionType.FADE to "Fade", MotionType.SLIDE to "Slide", MotionType.DRIFT to "Drift", MotionType.ZOOM_IN to "Zoom in", MotionType.ZOOM_OUT to "Zoom out",
    MotionType.POP to "Pop", MotionType.SPIN to "Spin", MotionType.ROLL to "Roll", MotionType.FLIP to "3D flip", MotionType.WHIP to "Whip", MotionType.WIPE to "Wipe", MotionType.CIRCLE to "Circle",
    MotionType.BLUR to "Blur", MotionType.GLITCH to "Glitch", MotionType.PIXELATE to "Pixelate",
)

private fun label(x: Enum<*>) = x.name.lowercase().replaceFirstChar(Char::uppercase)

/** Cara klip muncul dan menghilang, masing-masing dengan arah, durasi, dan flow-nya. */
@Composable
internal fun MotionPanel(s: EditorState, l: Layer) {
    var leaving by rememberSaveable(l.id) { mutableStateOf(l.animIn == null && l.animOut != null) }
    val now = if (leaving) l.animOut else l.animIn
    val length = l.duration(s.project.fps)
    val start = s.comp.startOf(l.id, s.project.fps)
    fun Layer.with(m: Motion?) = if (leaving) copy(animOut = m) else copy(animIn = m)
    fun set(m: Motion) {
        s.editSelected { it.with(m) }
        val time = minOf(m.duration, length)
        if (leaving) s.peek((start + length - time - SECOND / 4).coerceAtLeast(start), start + length) else s.peek(start, start + time + SECOND / 4)
    }
    fun live(m: Motion) = s.liveSelected { it.with(m) }
    ChoiceRow {
        PageTab("In", !leaving, icon = if (l.animIn != null) Icons.Check else null) { leaving = false }
        PageTab("Out", leaving, icon = if (l.animOut != null) Icons.Check else null) { leaving = true }
    }
    if (s.comp.transitions.any { (if (leaving) it.leftId else it.rightId) == l.id }) return Note("This side already has a transition. Remove the transition first to animate the clip on its own.")
    ChoiceRow {
        Choice("None", now == null) { s.editSelected { it.with(null) } }
        for ((type, name) in MOTIONS) if (!type.letters || l.text != null) Choice(name, now?.type == type) {
            set(now?.copy(type = type) ?: Motion(type, minOf(if (type.letters) SECOND else SECOND / 2, length)))
        }
    }
    if (now == null) return Note(if (leaving) "How this ${typeName(l.type).lowercase()} disappears at its end." else "How this ${typeName(l.type).lowercase()} appears at its start.")
    if (now.type.aims) ChoiceRow { for (d in Direction.entries) Choice(label(d), now.direction == d) { set(now.copy(direction = d)) } }
    val max = (length.toFloat() / SECOND).coerceIn(0.2f, 10f)
    NumberRow("Duration", now.duration.toFloat() / SECOND, 0.1f..max, " s", 1, onChange = { v -> live(now.copy(duration = seconds(v.toDouble()))) }, onDone = { s.done() })
    val time = minOf(now.duration, length).coerceAtLeast(1)
    Flow(
        now.flow(leaving), emptyList(), (if (leaving) s.local - length + time else s.local).toFloat() / time,
        onPick = { c -> set(now.copy(curve = c)) }, onChange = { c -> live(now.copy(curve = c)) }, onDone = { s.done() },
    )
}

/** Kemiringan siap pakai: atas-bawah, lalu kiri-kanan. */
private val TILTS = listOf("Flat" to (0f to 0f), "Left wall" to (0f to 50f), "Right wall" to (0f to -50f), "Floor" to (60f to 0f), "Ceiling" to (-60f to 0f), "Poster" to (20f to -30f))

@Composable
internal fun TiltPanel(s: EditorState, l: Layer) {
    val t = s.keyTime(PropGroup.TILT)
    val free = s.canEdit(PropGroup.TILT)
    ChoiceRow {
        for ((name, way) in TILTS) Choice(name, l.valueAt(Prop.TILT_X, t) == way.first && l.valueAt(Prop.TILT_Y, t) == way.second, enabled = free) {
            s.editSelected { it.setValue(Prop.TILT_X, t, way.first).setValue(Prop.TILT_Y, t, way.second) }
        }
    }
    PropRow(s, l, Prop.TILT_X, group = PropGroup.TILT)
    PropRow(s, l, Prop.TILT_Y)
    Note("For free perspective, drag the four corners in the preview.")
    if (l.corners.any { it != 0f }) ChoiceRow { Act("Reset corners") { s.editSelected { it.copy(corners = emptyList()) } } }
}

/** Kartu kecil bergambar, dengan bingkai terang untuk yang sedang dipakai. */
@Composable
private fun PictureCard(name: String, on: Boolean, onClick: () -> Unit, draw: DrawScope.() -> Unit) = Column(
    Modifier.width(92.dp).clip(RoundedCornerShape(6.dp)).clickable(role = Role.RadioButton, onClick = onClick).semantics { selected = on },
) {
    val shape = RoundedCornerShape(4.dp)
    Canvas(Modifier.fillMaxWidth().height(66.dp).clip(shape).background(Citra.Surround).then(if (on) Modifier.border(2.dp, Citra.Bright, shape) else Modifier), draw)
    CardLabel(name, "")
}

@Composable
internal fun FilterPanel(app: AppModel, s: EditorState, l: Layer) {
    val a = l.adjustment
    // Layer yang tidak punya gambar sendiri dicontohkan dengan video atau foto pertama di proyek.
    val sample = s.project.media(l.mediaId) ?: s.project.media.find { it.type != MediaType.AUDIO }
    ChoiceRow {
        for (f in listOf(null) + Filter.entries) PictureCard(f?.let(::label) ?: "None", a.filter == f, { s.editSelected { it.copy(adjustment = it.adjustment.copy(filter = f)) } }) { with(app.renderer) { filtered(sample, f) } }
    }
    if (a.filter == null) return Note(if (l.type == LayerType.ADJUSTMENT) "Changes everything below this layer." else "Tap a filter to use it on this clip.")
    NumberRow("Strength", a.filterAmount * 100, 0f..100f, "%", onChange = { v -> s.liveSelected { it.copy(adjustment = it.adjustment.copy(filterAmount = v / 100)) } }, onDone = { s.done() })
    ChoiceRow {
        Act("Apply to all") {
            s.run { p -> p.edit(s.compId) { c -> c.mapLayers { if (it.isPicture && !it.locked) it.copy(adjustment = it.adjustment.copy(filter = a.filter, filterAmount = a.filterAmount)) else it } } }
            s.message = "Filter copied to every video and image clip in this timeline."
        }
    }
}

private val Layer.isPicture: Boolean get() = type == LayerType.VIDEO || type == LayerType.IMAGE

@Composable
internal fun HdPanel(s: EditorState, l: Layer) {
    val now = l.effects.find { it.type == EffectType.HD }?.amount
    fun Layer.hd(v: Float?) = withEffect(EffectType.HD, v?.let { Effect(EffectType.HD, it) })
    ChoiceRow {
        for ((name, v) in listOf("Off" to null, "Soft" to 0.35f, "Medium" to 0.65f, "Strong" to 1f)) Choice(name, now == v) { s.editSelected { it.hd(v) } }
    }
    if (now != null) NumberRow("Strength", now * 100, 1f..100f, "%", onChange = { v -> s.liveSelected { it.hd(v / 100) } }, onDone = { s.done() })
    Note("Cleans up noise, sharpens edges, and adds a little contrast. It can't bring back detail the video never had.")
    if (now != null) ChoiceRow {
        Act("Apply to all") {
            s.run { p -> p.edit(s.compId) { c -> c.mapLayers { if (it.isPicture && !it.locked) it.hd(now) else it } } }
            s.message = "Auto HD copied to every video and image clip in this timeline."
        }
    }
}

/** Gaya tulisan lengkap dengan animasinya. Isi teks, perataan, dan ukurannya tetap milik pengguna. */
private class TextPreset(val style: TextStyle, val animIn: Motion, val animOut: Motion? = Motion(MotionType.FADE))

private const val WHITE = 0xFFFFFFFF
private const val BLACK = 0xFF000000
private val TEXT_PRESETS = listOf(
    TextPreset(TextStyle("Clean", bold = true, shadow = 0.25f), Motion(MotionType.DRIFT)),
    TextPreset(TextStyle("Subtitle", background = 0xB3000000), Motion(MotionType.FADE, SECOND / 4), Motion(MotionType.FADE, SECOND / 4)),
    TextPreset(TextStyle("Highlight", color = BLACK, bold = true, background = 0xFFFFD60A), Motion(MotionType.POP)),
    TextPreset(TextStyle("News", font = "ramping", bold = true, background = 0xFFD32F2F), Motion(MotionType.WIPE, direction = Direction.RIGHT), Motion(MotionType.WIPE, direction = Direction.RIGHT)),
    TextPreset(TextStyle("Bold", font = "tebal", strokeWidth = 0.005f), Motion(MotionType.LETTER_POP, SECOND)),
    TextPreset(TextStyle("Comic", font = "santai", color = 0xFFFFE14D, strokeWidth = 0.006f, bold = true), Motion(MotionType.LETTER_SPIN, SECOND), Motion(MotionType.SPIN)),
    TextPreset(TextStyle("Neon", color = 0xFFFFE3FA, bold = true, shadow = 0.7f, shadowShift = 0f, shadowColor = 0xFFFF2BD6), Motion(MotionType.GLITCH), Motion(MotionType.GLITCH)),
    TextPreset(TextStyle("Ice", color = 0xFFE6FBFF, bold = true, shadow = 0.7f, shadowShift = 0f, shadowColor = 0xFF1FB6FF), Motion(MotionType.BLUR), Motion(MotionType.BLUR)),
    TextPreset(TextStyle("Retro", font = "tebal", color = 0xFFFFB627, strokeWidth = 0.005f, strokeColor = 0xFF7A1E3A, shadow = 0.05f, shadowShift = 0.9f, shadowColor = 0xFF7A1E3A), Motion(MotionType.ROLL, SECOND, direction = Direction.RIGHT)),
    TextPreset(TextStyle("Cinema", font = "ramping", spacing = 0.35f), Motion(MotionType.SPREAD, 2 * SECOND), Motion(MotionType.FADE, SECOND)),
    TextPreset(TextStyle("Elegant", font = "serif", color = 0xFFF5E9D0, italic = true, shadow = 0.2f), Motion(MotionType.WORDS, 3 * SECOND / 2), Motion(MotionType.FADE, SECOND)),
    TextPreset(TextStyle("Script", font = "sambung", color = 0xFFFFD3E0, shadow = 0.3f), Motion(MotionType.WIPE, SECOND, direction = Direction.RIGHT)),
    TextPreset(TextStyle("Code", font = "mesin", color = 0xFF7CFF9B, background = 0xE6101510), Motion(MotionType.TYPEWRITER, 3 * SECOND / 2), Motion(MotionType.TYPEWRITER)),
    TextPreset(TextStyle("Lyrics", bold = true, shadow = 0.4f, shadowShift = 0.15f), Motion(MotionType.LETTERS, SECOND), Motion(MotionType.DRIFT)),
)

@Composable
internal fun TextPresets(app: AppModel, s: EditorState, l: Layer) {
    val now = l.text ?: return
    // Garis tepi dihitung dari tinggi kanvas, jadi tebalnya disesuaikan dengan ukuran tulisan yang sekarang.
    fun TextPreset.on(t: TextStyle) = style.copy(text = t.text, size = t.size, align = t.align, strokeWidth = style.strokeWidth * t.size / style.size)
    ChoiceRow {
        for (p in TEXT_PRESETS) PictureCard(p.style.text, p.on(now) == now && l.animIn == p.animIn && l.animOut == p.animOut, {
            s.editSelected { it.copy(text = p.on(it.text!!), animIn = p.animIn, animOut = p.animOut) }
            val start = s.comp.startOf(l.id, s.project.fps)
            s.peek(start, start + minOf(p.animIn.duration + SECOND / 2, l.duration(s.project.fps)))
        }) { with(app.renderer) { sample(p.style) } }
    }
    Note("Changes the style and the animation. Adjust them in Style, and in Animation in the toolbar.")
}
