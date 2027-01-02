package id.arunika.citra.editor

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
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
import id.arunika.citra.core.Edit
import id.arunika.citra.core.LayerType
import id.arunika.citra.core.SECOND
import id.arunika.citra.core.fitsMain
import id.arunika.citra.core.hasSound
import id.arunika.citra.core.toLayer
import id.arunika.citra.core.toMain
import id.arunika.citra.engine.Player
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
    val player = app.player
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
        if (player.live) return@LaunchedEffect follow(s, player)
        // GPU belum siap: gambar diam digeser menurut jam HP, tanpa suara.
        var last = withFrameNanos { it }
        while (s.playing) withFrameNanos { now ->
            // Bisa saja dijeda saat menunggu frame ini, misalnya karena aplikasinya ditinggal.
            if (!s.playing) return@withFrameNanos
            s.seek(s.playhead + (now - last) * SECOND / 1_000_000_000)
            last = now
            s.stopAtEnd()
        }
    }
    s.message?.let { LaunchedEffect(it) { delay(4200); s.message = null } }

    val panel = s.panel
    val compact = s.selected != null && panel != null && panel != Panel.LAYERS && panel != Panel.IMPORT && panel != Panel.SHAPES
    val slim = if (compact && s.comp.isMain(s.selected!!.id)) 98.dp else 86.dp + SLIM
    val config = LocalConfiguration.current
    if (config.orientation != Configuration.ORIENTATION_LANDSCAPE) Column(Modifier.fillMaxSize()) {
        TopBar(app, s)
        HorizontalDivider(color = Citra.Raised)
        Stage(app, s, Modifier.weight(1f).fillMaxWidth())
        Transport(s, s.proxies.values.firstOrNull(), false)
        TimelineView(s, app.renderer, compact, Modifier.height(if (compact) slim else if (panel != null) 196.dp else 280.dp))
        HorizontalDivider(color = Citra.Control)
        if (panel != null) PanelHost(app, s, panel, Modifier.height(if (panel == Panel.KEYFRAME) (config.screenHeightDp * 0.4f).dp.coerceIn(306.dp, 352.dp) else 252.dp)) else Tools(s)
    } else Column(Modifier.fillMaxSize()) {
        // Preview di kiri selebar yang diperlukan videonya, supaya sisanya dipakai timeline.
        val side = ((config.screenHeightDp - 130) * s.project.width / s.project.height + 16).dp.coerceAtMost((config.screenWidthDp * 0.42f).dp).coerceAtLeast(312.dp)
        TopBar(app, s)
        HorizontalDivider(color = Citra.Raised)
        Row(Modifier.weight(1f)) {
            Column(Modifier.width(side)) {
                Stage(app, s, Modifier.weight(1f).fillMaxWidth())
                Transport(s, s.proxies.values.firstOrNull(), true)
            }
            VerticalDivider(color = Citra.Control)
            Column(Modifier.weight(1f)) {
                TimelineView(s, app.renderer, compact, if (panel == null) Modifier.weight(1f) else Modifier.height(slim))
                HorizontalDivider(color = Citra.Control)
                if (panel != null) PanelHost(app, s, panel, Modifier.weight(1f)) else Tools(s)
            }
        }
    }
}

/** Preview dan pesan di atasnya. */
@Composable
private fun Stage(app: AppModel, s: EditorState, modifier: Modifier) = Box(modifier) {
    PreviewView(s, app.renderer, app.player, app.following, Modifier.fillMaxSize())
    s.message?.let {
        Text(
            it, Modifier.align(Alignment.BottomCenter).padding(12.dp).background(Citra.Bright, RoundedCornerShape(6.dp)).clickable { s.message = null }
                .padding(horizontal = 14.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium, color = Citra.OnColor,
        )
    }
}

/** Playhead mengikuti suara sampai dijeda, habis, atau dipindah pengguna. */
private suspend fun follow(s: EditorState, player: Player) {
    fun start(): Boolean = player.play(s.project, s.compId, s.now).also {
        if (!it) { s.playing = false; s.message = "Sound is in use by a call or another app. Try again when it ends." }
    }
    if (!start()) return
    var at = s.playhead
    try {
        while (s.playing) withFrameNanos {
            if (!s.playing) return@withFrameNanos
            // Dipindah pengguna, atau cuplikan lain mulai diputar.
            if (s.playhead != at) { if (start()) at = s.playhead; return@withFrameNanos }
            val now = player.position()
            // Pemutarnya berhenti sendiri kalau GPU gagal.
            if (now == null) { s.playing = false; return@withFrameNanos }
            s.seek(now)
            at = s.playhead
            s.stopAtEnd()
        }
    } finally {
        val shown = player.pause()
        // Berhenti di gambar yang terlihat, kecuali playhead-nya sudah dipindah atau timeline-nya sudah habis.
        if (shown != null && s.playhead == at && at < s.duration) s.seek(shown)
        player.show(s.project, s.compId, s.shown)
    }
}

@Composable
private fun TopBar(app: AppModel, s: EditorState) = Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 4.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    IconAction(Icons.Back, if (s.path.size > 1) "Leave composition" else "Back to projects") { if (s.path.size > 1) s.openPath(s.path.size - 2) else app.back() }
    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState(), reverseScrolling = true), verticalAlignment = Alignment.CenterVertically) {
        for ((i, id) in s.path.withIndex()) {
            val here = i == s.path.lastIndex
            if (i > 0) Icon(Icons.Next, null, Modifier.size(16.dp), tint = Citra.Dim)
            Text(
                if (i == 0) s.project.name else s.project.composition(id).name,
                Modifier.clip(RoundedCornerShape(4.dp)).clickable(!here, onClickLabel = "Open this timeline") { s.openPath(i) }.padding(horizontal = 4.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge, color = if (here) Citra.Bright else Citra.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    IconAction(Icons.Undo, "Undo", enabled = s.history.canUndo) { s.undo() }
    IconAction(Icons.Redo, "Redo", enabled = s.history.canRedo) { s.redo() }
    // Di dalam composition tempatnya dipakai untuk jejak lokasi.
    if (s.path.size == 1) IconAction(Icons.Gear, "Settings") { s.playing = false; app.go(Screen.SETTINGS) }
    Button({ s.playing = false; app.go(Screen.EXPORT) }, enabled = s.project.duration > 0, shape = RoundedCornerShape(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) {
        Text("Export", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Transport(s: EditorState, proxy: Float?, narrow: Boolean) = Row(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
    val fps = s.project.fps
    Column(Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(timecode(s.now, fps), style = MaterialTheme.typography.bodyMedium, color = Citra.Bright)
            Text(" / ${timecode(s.duration, fps)}", style = MaterialTheme.typography.labelMedium, color = Citra.Dim)
        }
        if (proxy != null) Text("Preparing video ${(proxy * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = Citra.Dim)
    }
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(if (s.duration > 0) Citra.Bright else Citra.Control)
            .clickable(s.duration > 0, role = Role.Button) { s.playing = !s.playing }.semantics { contentDescription = if (s.playing) "Pause" else "Play" },
        Alignment.Center,
    ) { Icon(if (s.playing) Icons.Pause else Icons.Play, null, Modifier.size(24.dp), tint = Citra.OnColor) }
    // Di tempat lebar tombol putarnya tepat di tengah. Di tempat sempit waktunya butuh ruang lebih.
    Row(if (narrow) Modifier else Modifier.weight(1f), Arrangement.End) {
        IconAction(Icons.Split, "Split at playhead", enabled = s.duration > 0) { s.playing = false; s.split() }
        IconAction(Icons.Flag, "Add marker") { s.playing = false; s.addMarker() }
    }
}

@Composable
private fun Tools(s: EditorState) = Box(Modifier.fillMaxWidth().background(Citra.Raised).height(72.dp), Alignment.CenterStart) {
    val l = s.selected
    when {
        s.multiSelect -> ToolRow {
            Text(if (s.selection.isEmpty()) "Tap clips or layers" else "${s.selection.size} selected", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelLarge)
            if (s.selection.isNotEmpty()) { Tool(Icons.Group, "Group") { s.group() }; Tool(Icons.Trash, "Delete") { s.delete() } }
            Tool(Icons.Close, "Cancel") { s.clearSelection() }
        }
        l == null -> ToolRow {
            Tool(Icons.Plus, "Import", Citra.Sun) { s.playing = false; s.panel = Panel.IMPORT }
            Tool(Icons.Text, "Text") { s.playing = false; s.add(textLayer("New text", s.now), Panel.TEXT) }
            Tool(Icons.Shape, "Shape") { s.playing = false; s.panel = Panel.SHAPES }
            Tool(Icons.Color, "Adjustment") { s.playing = false; s.add(adjustmentLayer(s.now), Panel.COLOR) }
            Tool(Icons.Layers, "Layer") { s.panel = Panel.LAYERS }
            Tool(Icons.Select, "Multi-select") { s.startMultiSelect() }
        }
        else -> ToolRow {
            fun open(p: Panel) { s.playing = false; s.panel = p }
            val media = s.project.media(l.mediaId)
            IconAction(Icons.Close, "Deselect", tint = Citra.Dim) { s.clearSelection() }
            if (media?.missing == true) Tool(Icons.Relink, "Choose file", Citra.Alert) { open(Panel.RELINK) }
            if (l.type == LayerType.COMPOSITION) Tool(Icons.Open, "Open", Citra.Sun) { s.open(l.compositionId!!) }
            if (l.text != null) Tool(Icons.Text, "Text") { open(Panel.TEXT) }
            if (l.shape != null) Tool(Icons.Shape, "Style") { open(Panel.SHAPE) }
            if (l.supports(Panel.BEATS)) Tool(Icons.Beat, "Beats") { open(Panel.BEATS) }
            if (l.supports(Panel.LYRICS)) Tool(Icons.Lyrics, "Lyrics") { open(Panel.LYRICS) }
            Tool(Icons.Split, "Split") { s.playing = false; s.split() }
            Tool(Icons.Trash, "Delete") { s.delete() }
            Tool(Icons.Copy, "Duplicate") { s.duplicate() }
            if (s.comp.isMain(l.id)) Tool(Icons.Up, "To layer") {
                s.runEdit { Edit(it.toLayer(s.compId, l.id, s.comp.startOf(l.id, it.fps)), "“${l.name}” is now a layer above the main track. Pinch it in the preview to resize it.") }
            } else if (s.project.fitsMain(l)) Tool(Icons.Down, "To main track") { s.run { it.toMain(s.compId, l.id, l.start) } }
            if (l.hasSpeed) Tool(Icons.Speed, "Speed") { open(Panel.SPEED) }
            if (s.comp.next(l.id, s.project.fps) != null) Tool(Icons.Transition, "Transition") { open(Panel.TRANSITION) }
            if (l.supports(Panel.MOTION)) Tool(Icons.Motion, "Animation") { open(Panel.MOTION) }
            if (l.supports(Panel.SCENES)) Tool(Icons.Scenes, "Scenes") { open(Panel.SCENES) }
            if (l.supports(Panel.TRACK)) Tool(Icons.Track, "Tracking") { s.mark = null; open(Panel.TRACK) }
            if (l.supports(Panel.AUDIO)) Tool(Icons.Volume, "Audio") { open(Panel.AUDIO) }
            if (l.type == LayerType.VIDEO && s.project.hasSound(l)) Tool(Icons.Music, "Detach audio") { s.playing = false; s.detachAudio() }
            if (l.supports(Panel.TRANSFORM)) Tool(Icons.Size, "Transform") { open(Panel.TRANSFORM) }
            if (l.supports(Panel.TILT)) Tool(Icons.Tilt, "3D") { open(Panel.TILT) }
            Tool(Icons.Keyframe, "Keyframe") { open(Panel.KEYFRAME) }
            if (l.supports(Panel.COLOR)) Tool(Icons.Color, "Color") { open(Panel.COLOR) }
            if (l.supports(Panel.FILTER)) Tool(Icons.Filter, "Filters") { open(Panel.FILTER) }
            if (l.supports(Panel.EFFECTS)) Tool(Icons.Effects, "Effects") { open(Panel.EFFECTS) }
            if (l.supports(Panel.HD)) Tool(Icons.Hd, "Auto HD") { open(Panel.HD) }
            if (l.supports(Panel.MASK)) Tool(Icons.Mask, "Mask") { open(Panel.MASK) }
            if (l.supports(Panel.CHROMA)) Tool(Icons.Chroma, "Chroma key") { open(Panel.CHROMA) }
            Tool(Icons.Group, "Group") { s.group() }
        }
    }
}
