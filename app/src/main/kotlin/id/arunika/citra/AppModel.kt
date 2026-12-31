package id.arunika.citra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import id.arunika.citra.core.Project
import id.arunika.citra.core.newId
import id.arunika.citra.render.Assets
import id.arunika.citra.render.Renderer
import java.util.UUID

enum class Screen { PROJECTS, CREATE, EDITOR, EXPORT, SETTINGS, ENGINE }

/**
 * Disimpan di ViewModel, jadi editan tidak hilang saat Android membuat ulang layar
 * (misalnya karena mode gelap berubah). Data kembali ke contoh saat aplikasi ditutup.
 */
class AppModel : ViewModel() {
    val assets = Assets()
    val renderer = Renderer(assets)

    var projects by mutableStateOf(sampleProjects())
        private set
    var stack by mutableStateOf(listOf(Screen.PROJECTS))
        private set
    val screen: Screen get() = stack.last()
    var editor by mutableStateOf<EditorState?>(null)
        private set

    fun go(s: Screen) { stack = stack + s }

    fun back() {
        if (stack.size <= 1) return
        val leaving = screen
        stack = stack.dropLast(1)
        if (leaving == Screen.EDITOR) { save(); editor = null }
    }

    fun open(p: Project) { editor = EditorState(p); stack = listOf(Screen.PROJECTS, Screen.EDITOR) }

    fun create(p: Project) { projects = listOf(p) + projects; open(p) }

    private fun save() {
        val e = editor ?: return
        e.done()
        replace(e.project.id) { if (it.copy(updatedAt = 0) == e.project.copy(updatedAt = 0)) it else e.project.copy(updatedAt = System.currentTimeMillis()) }
    }

    fun rename(p: Project, name: String) = replace(p.id) { it.copy(name = name.trim(), updatedAt = System.currentTimeMillis()) }

    fun duplicate(p: Project) {
        val now = System.currentTimeMillis()
        val copy = p.copy(id = UUID.randomUUID().toString(), name = "${p.name} copy", createdAt = now, updatedAt = now)
        projects = projects.flatMap { if (it.id == p.id) listOf(it, copy) else listOf(it) }
    }

    fun delete(p: Project) { projects = projects.filterNot { it.id == p.id } }

    private fun replace(id: String, f: (Project) -> Project) { projects = projects.map { if (it.id == id) f(it) else it } }
}
