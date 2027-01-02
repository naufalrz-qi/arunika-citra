package id.arunika.citra

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import id.arunika.citra.core.ExportPreset
import id.arunika.citra.core.Layer
import id.arunika.citra.core.Media
import id.arunika.citra.core.MediaType
import id.arunika.citra.core.Opened
import id.arunika.citra.core.Project
import id.arunika.citra.core.ProjectFiles
import id.arunika.citra.core.Spot
import id.arunika.citra.core.change
import id.arunika.citra.core.toMicros
import id.arunika.citra.core.unusedUris
import id.arunika.citra.engine.Export
import id.arunika.citra.engine.NoSpace
import id.arunika.citra.engine.Player
import id.arunika.citra.engine.discardUnfinished
import id.arunika.citra.engine.findLyrics
import id.arunika.citra.engine.findScenes
import id.arunika.citra.engine.followObject
import id.arunika.citra.engine.makeProxy
import id.arunika.citra.render.Assets
import id.arunika.citra.render.MAX_IMAGE_SIDE
import id.arunika.citra.render.Renderer
import id.arunika.citra.render.THUMB_SIDE
import id.arunika.citra.render.beats
import id.arunika.citra.render.checkThere
import id.arunika.citra.render.clipCache
import id.arunika.citra.render.needsProxy
import id.arunika.citra.render.poster
import id.arunika.citra.render.proxyFile
import id.arunika.citra.render.proxyFiles
import id.arunika.citra.render.strip
import id.arunika.citra.render.wave
import id.arunika.citra.ui.moment
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { PROJECTS, CREATE, EDITOR, EXPORT, SETTINGS, ENGINE }

/** Proyek yang ada di HP tetapi tidak bisa dibuka. */
data class Unreadable(val id: String, val name: String, val newer: Boolean)

private const val MOVES = "object positions"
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
    /** Telepon masuk atau aplikasi lain memutar suara: preview berhenti di posisi terakhir. */
    val player = Player(application, assets, ::log) { editor?.playing = false }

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
    private var media: Job? = null
    private var proxies: Job? = null
    /** Video yang tidak dibuatkan proxy lagi sampai proyeknya dibuka ulang, karena gagal atau proxy-nya baru dihapus pengguna. */
    private val noProxy = mutableStateMapOf<String, Unit>()
    /** Dipakai test untuk menunggu gambar dan gelombang selesai dibuat. */
    val readingMedia: Boolean get() = media?.isActive == true

    init {
        log("start", "Arunika Citra ${BuildConfig.VERSION_NAME}")
        onDisk("list", "Your projects couldn't be read. Close the app and open it again.", { loading = false }) {
            val from = SystemClock.elapsedRealtime()
            // Dicatat sebelum proyeknya dibaca, supaya izin file yang baru dipilih pengguna tidak ikut dilepas.
            val held = getApplication<Application>().contentResolver.persistedUriPermissions.map { it.uri.toString() }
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
            // Hanya di sini, saat belum ada riwayat undo yang bisa memanggil filenya kembali.
            letGo(unusedUris(held, all))
            discardUnfinished(getApplication())
            onScreen {
                // Pengguna bisa saja sudah membuat proyek baru sebelum daftarnya selesai dibaca.
                projects = projects + ready.map { it.project }
                restored = ready.filter { it.fromBackup }.associate { it.project.id to it.project.updatedAt }
                unreadable = broken
                loading = false
                loadMedia()
            }
        }
    }

    fun log(what: String, detail: String) = EventLog.add(getApplication(), what, detail)

    fun go(s: Screen) { stack = stack + s }

    fun back() {
        if (stack.size <= 1) return
        val leaving = screen
        stack = stack.dropLast(1)
        if (leaving == Screen.EDITOR) { editor?.done(); save(); editor = null; proxies?.cancel(); loadMedia() }
        if (leaving == Screen.EXPORT && proxies?.isActive == false) makeProxies()
    }

    /** Proxy yang sedang dibuat dibatalkan dulu, supaya tidak berebut encoder. Dilanjutkan setelah layar export ditutup. */
    fun export(p: Project, preset: ExportPreset) {
        viewModelScope.launch { proxies?.cancelAndJoin(); Export.start(getApplication(), p, preset, assets) }
    }

    fun open(p: Project) {
        log("open", "${p.id}, ${p.compositions.sumOf { it.all.size }} layers")
        editor = EditorState(p, ::edited).also { e -> restored[p.id]?.let { e.message = "This project's file was damaged, so its backup is open. Last change: ${moment(it)}." } }
        stack = listOf(Screen.PROJECTS, Screen.EDITOR)
        noProxy.clear()
        loadMedia(); makeProxies()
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

    /** Melepas izin baca file yang tidak dipakai lagi, beserta gambar kecil dan gelombangnya. Android membatasi jumlah izin yang bisa disimpan. */
    private fun letGo(uris: List<String>) {
        val phone = getApplication<Application>()
        for (uri in uris) {
            runCatching { phone.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            clipCache(phone, uri).deleteRecursively()
        }
        if (uris.isNotEmpty()) log("release", "${uris.size} files no project uses")
    }

    /**
     * Gambar proyek yang terbuka dimuat penuh, lalu gambar kecil dan gelombang untuk timeline dibuat satu per satu.
     * Untuk daftar proyek cukup gambar versi kecil, supaya memori tidak habis.
     */
    fun loadMedia() {
        val before = media
        media = viewModelScope.launch {
            before?.cancelAndJoin()
            val open = editor
            val phone = getApplication<Application>()
            val list = (open?.let { listOf(it.project) } ?: projects).flatMap { it.media }.distinctBy { it.uri }
            if (open == null) { assets.strips.clear(); assets.waves.clear() }
            for (m in list) loadPicture(m, open)
            if (open == null) return@launch
            suspend fun <T> make(what: String, m: Media, work: (() -> Unit) -> T): T? {
                if (open.project.media.none { it.uri == m.uri && !it.missing }) return null
                val made = withContext(Dispatchers.IO) { runCatching { work { ensureActive() } } }
                ensureActive()
                return made.onFailure { log("error", "${open.project.id} can't make $what for ${m.id}: $it") }.getOrNull()
            }
            for (m in list) if (m.type == MediaType.VIDEO && m.uri !in assets.strips) make("pictures", m) { assets.strip(phone, m, it) }?.let { assets.strips[m.uri] = it }
            for (m in list) if (m.hasAudio && m.uri !in assets.waves) make("a waveform", m) { wave(phone, m, it) }?.let { assets.waves[m.uri] = it }
        }
    }

    /** Yang sedang dicari di sebuah media, misalnya ketukan atau lirik, dan kemajuannya. */
    var searching by mutableStateOf<String?>(null)
        private set
    var searched by mutableFloatStateOf(0f)
        private set

    /** Mencari ketukan di file [m], lalu menandainya di klip [layerId]. */
    fun findBeats(m: Media, layerId: String) = search(m, layerId, "beats", { beats(getApplication(), m) { it(0f) } }) { found ->
        learn(m.uri) { it.copy(beats = found) }
        if (found.isEmpty()) null else { l -> if (l.beatStep == 0) l.copy(beatStep = 2) else l }
    }

    /** Mencari pergantian scene di video [m], lalu menandainya di klip [layerId]. */
    fun findScenes(m: Media, layerId: String) = search(m, layerId, "scene changes", { findScenes(getApplication(), m.uri, toMicros(m.duration), it) }) { found ->
        learn(m.uri) { it.copy(scenes = found) }
        if (found.isEmpty()) null else { l -> l.copy(sceneMarks = true) }
    }

    /** Mendengarkan lirik di bagian file [m] yang dipakai klip [l], lalu menandai awal setiap barisnya. */
    fun findLyrics(m: Media, l: Layer) = search(m, l.id, "lyrics", { findLyrics(getApplication(), m, l.sourceIn, l.sourceOut, it) }) { found ->
        learn(m.uri) { it.copy(lyrics = found) }
        if (found.lines.isEmpty()) null else { k -> k.copy(lyricMarks = true) }
    }

    val following: Boolean get() = searching == MOVES
    @Volatile private var enough = false

    /** Mengikuti objek di dalam kotak [mark] sampai akhir klip [l]. Hasil sebelumnya tetap dipakai sampai waktu [mark]. */
    fun follow(m: Media, l: Layer, mark: Spot) {
        enough = false
        search(m, l.id, MOVES, { followObject(getApplication(), m, mark, l.sourceOut, { enough }, it) }) { found ->
            if (found == null) message = "That spot is too plain to follow. Put the box around something with clear edges or texture."
            else {
                track = track?.takeIf { it.mediaId == m.id }?.then(found) ?: found
                this.mark = null
                if (panel != Panel.TRACK) message = "Done following the object. Open Tracking to attach a layer to it."
            }
            null
        }
    }

    /** Berhenti mengikuti objeknya, dan yang sudah ditemukan tetap dipakai. */
    fun stopFollowing() { enough = true }

    /**
     * Satu pencarian sekali jalan. Berhenti sementara selama preview berjalan, dan batal kalau proyeknya ditutup.
     * [learn] menyimpan hasilnya, lalu mengembalikan cara menandai klipnya, atau null kalau tidak ada yang ditemukan.
     */
    private fun <T> search(m: Media, layerId: String, what: String, find: ((Float) -> Unit) -> T, learn: EditorState.(T) -> ((Layer) -> Layer)?) {
        val open = editor ?: return
        if (searching != null) return
        searching = what; searched = 0f
        val comp = open.compId
        viewModelScope.launch {
            val from = SystemClock.elapsedRealtime()
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    find { done ->
                        while (open.playing && editor === open || screen == Screen.ENGINE) { ensureActive(); Thread.sleep(100) }
                        ensureActive()
                        if (editor !== open) throw CancellationException("The project was closed")
                        // Cukup per persen, supaya layar tidak digambar ulang di setiap frame.
                        if (done - searched >= 0.01f) searched = done
                    }
                }
            }
            searching = null
            found.onSuccess { result ->
                log("search", "$what in ${m.id}, ${SystemClock.elapsedRealtime() - from} ms")
                val mark = open.learn(result)
                if (mark != null && open.project.findComposition(comp)?.find(layerId) != null) open.run { p -> p.change(comp, layerId, mark) }
            }.onFailure {
                if (it is CancellationException) return@onFailure
                log("error", "${open.project.id} can't find $what in ${m.id}: $it")
                open.panel = null
                open.message = if (it is UnsatisfiedLinkError) "Lyrics need a 64-bit phone. You can still add text by hand."
                else "“${m.name}” couldn't be read, so its $what are unknown. Try again, or choose the file again."
            }
        }
    }

    private suspend fun loadPicture(m: Media, open: EditorState?) {
        val phone = getApplication<Application>()
        // Gambar kecil video bisa datang dari simpanan, jadi filenya sendiri dicek terpisah. Gambar dicek dengan membacanya.
        if (m.type != MediaType.IMAGE && open != null) {
            val gone = withContext(Dispatchers.IO) { runCatching { checkThere(phone, m.uri) }.exceptionOrNull() }
            gone?.let { log("error", "${open.project.id} can't open ${m.id}: $it") }
            open.markMissing(m.uri, gone != null)
            if (gone != null) return
        }
        val have = assets.bitmaps[m.uri]?.let { maxOf(it.width, it.height) > THUMB_SIDE }
        if (m.type == MediaType.AUDIO || have == (open != null)) return
        val side = if (open != null) MAX_IMAGE_SIDE else THUMB_SIDE
        val image = withContext(Dispatchers.IO) { runCatching { if (m.type == MediaType.VIDEO) assets.poster(phone, m, side) else assets.loadImage(phone.contentResolver, m.uri, side) } }
        image.onSuccess { assets.bitmaps[m.uri] = it }.onFailure { if (open != null) log("error", "${open.project.id} can't read a picture: $it") }
        // Kehabisan memori bukan berarti filenya hilang.
        if (m.type == MediaType.IMAGE && image.exceptionOrNull() !is OutOfMemoryError) open?.markMissing(m.uri, image.isFailure)
    }

    /** Membuat salinan 540p untuk video besar di proyek yang terbuka, satu per satu. Berhenti sementara selama preview atau Engine test berjalan. */
    private fun makeProxies() {
        val before = proxies
        proxies = viewModelScope.launch {
            before?.cancelAndJoin()
            val open = editor ?: return@launch
            open.proxies.clear()
            snapshotFlow { open.project.media.find { it.needsProxy && it.uri !in assets.proxies && it.uri !in noProxy } }.filterNotNull().collect { m ->
                val file = proxyFile(getApplication(), m.uri)
                if (file.exists()) { assets.proxies[m.uri] = file.path; return@collect }
                // Gambar kecil dan gelombang didahulukan, karena lebih cepat jadi dan langsung terlihat.
                media?.join()
                open.proxies[m.id] = 0f
                val from = SystemClock.elapsedRealtime()
                val made = withContext(Dispatchers.IO) {
                    runCatching {
                        makeProxy(getApplication(), m.uri, m.width to m.height, toMicros(m.duration), file) { done ->
                            while (open.playing || screen == Screen.ENGINE) { ensureActive(); Thread.sleep(100) }
                            ensureActive()
                            // Cukup per persen, supaya layar tidak digambar ulang di setiap frame.
                            if (done - (open.proxies[m.id] ?: 0f) >= 0.01f) open.proxies[m.id] = done
                        }
                    }
                }
                open.proxies -= m.id
                ensureActive()
                made.onSuccess { frames -> assets.proxies[m.uri] = file.path; log("proxy", "${m.id}, $frames frames in ${(SystemClock.elapsedRealtime() - from) / 1000} s, ${file.length() / 1_000_000} MB") }
                made.onFailure { e ->
                    noProxy[m.uri] = Unit
                    log("error", "${open.project.id} can't make a proxy for ${m.id}: $e")
                    if (e is NoSpace) open.message = "Not enough free storage to make a proxy for “${m.name}”, so the preview uses the original file."
                }
            }
        }
    }

    /** Proxy proyek yang sedang terbuka baru dibuat lagi saat proyeknya dibuka ulang. */
    fun deleteProxies() {
        editor?.project?.media?.forEach { noProxy[it.uri] = Unit }
        assets.proxies.clear()
        // Dimulai ulang supaya yang sedang dibuat ikut batal.
        makeProxies()
        val old = proxyFiles(getApplication())
        viewModelScope.launch(Dispatchers.IO) { old.forEach { it.delete() }; log("proxy", "${old.size} deleted") }
    }

    /** Yang sudah antre tetap ditulis sampai habis. */
    override fun onCleared() { disk.shutdown(); player.close() }
}
