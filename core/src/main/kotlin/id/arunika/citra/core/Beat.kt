package id.arunika.citra.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** Banyaknya pengukuran per detik. */
private const val STEPS = 100
/** Panjang potongan suara yang diukur, sekitar 46 ms. Harus pangkat dua. */
private const val WINDOW = 1024
private const val BANDS = 24
/** Delapan pita terendah, sampai sekitar 250 Hz, tempat kick dan bass. */
private const val LOW = 8
/** Bunyi baru dibandingkan dengan 30 ms sebelumnya. */
private const val LAG = 3
/** Pengukuran memuncak sedikit setelah bunyinya mulai, dalam detik. Diukur dari musik buatan di BeatTest. */
private const val LATE = 0.005
/** Seberapa kuat jarak antar ketukan dijaga tetap rata. */
private const val EVEN = 100f
/** Di bawah ini polanya tidak cukup berulang untuk disebut ketukan. */
private const val CLEAR = 0.1

/**
 * Mencari ketukan musik. Suaranya dimasukkan berurutan lewat [add], lalu [beats] dipanggil sekali di akhir.
 *
 * Setiap 10 ms diukur seberapa banyak bunyi baru yang muncul. Jarak yang paling sering berulang menjadi temponya, lalu dipilih
 * deretan titik yang bunyinya paling kuat dan jaraknya paling rata (Ellis, 2007, "Beat Tracking by Dynamic Programming").
 * ponytail: satu lagu dianggap punya satu tempo, yang hanya boleh bergeser sedikit. Lagu yang ganti tempo butuh tempo per bagian.
 */
class BeatFinder(rate: Int) {
    private val join = (rate / 22_050.0).roundToInt().coerceAtLeast(1)
    private val hz = rate.toDouble() / join
    private val ring = FloatArray(WINDOW)
    private val hann = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / WINDOW)).toFloat() }
    private val turnRe = FloatArray(WINDOW / 2) { cos(2 * PI * it / WINDOW).toFloat() }
    private val turnIm = FloatArray(WINDOW / 2) { -sin(2 * PI * it / WINDOW).toFloat() }
    private val re = FloatArray(WINDOW)
    private val im = FloatArray(WINDOW)
    private val top = min(10_000.0, hz / 2)
    private val edges = IntArray(BANDS + 1) { (40 * (top / 40).pow(it.toDouble() / BANDS) / hz * WINDOW).toInt() }
    private val past = Array(LAG) { FloatArray(BANDS) }
    private var onsets = FloatArray(4096)
    private var lows = FloatArray(4096)
    private var measured = 0
    private var heard = 0L
    private var due = WINDOW / 2L
    private var sum = 0f
    private var joined = 0

    /** Satu sampel mono, -1 sampai 1. */
    fun add(v: Float) {
        sum += v
        if (++joined < join) return
        ring[(heard++ % WINDOW).toInt()] = sum / join
        sum = 0f; joined = 0
        if (heard >= due) { measure(); due = (measured * hz / STEPS).roundToLong() + WINDOW / 2 }
    }

    private fun measure() {
        for (i in 0 until WINDOW) { re[i] = ring[((heard + i) % WINDOW).toInt()] * hann[i]; im[i] = 0f }
        transform()
        val before = past[measured % LAG]
        var new = 0f
        var low = 0f
        for (b in 0 until BANDS) {
            val to = max(edges[b + 1], edges[b] + 1)
            var level = 0f
            for (i in edges[b] until to) level += hypot(re[i], im[i])
            if (b < LOW) low += level
            // Telinga mendengar perbandingan, bukan selisih. Tanpa logaritma, bass menutupi yang lain.
            val loud = ln(1 + 4 * level / (to - edges[b]))
            new += max(0f, loud - before[b])
            before[b] = loud
        }
        if (measured == onsets.size) { onsets = onsets.copyOf(measured * 2); lows = lows.copyOf(measured * 2) }
        lows[measured] = low
        onsets[measured++] = new / BANDS
    }

    /** FFT radix 2 di tempat. */
    private fun transform() {
        var j = 0
        for (i in 1 until WINDOW) {
            var bit = WINDOW shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) { val x = re[i]; re[i] = re[j]; re[j] = x }
        }
        var half = 1
        while (half < WINDOW) {
            val step = WINDOW / (2 * half)
            for (start in 0 until WINDOW step 2 * half) for (k in 0 until half) {
                val a = start + k
                val b = a + half
                val x = re[b] * turnRe[k * step] - im[b] * turnIm[k * step]
                val y = re[b] * turnIm[k * step] + im[b] * turnRe[k * step]
                re[b] = re[a] - x; im[b] = im[a] - y
                re[a] += x; im[a] += y
            }
            half *= 2
        }
    }

    /** Waktu setiap ketukan dari awal file. Kosong kalau tidak ada ketukan yang jelas, misalnya di rekaman orang bicara. */
    fun beats(): List<Long> {
        val n = measured
        if (n < 4 * STEPS) return emptyList()
        val o = standout(n)
        val spread = sqrt(o.fold(0.0) { s, v -> s + v * v } / n)
        if (spread < 1e-4) return emptyList()
        val period = period(o, spread * spread) ?: return emptyList()

        val score = FloatArray(n)
        val from = IntArray(n) { -1 }
        val near = (period / 2).roundToInt()
        val far = (period * 2).roundToInt()
        val cost = FloatArray(far + 1) { if (it < near) 0f else ln(it / period).let { x -> (-EVEN * x * x).toFloat() } }
        for (t in 0 until n) {
            var best = 0f
            for (gap in near..min(far, t)) { val s = score[t - gap] + cost[gap]; if (s > best) { best = s; from[t] = t - gap } }
            score[t] = max(0f, o[t]) / spread.toFloat() + best
        }
        var t = (n - period.roundToInt() until n).maxBy { score[it] }
        val found = ArrayList<Int>()
        while (t >= 0) { found += t; t = from[t] }
        found.reverse()
        // Bass dan hi-hat di sela ketukan bisa lebih ramai daripada ketukannya, misalnya di musik house. Kick-nya yang menentukan.
        val half = (period / 2).roundToInt()
        val between = (listOf(found[0] - half) + found.map { it + half }).filter { it in 0 until n }
        if (between.sumOf { thump(it, half) } > 1.5 * found.sumOf { thump(it, half) }) { found.clear(); found += between }
        // Bagian hening di awal dan akhir lagu tidak perlu ditandai.
        fun silent(at: Int) = (max(0, at - STEPS / 2)..min(n - 1, at + STEPS / 2)).all { onsets[it] < 0.02f }
        return found.dropWhile(::silent).dropLastWhile(::silent).map { ((it.toDouble() / STEPS - LATE) * SECOND).roundToLong().coerceAtLeast(0) }
    }

    /** Kerasnya kick di sekitar [at]. Kick langsung hilang, sedangkan nada bass bertahan. */
    private fun thump(at: Int, half: Int): Double {
        fun low(i: Int) = lows[i.coerceIn(0, measured - 1)]
        return max(0f, (at - 2..at + 5).maxOf(::low) - max(low(at - 5), low(at + min(18, half - 4)))).toDouble()
    }

    /** Bunyi baru dibandingkan dengan rata-rata sekitarnya, supaya bagian lagu yang ramai dan yang sepi setara. */
    private fun standout(n: Int): FloatArray {
        val total = DoubleArray(n + 1)
        for (i in 0 until n) total[i + 1] = total[i] + onsets[i]
        return FloatArray(n) { val a = max(0, it - STEPS / 2); val b = min(n, it + STEPS / 2); (onsets[it] - (total[b] - total[a]) / (b - a)).toFloat() }
    }

    /** Jarak antar ketukan, dalam satuan pengukuran. Yang mendekati 120 per menit lebih dipercaya, karena kelipatannya juga selalu cocok. */
    private fun period(o: FloatArray, power: Double): Double? {
        val last = STEPS * 60 / 60
        val match = DoubleArray(4 * last + 2)
        for (gap in 1 until min(match.size, o.size / 2)) {
            var s = 0.0
            for (i in gap until o.size) s += o[i] * o[i - gap]
            match[gap] = s / (o.size - gap) / power
        }
        fun worth(gap: Int): Double {
            val bpm = 60.0 * STEPS / gap
            return (match[gap] + match[2 * gap] / 2 + match[4 * gap] / 4) * exp(-0.5 * (ln(bpm / 120) / ln(2.0) / 0.9).pow(2))
        }
        val best = (STEPS * 60 / 200..last).maxBy(::worth)
        if (max(match[best], match[2 * best]) < CLEAR) return null
        // Puncaknya jarang jatuh tepat di satu pengukuran.
        val (a, b, c) = listOf(worth(best - 1), worth(best), worth(best + 1))
        val bend = a - 2 * b + c
        return best + if (abs(bend) < 1e-9) 0.0 else ((a - c) / (2 * bend)).coerceIn(-0.5, 0.5)
    }
}

/**
 * Ketukan atau pergantian scene yang ditandai di klip ini, dalam waktu timeline dan tepat di batas frame. [Layer.beatStep] dan [Layer.beatShift]
 * dihitung per setengah ketukan, supaya tempo yang terbaca setengahnya dan ketukan yang jatuh di sela tetap bisa dibetulkan.
 */
fun Project.marksOf(l: Layer): List<Long> = when {
    l.type == LayerType.VIDEO && l.sceneMarks -> sceneMarks(l)
    l.type == LayerType.AUDIO && l.lyricMarks -> (beatMarks(l) + lyricMarks(l)).sorted()
    else -> beatMarks(l)
}

private fun Project.beatMarks(l: Layer): List<Long> {
    val beats = media(l.mediaId)?.beats.orEmpty()
    if (l.type != LayerType.AUDIO || l.beatStep <= 0 || beats.isEmpty()) return emptyList()
    val halves = beats.zipWithNext { a, b -> listOf(a, (a + b) / 2) }.flatten() + beats.last()
    return (l.beatShift.mod(l.beatStep) until halves.size step l.beatStep).map { halves[it] }.filter { it >= l.sourceIn && it < l.sourceOut }
        .map { l.start + roundToFrame((it - l.sourceIn) * 100 / l.speedPercent, fps) }
}

/** Setiap potongan di track utama dipindah ke ketukan terdekat di [audioId], dengan memanjangkan atau memendekkan klip di kirinya. */
fun Project.cutsToBeats(compId: String, audioId: String): Edit {
    var p = this
    var moved = 0
    for (l in composition(compId).mainTrack.dropLast(1)) {
        if (l.locked) continue
        val c = p.composition(compId)
        val marks = p.beatMarks(c.find(audioId) ?: break)
        val start = c.startOf(l.id, fps)
        val end = c.endOf(l.id, fps)
        val longest = sourceLimit(l)?.let { start + floorToFrame((it - l.sourceIn) * 100 / l.speedPercent, fps) } ?: Long.MAX_VALUE
        // Potongan yang jauh dari musiknya dibiarkan.
        val reach = marks.zipWithNext { a, b -> b - a }.maxOrNull() ?: 0
        val to = marks.filter { it > start && it <= longest }.minByOrNull { abs(it - end) } ?: continue
        if (to == end || abs(to - end) > reach) continue
        p = p.trimEnd(compId, l.id, to - end); moved++
    }
    return Edit(p, if (moved == 0) "Nothing to move. Every cut near the music is already on a beat, or its clip has no video left." else "Moved ${count(moved, "cut")} to the beat.")
}
