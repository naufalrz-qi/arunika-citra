package id.arunika.citra.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.arunika.citra.AppModel
import id.arunika.citra.EditorState
import id.arunika.citra.Panel
import id.arunika.citra.Screen
import id.arunika.citra.adjustmentLayer
import id.arunika.citra.core.LayerType
import id.arunika.citra.core.SECOND
import id.arunika.citra.supports
import id.arunika.citra.textLayer
import id.arunika.citra.ui.Citra
import id.arunika.citra.ui.IconAction
import id.arunika.citra.ui.Icons
import id.arunika.citra.ui.Tool
import id.arunika.citra.ui.ToolRow
import id.arunika.citra.ui.timecode
import kotlinx.coroutines.delay

@Composable
fun EditorScreen(app: AppModel, s: EditorState) {
    BackHandler {
        when {
            s.panel != null -> s.panel = null
            s.selection.isNotEmpty() || s.multiSelect -> s.clearSelection()
            s.path.size > 1 -> s.openPath(s.path.size - 2)
            else -> app.back()
        }
    }
    LaunchedEffect(s.playing) {
        if (!s.playing) return@LaunchedEffect
        if (s.playhead >= s.duration - s.project.frame) s.seek(0)
        var last = withFrameNanos { it }
        while (s.playing) withFrameNanos { now ->
            // Bisa saja dijeda saat menunggu frame ini, misalnya karena aplikasinya ditinggal.
            if (!s.playing) return@withFrameNanos
            s.seek(s.playhead + (now - last) * SECOND / 1_000_000_000)
            last = now
            if (s.playhead >= s.duration) s.playing = false
        }
    }
    // Proxy simulasi dibuat satu per satu, seperti aturan di aplikasi aslinya nanti.
    val converting = s.proxies.entries.firstOrNull { it.value < 1f }?.key
    LaunchedEffect(converting) {
        while (converting != null && (s.proxies[converting] ?: 1f) < 1f) { delay(90); s.proxies[converting] = (s.proxies[converting] ?: 1f) + 0.02f }
    }
    s.message?.let { LaunchedEffect(it) { delay(4200); s.message = null } }

    Column(Modifier.fillMaxSize()) {
        TopBar(app, s)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            PreviewView(s, app.renderer, Modifier.fillMaxSize())
            s.message?.let {
                Text(
                    it, Modifier.align(Alignment.BottomCenter).padding(12.dp).background(Citra.Bright, RoundedCornerShape(6.dp)).clickable { s.message = null }
                        .padding(horizontal = 14.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium, color = Citra.OnColor,
                )
            }
        }
        Transport(s, converting?.let { s.proxies[it] })
        val panel = s.panel
        val compact = s.selected != null && panel != null && panel != Panel.LAYERS && panel != Panel.IMPORT && panel != Panel.SHAPES
        TimelineView(s, app.renderer, compact, Modifier.height(if (compact) 92.dp else if (panel != null) 150.dp else 236.dp))
        if (panel != null) PanelHost(app, s, panel) else Box(Modifier.fillMaxWidth().background(Citra.Raised).height(72.dp), Alignment.CenterStart) { Tools(s) }
    }
}

@Composable
private fun TopBar(app: AppModel, s: EditorState) = Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 4.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    IconAction(Icons.Back, if (s.path.size > 1) "Keluar dari composition" else "Kembali ke daftar proyek") { if (s.path.size > 1) s.openPath(s.path.size - 2) else app.back() }
    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState(), reverseScrolling = true), verticalAlignment = Alignment.CenterVertically) {
        for ((i, id) in s.path.withIndex()) {
            val here = i == s.path.lastIndex
            if (i > 0) Icon(Icons.Next, null, Modifier.size(16.dp), tint = Citra.Dim)
            Text(
                if (i == 0) s.project.name else s.project.composition(id).name,
                Modifier.clip(RoundedCornerShape(4.dp)).clickable(!here, onClickLabel = "Buka timeline ini") { s.openPath(i) }.padding(horizontal = 4.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge, color = if (here) Citra.Bright else Citra.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    IconAction(Icons.Undo, "Undo", enabled = s.history.canUndo) { s.undo() }
    IconAction(Icons.Redo, "Redo", enabled = s.history.canRedo) { s.redo() }
    // Di dalam composition tempatnya dipakai untuk jejak lokasi.
    if (s.path.size == 1) IconAction(Icons.Gear, "Pengaturan") { s.playing = false; app.go(Screen.SETTINGS) }
    Button({ s.playing = false; app.go(Screen.EXPORT) }, enabled = s.project.duration > 0, shape = RoundedCornerShape(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) {
        Text("Export", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Transport(s: EditorState, proxy: Float?) = Box(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 14.dp)) {
    val fps = s.project.fps
    Column(Modifier.align(Alignment.CenterStart)) {
        Text(timecode(s.now, fps), style = MaterialTheme.typography.bodyMedium, color = Citra.Bright)
        Text(if (proxy == null) timecode(s.duration, fps) else "Proxy ${(proxy * 100).toInt()}%, simulasi", style = MaterialTheme.typography.labelSmall, color = Citra.Dim)
    }
    Box(
        Modifier.align(Alignment.Center).size(44.dp).clip(CircleShape).background(if (s.duration > 0) Citra.Bright else Citra.Control)
            .clickable(s.duration > 0, role = Role.Button) { s.playing = !s.playing }.semantics { contentDescription = if (s.playing) "Jeda" else "Putar" },
        Alignment.Center,
    ) { Icon(if (s.playing) Icons.Pause else Icons.Play, null, Modifier.size(24.dp), tint = Citra.OnColor) }
    Row(Modifier.align(Alignment.CenterEnd)) {
        IconAction(Icons.Split, "Split di playhead", enabled = s.duration > 0) { s.playing = false; s.split() }
        IconAction(Icons.Flag, "Tambah marker") { s.playing = false; s.addMarker() }
    }
}

@Composable
private fun Tools(s: EditorState) {
    val l = s.selected
    when {
        s.multiSelect -> ToolRow {
            Text(if (s.selection.isEmpty()) "Ketuk klip atau layer" else "${s.selection.size} dipilih", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelLarge)
            if (s.selection.isNotEmpty()) { Tool(Icons.Group, "Gabungkan") { s.group() }; Tool(Icons.Trash, "Hapus") { s.delete() } }
            Tool(Icons.Close, "Batal") { s.clearSelection() }
        }
        l == null -> ToolRow {
            Tool(Icons.Plus, "Impor", Citra.Sun) { s.playing = false; s.panel = Panel.IMPORT }
            Tool(Icons.Text, "Teks") { s.playing = false; s.add(textLayer("Teks baru", s.now), main = false, openPanel = Panel.TEXT) }
            Tool(Icons.Shape, "Shape") { s.playing = false; s.panel = Panel.SHAPES }
            Tool(Icons.Color, "Adjustment") { s.playing = false; s.add(adjustmentLayer(s.now), main = false, openPanel = Panel.COLOR) }
            Tool(Icons.Layers, "Layer") { s.panel = Panel.LAYERS }
            Tool(Icons.Select, "Pilih banyak") { s.startMultiSelect() }
        }
        else -> ToolRow {
            fun open(p: Panel) { s.playing = false; s.panel = p }
            val media = s.project.media(l.mediaId)
            IconAction(Icons.Close, "Batal pilih", tint = Citra.Dim) { s.clearSelection() }
            if (media?.missing == true) Tool(Icons.Relink, "Pilih file", Citra.Alert) { open(Panel.RELINK) }
            if (l.type == LayerType.COMPOSITION) Tool(Icons.Open, "Buka", Citra.Sun) { s.open(l.compositionId!!) }
            if (l.text != null) Tool(Icons.Text, "Teks") { open(Panel.TEXT) }
            if (l.shape != null) Tool(Icons.Shape, "Gaya") { open(Panel.SHAPE) }
            Tool(Icons.Split, "Split") { s.playing = false; s.split() }
            Tool(Icons.Trash, "Hapus") { s.delete() }
            Tool(Icons.Copy, "Duplikat") { s.duplicate() }
            if (l.hasSpeed) Tool(Icons.Speed, "Kecepatan") { open(Panel.SPEED) }
            if (s.comp.isMain(l.id) && s.comp.mainTrack.last().id != l.id) Tool(Icons.Transition, "Transisi") { open(Panel.TRANSITION) }
            if (l.supports(Panel.AUDIO)) Tool(Icons.Volume, "Suara") { open(Panel.AUDIO) }
            if (l.supports(Panel.TRANSFORM)) Tool(Icons.Size, "Ukuran") { open(Panel.TRANSFORM) }
            Tool(Icons.Keyframe, "Keyframe") { open(Panel.KEYFRAME) }
            if (l.supports(Panel.COLOR)) Tool(Icons.Color, "Warna") { open(Panel.COLOR) }
            if (l.supports(Panel.MASK)) Tool(Icons.Mask, "Mask") { open(Panel.MASK) }
            if (l.supports(Panel.CHROMA)) Tool(Icons.Chroma, "Chroma key") { open(Panel.CHROMA) }
            Tool(Icons.Group, "Jadikan composition") { s.group() }
        }
    }
}
