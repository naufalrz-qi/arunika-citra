package id.arunika.citra

import android.app.Application
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import id.arunika.citra.core.MediaType
import id.arunika.citra.core.Opened
import id.arunika.citra.core.Project
import id.arunika.citra.core.ProjectFiles
import id.arunika.citra.render.Assets
import id.arunika.citra.render.MAX_IMAGE_SIDE
import id.arunika.citra.render.Renderer
import id.arunika.citra.render.THUMB_SIDE
import id.arunika.citra.ui.moment
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { PROJECTS, CREATE, EDITOR, EXPORT, SETTINGS, ENGINE }

/** Proyek yang ada di HP tetapi tidak bisa dibuka. */
data class Unreadable(val id: String, val name: String, val newer: Boolean)

private const val SAVE_AFTER = 300L
/** Sedikit di bawah 1 detik, supaya penulisannya juga selesai sebelum 1 detik. */
private const val SAVE_AT_MOST = 900L

/**
 * Daftar proyek dan proyek yang sedang dibuka. Yang di memori selalu yang terbaru, lalu disusul oleh yang di disk.
 * Disimpan di ViewModel, jadi editan tidak hilang saat Android membuat ulang layar (misalnya karena mode gelap berubah).
 */
class AppModel(application: Application) : AndroidViewModel(application) {
    val assets = Assets()
    val renderer = Renderer(assets)
    val files = ProjectFiles(File(application.filesDir, "projects"))

    var projects by mutableStateOf(emptyList<Project>())
        private set
    var unreadable by mutableStateOf(emptyList<Unreadable>())
        private set
    /** Proyek yang dibuka dari cadangan, beserta waktu cadangannya, sampai proyek itu tersimpan lagi. */
    var restored by mutableStateOf(emptyMap<String, Long>())
        private set
    var loading by mutableStateOf(true)
        private set
    /** Kegagalan baca atau tulis terakhir. Hilang setelah ada proyek yang berhasil disimpan. */
    var problem by mutableStateOf<String?>(null)
        private set
    var stack by mutableStateOf(listOf(Screen.PROJECTS))
        private set
    val screen: Screen get() = stack.last()
    var editor by mutableStateOf<EditorState?>(null)
        private set

    /** Semua baca dan tulis proyek lewat satu jalur ini, jadi urutannya tetap dan layar tidak tersendat. */
    private val disk = Executors.newSingleThreadExecutor()
    private val unsaved = ConcurrentHashMap.newKeySet<String>()
    private var timer: Job? = null
    private var editedAt: Long? = null
    private var images: Job? = null

    init {
        log("start", "Arunika Citra ${BuildConfig.VERSION_NAME}")
        onDisk("list", "Your projects couldn't be read. Close the app and open it again.", { loading = false }) {
            val from = SystemClock.elapsedRealtime()
            val all = files.all()
            val ready = all.filterIsInstance<Opened.Ready>().sortedByDescending { it.project.updatedAt }
            val broken = all.mapNotNull {
                when (it) {
                    is Opened.Ready -> null
                    is Opened.Newer -> { log("error", "${it.id} was made with a newer version"); Unreadable(it.id, it.name ?: "Untitled project", newer = true) }
                    is Opened.Damaged -> { log("error", "${it.id} is damaged: ${it.cause}"); Unreadable(it.id, "Damaged project", newer = false) }
                }
            }
            for (r in ready) {
                if (r.fromBackup) log("error", "${r.project.id} is damaged, using its backup")
                for (f in r.project.fonts) if (!assets.loadFont(f, files.folder(r.project.id))) log("error", "${r.project.id} is missing font ${f.id}")
            }
            log("open", "${ready.size} projects in ${SystemClock.elapsedRealtime() - from} ms")
            onScreen {
                // Pengguna bisa saja sudah membuat proyek baru sebelum daftarnya selesai dibaca.
                projects = projects + ready.map { it.project }
                restored = ready.filter { it.fromBackup }.associate { it.project.id to it.project.updatedAt }
                unreadable = broken
                loading = false
                loadImages()
            }
        }
    }

    fun log(what: String, detail: String) = EventLog.add(getApplication(), what, detail)

    fun go(s: Screen) { stack = stack + s }

    fun back() {
        if (stack.size <= 1) return
        val leaving = screen
        stack = stack.dropLast(1)
        if (leaving == Screen.EDITOR) { editor?.done(); save(); editor = null; loadImages() }
    }

    fun open(p: Project) {
        log("open", "${p.id}, ${p.compositions.sumOf { it.all.size }} layers")
        editor = EditorState(p, ::edited).also { e -> restored[p.id]?.let { e.message = "This project's file was damaged, so its backup is open. Last change: ${moment(it)}." } }
        stack = listOf(Screen.PROJECTS, Screen.EDITOR)
        loadImages()
    }

    fun create(p: Project) { projects = listOf(p) + projects; write(p); open(p) }

    /** Menunggu 0,3 detik sejak edit terakhir, tetapi tidak lebih dari 1 detik sejak edit pertama yang belum tersimpan. */
    private fun edited() {
        val now = SystemClock.uptimeMillis()
        val first = editedAt ?: now.also { editedAt = it }
        timer?.cancel()
        timer = viewModelScope.launch { delay(minOf(SAVE_AFTER, first + SAVE_AT_MOST - now)); save() }
    }

    /** Menyimpan editan yang belum tersimpan, dan mengulang yang tadinya gagal. */
    private fun save() {
        timer?.cancel(); editedAt = null
        val edited = editor?.project?.takeIf { p -> projects.any { it.id == p.id && it.copy(updatedAt = p.updatedAt) != p } }
        for (p in projects) if (p.id != edited?.id && p.id in unsaved) write(p)
        edited?.let { write(it.copy(updatedAt = System.currentTimeMillis())) }
    }

    /** Dipanggil saat aplikasi ditinggalkan. Ditunggu sampai selesai, karena setelah ini Android boleh mematikan aplikasi kapan saja. */
    fun leave() {
        save()
        runCatching { disk.submit {}.get(3, TimeUnit.SECONDS) }
    }

    private fun write(p: Project) {
        projects = projects.map { if (it.id == p.id) p else it }
        onDisk("save ${p.id}", "“${p.name}” couldn't be saved. Check your phone's free storage. The app tries again after your next edit.", { unsaved += p.id }) {
            val from = SystemClock.elapsedRealtime()
            files.save(p)
            unsaved -= p.id
            log("save", "${p.id} in ${SystemClock.elapsedRealtime() - from} ms")
            onScreen { restored = restored - p.id; problem = null }
        }
    }

    fun rename(p: Project, name: String) = write(p.copy(name = name.trim(), updatedAt = System.currentTimeMillis()))

    fun duplicate(p: Project) {
        val now = System.currentTimeMillis()
        val copy = p.copy(id = UUID.randomUUID().toString(), name = "${p.name} copy", createdAt = now, updatedAt = now)
        projects = projects.flatMap { if (it.id == p.id) listOf(it, copy) else listOf(it) }
        onDisk("duplicate ${p.id}", "“${p.name}” couldn't be duplicated. Check your phone's free storage.", { projects = projects.filterNot { it.id == copy.id } }) {
            files.duplicate(p.id, copy)
            log("duplicate", "${p.id} to ${copy.id}")
        }
    }

    fun delete(id: String) {
        projects = projects.filterNot { it.id == id }
        unreadable = unreadable.filterNot { it.id == id }
        restored = restored - id
        onDisk("delete $id", "The project couldn't be deleted. Close the app, open it, and try again.") { files.delete(id); log("delete", id) }
    }

    private fun onDisk(what: String, message: String, onFail: () -> Unit = {}, work: () -> Unit) = disk.execute {
        try { work() } catch (e: Exception) {
            log("error", "$what: $e")
            onScreen { onFail(); problem = message; editor?.message = message }
        }
    }

    private fun onScreen(change: () -> Unit) { viewModelScope.launch(Dispatchers.Main) { change() } }

    /** Gambar proyek yang terbuka dimuat penuh. Untuk gambar kecil di daftar cukup versi kecilnya, supaya memori tidak habis. */
    private fun loadImages() {
        images?.cancel()
        images = viewModelScope.launch {
            val open = editor
            val list = (open?.let { listOf(it.project) } ?: projects).flatMap { it.media }.filter { it.type == MediaType.IMAGE }.map { it.uri }.distinct()
            for (uri in list) {
                val have = assets.bitmaps[uri]?.let { maxOf(it.width, it.height) > THUMB_SIDE }
                if (have == (open != null)) continue
                val image = withContext(Dispatchers.IO) { runCatching { assets.loadImage(getApplication<Application>().contentResolver, uri, if (open != null) MAX_IMAGE_SIDE else THUMB_SIDE) } }
                image.onSuccess { assets.bitmaps[uri] = it }.onFailure { if (open != null) log("error", "${open.project.id} can't read an image: $it") }
                // Kehabisan memori bukan berarti filenya hilang.
                if (image.exceptionOrNull() !is OutOfMemoryError) open?.markMissing(uri, image.isFailure)
            }
        }
    }

    /** Yang sudah antre tetap ditulis sampai habis. */
    override fun onCleared() { disk.shutdown() }
}
