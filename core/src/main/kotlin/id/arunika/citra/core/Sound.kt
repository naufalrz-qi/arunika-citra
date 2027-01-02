package id.arunika.citra.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Laju suara yang diputar dan di-export, selalu stereo. */
const val RATE = 48_000
/** SECOND habis dibagi [RATE], jadi waktu setiap sampel selalu bilangan bulat. */
const val SAMPLE = SECOND / RATE
/** Laju yang diminta pengenal kata, satu saluran. */
const val SPEECH_RATE = 16_000

/** Mengubah suara berlaju [rate] ke [SPEECH_RATE]. Sampel yang jatuh di tempat yang sama dirata-rata, dan yang tidak pernah diisi tetap hening. */
class SpeechSound(private val rate: Int, size: Int) {
    private val sum = FloatArray(size)
    private val count = IntArray(size)

    fun add(at: Long, value: Float) {
        val from = Math.floorDiv(at * SPEECH_RATE, rate.toLong())
        for (i in from..maxOf(from, Math.floorDiv((at + 1) * SPEECH_RATE, rate.toLong()) - 1)) if (i in sum.indices) { sum[i.toInt()] += value; count[i.toInt()]++ }
    }

    fun done(): FloatArray = FloatArray(sum.size) { if (count[it] == 0) 0f else sum[it] / count[it] }
}

/** Satu file yang terdengar dari [from] sampai [to] di timeline, termasuk yang ada di dalam composition. */
class Strand internal constructor(val key: String, val media: Media, val from: Long, val to: Long, private val chain: List<Link>, private val fps: Int) {
    /** Satu tingkat: layer beserta waktu mulainya di timeline yang memuatnya. */
    internal class Link(val layer: Layer, val start: Long)

    /** Kecepatan akhir. Composition 2x yang berisi klip 2x diputar 4x. */
    val speed: Double = chain.fold(1.0) { s, l -> s * l.layer.speedPercent / 100 }

    fun sourceAt(t: Long): Long = chain.fold(t) { x, l -> l.layer.sourceAt(x - l.start) }

    /** Volume, keyframe, dan fade semua tingkat dikalikan. */
    fun gainAt(t: Long): Float {
        var x = t
        var g = 1f
        for (l in chain) { g *= l.layer.gainAt(x - l.start, fps); x = l.layer.sourceAt(x - l.start) }
        return g
    }
}

/** Semua suara di satu timeline. Yang melewati akhir timeline terpotong di sana, dan layer yang disembunyikan tidak berbunyi. */
fun Project.strands(compId: String): List<Strand> = strands(compId, emptyList(), 0, durationOf(composition(compId))) { it }

private fun Project.strands(compId: String, chain: List<Strand.Link>, from: Long, to: Long, outer: (Long) -> Long): List<Strand> {
    val c = composition(compId)
    return c.all.filter { !it.hidden }.flatMap { l ->
        val start = c.startOf(l.id, fps)
        val a = maxOf(from, outer(start))
        val b = minOf(to, outer(start + l.duration(fps)))
        val links = chain + Strand.Link(l, start)
        val m = media(l.mediaId)
        when {
            a >= b -> emptyList()
            l.type == LayerType.COMPOSITION -> strands(l.compositionId!!, links, a, b) { outer(start + (it - l.sourceIn) * 100 / l.speedPercent) }
            m != null && hasSound(l) -> listOf(Strand(links.joinToString("/") { it.layer.id }, m, a, b, links, fps))
            else -> emptyList()
        }
    }
}

/** Suara satu file, dibaca maju. Di test diganti dengan nada buatan. */
interface SoundFile {
    val rate: Int
    /** Mengisi [frames] sampel stereo mulai sampel ke-[at] di file. Bagian yang tidak ada dibiarkan. */
    fun read(into: FloatArray, offset: Int, at: Long, frames: Int)
    fun release()
}

/** Jangkauan penyaring di setiap sisi, dalam sampel. */
private const val REACH = 8
private const val STEPS = 2048
/** Sinc dengan jendela Hann. Jauh lebih bersih daripada garis lurus di antara dua sampel, yang menambah desis di musik 44,1 kHz. */
private val KERNEL = FloatArray(REACH * STEPS + 1) { i ->
    val x = i.toDouble() / STEPS
    if (i == 0) 1f else (sin(PI * x) / (PI * x) * (0.5 + 0.5 * cos(PI * x / REACH))).toFloat()
}

/** Penyaring dilebarkan saat suara dipercepat, supaya nada yang jadi terlalu tinggi hilang, bukan berubah jadi bunyi palsu. */
private fun widen(step: Double) = step.coerceIn(1.0, 4.0)

/**
 * Menambahkan [frames] sampel stereo ke [out]. Sampel ke-i diambil dari posisi [at] + i * [step] di [input],
 * dan volumenya berubah lurus dari [gain] ke [gainTo].
 */
internal fun resample(input: FloatArray, out: FloatArray, offset: Int, frames: Int, at: Double, step: Double, gain: Float, gainTo: Float) {
    val exact = step == 1.0 && at == floor(at)
    val wide = widen(step)
    val reach = REACH * wide
    for (i in 0 until frames) {
        val pos = at + i * step
        var left = 0f
        var right = 0f
        if (exact) { val k = pos.toInt() * 2; left = input[k]; right = input[k + 1] } else {
            var sum = 0f
            for (k in ceil(pos - reach).toInt()..floor(pos + reach).toInt()) {
                val w = KERNEL[(abs(pos - k) / wide * STEPS).toInt()]
                sum += w; left += input[k * 2] * w; right += input[k * 2 + 1] * w
            }
            left /= sum; right /= sum
        }
        val g = gain + (gainTo - gain) * i / frames
        out[(offset + i) * 2] += left * g; out[(offset + i) * 2 + 1] += right * g
    }
}

/**
 * Mencampur semua suara timeline. Dipakai dari satu thread, kecuali [strands] yang boleh diganti kapan saja,
 * misalnya saat volume diubah selagi diputar. File yang gagal dibuka jadi hening dan dilaporkan lewat [onFail].
 */
class Mixer(@Volatile var strands: List<Strand>, private val open: (Media, from: Long) -> SoundFile, private val onFail: (Media, Exception) -> Unit = { _, _ -> }) {
    /** Potongan file yang sedang dipakai: [count] sampel mulai sampel ke-[first]. */
    private class Voice(var file: SoundFile?) { var data = FloatArray(0); var first = 0L; var count = 0; var fresh = true }

    private val voices = HashMap<String, Voice>()

    /** Menambahkan [frames] sampel stereo ke [out], mulai sampel ke-[at] di timeline. */
    fun mix(out: FloatArray, at: Long, frames: Int) {
        val now = strands
        voices.entries.removeAll { (key, v) -> (now.none { it.key == key && it.to > at * SAMPLE }).also { if (it) v.file?.release() } }
        for (s in now) {
            val from = maxOf(ceilToSample(s.from), at)
            val to = minOf(ceilToSample(s.to), at + frames)
            var t = from
            while (t < to) {
                // Volume dihitung ulang setiap 5 milidetik, dan di antaranya berubah lurus.
                val n = minOf(to - t, RATE / 200L).toInt()
                add(s, t, n, out, (t - at).toInt())
                t += n
            }
        }
    }

    private fun ceilToSample(t: Long) = Math.floorDiv(t + SAMPLE - 1, SAMPLE)

    private fun add(s: Strand, t: Long, n: Int, out: FloatArray, offset: Int) {
        val source = s.sourceAt(t * SAMPLE)
        val v = voices.getOrPut(s.key) { Voice(attempt(s.media) { open(s.media, source) }) }
        try {
            var file = v.file ?: return
            val at = source.toDouble() * file.rate / SECOND
            // Geseran akibat editan selagi diputar: mundur atau meloncat jauh berarti filenya dibuka lagi di tempat baru.
            val step = s.speed * file.rate / RATE
            val reach = ceil(REACH * widen(step)).toInt() + 1
            if (!v.fresh && (floor(at) - reach < v.first || at > v.first + v.count + file.rate)) {
                file.release(); v.file = null
                file = open(s.media, source); v.file = file; v.fresh = true
            }
            fill(v, file, floor(at).toLong() - reach, ceil(at + (n - 1) * step).toLong() + reach + 1)
            resample(v.data, out, offset, n, at - v.first, step, s.gainAt(t * SAMPLE), s.gainAt((t + n) * SAMPLE))
        } catch (e: Exception) { v.file?.release(); v.file = null; onFail(s.media, e) }
    }

    private fun attempt(m: Media, open: () -> SoundFile): SoundFile? = try { open() } catch (e: Exception) { onFail(m, e); null }

    /** Memastikan sampel [from] sampai [to] ada di memori. Yang sudah dibaca digeser ke depan, bukan dibaca ulang. */
    private fun fill(v: Voice, file: SoundFile, from: Long, to: Long) {
        val need = (to - from).toInt()
        if (v.fresh || from >= v.first + v.count) { v.count = 0; v.fresh = false } else {
            val drop = (from - v.first).toInt().coerceAtLeast(0)
            v.count = (v.count - drop).coerceAtLeast(0)
            System.arraycopy(v.data, drop * 2, v.data, 0, v.count * 2)
        }
        v.first = from
        if (v.data.size < need * 2) v.data = v.data.copyOf(need * 2)
        if (need <= v.count) return
        v.data.fill(0f, v.count * 2, need * 2)
        file.read(v.data, v.count, from + v.count, need - v.count)
        v.count = need
    }

    fun release() { voices.values.forEach { it.file?.release() }; voices.clear() }
}
