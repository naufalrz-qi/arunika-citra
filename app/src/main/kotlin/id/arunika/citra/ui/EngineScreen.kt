package id.arunika.citra.ui

import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import id.arunika.citra.AppModel
import id.arunika.citra.engine.EngineTest
import id.arunika.citra.engine.PREVIEW_HEIGHT
import id.arunika.citra.engine.PREVIEW_WIDTH
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun EngineScreen(app: AppModel) = Column(Modifier.fillMaxSize()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val test = remember { EngineTest(context) }
    var surface by remember { mutableStateOf<Surface?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val stage = test.stage
    DisposableEffect(test) { onDispose { test.close() } }

    ScreenBar("Engine test") { app.back() }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp), Arrangement.spacedBy(4.dp)) {
        Text("Takes a few minutes and needs 500 MB of free storage. Keep this screen open until it finishes.", style = MaterialTheme.typography.bodyMedium, color = Citra.Dim)
        AndroidView(
            { c ->
                SurfaceView(c).apply {
                    holder.setFixedSize(PREVIEW_WIDTH, PREVIEW_HEIGHT)
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) { surface = h.surface }
                        override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, height: Int) = Unit
                        // Aplikasi ditutup atau pindah layar: tes berhenti, karena tidak ada lagi tempat menggambar.
                        override fun surfaceDestroyed(h: SurfaceHolder) { surface = null; test.stop() }
                    })
                }
            },
            Modifier.padding(vertical = 12.dp).height(300.dp).aspectRatio(PREVIEW_WIDTH / PREVIEW_HEIGHT.toFloat()).align(Alignment.CenterHorizontally),
            update = { it.keepScreenOn = stage != null },
        )
        if (stage != null) {
            Text(stage, style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator({ test.progress }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
            Wide("Stop") { test.stop() }
        } else {
            Wide(if (test.report == null) "Run test" else "Run again", enabled = surface != null) { note = null; surface?.let(test::start) }
            test.report?.let { Wide("Share report") { shareText(context, it) } }
            if (test.canSave) Wide("Save video to gallery") {
                scope.launch {
                    note = "Saving…"
                    note = try { withContext(Dispatchers.IO) { test.saveToGallery() }; "Saved to Movies/Arunika Citra." } catch (e: Exception) { "The video couldn't be saved: ${e.message}" }
                }
            }
            note?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium) }
        }
        test.report?.let {
            Text(it, Modifier.fillMaxWidth().padding(top = 12.dp).background(Citra.Surround, RoundedCornerShape(6.dp)).padding(12.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
