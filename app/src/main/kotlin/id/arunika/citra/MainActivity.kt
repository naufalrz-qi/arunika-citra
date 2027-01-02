package id.arunika.citra

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import id.arunika.citra.editor.EditorScreen
import id.arunika.citra.engine.Export
import id.arunika.citra.ui.Citra
import id.arunika.citra.ui.CitraTheme
import id.arunika.citra.ui.CreateScreen
import id.arunika.citra.ui.EngineScreen
import id.arunika.citra.ui.ExportScreen
import id.arunika.citra.ui.ProjectsScreen
import id.arunika.citra.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    // Pabrik bawaannya menyimpan Application pertama selamanya. Di test, itu berarti folder milik test sebelumnya.
    val app: AppModel by viewModels { viewModelFactory { initializer { AppModel(application) } } }

    /** Telepon masuk atau pindah aplikasi: preview berhenti di posisi terakhir, dan proyeknya disimpan. */
    override fun onStop() { app.editor?.playing = false; app.player.pause(); app.leave(); super.onStop() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            CitraTheme {
                Surface(Modifier.fillMaxSize(), color = Citra.Base) {
                    // Keyboard sengaja tidak dihitung: layar yang punya kolom ketik mengaturnya sendiri, dan editor mengetik lewat dialog.
                    Surface(Modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)), color = Citra.Base) {
                        BackHandler(app.stack.size > 1) { app.back() }
                        // Layar export menutupi yang lain sampai hasilnya dilihat, juga setelah aplikasinya ditutup dan dibuka lagi.
                        when (if (Export.current != null) Screen.EXPORT else app.screen) {
                            Screen.PROJECTS -> ProjectsScreen(app)
                            Screen.CREATE -> CreateScreen(app)
                            Screen.EDITOR -> EditorScreen(app, app.editor!!)
                            Screen.EXPORT -> ExportScreen(app)
                            Screen.SETTINGS -> SettingsScreen(app)
                            Screen.ENGINE -> EngineScreen(app)
                        }
                    }
                }
            }
        }
    }
}
