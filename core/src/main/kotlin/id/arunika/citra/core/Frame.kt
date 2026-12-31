package id.arunika.citra.core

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
)

/** Semua layer yang tampil pada waktu [t], dari yang paling bawah. Layer sumber mask tidak ikut ditampilkan. */
fun Project.itemsAt(compId: String, t: Long): List<DrawItem> {
    val c = composition(compId)
    val maskSources = c.all.mapNotNull { it.mask?.sourceLayerId }.toSet()
    return (mainItemsAt(c, t) + c.layers.filter { t >= it.start && t < it.start + it.duration(fps) }.map { item(it, t - it.start) })
        .filter { !it.layer.hidden && it.layer.isVisual && it.layer.id !in maskSources }
}

private fun Project.item(l: Layer, local: Long): DrawItem {
    // Kalau sisa video di luar potongan tidak cukup, frame pertama atau terakhir ditahan.
    val limit = sourceLimit(l)
    val source = l.sourceAt(local).let { if (limit == null) it else it.coerceIn(0, (limit - frame).coerceAtLeast(0)) }
    return DrawItem(l, local, source)
}

private fun Project.mainItemsAt(c: Composition, t: Long): List<DrawItem> {
    var start = 0L
    for ((i, clip) in c.mainTrack.withIndex()) {
        val end = start + clip.duration(fps)
        val next = c.mainTrack.getOrNull(i + 1)
        val tr = next?.let { n -> c.transitions.find { it.leftId == clip.id && it.rightId == n.id } }
        if (tr != null && t >= end - tr.duration / 2 && t < end - tr.duration / 2 + tr.duration) {
            val p = (t - (end - tr.duration / 2)).toFloat() / tr.duration
            val a = item(clip, t - start)
            val b = item(next, t - end)
            return when (tr.type) {
                TransitionType.CROSSFADE -> listOf(a, b.copy(alpha = p))
                TransitionType.SLIDE -> listOf(a.copy(slide = -p), b.copy(slide = 1 - p))
                TransitionType.FADE_BLACK -> listOf(if (p < 0.5f) a.copy(black = p * 2) else b.copy(black = 2 - p * 2))
            }
        }
        if (t in start until end) return listOf(item(clip, t - start))
        start = end
    }
    return emptyList()
}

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
