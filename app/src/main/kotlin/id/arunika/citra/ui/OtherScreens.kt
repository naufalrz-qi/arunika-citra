package id.arunika.citra.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.arunika.citra.AppModel
import id.arunika.citra.CrashLog
import id.arunika.citra.EventLog
import id.arunika.citra.Screen
import id.arunika.citra.core.ExportPreset
import id.arunika.citra.core.count
import id.arunika.citra.core.resized
import kotlinx.coroutines.delay

private enum class Phase { PICK, RUNNING, DONE }

@Composable
fun ExportScreen(app: AppModel) = Column(Modifier.fillMaxSize()) {
    val e = app.editor ?: return@Column
    val p = e.project
    var preset by remember { mutableStateOf(ExportPreset.P1080_30) }
    var phase by remember { mutableStateOf(Phase.PICK) }
    var progress by remember { mutableFloatStateOf(0f) }
    val missing = p.missingMedia()
    val blocked = when {
        p.duration == 0L -> "This project is empty. Add a video, image, or text first."
        missing.isNotEmpty() -> "${count(missing.size, "missing file")}: ${missing.joinToString { it.name }}. Select the clip in the timeline and tap Choose file, or delete it."
        else -> null
    }
    if (phase == Phase.RUNNING) LaunchedEffect(Unit) {
        app.log("export", "${p.id} ${preset.name}, simulated")
        while (progress < 1f) { delay(60); progress = (progress + 0.012f).coerceAtMost(1f) }
        app.log("export", "${p.id} finished, simulated")
        phase = Phase.DONE
    }
    ScreenBar("Export") { app.back() }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Box(Modifier.fillMaxWidth().height(220.dp).padding(bottom = 16.dp), Alignment.Center) { Thumbnail(app.renderer, p) }
        // Ukuran kanvas hanya ditawarkan kalau belum terwakili oleh 1080p dan 720p.
        for (x in ExportPreset.entries) if (x != ExportPreset.CANVAS || minOf(p.width, p.height) !in listOf(720, 1080)) Row(
            Modifier.fillMaxWidth().clickable(phase == Phase.PICK, role = Role.RadioButton) { preset = x }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(preset == x, null, enabled = phase == Phase.PICK, modifier = Modifier.padding(end = 14.dp))
            Column(Modifier.weight(1f)) {
                Text(x.label, style = MaterialTheme.typography.titleMedium)
                val (w, h) = x.size(p)
                Text(when (x) { ExportPreset.AUDIO -> "M4A without video"; ExportPreset.CANVAS -> "MP4, $w × $h, ${p.fps} fps"; else -> "MP4, $w × $h" }, style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
            }
            Text(megabytes(x.estimatedBytes(p)), style = MaterialTheme.typography.bodyMedium)
        }
        Gap(12)
        when {
            blocked != null -> Text(blocked, color = Citra.Alert)
            phase == Phase.PICK -> Text("This is a simulation. Real export comes in a later version, so no file is created.", color = Citra.Dim)
            phase == Phase.RUNNING -> {
                Text("Simulating ${preset.label}, ${(progress * 100).toInt()}%", Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator({ progress }, Modifier.fillMaxWidth(), trackColor = Citra.Control)
            }
            else -> {
                Text("Simulation complete", style = MaterialTheme.typography.titleMedium)
                Text("No file was saved to your gallery. The real export of “${p.name}” will be about ${megabytes(preset.estimatedBytes(p))}.", Modifier.padding(top = 4.dp), color = Citra.Dim)
            }
        }
        Gap(16)
    }
    val wide = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).height(52.dp)
    val shape = RoundedCornerShape(8.dp)
    when (phase) {
        Phase.PICK -> Button({ progress = 0f; phase = Phase.RUNNING }, wide, enabled = blocked == null, shape = shape) { Text("Start simulated export", style = MaterialTheme.typography.titleMedium) }
        Phase.RUNNING -> OutlinedButton({ phase = Phase.PICK }, wide, shape = shape) { Text("Cancel", style = MaterialTheme.typography.titleMedium) }
        Phase.DONE -> Button({ app.back() }, wide, shape = shape) { Text("Back to editor", style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
fun SettingsScreen(app: AppModel) = Column(Modifier.fillMaxSize().imePadding()) {
    val context = LocalContext.current
    val e = app.editor
    var note by remember { mutableStateOf<String?>(null) }
    var crash by remember { mutableStateOf(CrashLog.read(context)) }
    ScreenBar("Settings") { app.back() }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(28.dp)) {
        if (e != null) Section("Project “${e.project.name}”") {
            val size = e.project.width to e.project.height
            var picking by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { picking = !picking }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Canvas size", Modifier.weight(1f))
                Text("${size.first} × ${size.second}", color = Citra.Sun)
            }
            if (picking) {
                var next by remember { mutableStateOf<Pair<Int, Int>?>(size) }
                CanvasPicker(size) { next = it }
                Text("Layers keep their arrangement and scale to fit.", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
                Wide("Apply canvas size", enabled = next != null && next != size) { next?.let { (w, h) -> e.run { it.resized(w, h) } }; picking = false }
                Gap(10)
            }
            val on = e.project.layersFollowClips
            Row(Modifier.fillMaxWidth().clickable(role = Role.Switch) { e.run { it.copy(layersFollowClips = !on) } }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("Layers follow main clips")
                    Text("When a main clip moves, the layers above it move too. Music stays in place.", style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
                }
                Switch(on, null)
            }
        }
        Section("Proxy") {
            Text("A proxy is a low-resolution copy that keeps the preview smooth. Simulated in this version.", style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
            Wide("Delete all proxies") { e?.proxies?.clear(); note = "Proxies deleted. They will be created again when needed." }
            note?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium) }
        }
        Section("Last crash") {
            val text = crash
            if (text == null) Text("None so far.", color = Citra.Dim) else {
                Text(text, Modifier.fillMaxWidth().background(Citra.Surround, RoundedCornerShape(6.dp)).padding(12.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 8, overflow = TextOverflow.Ellipsis)
                Wide("Share report") {
                    shareText(context, text)
                }
                Wide("Delete report") { CrashLog.clear(context); crash = null }
            }
        }
        Section("Event log") {
            Text("Records when projects are opened, saved, and exported, plus any errors. It stays on this phone unless you share it.", style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
            Wide("Share log") { shareText(context, EventLog.read(context)) }
        }
        Section("Engine test") {
            Text("Checks whether this phone can play and export three stacked videos with the real video engine.", style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
            Wide("Open engine test") { app.go(Screen.ENGINE) }
        }
        Section("About") { Text("Arunika Citra ${id.arunika.citra.BuildConfig.VERSION_NAME}. Projects are saved on this phone automatically. If you uninstall the app, they are deleted too.", style = MaterialTheme.typography.bodyMedium, color = Citra.Dim) }
        Gap(12)
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) = Column {
    Text(title, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleMedium); content()
}

@Composable
internal fun Wide(label: String, enabled: Boolean = true, onClick: () -> Unit) =
    OutlinedButton(onClick, Modifier.fillMaxWidth().padding(top = 10.dp).height(46.dp), enabled, shape = RoundedCornerShape(8.dp)) { Text(label, style = MaterialTheme.typography.labelLarge) }

internal fun shareText(context: Context, text: String) =
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share report"))
