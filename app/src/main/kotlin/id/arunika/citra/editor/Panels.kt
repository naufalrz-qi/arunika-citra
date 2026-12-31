package id.arunika.citra.editor

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.arunika.citra.AppModel
import id.arunika.citra.EditorState
import id.arunika.citra.Panel
import id.arunika.citra.SAMPLE_IMAGES
import id.arunika.citra.SAMPLE_MUSIC
import id.arunika.citra.SAMPLE_VIDEOS
import id.arunika.citra.core.*
import id.arunika.citra.fitted
import id.arunika.citra.keyGroups
import id.arunika.citra.layerFrom
import id.arunika.citra.render.BUILT_IN_FONTS
import id.arunika.citra.shapeLayer
import id.arunika.citra.ui.*
import id.arunika.citra.withMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PanelHost(app: AppModel, s: EditorState, panel: Panel) = Column(Modifier.fillMaxWidth().background(Citra.Raised).height(if (panel == Panel.KEYFRAME) 306.dp else 252.dp)) {
    val l = s.selected
    Row(Modifier.fillMaxWidth().height(46.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title(panel), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (panel == Panel.COLOR && l != null) KeyToggle(s, l, PropGroup.ADJUSTMENT)
        IconAction(Icons.Check, "Tutup panel") { s.panel = null }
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
                    if (l.locked) Note("Layer ini terkunci. Buka kuncinya di daftar layer untuk mengubahnya.", color = Citra.Alert)
                    val animates = panel == Panel.KEYFRAME || l.keyframes.isNotEmpty() && (panel == Panel.TRANSFORM || panel == Panel.COLOR || panel == Panel.AUDIO)
                    if (animates && !s.playheadOnSelected) Note("Playhead di luar layer ini. Geser ke dalamnya untuk mengatur keyframe.", color = Citra.Alert)
                    when (panel) {
                        Panel.SPEED -> SpeedPanel(s, l)
                        Panel.TRANSITION -> TransitionPanel(s, l)
                        Panel.AUDIO -> AudioPanel(s, l)
                        Panel.TEXT -> TextPanel(app, s, l)
                        Panel.SHAPE -> ShapePanel(s, l)
                        Panel.TRANSFORM -> TransformPanel(s, l)
                        Panel.KEYFRAME -> KeyframePanel(s, l)
                        Panel.COLOR -> ColorPanel(s, l)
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
    Panel.IMPORT -> "Impor"
    Panel.SHAPES -> "Tambah shape"
    Panel.SPEED -> "Kecepatan"
    Panel.TRANSITION -> "Transisi ke klip berikutnya"
    Panel.AUDIO -> "Suara"
    Panel.TEXT -> "Teks"
    Panel.SHAPE -> "Gaya shape"
    Panel.TRANSFORM -> "Ukuran dan posisi"
    Panel.KEYFRAME -> "Keyframe"
    Panel.COLOR -> "Warna"
    Panel.MASK -> "Mask"
    Panel.CHROMA -> "Chroma key"
    Panel.LAYERS -> "Daftar layer"
    Panel.MARKER -> "Marker"
    Panel.RELINK -> "Pilih file pengganti"
}

/** Menambah atau menghapus keyframe di playhead. Kuning penuh berarti ada keyframe tepat di titik ini. */
@Composable
fun KeyToggle(s: EditorState, l: Layer, group: PropGroup) {
    val at = l.keyAt(group, s.local, s.project.fps).takeIf { s.playheadOnSelected }
    val on = at != null
    val label = if (on) "Hapus keyframe ${groupName(group)}" else "Tambah keyframe ${groupName(group)}"
    IconAction(if (on) Icons.KeyframeOn else Icons.Keyframe, label, Modifier.size(40.dp), enabled = s.playheadOnSelected && !l.locked, tint = if (on || l.isAnimated(group)) Citra.Sun else Citra.Dim) {
        val t = s.local
        s.editSelected { if (at != null) it.removeKey(group, at) else it.addKey(group, t) }
    }
}

fun groupName(g: PropGroup) = when (g) {
    PropGroup.POSITION -> "Posisi"
    PropGroup.SIZE -> "Ukuran"
    PropGroup.ROTATION -> "Rotasi"
    PropGroup.OPACITY -> "Opacity"
    PropGroup.VOLUME -> "Volume"
    PropGroup.ADJUSTMENT -> "Warna"
}

/** Baris angka untuk satu properti. Nilai yang ditampilkan adalah nilai di playhead. */
@Composable
private fun PropRow(
    s: EditorState, l: Layer, label: String, prop: Prop, range: ClosedFloatingPointRange<Float>, unit: String = "", factor: Float = 100f,
    group: PropGroup? = null, typeRange: ClosedFloatingPointRange<Float> = range,
) {
    val t = s.keyTime(prop.group)
    NumberRow(
        label, l.valueAt(prop, t) * factor, range, unit, typeRange = typeRange,
        trailing = { if (group != null) KeyToggle(s, l, group) else Box(Modifier.size(40.dp)) },
        onChange = { v -> s.liveSelected { it.setValue(prop, t, v / factor) } }, onDone = { s.done() }, enabled = s.canEdit(prop.group),
    )
}

@Composable
private fun TransformPanel(s: EditorState, l: Layer) {
    if (l.type != LayerType.ADJUSTMENT) {
        ChoiceRow {
            Choice("Tengahkan", false, enabled = s.canEdit(PropGroup.POSITION)) { val t = s.keyTime(PropGroup.POSITION); s.editSelected { it.setValue(Prop.X, t, 0.5f).setValue(Prop.Y, t, 0.5f) } }
            val m = s.project.media(l.mediaId)
            val fits = when { m != null -> s.project.fitted(m) to s.project.fitted(m, fill = true); l.type == LayerType.COMPOSITION -> (1f to 1f) to (1f to 1f); else -> null }
            fun size(v: Pair<Float, Float>) { val t = s.keyTime(PropGroup.SIZE); s.editSelected { it.setValue(Prop.WIDTH, t, v.first).setValue(Prop.HEIGHT, t, v.second).setValue(Prop.SCALE, t, 1f) } }
            if (fits != null) { Choice("Muat utuh", false, enabled = s.canEdit(PropGroup.SIZE)) { size(fits.first) }; Choice("Penuhi kanvas", false, enabled = s.canEdit(PropGroup.SIZE)) { size(fits.second) } }
            Choice("Luruskan", false, enabled = s.canEdit(PropGroup.ROTATION)) { val t = s.keyTime(PropGroup.ROTATION); s.editSelected { it.setValue(Prop.ROTATION, t, 0f) } }
        }
        PropRow(s, l, "Skala", Prop.SCALE, 5f..300f, "%", group = PropGroup.SIZE, typeRange = 0f..1000f)
        PropRow(s, l, "Posisi X", Prop.X, 0f..100f, "%", group = PropGroup.POSITION, typeRange = -400f..500f)
        PropRow(s, l, "Posisi Y", Prop.Y, 0f..100f, "%", typeRange = -400f..500f)
        PropRow(s, l, "Rotasi", Prop.ROTATION, -180f..180f, "°", 1f, PropGroup.ROTATION, -3600f..3600f)
    }
    PropRow(s, l, "Opacity", Prop.OPACITY, 0f..100f, "%", group = PropGroup.OPACITY)
    if (l.type != LayerType.ADJUSTMENT) PropRow(s, l, "Lebar", Prop.WIDTH, 1f..200f, "%", typeRange = 1f..800f)
    if (l.type != LayerType.ADJUSTMENT && l.type != LayerType.TEXT && l.type != LayerType.LINE) PropRow(s, l, "Tinggi", Prop.HEIGHT, 1f..200f, "%", typeRange = 1f..800f)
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
    ChoiceRow { for (g in groups) Choice(groupName(g), g == group, icon = if (l.isAnimated(g)) Icons.KeyframeOn else null) { s.keyGroup = g } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        val before = times.lastOrNull { it < local }
        val after = times.firstOrNull { it > local }
        IconAction(Icons.Prev, "Keyframe sebelumnya", enabled = before != null) { s.seek(start + before!!) }
        Choice(if (on) "Hapus keyframe" else "Tambah keyframe", false, Modifier.weight(1f), if (on) Icons.KeyframeOn else Icons.Keyframe, enabled = !l.locked && s.playheadOnSelected) {
            s.editSelected { if (at != null) it.removeKey(group, at) else it.addKey(group, local) }
        }
        IconAction(Icons.Next, "Keyframe berikutnya", enabled = after != null) { s.seek(start + after!!) }
    }
    val from = all.lastOrNull { it <= (at ?: local) }
    val to = all.firstOrNull { it > (at ?: local) }
    if (from == null || to == null) {
        if (!s.playheadOnSelected) return
        Note(
            when {
                times.isEmpty() -> "Tambah keyframe di sini, geser playhead, lalu ubah nilainya. Gerakan di antaranya dibuat otomatis."
                times.size == 1 -> "Baru satu keyframe. Geser playhead, lalu tambah satu lagi untuk membuat gerakan."
                else -> "Geser playhead ke antara dua keyframe untuk mengatur kurvanya."
            },
        )
        return
    }
    val curve = l.keyframes.first { it.prop in group.props && it.time == from }.curve
    ChoiceRow {
        for ((name, c) in listOf("Lurus" to Curve.Linear, "Ease in" to Curve.EaseIn, "Ease out" to Curve.EaseOut, "Ease in-out" to Curve.EaseInOut, "Tahan" to Curve.Hold)) {
            Choice(name, curve == c) { s.editSelected { it.setCurve(group, from, c) } }
        }
    }
    CurveEditor(
        curve, (local - from).toFloat() / (to - from), Modifier.fillMaxWidth().height(118.dp).padding(horizontal = 16.dp),
        onChange = { c -> s.liveSelected { it.setCurve(group, from, c) } }, onDone = { s.done() },
    )
}

@Composable
private fun SpeedPanel(s: EditorState, l: Layer) {
    fun set(v: Int) = s.run { it.setSpeed(s.compId, l.id, v) }
    ChoiceRow { for (v in listOf(25, 50, 100, 150, 200, 400)) Choice("${v / 100f}x".replace(".0x", "x").replace('.', ','), l.speedPercent == v) { set(v) } }
    NumberRow("Kecepatan", l.speedPercent.toFloat(), 25f..400f, "%", onChange = { v -> s.live { it.setSpeed(s.compId, l.id, v.toInt()) } }, onDone = { s.done() })
    Note("Durasi menjadi ${shortSeconds(l.duration(s.project.fps))}. Nada suara ikut berubah.")
}

@Composable
private fun TransitionPanel(s: EditorState, l: Layer) {
    val i = s.comp.mainTrack.indexOfFirst { it.id == l.id }
    val right = s.comp.mainTrack.getOrNull(i + 1)
    if (right == null) return Note("Ini klip terakhir, jadi tidak ada klip berikutnya untuk disambung.")
    val now = s.comp.transitions.find { it.leftId == l.id }
    val max = s.project.maxTransition(l, right)
    val normal = minOf(SECOND / 2, max)
    ChoiceRow {
        for ((name, t) in listOf("Tanpa" to null, "Crossfade" to TransitionType.CROSSFADE, "Fade hitam" to TransitionType.FADE_BLACK, "Geser" to TransitionType.SLIDE)) {
            Choice(name, now?.type == t) { s.run { it.setTransition(s.compId, l.id, t, now?.duration ?: normal) } }
        }
    }
    if (now != null) NumberRow(
        "Durasi", now.duration.toFloat() / SECOND, 0.1f..(max.toFloat() / SECOND).coerceAtLeast(0.2f), " dtk", 1,
        onChange = { v -> s.live { it.setTransition(s.compId, l.id, now.type, seconds(v.toDouble())) } }, onDone = { s.done() },
    )
    Note("Paling panjang ${shortSeconds(max)}, setengah dari klip yang lebih pendek. Durasi proyek tidak berubah.")
}

@Composable
private fun AudioPanel(s: EditorState, l: Layer) {
    if (s.project.media(l.mediaId)?.hasAudio == false) return Note("Klip ini tidak punya suara.")
    PropRow(s, l, "Volume", Prop.VOLUME, 0f..200f, "%", group = PropGroup.VOLUME)
    val max = (l.duration(s.project.fps).toFloat() / SECOND / 2).coerceIn(0.2f, 10f)
    fun ticks(v: Float) = roundToFrame(seconds(v.toDouble()), s.project.fps)
    NumberRow("Fade in", l.fadeIn.toFloat() / SECOND, 0f..max, " dtk", 1, trailing = { Box(Modifier.size(40.dp)) }, onChange = { v -> s.liveSelected { it.copy(fadeIn = ticks(v)) } }, onDone = { s.done() })
    NumberRow("Fade out", l.fadeOut.toFloat() / SECOND, 0f..max, " dtk", 1, trailing = { Box(Modifier.size(40.dp)) }, onChange = { v -> s.liveSelected { it.copy(fadeOut = ticks(v)) } }, onDone = { s.done() })
    Note("Prototype ini belum memutar suara. Perubahannya terlihat di gelombang pada timeline.")
}

@Composable
private fun TextPanel(app: AppModel, s: EditorState, l: Layer) {
    val t = l.text ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var writing by remember(l.id) { mutableStateOf(t.text == "Teks baru") }
    fun edit(f: (TextStyle) -> TextStyle) = s.editSelected { it.copy(text = f(it.text!!)) }
    fun live(f: (TextStyle) -> TextStyle) = s.liveSelected { it.copy(text = f(it.text!!)) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            try {
                val font = withContext(Dispatchers.IO) { app.assets.readFont(context, uri) }
                s.run { p -> p.copy(fonts = p.fonts + font).change(s.compId, l.id) { it.copy(text = it.text!!.copy(font = font.id)) } }
            } catch (e: EditRejected) { s.message = e.reason }
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(6.dp)).background(Citra.Control)
            .clickable(role = Role.Button, onClickLabel = "Ubah isi teks") { writing = true }.padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(t.text, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("Ubah isi", style = MaterialTheme.typography.labelLarge, color = Citra.Sun)
    }
    ChoiceRow(Modifier.padding(top = 4.dp)) {
        for (f in BUILT_IN_FONTS) FontChoice(app, f.id, f.label, t.font == f.id) { edit { it.copy(font = f.id) } }
        for (f in s.project.fonts) FontChoice(app, f.id, f.name, t.font == f.id) { edit { it.copy(font = f.id) } }
        Choice("Font sendiri", false, icon = Icons.Plus) { picker.launch(arrayOf("*/*")) }
    }
    NumberRow("Ukuran", t.size * 1000, 10f..300f, trailing = {}, onChange = { v -> live { it.copy(size = v / 1000) } }, onDone = { s.done() })
    Swatches(t.color) { c -> edit { it.copy(color = c!!) } }
    ChoiceRow(Modifier.padding(top = 4.dp)) {
        for ((a, name, icon) in listOf(Triple(TextAlign.LEFT, "Kiri", Icons.AlignLeft), Triple(TextAlign.CENTER, "Tengah", Icons.AlignCenter), Triple(TextAlign.RIGHT, "Kanan", Icons.AlignRight))) {
            Choice(name, t.align == a, icon = icon) { edit { it.copy(align = a) } }
        }
    }
    NumberRow("Garis tepi", t.strokeWidth * 1000, 0f..20f, trailing = {}, onChange = { v -> live { it.copy(strokeWidth = v / 1000) } }, onDone = { s.done() })
    if (t.strokeWidth > 0) Swatches(t.strokeColor) { c -> edit { it.copy(strokeColor = c!!) } }
    if (writing) AskDialog("Isi teks", if (t.text == "Teks baru") "" else t.text, "Simpan", singleLine = false, onDismiss = { writing = false }) { v ->
        s.editSelected { it.copy(name = v.trim().lineSequence().first().take(24), text = it.text!!.copy(text = v.trim())) }; writing = false
    }
}

@Composable
private fun FontChoice(app: AppModel, id: String, label: String, on: Boolean, onClick: () -> Unit) = Box(
    Modifier.clip(RoundedCornerShape(6.dp)).background(if (on) Citra.Bright else Citra.Control).clickable(role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
) { Text(label, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily(app.assets.typeface(id)), color = if (on) Citra.OnColor else Citra.Bright, maxLines = 1) }

private val KINDS = listOf(Triple(ShapeKind.RECT, "Persegi", Icons.Rect), Triple(ShapeKind.ELLIPSE, "Elips", Icons.Ellipse), Triple(ShapeKind.TRIANGLE, "Segitiga", Icons.Triangle))

@Composable
private fun ShapesPanel(s: EditorState) = Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 12.dp), Arrangement.SpaceEvenly) {
    for ((kind, name, icon) in KINDS + Triple(ShapeKind.LINE, "Garis", Icons.Line)) Tool(icon, name) { s.add(s.project.shapeLayer(kind, s.now), main = false, openPanel = Panel.SHAPE) }
}

@Composable
private fun ShapePanel(s: EditorState, l: Layer) {
    val g = l.shape ?: return
    val line = g.kind == ShapeKind.LINE
    fun edit(f: (ShapeStyle) -> ShapeStyle) = s.editSelected { it.copy(shape = f(it.shape!!)) }
    if (!line) {
        ChoiceRow { for ((kind, name, icon) in KINDS) Choice(name, g.kind == kind, icon = icon) { s.editSelected { it.copy(name = name, shape = g.copy(kind = kind)) } } }
        Note("Warna isi"); Swatches(g.fill, allowNone = true) { c -> edit { it.copy(fill = c) } }
    }
    NumberRow(if (line) "Tebal" else "Garis tepi", g.strokeWidth * 1000, (if (line) 1f else 0f)..80f, trailing = {}, onChange = { v -> s.liveSelected { it.copy(shape = it.shape!!.copy(strokeWidth = v / 1000)) } }, onDone = { s.done() })
    if (line || g.strokeWidth > 0) Swatches(g.strokeColor) { c -> edit { it.copy(strokeColor = c!!) } }
}

@Composable
private fun ColorPanel(s: EditorState, l: Layer) {
    PropRow(s, l, "Brightness", Prop.BRIGHTNESS, -100f..100f, factor = 1f)
    PropRow(s, l, "Contrast", Prop.CONTRAST, -100f..100f, factor = 1f)
    PropRow(s, l, "Saturation", Prop.SATURATION, -100f..100f, factor = 1f)
    PropRow(s, l, "Temperature", Prop.TEMPERATURE, -100f..100f, factor = 1f)
    ChoiceRow {
        // Kalau klip sumber punya keyframe, yang disalin adalah nilai di playhead.
        val value = l.adjustmentAt(s.local)
        Choice("Terapkan ke semua", false) { s.run { it.applyAdjustmentToAll(s.compId, value, l.id) }; s.message = "Warna disalin ke semua klip video dan gambar di timeline ini." }
        Choice("Salin", false, icon = Icons.Copy) { s.clipboard = value; s.message = "Warna disalin. Pilih klip lain, lalu ketuk Tempel." }
        Choice("Tempel", false, icon = Icons.Paste, enabled = s.clipboard != null) { s.clipboard?.let { c -> s.editSelected { it.withAdjustment(c) } } }
        Choice("Reset", false) { s.editSelected { it.withAdjustment(Adjustment()) } }
    }
}

@Composable
private fun MaskPanel(s: EditorState, l: Layer) {
    val m = l.mask
    // Layer yang sudah memakai layer ini sebagai mask tidak ditawarkan, supaya tidak saling menunjuk.
    val sources = s.comp.layers.filter { it.id != l.id && it.isVisual && it.type != LayerType.ADJUSTMENT && it.mask?.sourceLayerId != l.id }.sortedByDescending { it.type == LayerType.TEXT }
    fun live(f: (Mask) -> Mask) = s.liveSelected { it.copy(mask = it.mask?.let(f)) }
    ChoiceRow {
        Choice("Tanpa", m == null) { s.editSelected { it.copy(mask = null) } }
        for ((shape, name) in listOf(MaskShape.RECT to "Persegi", MaskShape.ELLIPSE to "Elips", MaskShape.SPLIT to "Garis pembagi")) {
            Choice(name, m?.shape == shape) { s.editSelected { it.copy(mask = (it.mask ?: Mask(shape)).copy(shape = shape, sourceLayerId = null)) } }
        }
        Choice("Teks atau layer", m?.shape == MaskShape.LAYER, enabled = sources.isNotEmpty()) {
            s.editSelected { it.copy(mask = Mask(MaskShape.LAYER, sources.first().id, inverted = it.mask?.inverted ?: false)) }
        }
    }
    if (m == null) return Note(if (sources.isEmpty()) "Tambah teks atau shape dulu kalau mau memakainya sebagai mask." else "Mask menentukan bagian layer yang terlihat.")
    ChoiceRow(Modifier.padding(top = 4.dp)) {
        Choice("Balik area", m.inverted) { s.editSelected { it.copy(mask = m.copy(inverted = !m.inverted)) } }
        if (m.shape == MaskShape.LAYER) for (x in sources) Choice(x.name, m.sourceLayerId == x.id) { s.editSelected { it.copy(mask = m.copy(sourceLayerId = x.id)) } }
    }
    if (m.shape == MaskShape.LAYER) return Note("Layer sumber tidak ditampilkan sendiri. Pilih layernya di timeline untuk menggeser bentuk mask.")
    @Composable
    fun row(name: String, v: Float, range: ClosedFloatingPointRange<Float>, unit: String = "%", k: Float = 100f, f: (Mask, Float) -> Mask) =
        NumberRow(name, v * k, range, unit, trailing = {}, onChange = { x -> live { f(it, x / k) } }, onDone = { s.done() })
    row("Tepi halus", m.feather, 0f..100f) { a, v -> a.copy(feather = v) }
    row("Posisi X", m.x, 0f..100f) { a, v -> a.copy(x = v) }
    row("Posisi Y", m.y, 0f..100f) { a, v -> a.copy(y = v) }
    if (m.shape != MaskShape.SPLIT) {
        row("Lebar", m.width, 1f..150f) { a, v -> a.copy(width = v) }
        row("Tinggi", m.height, 1f..150f) { a, v -> a.copy(height = v) }
    }
    row("Putar", m.rotation, -180f..180f, "°", 1f) { a, v -> a.copy(rotation = v) }
}

@Composable
private fun ChromaPanel(s: EditorState, l: Layer) {
    val k = l.chromaKey
    ChoiceRow {
        Choice("Mati", k == null) { s.editSelected { it.copy(chromaKey = null) } }
        for ((name, c) in listOf("Hijau" to 0xFF00B140, "Biru" to 0xFF1C4ED8)) Choice(name, k?.color == c) { s.editSelected { it.copy(chromaKey = (it.chromaKey ?: ChromaKey()).copy(color = c)) } }
    }
    if (k != null) {
        NumberRow("Toleransi", k.tolerance * 100, 0f..100f, "%", trailing = {}, onChange = { v -> s.liveSelected { it.copy(chromaKey = it.chromaKey?.copy(tolerance = v / 100)) } }, onDone = { s.done() })
        NumberRow("Tepi halus", k.softness * 100, 0f..100f, "%", trailing = {}, onChange = { v -> s.liveSelected { it.copy(chromaKey = it.chromaKey?.copy(softness = v / 100)) } }, onDone = { s.done() })
    }
    Note("Masih simulasi. Efeknya hanya terlihat di klip contoh Layar hijau, dan yang asli menunggu mesin video.")
}

@Composable
private fun LayersPanel(s: EditorState) {
    val c = s.comp
    fun toggle(id: String, f: (Layer) -> Layer) = s.run { p -> p.edit(s.compId) { k -> k.mapLayers { if (it.id == id) f(it) else it } } }
    @Composable
    fun row(l: Layer, index: Int?) = Row(
        Modifier.fillMaxWidth().clickable { s.select(l.id) }.background(if (l.id in s.selection) Citra.Control else Citra.Raised).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(5.dp).height(26.dp).background(Citra.of(l.type), RoundedCornerShape(2.dp)))
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(l.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (index == null) "${typeName(l.type)} di track utama" else typeName(l.type), style = MaterialTheme.typography.labelSmall, color = Citra.Dim)
        }
        if (index != null) {
            IconAction(Icons.Up, "Naikkan ${l.name}", enabled = index < c.layers.lastIndex) { s.run { it.restack(s.compId, l.id, index + 1) } }
            IconAction(Icons.Down, "Turunkan ${l.name}", enabled = index > 0) { s.run { it.restack(s.compId, l.id, index - 1) } }
        }
        IconAction(if (l.hidden) Icons.EyeOff else Icons.Eye, if (l.hidden) "Tampilkan ${l.name}" else "Sembunyikan ${l.name}", tint = if (l.hidden) Citra.Sun else Citra.Bright) { toggle(l.id) { it.copy(hidden = !it.hidden) } }
        IconAction(if (l.locked) Icons.Lock else Icons.Unlock, if (l.locked) "Buka kunci ${l.name}" else "Kunci ${l.name}", tint = if (l.locked) Citra.Sun else Citra.Bright) { toggle(l.id) { it.copy(locked = !it.locked) } }
    }
    for (i in c.layers.indices.reversed()) key(c.layers[i].id) { row(c.layers[i], i) }
    for (l in c.mainTrack) key(l.id) { row(l, null) }
    if (c.all.isEmpty()) Note("Belum ada layer. Tambah lewat Impor, Teks, atau Shape.")
}

@Composable
private fun MarkerPanel(s: EditorState) {
    val m = s.comp.markers.find { it.id == s.markerId } ?: return
    var naming by remember(m.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(m.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(timecode(m.time, s.project.fps), style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
        }
        Choice("Ganti nama", false) { naming = true }
    }
    Gap(4); Swatches(m.color) { c -> s.run { it.putMarker(s.compId, m.copy(color = c!!)) } }; Gap(4)
    ChoiceRow {
        Choice("Pindah ke playhead", false, enabled = m.time != s.now) { s.run { it.putMarker(s.compId, m.copy(time = s.now)) } }
        Choice("Hapus marker", false, icon = Icons.Trash) { s.run { it.removeMarker(s.compId, m.id) }; s.panel = null }
    }
    if (naming) AskDialog("Nama marker", m.name, "Simpan", onDismiss = { naming = false }) { v -> s.run { it.putMarker(s.compId, m.copy(name = v.trim())) }; naming = false }
}

@Composable
private fun ImportPanel(app: AppModel, s: EditorState) {
    var tab by remember { mutableIntStateOf(0) }
    var main by remember { mutableStateOf(true) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun add(m: Media) {
        val known = s.project.media(m.id) ?: m
        s.add(s.project.withMedia(known).layerFrom(known, s.now), main && m.type != MediaType.AUDIO, known)
        // Proxy hanya untuk video yang lebih besar dari 720p.
        if (m.type == MediaType.VIDEO && minOf(m.width, m.height) > 720 && m.id !in s.proxies) s.proxies[m.id] = 0f
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) scope.launch {
            try {
                val (m, bitmap) = withContext(Dispatchers.IO) { app.assets.readImage(context.contentResolver, uri) }
                app.assets.bitmaps[m.id] = bitmap; add(m)
            } catch (e: EditRejected) { s.message = e.reason }
        }
    }
    ChoiceRow { for ((i, name) in listOf("Video", "Gambar", "Musik", "Composition").withIndex()) Choice(name, tab == i) { tab = i } }
    if (tab < 2) Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Text("Masukkan ke", Modifier.padding(end = 4.dp), style = MaterialTheme.typography.labelLarge, color = Citra.Dim)
        Choice("Track utama", main) { main = true }; Choice("Layer", !main) { main = false }
    }
    when (tab) {
        0 -> ChoiceRow { for (m in SAMPLE_VIDEOS) MediaCard(app, m, shortSeconds(m.duration)) { add(m) } }
        1 -> ChoiceRow {
            IconCard(Icons.Plus, "Pilih dari HP", "") { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            for (m in SAMPLE_IMAGES + s.project.media.filter { it.type == MediaType.IMAGE && SAMPLE_IMAGES.none { x -> x.id == it.id } }) MediaCard(app, m, "") { add(m) }
        }
        2 -> ChoiceRow { for (m in SAMPLE_MUSIC) IconCard(Icons.Music, m.name.substringBeforeLast('.'), shortSeconds(m.duration)) { add(m) } }
        3 -> {
            val list = s.project.compositions.filter { it.id != s.project.rootCompositionId }
            if (list.isEmpty()) Note("Belum ada composition. Pilih beberapa klip atau layer, lalu ketuk Gabungkan.")
            else ChoiceRow { for (c in list) IconCard(Icons.Group, c.name, shortSeconds(s.project.durationOf(c))) { s.insertComposition(c.id) } }
        }
    }
    if (tab == 0) Note("Prototype ini memakai klip contoh. Impor video asli menunggu mesin video.")
}

@Composable
private fun MediaCard(app: AppModel, m: Media, detail: String, onClick: () -> Unit) = Column(Modifier.width(92.dp).clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick)) {
    Canvas(Modifier.fillMaxWidth().height(66.dp).clip(RoundedCornerShape(4.dp)).background(Citra.Surround)) {
        with(app.renderer) { media(m, null, m.duration / 3, Size(size.width, size.height)) }
    }
    CardLabel(m.name.substringBeforeLast('.'), detail)
}

@Composable
private fun IconCard(icon: ImageVector, name: String, detail: String, onClick: () -> Unit) = Column(Modifier.width(92.dp).clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick)) {
    Box(Modifier.fillMaxWidth().height(66.dp).background(Citra.Control, RoundedCornerShape(4.dp)), Alignment.Center) { Icon(icon, null, Modifier.size(28.dp)) }
    CardLabel(name, detail)
}

@Composable
private fun CardLabel(name: String, detail: String) {
    Text(name, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(detail, style = MaterialTheme.typography.labelSmall, color = Citra.Dim)
}

@Composable
private fun RelinkPanel(app: AppModel, s: EditorState, l: Layer) {
    val lost = s.project.media(l.mediaId) ?: return
    Note("“${lost.name}” tidak ditemukan di lokasi asalnya. Pilih file penggantinya.")
    ChoiceRow {
        for (m in SAMPLE_VIDEOS) MediaCard(app, m, shortSeconds(m.duration)) {
            s.panel = null
            s.runEdit { it.relink(lost.id, m) }
            if (s.message == null) s.message = "File diganti dengan ${m.name}."
        }
    }
}
