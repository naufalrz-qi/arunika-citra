package id.arunika.citra.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.arunika.citra.AppModel
import id.arunika.citra.Screen
import id.arunika.citra.Unreadable
import id.arunika.citra.core.FPS_CHOICES
import id.arunika.citra.core.LayerType
import id.arunika.citra.core.Project
import id.arunika.citra.core.canvasSize
import id.arunika.citra.core.count
import id.arunika.citra.core.floorToFrame
import id.arunika.citra.newProject
import id.arunika.citra.render.Renderer

val RATIOS = listOf("9:16" to (1080 to 1920), "16:9" to (1920 to 1080), "1:1" to (1080 to 1080), "4:5" to (1080 to 1350))

fun ratioLabel(p: Project): String = RATIOS.find { it.second == p.width to p.height }?.first ?: "${p.width} × ${p.height}"

@Composable
fun ProjectsScreen(app: AppModel) = Column(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Arunika Citra", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
        IconAction(Icons.Gear, "Settings") { app.go(Screen.SETTINGS) }
    }
    app.problem?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = Citra.Alert) }
    if (app.loading) Box(Modifier.weight(1f)) else if (app.projects.isEmpty() && app.unreadable.isEmpty()) Column(Modifier.weight(1f).fillMaxWidth().padding(20.dp), Arrangement.Center) {
        Text("No projects yet", style = MaterialTheme.typography.titleLarge)
        Text("Create a project, then add your first image or text.", Modifier.padding(top = 6.dp), color = Citra.Dim)
    } else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
        items(app.projects, key = { it.id }) { ProjectRow(app, it, Modifier.animateItem()) }
        items(app.unreadable, key = { it.id }) { UnreadableRow(app, it, Modifier.animateItem()) }
    }
    Button({ app.go(Screen.CREATE) }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).height(52.dp), shape = RoundedCornerShape(8.dp)) {
        Icon(Icons.Plus, null, Modifier.size(22.dp)); Text("New project", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun ProjectRow(app: AppModel, p: Project, modifier: Modifier) {
    var menu by remember { mutableStateOf(false) }
    var dialog by rememberSaveable { mutableStateOf("") }
    Column(modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open ${p.name}") { app.open(p) }.padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(76.dp), Alignment.Center) { Thumbnail(app.renderer, p) }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(p.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${clock(p.duration)}, ${p.fps} fps, ${ratioLabel(p)}", style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
                val missing = p.missingMedia().size
                val backup = app.restored[p.id]
                if (backup != null) Text("Damaged file. Using the backup from ${moment(backup)}.", style = MaterialTheme.typography.bodyMedium, color = Citra.Alert)
                else if (missing > 0) Text("${count(missing, "missing file")}", style = MaterialTheme.typography.bodyMedium, color = Citra.Alert)
                else Text(ago(p.updatedAt), style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
            }
            Box {
                IconAction(Icons.More, "Menu ${p.name}") { menu = true }
                DropdownMenu(menu, { menu = false }, containerColor = Citra.Raised) {
                    DropdownMenuItem({ Text("Rename") }, { menu = false; dialog = "rename" })
                    DropdownMenuItem({ Text("Duplicate") }, { menu = false; app.duplicate(p) })
                    DropdownMenuItem({ Text("Delete", color = Citra.Alert) }, { menu = false; dialog = "delete" })
                }
            }
        }
        TimelineMap(p, Modifier.padding(top = 12.dp, end = 12.dp))
    }
    when (dialog) {
        "rename" -> AskDialog("Rename project", p.name, "Save", onDismiss = { dialog = "" }) { app.rename(p, it); dialog = "" }
        "delete" -> DeleteDialog(p.name, { dialog = "" }) { app.delete(p.id) }
    }
}

/** Proyek dari versi yang lebih baru tidak diberi tombol hapus, karena masih bisa dibuka setelah aplikasinya diperbarui. */
@Composable
private fun UnreadableRow(app: AppModel, u: Unreadable, modifier: Modifier) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(u.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (u.newer) "Made with a newer version of Arunika Citra. Update the app to open it." else "This project's file and its backup are both damaged, so it can't be opened.",
                style = MaterialTheme.typography.bodyMedium, color = Citra.Alert,
            )
        }
        if (!u.newer) IconAction(Icons.Trash, "Delete ${u.name}") { asking = true }
    }
    if (asking) DeleteDialog(u.name, { asking = false }) { app.delete(u.id) }
}

@Composable
private fun DeleteDialog(name: String, onDismiss: () -> Unit, onDelete: () -> Unit) = AlertDialog(
    onDismiss, containerColor = Citra.Raised,
    title = { Text("Delete “$name”?", style = MaterialTheme.typography.titleLarge) },
    text = { Text("This can't be undone. Your original videos and images stay on the phone.") },
    confirmButton = { TextButton({ onDismiss(); onDelete() }) { Text("Delete project", color = Citra.Alert) } },
    dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
)

@Composable
fun Thumbnail(renderer: Renderer, p: Project) = Canvas(
    Modifier.aspectRatio(p.width.toFloat() / p.height, matchHeightConstraintsFirst = p.height > p.width).clip(RoundedCornerShape(4.dp)).background(Citra.Surround).clipToBounds(),
) { with(renderer) { drawFrame(p, p.rootCompositionId, floorToFrame(p.duration * 22 / 100, p.fps)) } }

/** Potongan timeline yang sebenarnya, jadi isi proyek dikenali dari susunannya. */
@Composable
fun TimelineMap(p: Project, modifier: Modifier = Modifier) {
    val c = p.root
    val total = p.duration
    val rows = c.rows.filter { it.first().isVisual }.asReversed().take(4)
    val audio = c.rows.filter { !it.first().isVisual }.take(1)
    if (total == 0L) { Text("Timeline is empty", modifier, style = MaterialTheme.typography.bodyMedium, color = Citra.Dim); return }
    Canvas(modifier.fillMaxWidth().height((rows.size * 6 + audio.size * 6 + (if (c.mainTrack.isEmpty()) 0 else 14)).dp).clearAndSetSemantics {}) {
        val gap = 1.5.dp.toPx()
        var y = 0f
        fun bar(id: String, type: LayerType, h: Float) {
            val x0 = c.startOf(id, p.fps).toFloat() / total * size.width
            val x1 = minOf(c.endOf(id, p.fps), total).toFloat() / total * size.width
            drawRoundRect(Citra.of(type), Offset(x0, y), Size((x1 - x0 - gap).coerceAtLeast(gap), h), CornerRadius(1.dp.toPx()))
        }
        for (row in rows) { for (l in row) bar(l.id, l.type, 4.dp.toPx()); y += 6.dp.toPx() }
        for (l in c.mainTrack) bar(l.id, l.type, 12.dp.toPx())
        if (c.mainTrack.isNotEmpty()) y += 14.dp.toPx()
        for (l in audio.flatten()) bar(l.id, l.type, 4.dp.toPx())
    }
}

@Composable
fun ScreenBar(title: String, onBack: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    IconAction(Icons.Back, "Back", onClick = onBack)
    Text(title, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.titleLarge)
}

@Composable
fun CreateScreen(app: AppModel) = Column(Modifier.fillMaxSize().imePadding()) {
    var name by rememberSaveable { mutableStateOf("Project ${app.projects.size + 1}") }
    var size by rememberSaveable { mutableStateOf<Pair<Int, Int>?>(RATIOS[0].second) }
    var fps by rememberSaveable { mutableIntStateOf(30) }

    ScreenBar("New project") { app.back() }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Project name") }, singleLine = true)
        Text("Ratio", Modifier.padding(top = 24.dp, bottom = 10.dp), style = MaterialTheme.typography.titleMedium)
        CanvasPicker(RATIOS[0].second) { size = it }
        Text("Frames per second (fps)", Modifier.padding(top = 24.dp, bottom = 10.dp), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (f in FPS_CHOICES) Choice("$f", fps == f, Modifier.weight(1f)) { fps = f } }
        Text(
            when (fps) { 24 -> "Feels like film."; 25 -> "Matches PAL cameras and TV broadcast."; 30 -> "Good for Reels, TikTok, and phone footage."; else -> "Smoothest motion, but heavier to play." },
            Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = Citra.Dim,
        )
        Gap(16)
    }
    HorizontalDivider(color = Citra.Raised)
    Button(
        { size?.let { (a, b) -> app.create(newProject(name.trim(), a, b, fps)) } }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).height(52.dp),
        enabled = name.isNotBlank() && size != null, shape = RoundedCornerShape(8.dp),
    ) { Text("Create project", style = MaterialTheme.typography.titleMedium) }
}

/** Rasio jadi, atau ukuran bebas dalam piksel maupun rasio. [onSize] menerima null selama isiannya belum sah. */
@Composable
fun CanvasPicker(initial: Pair<Int, Int>, onSize: (Pair<Int, Int>?) -> Unit) = Column {
    var ratio by rememberSaveable { mutableIntStateOf(RATIOS.indexOfFirst { it.second == initial }.let { if (it < 0) RATIOS.size else it }) }
    var w by rememberSaveable { mutableStateOf("${initial.first}") }
    var h by rememberSaveable { mutableStateOf("${initial.second}") }
    val custom = ratio == RATIOS.size
    val typed = canvasSize(w, h)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((i, r) in RATIOS.withIndex()) RatioCard(r.first, r.second.first, r.second.second, ratio == i, Modifier.weight(1f)) { ratio = i; onSize(r.second) }
        RatioCard("Custom", typed?.first ?: 1080, typed?.second ?: 1920, custom, Modifier.weight(1f)) { ratio = RATIOS.size; onSize(typed) }
    }
    if (!custom) return@Column
    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val number = KeyboardOptions(keyboardType = KeyboardType.Decimal)
        fun clean(s: String) = s.filter { it.isDigit() || it in ".," }.take(6)
        OutlinedTextField(w, { w = clean(it); onSize(canvasSize(w, h)) }, Modifier.weight(1f), label = { Text("Width") }, singleLine = true, keyboardOptions = number, isError = typed == null)
        OutlinedTextField(h, { h = clean(it); onSize(canvasSize(w, h)) }, Modifier.weight(1f), label = { Text("Height") }, singleLine = true, keyboardOptions = number, isError = typed == null)
    }
    Text(
        if (typed == null) "Use pixels from 128 to 3840, or a ratio such as 21 and 9." else "${typed.first} × ${typed.second} px. You can also type a ratio such as 21 and 9.",
        Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = if (typed == null) Citra.Alert else Citra.Dim,
    )
}

@Composable
private fun RatioCard(label: String, w: Int, h: Int, selected: Boolean, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.clip(RoundedCornerShape(8.dp)).background(if (selected) Citra.Bright else Citra.Raised).clickable(role = Role.RadioButton, onClick = onClick).padding(vertical = 12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    val color = if (selected) Citra.OnColor else Citra.Dim
    Box(Modifier.size(44.dp), Alignment.Center) {
        val k = 38f / maxOf(w, h)
        Box(Modifier.width((w * k).coerceAtLeast(6f).dp).height((h * k).coerceAtLeast(6f).dp).background(color, RoundedCornerShape(2.dp)))
    }
    Text(label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge, color = if (selected) Citra.OnColor else Citra.Bright)
}
