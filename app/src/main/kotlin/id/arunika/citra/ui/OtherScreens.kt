package id.arunika.citra.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import id.arunika.citra.engine.Export
import id.arunika.citra.engine.ExportService

@Composable
fun ExportScreen(app: AppModel) = Column(Modifier.fillMaxSize()) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    // Export bisa masih berjalan setelah aplikasinya ditutup dan dibuka lagi, saat belum ada proyek yang terbuka.
    val job = Export.current
    val p = job?.project ?: app.editor?.project ?: return@Column
    val running = job?.running == true
    var preset by rememberSaveable { mutableStateOf(job?.preset ?: ExportPreset.P1080_30) }
    val missing = p.missingMedia()
    val blocked = when {
        p.duration == 0L -> "This project is empty. Add a video, image, or text first."
        missing.isNotEmpty() -> "${count(missing.size, "missing file")}: ${missing.joinToString { it.name }}. Select the clip in the timeline and tap Choose file, or delete it."
        else -> null
    }
    // Ditolak pun export tetap jalan. Hanya notifikasinya yang tidak terlihat.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { app.export(p, preset) }
    fun start() = if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
        ask.launch(Manifest.permission.POST_NOTIFICATIONS) else app.export(p, preset)
    // Selama export, kembali berarti meminimalkan aplikasi. Preview di editor akan berebut decoder dengan export.
    fun leave() { if (running) activity?.moveTaskToBack(true) else { Export.dismiss(); if (app.screen == Screen.EXPORT) app.back() } }
    BackHandler { leave() }
    LaunchedEffect(running) { if (!running) ExportService.seen(context) }

    ScreenBar("Export") { leave() }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Box(Modifier.fillMaxWidth().height(220.dp).padding(bottom = 16.dp), Alignment.Center) { Thumbnail(app.renderer, p) }
        val picking = !running && job?.saved == null
        // Ukuran kanvas hanya ditawarkan kalau belum terwakili oleh 1080p dan 720p.
        for (x in ExportPreset.entries) if (x != ExportPreset.CANVAS || minOf(p.width, p.height) !in listOf(720, 1080)) Row(
            Modifier.fillMaxWidth().clickable(picking, role = Role.RadioButton) { preset = x }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(preset == x, null, enabled = picking, modifier = Modifier.padding(end = 14.dp))
            Column(Modifier.weight(1f)) {
                Text(x.label, style = MaterialTheme.typography.titleMedium)
                val (w, h) = x.size(p)
                Text(when (x) { ExportPreset.AUDIO -> "M4A without video"; ExportPreset.CANVAS -> "MP4, $w × $h, ${p.fps} fps"; else -> "MP4, $w × $h" }, style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
            }
            Text(megabytes(x.estimatedBytes(p)), style = MaterialTheme.typography.bodyMedium)
        }
        Gap(12)
        when {
            running -> {
                Text(if (job.stopping) "Cancelling…" else "Exporting ${job.preset.label}, ${(job.progress * 100).toInt()}%", Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator({ job.progress }, Modifier.fillMaxWidth(), trackColor = Citra.Control)
            }
            job?.saved != null -> {
                Text("Export complete", style = MaterialTheme.typography.titleMedium)
                Text("“${p.name}” is in ${job.saved} on this phone.", Modifier.padding(top = 4.dp), color = Citra.Dim)
            }
            blocked != null -> Text(blocked, color = Citra.Alert)
            job?.problem != null -> Text(job.problem!!, color = Citra.Alert)
            else -> Text(if (preset == ExportPreset.AUDIO) "The file goes to your music folder. You can use other apps while it exports." else "The video goes to your gallery. You can use other apps while it exports.", color = Citra.Dim)
        }
        Gap(16)
    }
    val wide = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).height(52.dp)
    val shape = RoundedCornerShape(8.dp)
    when {
        running -> OutlinedButton({ job.cancel() }, wide, enabled = !job.stopping, shape = shape) { Text("Cancel", style = MaterialTheme.typography.titleMedium) }
        job?.saved != null -> Button({ leave() }, wide, shape = shape) { Text(if (app.editor != null) "Back to editor" else "Done", style = MaterialTheme.typography.titleMedium) }
        else -> Button({ start() }, wide, enabled = blocked == null, shape = shape) { Text("Start export", style = MaterialTheme.typography.titleMedium) }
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
            var picking by rememberSaveable { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { picking = !picking }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Canvas size", Modifier.weight(1f))
                Text("${size.first} × ${size.second}", color = Citra.Sun)
            }
            if (picking) {
                var next by rememberSaveable { mutableStateOf<Pair<Int, Int>?>(size) }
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
            Text("A proxy is a low-resolution copy that keeps the preview smooth.", style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
            Wide("Delete all proxies") { app.deleteProxies(); note = "Proxies deleted. They will be created again when needed." }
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
    OutlinedButton(onClick, Modifier.fillMaxWidth().padding(top = 10.dp).height(46.dp), enabled, RoundedCornerShape(8.dp), ButtonDefaults.outlinedButtonColors(contentColor = Citra.Bright)) { Text(label, style = MaterialTheme.typography.labelLarge) }

internal fun shareText(context: Context, text: String) =
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share report"))
