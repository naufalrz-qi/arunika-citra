package id.arunika.citra.ui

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
import id.arunika.citra.core.ExportPreset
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
        p.duration == 0L -> "Proyek ini masih kosong. Masukkan video, gambar, atau teks dulu."
        missing.isNotEmpty() -> "${missing.size} file hilang: ${missing.joinToString { it.name }}. Pilih klipnya di timeline lalu ketuk Pilih file, atau hapus klipnya."
        else -> null
    }
    if (phase == Phase.RUNNING) LaunchedEffect(Unit) {
        while (progress < 1f) { delay(60); progress = (progress + 0.012f).coerceAtMost(1f) }
        phase = Phase.DONE
    }
    ScreenBar("Export") { app.back() }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Box(Modifier.fillMaxWidth().height(220.dp).padding(bottom = 16.dp), Alignment.Center) { Thumbnail(app.renderer, p) }
        for (x in ExportPreset.entries) Row(
            Modifier.fillMaxWidth().clickable(phase == Phase.PICK, role = Role.RadioButton) { preset = x }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(preset == x, null, enabled = phase == Phase.PICK, modifier = Modifier.padding(end = 14.dp))
            Column(Modifier.weight(1f)) {
                Text(x.label, style = MaterialTheme.typography.titleMedium)
                val (w, h) = x.size(p)
                Text(if (x == ExportPreset.AUDIO) "M4A tanpa gambar" else "MP4, $w × $h", style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
            }
            Text(megabytes(x.estimatedBytes(p.duration)), style = MaterialTheme.typography.bodyMedium)
        }
        Gap(12)
        when {
            blocked != null -> Text(blocked, color = Citra.Alert)
            phase == Phase.PICK -> Text("Ini masih simulasi. Mesin video belum ada, jadi tidak ada file yang dibuat.", color = Citra.Dim)
            phase == Phase.RUNNING -> {
                Text("Mensimulasikan ${preset.label}, ${(progress * 100).toInt()}%", Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator({ progress }, Modifier.fillMaxWidth(), trackColor = Citra.Control)
            }
            else -> {
                Text("Simulasi selesai", style = MaterialTheme.typography.titleMedium)
                Text("Tidak ada file di galeri. Nanti “${p.name}” akan tersimpan sekitar ${megabytes(preset.estimatedBytes(p.duration))}.", Modifier.padding(top = 4.dp), color = Citra.Dim)
            }
        }
        Gap(16)
    }
    val wide = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).height(52.dp)
    val shape = RoundedCornerShape(8.dp)
    when (phase) {
        Phase.PICK -> Button({ progress = 0f; phase = Phase.RUNNING }, wide, enabled = blocked == null, shape = shape) { Text("Mulai simulasi export", style = MaterialTheme.typography.titleMedium) }
        Phase.RUNNING -> OutlinedButton({ phase = Phase.PICK }, wide, shape = shape) { Text("Batalkan", style = MaterialTheme.typography.titleMedium) }
        Phase.DONE -> Button({ app.back() }, wide, shape = shape) { Text("Kembali ke editor", style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
fun SettingsScreen(app: AppModel) = Column(Modifier.fillMaxSize()) {
    val context = LocalContext.current
    val e = app.editor
    var note by remember { mutableStateOf<String?>(null) }
    var crash by remember { mutableStateOf(CrashLog.read(context)) }
    ScreenBar("Pengaturan") { app.back() }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(28.dp)) {
        if (e != null) Section("Proyek “${e.project.name}”") {
            val on = e.project.layersFollowClips
            Row(Modifier.fillMaxWidth().clickable(role = Role.Switch) { e.run { it.copy(layersFollowClips = !on) } }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("Layer ikut klip utama")
                    Text("Kalau klip utama bergeser, layer di atasnya ikut bergeser. Musik tetap di tempatnya.", style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
                }
                Switch(on, null)
            }
        }
        Section("Proxy") {
            Text("Proxy adalah salinan video beresolusi rendah supaya preview lancar. Di versi ini masih simulasi.", style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
            Wide("Hapus semua proxy") { e?.proxies?.clear(); note = "Proxy dihapus. Nanti dibuat ulang saat dibutuhkan." }
            note?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium) }
        }
        Section("Crash terakhir") {
            val text = crash
            if (text == null) Text("Belum pernah ada.", color = Citra.Dim) else {
                Text(text, Modifier.fillMaxWidth().background(Citra.Surround, RoundedCornerShape(6.dp)).padding(12.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 8, overflow = TextOverflow.Ellipsis)
                Wide("Bagikan laporan") {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Bagikan laporan"))
                }
                Wide("Hapus laporan") { CrashLog.clear(context); crash = null }
            }
        }
        Section("Tentang") { Text("Arunika Citra ${id.arunika.citra.BuildConfig.VERSION_NAME}, prototype tampilan. Proyek kembali ke contoh setiap aplikasi ditutup.", style = MaterialTheme.typography.bodyMedium, color = Citra.Dim) }
        Gap(12)
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) = Column {
    Text(title, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleMedium); content()
}

@Composable
private fun Wide(label: String, onClick: () -> Unit) =
    OutlinedButton(onClick, Modifier.fillMaxWidth().padding(top = 10.dp).height(46.dp), shape = RoundedCornerShape(8.dp)) { Text(label, style = MaterialTheme.typography.labelLarge) }
