package id.arunika.citra

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import id.arunika.citra.core.*

enum class Panel { IMPORT, SHAPES, SPEED, TRANSITION, MOTION, AUDIO, TEXT, SHAPE, TRANSFORM, TILT, KEYFRAME, COLOR, FILTER, EFFECTS, HD, BEATS, LYRICS, SCENES, MASK, CHROMA, TRACK, LAYERS, MARKER, RELINK }

/** Keadaan editor untuk satu proyek yang sedang dibuka. Semua perubahan proyek lewat [run] atau [live]. */
@Stable
class EditorState(project: Project, private val onChange: () -> Unit = {}) {
    private var current by mutableStateOf(History(project))
    /** Semua perubahan proyek lewat sini, termasuk undo dan gestur yang masih berjalan, jadi tidak ada yang luput disimpan. */
    var history: History
        get() = current
        private set(new) {
            val changed = new.project !== current.project
            current = new
            if (changed) onChange()
        }
    val project: Project get() = history.project

    /** Jejak dari timeline utama sampai composition yang sedang dibuka. */
    var path by mutableStateOf(listOf(project.rootCompositionId))
        private set
    val compId: String get() = path.last()
    val comp: Composition get() = project.composition(compId)
    val duration: Long get() = project.durationOf(comp)

    var playhead by mutableLongStateOf(0L)
        private set
    private var running by mutableStateOf(false)
    /** Cuplikan yang sedang diputar: berhenti di waktu pertama, lalu playhead kembali ke waktu kedua. */
    private var peeking: Pair<Long, Long>? = null
    var playing: Boolean
        get() = running
        set(on) { running = on; peeking = null }
    /** Lebar 1 detik di timeline, dalam dp. */
    var zoom by mutableFloatStateOf(56f)

    var selection by mutableStateOf(emptySet<String>())
        private set
    var multiSelect by mutableStateOf(false)
        private set
    val selected: Layer? get() = if (multiSelect) null else selection.singleOrNull()?.let { comp.find(it) }
    var markerId by mutableStateOf<String?>(null)
    var panel by mutableStateOf<Panel?>(null)
    var keyGroup by mutableStateOf(PropGroup.POSITION)
    var snapLine by mutableStateOf<Long?>(null)

    var message by mutableStateOf<String?>(null)
    var clipboard by mutableStateOf<Adjustment?>(null)
    /** Hasil auto tracking terakhir. Hanya ada selama proyeknya terbuka, karena gerakannya sudah menjadi keyframe di layer yang mengikutinya. */
    var track by mutableStateOf<Track?>(null)
    val tracked: Track? get() = track?.takeIf { it.mediaId == selected?.mediaId }
    /** Kotak yang sedang dipasang di objek. Null selama hasilnya yang terlihat. */
    var mark by mutableStateOf<Spot?>(null)
    val marking: Spot? get() = mark ?: if (tracked == null) project.media(selected?.mediaId)?.middle() else null
    /** Layer yang terakhir dibuat mengikuti objeknya, dan waktu keyframe yang dibuat untuk itu. */
    private var follower by mutableStateOf<Pair<String, List<Long>>?>(null)
    var followSize by mutableStateOf(false)
        private set
    /** Kemajuan proxy yang sedang dibuat, per media, 0 sampai 1. */
    val proxies = mutableStateMapOf<String, Float>()

    /** Waktu playhead dari awal layer yang dipilih, selalu di dalam layer. */
    val local: Long get() {
        val l = selected ?: return 0
        return (shown - comp.startOf(l.id, project.fps)).coerceIn(0, l.duration(project.fps) - project.frame)
    }
    val now: Long get() = floorToFrame(playhead, project.fps)
    val playheadOnSelected: Boolean get() = selected?.let { l ->
        val s = comp.startOf(l.id, project.fps); shown >= s && shown < s + l.duration(project.fps)
    } ?: false
    /** Frame yang terlihat di preview. Di ujung timeline, frame terakhir ditahan supaya gambarnya tidak hilang. */
    val shown: Long get() = now.coerceAtMost((duration - project.frame).coerceAtLeast(0))
    val videosNow by derivedStateOf { this.project.videosAt(compId, shown) }

    /** Waktu yang diubah saat mengedit di playhead: keyframe yang ada di frame ini, atau frame ini sendiri. */
    fun keyTime(group: PropGroup): Long = selected?.keyAt(group, local, project.fps) ?: local

    /** Nilai yang beranimasi hanya bisa diubah di titik yang terlihat, yaitu saat playhead ada di layernya. */
    fun canEdit(group: PropGroup): Boolean = playheadOnSelected || selected?.isAnimated(group) != true

    fun seek(t: Long) { playhead = t.coerceIn(0, duration) }

    /** Memutar sebentar bagian yang baru diatur, lalu kembali ke tempat semula. */
    fun peek(from: Long, to: Long) {
        val back = peeking?.second ?: playhead
        seekFrame(from); running = true; peeking = to.coerceAtMost(duration) to back
    }

    /** Dipanggil setiap frame selama diputar. */
    fun stopAtEnd() {
        val (end, back) = peeking ?: (duration to null)
        if (playhead < end) return
        playing = false
        if (back != null) seek(back)
    }

    /** Menggulir selama jari menahan klip di tepi layar. Ujung timeline bisa ikut memendek, dan baru dirapikan oleh [done]. */
    fun glide(t: Long) { playhead = t.coerceIn(0, maxOf(duration, playhead)) }

    /** Playhead jatuh tepat di awal frame, supaya split dan keyframe sesuai dengan gambar yang terlihat. */
    fun seekFrame(t: Long) = seek(roundToFrame(t, project.fps))

    /** Satu tindakan utuh. Penolakan dari logika edit langsung ditampilkan sebagai pesan. */
    fun run(change: (Project) -> Project) = attempt { history = history.commit(change(project)); settle() }

    fun runEdit(change: (Project) -> Edit) = attempt {
        val e = change(project)
        history = history.commit(e.project)
        settle()
        e.note?.let { message = it }
    }

    /** Dipanggil berkali-kali selama jari menggeser. [done] menutupnya menjadi satu langkah undo. */
    fun live(change: (Project) -> Project) = attempt { history = history.beginGesture().live(change) }

    fun done() { history = history.endGesture(); snapLine = null; settle() }

    fun cancel() { history = history.cancelGesture(); snapLine = null; settle() }

    private inline fun attempt(block: () -> Unit) = try { block() } catch (e: EditRejected) { message = e.reason }

    fun editSelected(change: (Layer) -> Layer) { val id = selected?.id ?: return; run { it.change(compId, id, change) } }
    fun liveSelected(change: (Layer) -> Layer) { val id = selected?.id ?: return; live { it.change(compId, id, change) } }

    /** Berlaku di semua langkah undo, karena hilangnya file bukan hasil edit. */
    fun markMissing(uri: String, missing: Boolean) {
        if (project.media.none { it.uri == uri && it.missing != missing }) return
        history = history.everywhere { p -> p.copy(media = p.media.map { if (it.uri == uri) it.copy(missing = missing) else it }) }
    }

    /** Ketukan, scene, dan lirik adalah isi filenya, bukan hasil edit, jadi juga berlaku di semua langkah undo. */
    fun learn(uri: String, change: (Media) -> Media) {
        history = history.everywhere { p -> p.copy(media = p.media.map { if (it.uri == uri) change(it) else it }) }
    }

    fun follows(l: Layer): Boolean = tracked != null && follower == l.id to l.keyTimes(PropGroup.POSITION)

    /** Layer [id] mengikuti objek yang ditemukan di klip terpilih, dengan jarak seperti yang terlihat sekarang. */
    fun follow(id: String, before: (Layer) -> Layer = { it }) {
        val t = tracked ?: return
        val clip = selected ?: return
        attempt {
            history = history.commit(project.change(compId, id, before).attach(compId, clip.id, t, id, now, followSize))
            settle(); follower = id to comp.find(id)!!.keyTimes(PropGroup.POSITION)
        }
    }

    /** Layer yang sudah mengikuti objeknya langsung disesuaikan. */
    fun followSize(on: Boolean) {
        followSize = on
        val l = comp.layers.find { follows(it) } ?: return
        follow(l.id) { x -> if (on) x else x.copy(scale = x.valueAt(Prop.SCALE, now - x.start), keyframes = x.keyframes.filterNot { it.prop == Prop.SCALE }) }
    }

    /** Menggeser layer yang mengikuti objek, di sepanjang gerakannya. */
    fun moveFollower(dx: Float, dy: Float) { val l = comp.layers.find { follows(it) } ?: return; live { p -> p.change(compId, l.id) { it.movedBy(dx, dy) } } }

    fun undo() { history = history.undo(); settle() }
    fun redo() { history = history.redo(); settle() }

    /** Membuang pilihan dan jejak yang sudah tidak ada, misalnya setelah undo menghapus composition yang sedang dibuka. */
    private fun settle() {
        val valid = mutableListOf(project.rootCompositionId)
        for (id in path.drop(1)) {
            if (project.composition(valid.last()).all.none { it.compositionId == id }) break
            valid += id
        }
        if (valid != path) { path = valid; clearSelection() }
        val alive = selection.filterTo(mutableSetOf()) { comp.find(it) != null }
        if (alive != selection) { selection = alive; if (alive.isEmpty() && panel.needsLayer) panel = null }
        if (panel == Panel.MARKER && comp.markers.none { it.id == markerId }) panel = null
        if (playhead > duration) playhead = duration
    }

    fun select(id: String) {
        if (multiSelect) { selection = if (id in selection) selection - id else selection + id; return }
        if (selection != setOf(id)) { selection = setOf(id); if (panel != Panel.LAYERS && panel !in STAYS) panel = null }
        if (panel in STAYS) if (selected?.supports(panel!!) != true) panel = null
    }

    fun clearSelection() { selection = emptySet(); multiSelect = false; if (panel.needsLayer) panel = null }

    fun startMultiSelect() { multiSelect = true; panel = null }

    fun open(compositionId: String) { path = path + compositionId; clearSelection(); panel = null; playing = false; playhead = 0 }

    fun openPath(index: Int) {
        if (index >= path.lastIndex) return
        path = path.take(index + 1); clearSelection(); panel = null; playing = false; seek(playhead)
    }

    fun split() {
        val target = selected ?: comp.mainTrack.find { now >= comp.startOf(it.id, project.fps) && now < comp.endOf(it.id, project.fps) }
        if (target == null) { message = "Select a clip or layer to split."; return }
        run { it.split(compId, target.id, now) }
    }

    fun delete() { val ids = selection; if (ids.isNotEmpty()) { runEdit { it.delete(compId, ids) }; if (selection.isEmpty()) multiSelect = false } }

    fun duplicate() { val id = selected?.id ?: return; attempt { val (p, new) = project.duplicate(compId, id); history = history.commit(p); settle(); select(new) } }

    fun detachAudio() { val id = selected?.id ?: return; attempt { val (p, new) = project.detachAudio(compId, id); history = history.commit(p); settle(); select(new) } }

    fun group() = attempt {
        val n = project.compositions.size
        val (p, id) = project.group(compId, selection, "Composition $n")
        history = history.commit(p); multiSelect = false; selection = setOf(id); settle()
        message = "Grouped into a composition. Tap Open to edit it."
    }

    fun insertComposition(id: String) = attempt {
        val (p, layer) = project.insertComposition(compId, id, now)
        history = history.commit(p); settle(); panel = null; select(layer)
    }

    /** Layer baru di playhead. */
    fun add(layer: Layer, openPanel: Panel? = null) {
        run { it.addLayer(compId, layer.copy(start = now)) }
        multiSelect = false; selection = setOf(layer.id); panel = openPanel
    }

    /** Semua [files] masuk berurutan mulai dari playhead, dalam satu langkah undo. */
    fun add(files: List<Media>, main: Boolean) {
        val new = mutableListOf<Layer>()
        run { p ->
            val index = insertIndex()
            var start = now
            files.fold(p) { q, picked ->
                // File yang sudah ada di proyek tidak dicatat dua kali.
                val m = q.media.find { it.uri == picked.uri } ?: picked
                val l = q.layerFrom(m, start)
                start += l.duration(p.fps); new += l
                q.withMedia(m).let { if (main && m.type != MediaType.AUDIO) it.addClip(compId, l, index + new.lastIndex) else it.addLayer(compId, l) }
            }
        }
        // Yang terpilih satu klip saja, karena alat untuk banyak klip berbeda.
        multiSelect = false; selection = setOfNotNull(new.singleOrNull()?.id); panel = null
        if (comp.isMain(new.first().id)) seekFrame(comp.startOf(new.first().id, project.fps))
    }

    /** Klip baru masuk setelah klip yang ada di playhead, atau di akhir. */
    private fun insertIndex(): Int {
        val i = comp.mainTrack.indexOfFirst { now < comp.endOf(it.id, project.fps) }
        if (i < 0) return comp.mainTrack.size
        val c = comp.mainTrack[i]
        val nearStart = now - comp.startOf(c.id, project.fps) < c.duration(project.fps) / 2
        return if (nearStart && now > 0) i else i + 1
    }

    fun addMarker() {
        comp.markers.find { it.time == now }?.let { markerId = it.id; panel = Panel.MARKER; return }
        val m = Marker(newId(), now, "Marker ${comp.markers.size + 1}")
        run { it.putMarker(compId, m) }
        clearSelection(); markerId = m.id; panel = Panel.MARKER
    }
}

/** Panel yang tetap terbuka saat klip lain dipilih, karena sering dipakai untuk beberapa klip berturut-turut. */
private val STAYS = setOf(Panel.KEYFRAME, Panel.TRANSFORM, Panel.COLOR, Panel.FILTER, Panel.MOTION)

private val Panel?.needsLayer: Boolean get() = when (this) {
    null, Panel.IMPORT, Panel.SHAPES, Panel.LAYERS, Panel.MARKER -> false
    else -> true
}

fun Layer.supports(p: Panel): Boolean = when (p) {
    Panel.TRANSFORM -> isVisual
    Panel.TILT, Panel.MOTION -> isVisual && type != LayerType.ADJUSTMENT
    Panel.COLOR, Panel.FILTER -> type == LayerType.VIDEO || type == LayerType.IMAGE || type == LayerType.ADJUSTMENT || type == LayerType.COMPOSITION
    Panel.MASK, Panel.EFFECTS -> isVisual
    Panel.CHROMA, Panel.HD -> type == LayerType.VIDEO || type == LayerType.IMAGE
    Panel.AUDIO -> hasSpeed
    Panel.BEATS, Panel.LYRICS -> type == LayerType.AUDIO
    Panel.SCENES, Panel.TRACK -> type == LayerType.VIDEO
    else -> true
}

/** Grup keyframe yang masuk akal untuk jenis layer ini. */
fun Layer.keyGroups(): List<PropGroup> = PropGroup.entries.filter {
    when (it) {
        PropGroup.POSITION, PropGroup.SIZE, PropGroup.ROTATION, PropGroup.OPACITY -> isVisual
        PropGroup.TILT -> supports(Panel.TILT)
        PropGroup.VOLUME -> supports(Panel.AUDIO)
        PropGroup.ADJUSTMENT -> supports(Panel.COLOR)
    }
}
