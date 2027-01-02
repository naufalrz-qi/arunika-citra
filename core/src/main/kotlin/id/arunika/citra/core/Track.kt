package id.arunika.citra.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Letak objek pada waktu [time] di dalam file. Titik tengah dan ukurannya dalam bagian dari lebar dan tinggi gambar videonya. */
data class Spot(val time: Long, val x: Float, val y: Float, val w: Float, val h: Float)

/** Perjalanan satu objek di video [mediaId], satu [Spot] untuk setiap frame. [lost] berarti objeknya tidak terlihat lagi setelah itu. */
data class Track(val mediaId: String, val spots: List<Spot>, val lost: Boolean) {
    val from: Long get() = spots.first().time
    val to: Long get() = spots.last().time

    /** Letaknya di frame yang terlihat pada [source], atau di antara dua frame kalau [between]. Null di luar bagian yang diikuti. */
    fun at(source: Long, between: Boolean = false): Spot? {
        // Waktu frame di MP4 dibulatkan, jadi boleh meleset sedikit.
        val t = source + SLACK
        val i = spots.binarySearchBy(t) { it.time }.let { if (it < 0) -it - 2 else it }
        val a = spots.getOrNull(i) ?: return null
        val b = spots.getOrNull(i + 1) ?: return a.takeIf { source - a.time < SECOND / 10 }
        return if (between) mix(a, b, ((source - a.time).toFloat() / (b.time - a.time)).coerceIn(0f, 1f), source) else a
    }

    /** Bagian sebelum [next] dipertahankan, lalu disambung dengan [next]. */
    fun then(next: Track): Track = next.copy(spots = spots.filter { it.time < next.from } + next.spots)
}

private const val SLACK = SECOND / 1000

private fun mix(a: Spot, b: Spot, f: Float, time: Long): Spot {
    fun of(p: Float, q: Float) = p + (q - p) * f
    return Spot(time, of(a.x, b.x), of(a.y, b.y), of(a.w, b.w), of(a.h, b.h))
}

/** Sisi terpanjang gambar yang dibandingkan, dalam piksel. */
const val TRACK_SIDE = 640
/** Objek dibandingkan lewat sekian titik per sisi: sedikit saat mencari ke seluruh sekitarnya, dan lebih banyak saat memastikan letaknya. */
private const val COARSE = 12
private const val FINE = 24
/** Sekeliling objek ikut dibandingkan sedikit, karena objek yang polos hanya dikenali dari tepinya. */
private const val MARGIN = 1.2f
/** Objek bisa berpindah paling jauh sekian bagian dari [TRACK_SIDE] dalam satu frame. */
private const val REACH = 0.12f
/** Supaya objek kecil, yang dicari di gambar yang lebih besar, tidak membuat HP bekerja terlalu lama. */
private const val FARTHEST = 24
/** Kemiripan paling rendah untuk tetap diikuti, dan untuk diikuti lagi setelah sempat tidak terlihat. 1 berarti sama persis. */
private const val LEAST = 0.6f
private const val SURE = 0.75f
/** Kemiripan paling rendah kalau sebagian objeknya sedang tertutup. */
private const val HALF = 0.45f
/** Tertutup lebih lama dari ini berarti hilang. */
private const val HIDDEN = SECOND
/** Keragaman warna paling kecil supaya objeknya bisa dikenali, dari 0 sampai 255. */
private const val PLAIN = 5f
private val SIZES = 0.02f..1f

/** Kotak pertama di tengah gambar, sebelum dipasang di objeknya. */
fun Media.middle(): Spot = (minOf(width, height) * 0.3f).let { Spot(0, 0.5f, 0.5f, it / width.coerceAtLeast(1), it / height.coerceAtLeast(1)) }

/** Titik-titik yang dibandingkan, dalam bagian dari ukuran objek dari tengahnya. Sudutnya tidak ikut, karena biasanya hanya berisi latar. */
private class Grid(n: Int) {
    private val all = List(n * n) { ((it % n + 0.5f) / n - 0.5f) to ((it / n + 0.5f) / n - 0.5f) }.filter { (u, v) -> hypot(u, v) <= 0.5f }
    val u = FloatArray(all.size) { all[it].first * MARGIN }
    val v = FloatArray(all.size) { all[it].second * MARGIN }
    val size = all.size
    /** Sembilan bagian objek: kiri, tengah, dan kanan, masing-masing atas, tengah, dan bawah. */
    val part = IntArray(size) { ((all[it].second + 0.5f) * 3).toInt() * 3 + ((all[it].first + 0.5f) * 3).toInt() }
}

/** Gambar RGBA yang setiap tingkatnya setengah dari tingkat sebelumnya. */
private class Picture(val w: Int, val h: Int, val px: ByteArray) {
    fun half(): Picture {
        val nw = w / 2
        val nh = h / 2
        val out = ByteArray(nw * nh * 4)
        for (y in 0 until nh) for (x in 0 until nw) {
            val a = (y * 2 * w + x * 2) * 4
            val b = a + w * 4
            for (c in 0..2) out[(y * nw + x) * 4 + c] = (((px[a + c].toInt() and 255) + (px[a + 4 + c].toInt() and 255) + (px[b + c].toInt() and 255) + (px[b + 4 + c].toInt() and 255) + 2) shr 2).toByte()
        }
        return Picture(nw, nh, out)
    }
}

/**
 * Mengikuti satu objek dari frame ke frame. Frame pertama yang dimasukkan adalah frame tempat objeknya ditandai di [mark].
 *
 * Setiap frame dicari di sekitar letak terakhirnya, lalu dicocokkan dengan dua contoh: objek saat ditandai, supaya kotaknya tidak bergeser
 * sedikit demi sedikit, dan objek seperti yang terakhir terlihat, supaya tetap dikenali saat bentuknya berubah.
 * ponytail: putaran objek tidak diikuti. Kalau diperlukan, putarannya dicari bersama ukurannya di [climb].
 */
class Tracker(private val width: Int, private val height: Int, private val mark: Spot) {
    private val coarse = Grid(COARSE)
    private val fine = Grid(FINE)
    private var first = FloatArray(0)
    private var now = FloatArray(0)
    private var rough = FloatArray(0)

    private val found = ArrayList<Spot>()
    private val scores = ArrayList<Float>()
    private val missed = ArrayList<Long>()
    private var levels = emptyList<Picture>()
    // Dalam piksel. Ukurannya adalah ukuran saat ditandai dikali [scale].
    private var x = mark.x * width
    private var y = mark.y * height
    private var scale = 1f
    private var vx = 0f
    private var vy = 0f
    private val w0 = mark.w * width
    private val h0 = mark.h * height

    var lost = false
        private set

    /** Objeknya punya cukup corak untuk dikenali. Baru diketahui setelah frame pertama. */
    val clear: Boolean get() = spread(first) >= PLAIN

    /** [rgba] berisi 4 byte per piksel dari baris teratas. Mengembalikan false kalau objeknya sudah hilang. */
    fun add(time: Long, rgba: ByteArray): Boolean {
        if (lost) return false
        levels = generateSequence(Picture(width, height, rgba)) { if (min(it.w, it.h) < 32) null else it.half() }.toList()
        if (found.isEmpty()) {
            first = look(fine, x, y, scale); now = first.copyOf(); rough = look(coarse, x, y, scale)
            keep(time, 1f)
            return true
        }
        val best = search()
        val intact = if (best == null) emptyList() else parts(best)
        // Yang sebagian tertutup tetap dikenali dari bagian lainnya. Setelah sempat tidak terlihat, buktinya harus lebih kuat.
        val whole = intact.count { it }
        if (best == null || (if (missed.isEmpty()) best.score < LEAST && (best.score < HALF || whole < 4) else best.score < SURE && (best.score < HALF || whole < 6))) {
            missed += time
            if (time - found.last().time > HIDDEN) lose()
            return !lost
        }
        val steps = missed.size + 1
        vx = (best.x - x) / steps; vy = (best.y - y) / steps
        x = best.x; y = best.y; scale = best.scale
        // Letak selama tertutup diisi lurus dari sebelum sampai sesudahnya.
        val before = found.last()
        val after = spot(time)
        for (t in missed) { found += mix(before, after, (t - before.time).toFloat() / (time - before.time), t); scores += SURE }
        missed.clear()
        keep(time, best.score)
        blend(now, fine, intact); blend(rough, coarse, intact)
        return true
    }

    /** Dipanggil setelah frame terakhir. Objek yang sedang tertutup di akhir video juga dianggap hilang. */
    fun result(mediaId: String): Track {
        if (missed.isNotEmpty()) lose()
        return Track(mediaId, found.toList(), lost)
    }

    private fun lose() {
        lost = true; missed.clear()
        // Sesaat sebelum hilang, yang diikuti bisa jadi sudah penutupnya.
        val end = found.last().time
        while (found.size > 1 && scores.last() < SURE && end - found.last().time < SECOND / 2) { found.removeAt(found.lastIndex); scores.removeAt(scores.lastIndex) }
    }

    private fun spot(time: Long) = Spot(time, x / width, y / height, mark.w * scale, mark.h * scale)
    private fun keep(time: Long, score: Float) { found += spot(time); scores += score }

    private class Match(val x: Float, val y: Float, val scale: Float, val score: Float)

    /** Gambar yang satu pikselnya kira-kira sebesar jarak antar titik di [grid]. */
    private fun level(grid: Grid, scale: Float): Int {
        val gap = min(w0, h0) * scale * MARGIN / (if (grid === fine) FINE else COARSE)
        return (ln(gap.coerceAtLeast(1f)) / ln(2f)).toInt().coerceIn(0, levels.lastIndex)
    }

    private fun search(): Match? {
        val l = level(coarse, scale)
        val cell = (1 shl l).toFloat()
        // Setelah tidak terlihat beberapa frame, objeknya bisa muncul lagi lebih jauh.
        val reach = (max(width, height) * (REACH + 0.01f * missed.size.coerceAtMost(12)) / cell).roundToInt().coerceIn(2, FARTHEST)
        val cx = x + vx * (missed.size + 1)
        val cy = y + vy * (missed.size + 1)
        val side = 2 * reach + 1
        val near = FloatArray(side * side) { i ->
            val dx = i % side - reach
            val dy = i / side - reach
            // Kalau ada beberapa yang mirip, yang paling dekat dengan perkiraannya didahulukan.
            score(rough, coarse, l, cx + dx * cell, cy + dy * cell, scale) - 0.1f * hypot(dx.toFloat(), dy.toFloat()) / reach
        }
        val peaks = near.indices.filter { i ->
            val px = i % side
            val py = i / side
            near[i] > 0.2f && (-1..1).all { dy -> (-1..1).all { dx -> px + dx !in 0 until side || py + dy !in 0 until side || near[(py + dy) * side + px + dx] <= near[i] } }
        }.sortedByDescending { near[it] }.take(3)
        val best = peaks.map { i ->
            val dx = i % side - reach
            val dy = i / side - reach
            val far = 0.1f * hypot(dx.toFloat(), dy.toFloat()) / reach
            climb(now, Match(cx + dx * cell, cy + dy * cell, scale, 0f)) to far
        }.maxByOrNull { (m, far) -> m.score - far }?.first ?: return null
        // Selama objeknya masih seperti saat ditandai, contoh pertama yang menentukan letak tepatnya.
        val exact = climb(first, best)
        val sure = if (exact.score >= SURE && hypot(exact.x - best.x, exact.y - best.y) < min(w0, h0) * scale * 0.2f) exact else best
        // Objek yang sebagian tertutup terlihat seperti mengecil, jadi ukurannya ditahan dulu.
        return if (parts(sure).count { !it } >= 2) climb(now, Match(sure.x, sure.y, scale, 0f), resize = false) else sure
    }

    /** Menggeser dan mengubah ukuran [from] sedikit demi sedikit sampai tidak bisa lebih mirip lagi dengan [look]. */
    private fun climb(look: FloatArray, from: Match, resize: Boolean = true): Match {
        val l = level(fine, from.scale)
        var step = (1 shl l).toFloat()
        var grow = 0.03f
        fun at(x: Float, y: Float, s: Float) = Match(x, y, s, score(look, fine, l, x, y, s))
        var best = at(from.x, from.y, from.scale)
        repeat(4) {
            for (round in 0 until 8) {
                val b = best
                val sizes = if (resize) listOf(b.scale * (1 + grow), b.scale / (1 + grow)).filter { w0 * it / width in SIZES && h0 * it / height in SIZES } else emptyList()
                val next = (listOf(at(b.x - step, b.y, b.scale), at(b.x + step, b.y, b.scale), at(b.x, b.y - step, b.scale), at(b.x, b.y + step, b.scale)) + sizes.map { at(b.x, b.y, it) }).maxBy { it.score }
                if (next.score <= b.score) break
                best = next
            }
            step /= 2; grow /= 2
        }
        return best
    }

    /** Warna di setiap titik [grid], merah dulu lalu hijau dan biru. */
    private fun look(grid: Grid, x: Float, y: Float, scale: Float): FloatArray {
        val p = levels[level(grid, scale)]
        val k = p.w.toFloat() / width
        return FloatArray(grid.size * 3) { i ->
            val n = i % grid.size
            p.at((x + grid.u[n] * w0 * scale) * k - 0.5f, (y + grid.v[n] * h0 * scale) * k - 0.5f, i / grid.size)
        }
    }

    private fun Picture.at(x: Float, y: Float, c: Int): Float {
        val fx = x.coerceIn(0f, w - 1.001f)
        val fy = y.coerceIn(0f, h - 1.001f)
        val ix = fx.toInt()
        val iy = fy.toInt()
        val u = fx - ix
        val v = fy - iy
        val i = (iy * w + ix) * 4 + c
        val j = i + w * 4
        return ((px[i].toInt() and 255) * (1 - u) + (px[i + 4].toInt() and 255) * u) * (1 - v) + ((px[j].toInt() and 255) * (1 - u) + (px[j + 4].toInt() and 255) * u) * v
    }

    /**
     * Kemiripan gambar di sekitar [x] dan [y] dengan [look], dari -1 sampai 1. Terang dan kontrasnya tidak berpengaruh.
     * Kalau sebagian besar objeknya ada di luar gambar, hasilnya -1. Dengan [part], yang dibandingkan hanya bagian itu.
     */
    private fun score(look: FloatArray, grid: Grid, level: Int, x: Float, y: Float, scale: Float, part: Int = -1): Float {
        val p = levels[level]
        val k = p.w.toFloat() / width
        val cx = x * k - 0.5f
        val cy = y * k - 0.5f
        val kx = w0 * scale * k
        val ky = h0 * scale * k
        var both = 0f
        var mine = 0f
        var theirs = 0f
        var all = 0
        var n = 0
        for (c in 0..2) {
            var a = 0f; var b = 0f; var aa = 0f; var bb = 0f; var ab = 0f
            n = 0; all = 0
            for (i in 0 until grid.size) {
                if (part >= 0 && grid.part[i] != part) continue
                all++
                val px = cx + grid.u[i] * kx
                val py = cy + grid.v[i] * ky
                if (px < -0.5f || py < -0.5f || px > p.w - 0.5f || py > p.h - 0.5f) continue
                val s = look[c * grid.size + i]
                val t = p.at(px, py, c)
                n++; a += s; b += t; aa += s * s; bb += t * t; ab += s * t
            }
            if (n < all * 0.6f) return -1f
            both += ab - a * b / n; mine += aa - a * a / n; theirs += bb - b * b / n
        }
        val flat = n * 3 * PLAIN * PLAIN
        if (part >= 0 && mine < flat && theirs < flat) return 1f
        // Tambahan kecil supaya bintik di bidang polos tidak dianggap corak.
        val floor = n * 3 * 4f
        return both / sqrt((mine + floor) * (theirs + floor))
    }

    /** Bagian objek yang masih seperti sebelumnya. Yang tidak biasanya sedang tertutup sesuatu. */
    private fun parts(at: Match) = List(9) { score(now, fine, level(fine, at.scale), at.x, at.y, at.scale, it) > 0.5f }

    /** Bagian yang sedang tertutup tidak dipelajari, supaya penutupnya tidak ikut dikenali sebagai objeknya. */
    private fun blend(old: FloatArray, grid: Grid, intact: List<Boolean>) {
        val new = look(grid, x, y, scale)
        for (i in old.indices) if (intact[grid.part[i % grid.size]]) old[i] += (new[i] - old[i]) * 0.15f
    }

    private fun spread(look: FloatArray): Float {
        val n = look.size / 3
        return (0..2).maxOf { c -> val part = look.copyOfRange(c * n, c * n + n); val mean = part.average().toFloat(); sqrt(part.map { (it - mean) * (it - mean) }.average().toFloat()) }
    }
}

/** Titik di dalam gambar layer ini, 0 sampai 1 dari kiri atas, menjadi titik di kanvas dalam piksel. Null kalau ada di belakang kamera. */
fun Project.onCanvas(l: Layer, local: Long, u: Float, v: Float): Pair<Float, Float>? {
    fun value(p: Prop) = l.valueAt(p, local)
    val w = value(Prop.WIDTH) * value(Prop.SCALE) * width
    val h = value(Prop.HEIGHT) * value(Prop.SCALE) * height
    val bend = warp(w, h, value(Prop.TILT_X), value(Prop.TILT_Y), l.corners, depthOf(width.toFloat(), height.toFloat()))
    val (x, y) = placed(bend, value(Prop.ROTATION), (u - 0.5f) * w, (v - 0.5f) * h) ?: return null
    return value(Prop.X) * width + x to value(Prop.Y) * height + y
}

/** Objek di kanvas pada satu frame: letaknya dalam piksel, dan lebarnya untuk dibandingkan dengan frame lain. */
private class Seen(val local: Long, val x: Float, val y: Float, val size: Float)

/**
 * Layer [layerId] bergerak bersama objek yang diikuti di klip [clipId]. Jaraknya dari objek tetap seperti yang terlihat pada waktu [at],
 * dan dengan [resize] ukurannya juga ikut. Gerakannya menjadi keyframe biasa, jadi sesudahnya tidak bergantung lagi pada klipnya.
 */
fun Project.attach(compId: String, clipId: String, track: Track, layerId: String, at: Long, resize: Boolean): Project {
    val c = composition(compId)
    val clip = c.find(clipId)!!
    val l = c.find(layerId)!!
    val origin = c.startOf(clipId, fps)
    val start = c.startOf(layerId, fps)
    val path = (max(origin, start) until min(c.endOf(clipId, fps), c.endOf(layerId, fps)) step frame).mapNotNull { t ->
        val local = t - origin
        val s = track.at(clip.sourceAt(local), clip.smooth != Smooth.OFF) ?: return@mapNotNull null
        val (x, y) = onCanvas(clip, local, s.x, s.y) ?: return@mapNotNull null
        Seen(t - start, x, y, s.w * clip.valueAt(Prop.WIDTH, local) * clip.valueAt(Prop.SCALE, local))
    }
    if (path.isEmpty()) throw EditRejected("“${l.name}” isn't on screen while the object is being followed. Move it in the timeline first.")
    val ref = path.minBy { abs(it.local + start - at) }
    val x = l.valueAt(Prop.X, ref.local)
    val y = l.valueAt(Prop.Y, ref.local)
    val scale = l.valueAt(Prop.SCALE, ref.local)
    fun grown(s: Seen) = if (resize && ref.size > 0f) s.size / ref.size else 1f
    val places = path.map { floatArrayOf(it.x + (x * width - ref.x) * grown(it), it.y + (y * height - ref.y) * grown(it)) }
    val sizes = path.map { floatArrayOf(scale * grown(it)) }
    // Di bawah batas ini selisihnya tidak terlihat, dan getaran kecil dari pencariannya ikut hilang.
    val moves = thin(places, max(width, height) * 0.0008f).flatMap { i ->
        listOf(Keyframe(Prop.X, path[i].local, places[i][0] / width), Keyframe(Prop.Y, path[i].local, places[i][1] / height))
    }
    val growth = if (resize) thin(sizes, scale * 0.01f).map { i -> Keyframe(Prop.SCALE, path[i].local, sizes[i][0]) } else emptyList()
    return change(compId, layerId) { old ->
        val free = old.clearKeys(PropGroup.POSITION).withBase(Prop.X, x).withBase(Prop.Y, y)
        val rest = if (resize) free.copy(scale = scale, keyframes = free.keyframes.filterNot { it.prop == Prop.SCALE }) else free
        rest.copy(keyframes = rest.keyframes + moves + growth)
    }
}

/** Seluruh gerakannya digeser, jadi layer yang mengikuti objek tetap menempel di tempat yang baru. */
fun Layer.movedBy(dx: Float, dy: Float): Layer = copy(
    x = x + dx, y = y + dy, keyframes = keyframes.map { when (it.prop) { Prop.X -> it.copy(value = it.value + dx); Prop.Y -> it.copy(value = it.value + dy); else -> it } },
)

/** Nomor titik yang harus disimpan supaya garis lurus di antaranya tidak meleset lebih dari [most] (Ramer-Douglas-Peucker). */
private fun thin(points: List<FloatArray>, most: Float): List<Int> {
    val keep = sortedSetOf(0, points.lastIndex)
    val left = ArrayDeque(listOf(0 to points.lastIndex))
    while (left.isNotEmpty()) {
        val (a, b) = left.removeLast()
        fun off(i: Int): Float {
            val f = (i - a).toFloat() / (b - a)
            return sqrt(points[i].indices.sumOf { k -> (points[i][k] - points[a][k] - (points[b][k] - points[a][k]) * f).let { (it * it).toDouble() } }).toFloat()
        }
        val far = (a + 1 until b).maxByOrNull(::off) ?: continue
        if (off(far) > most) { keep += far; left += a to far; left += far to b }
    }
    return keep.toList()
}
