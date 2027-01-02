package id.arunika.citra.core

import kotlin.math.abs
import kotlin.math.pow

/** Satu gambar yang harus digambar. Preview dan export memakai daftar yang sama. */
data class DrawItem(
    val layer: Layer,
    /** Waktu dari awal layer, dipakai untuk keyframe. */
    val local: Long,
    /** Waktu di dalam file atau composition sumber. */
    val source: Long,
    val alpha: Float = 1f,
    /** Geseran mendatar akibat transisi, dalam lebar kanvas. */
    val slide: Float = 0f,
    /** 0 = normal, 1 = hitam total. */
    val black: Float = 0f,
    /** Pembesaran akibat transisi, dari tengah layernya sendiri. */
    val zoom: Float = 1f,
    /** Motion blur akibat zoom, dalam bagian dari ukuran layernya. */
    val blur: Float = 0f,
    /** Sekeliling gambar yang mengecil diisi cerminannya, supaya tepinya tidak terlihat. */
    val mirror: Boolean = false,
    val effects: List<Effect> = layer.effects,
)

/** Semua layer yang tampil pada waktu [t], dari yang paling bawah. Layer sumber mask tidak ikut ditampilkan. */
fun Project.itemsAt(compId: String, t: Long): List<DrawItem> {
    val c = composition(compId)
    val maskSources = c.all.mapNotNull { it.mask?.sourceLayerId }.toSet()
    var end = 0L
    val main = c.mainTrack.map { l -> (l to end).also { end += l.duration(fps) } }
    return (listOf(main) + c.rows.map { row -> row.map { it to it.start } }).flatMap { trackItemsAt(c, it, t) }
        .filter { !it.layer.hidden && it.layer.isVisual && it.layer.id !in maskSources }
}

private fun Project.item(l: Layer, local: Long): DrawItem {
    // Kalau sisa video di luar potongan tidak cukup, frame pertama atau terakhir ditahan.
    val limit = sourceLimit(l)
    val source = l.sourceAt(local).let { if (limit == null) it else it.coerceIn(0, (limit - frame).coerceAtLeast(0)) }
    return DrawItem(l, local, source)
}

/** Isi satu track atau satu baris pada waktu [t]: klip beserta waktu mulainya, berurutan. Yang tampil bersamaan hanya dua klip yang sedang bertransisi. */
private fun Project.trackItemsAt(c: Composition, clips: List<Pair<Layer, Long>>, t: Long): List<DrawItem> {
    for ((i, placed) in clips.withIndex()) {
        val (clip, start) = placed
        val end = start + clip.duration(fps)
        val next = clips.getOrNull(i + 1)?.first
        val tr = next?.let { n -> c.transitions.find { it.leftId == clip.id && it.rightId == n.id } }
        if (tr != null && t >= end - tr.duration / 2 && t < end - tr.duration / 2 + tr.duration) {
            return blend(tr, item(clip, t - start), item(next, t - end), (t - (end - tr.duration / 2)).toFloat() / tr.duration)
        }
        if (t in start until end) return listOf(item(clip, t - start))
    }
    return emptyList()
}

/** Dua klip yang sedang bertransisi, dengan [p] dari 0 sampai 1. Yang pertama di daftar ada di bawah. */
private fun blend(tr: Transition, a: DrawItem, b: DrawItem, p: Float): List<DrawItem> = when (tr.type) {
    // Klip yang tidak tertutup seluruhnya ikut memudar. Kalau tidak, sisanya hilang tiba-tiba di akhir transisi.
    TransitionType.CROSSFADE -> listOf(if (b.fills || b.covers(a)) a else a.copy(alpha = 1 - p), b.copy(alpha = p))
    TransitionType.SLIDE -> listOf(a.copy(slide = -p), b.copy(slide = 1 - p))
    TransitionType.FADE_BLACK -> listOf(if (p < 0.5f) a.copy(black = p * 2) else b.copy(black = 2 - p * 2))
    // Kedua klip membesar atau mengecil bersama, seperti satu kamera yang terus bergerak, dan bertukar di tengah.
    TransitionType.ZOOM_IN, TransitionType.ZOOM_OUT -> {
        val far = (1 + tr.strength * 2).let { if (tr.type == TransitionType.ZOOM_IN) it else 1 / it }
        val way = ramp(0f, 1f, p)
        fun DrawItem.at(zoom: Float, alpha: Float) = copy(zoom = zoom, alpha = alpha, blur = tr.blur * 2 * p * (1 - p), mirror = fills)
        listOf(a.at(far.pow(way), if (b.fills) 1f else 1 - ramp(0.5f, 1f, p)), b.at(far.pow(way - 1), ramp(0.35f, 0.65f, p)))
    }
    else -> listOf((if (p < 0.5f) a else b).let { it.copy(effects = it.effects + Effect(tr.type.effect!!, tr.strength * (1 - abs(2 * p - 1)))) })
}

/** Naik halus dari 0 ke 1 selama [x] bergerak dari [from] ke [to]. */
private fun ramp(from: Float, to: Float, x: Float): Float = ((x - from) / (to - from)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

private val DrawItem.isSolid: Boolean get() =
    (layer.type == LayerType.VIDEO || layer.type == LayerType.IMAGE || layer.type == LayerType.COMPOSITION) && layer.mask == null && layer.chromaKey == null && layer.valueAt(Prop.OPACITY, local) >= 1f

/** Gambarnya memenuhi seluruh kanvas. */
private val DrawItem.fills: Boolean get() {
    fun v(p: Prop) = layer.valueAt(p, local)
    return isSolid && v(Prop.ROTATION) == 0f && v(Prop.WIDTH) * v(Prop.SCALE) / 2 > abs(v(Prop.X) - 0.5f) + 0.499f && v(Prop.HEIGHT) * v(Prop.SCALE) / 2 > abs(v(Prop.Y) - 0.5f) + 0.499f
}

/** Tempat dan ukurannya sama persis, misalnya dua potongan dari satu klip. */
private fun DrawItem.covers(other: DrawItem): Boolean =
    isSolid && listOf(Prop.X, Prop.Y, Prop.WIDTH, Prop.HEIGHT, Prop.SCALE, Prop.ROTATION).all { layer.valueAt(it, local) == other.layer.valueAt(it, other.local) }

const val SMOOTH_VIDEO_LIMIT = 3

/** Satu video yang dibutuhkan untuk menggambar satu frame, beserta waktu di filenya. */
data class VideoNeed(val key: String, val layer: Layer, val source: Long)

/**
 * Semua video yang dibutuhkan pada waktu [t], termasuk isi composition dan sumber mask. Kuncinya menyebut jalur composition-nya,
 * karena composition yang di-split bisa tampil dua kali saat transisi.
 */
fun Project.videoNeeds(compId: String, t: Long, path: String = ""): List<VideoNeed> {
    val items = itemsAt(compId, t)
    val masks = items.mapNotNull { it.layer.mask?.sourceLayerId }.distinct().mapNotNull { itemOf(compId, it, t) }
    return (items + masks).flatMap { i ->
        when (i.layer.type) {
            LayerType.VIDEO -> if (media(i.layer.mediaId)?.missing == false) listOf(VideoNeed(path + i.layer.id, i.layer, i.source)) else emptyList()
            LayerType.COMPOSITION -> videoNeeds(i.layer.compositionId!!, i.source, "$path${i.layer.id}/")
            else -> emptyList()
        }
    }
}

/** Jumlah video yang diputar bersamaan, termasuk yang ada di dalam composition. */
fun Project.videosAt(compId: String, t: Long): Int = videoNeeds(compId, t).size

enum class ExportPreset(val label: String, val shortSide: Int, val fps: Int, val bitsPerSecond: Long) {
    P1080_60("1080p 60 fps", 1080, 60, 15_000_000),
    P1080_30("1080p 30 fps", 1080, 30, 10_000_000),
    P720_30("720p 30 fps", 720, 30, 5_000_000),
    CANVAS("Canvas size", 0, 0, 10_000_000),
    AUDIO("Audio only", 0, 0, 0);

    fun size(p: Project): Pair<Int, Int> {
        if (this == CANVAS) return p.width to p.height
        val k = shortSide.toDouble() / minOf(p.width, p.height)
        fun even(v: Int) = Math.round(v * k / 2).toInt() * 2
        return even(p.width) to even(p.height)
    }

    fun fps(p: Project): Int = if (fps == 0) p.fps else fps

    /** Data gambar per detik. Ukuran bebas dihitung sebanding dengan jumlah pikselnya per detik terhadap 1080p 30 fps. */
    fun bitRate(p: Project): Long =
        if (this == CANVAS) (bitsPerSecond * (p.width.toDouble() * p.height * p.fps / (1920.0 * 1080 * 30))).toLong() else bitsPerSecond

    fun estimatedBytes(p: Project): Long = (bitRate(p) + AUDIO_BITS) / 8 * p.duration / SECOND
}

/** Data suara per detik di hasil export. */
const val AUDIO_BITS = 192_000

/** Ruang yang masih kurang untuk export, atau 0 kalau cukup. Butuh 1,2 kali perkiraan ukuran filenya. */
fun missingBytes(estimated: Long, free: Long): Long = (estimated * 12 / 10 - free).coerceAtLeast(0)

/** Satu layer pada waktu [t], atau null kalau sedang tidak tampil. Dipakai untuk mengambil sumber mask. */
fun Project.itemOf(compId: String, layerId: String, t: Long): DrawItem? {
    val c = composition(compId)
    val l = c.find(layerId) ?: return null
    val start = c.startOf(layerId, fps)
    return if (t >= start && t < start + l.duration(fps)) item(l, t - start) else null
}
