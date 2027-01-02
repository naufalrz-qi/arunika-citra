package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Musik buatan, supaya letak ketukan yang benar diketahui pasti. */
class BeatTest {
    private val rate = 22_050

    private class Song(val rate: Int, seconds: Double) {
        val pcm = FloatArray((seconds * rate).toInt()); val dice = Random(7)
        fun hit(at: Double, length: Double, f: (Double) -> Double) { val a = (at * rate).toInt(); for (i in 0 until (length * rate).toInt()) if (a + i in pcm.indices) pcm[a + i] += f(i.toDouble() / rate).toFloat() }
        fun kick(at: Double, v: Double = 0.6) = hit(at, 0.25) { t -> v * exp(-t * 16) * sin(2 * PI * (50 * t + 4 * (1 - exp(-t * 35)))) }
        fun snare(at: Double, v: Double = 0.35) = hit(at, 0.2) { t -> v * exp(-t * 22) * (dice.nextDouble(-1.0, 1.0) * 0.7 + 0.5 * sin(2 * PI * 190 * t)) }
        fun hat(at: Double, v: Double = 0.1) = hit(at, 0.05) { t -> v * exp(-t * 90) * dice.nextDouble(-1.0, 1.0) }
        fun note(at: Double, length: Double, hz: Double, v: Double = 0.1) = hit(at, length) { t -> v * minOf(1.0, t * 60) * exp(-t * 2) * (1..4).sumOf { sin(2 * PI * hz * it * t) / it } }
        fun find() = BeatFinder(rate).also { f -> pcm.forEach(f::add) }.beats().map { it.toDouble() / SECOND }
    }

    /** Drum, bass, akor, dan melodi yang sering tidak jatuh di ketukan. [swing] menggeser ketukan kecil, dan [loose] adalah ketidaktepatan pemain. */
    private fun song(bpm: Double, first: Double, seconds: Double = 30.0, swing: Double = 0.0, loose: Double = 0.006, drums: Boolean = true) = Song(rate, seconds).apply {
        val beat = 60 / bpm; var i = 0
        fun near(t: Double) = t + dice.nextDouble(-loose, loose)
        while (first + i * beat < seconds) {
            val t = first + i * beat
            if (drums) { if (i % 2 == 0) kick(near(t)) else snare(near(t)); if (i % 4 == 2) kick(near(t + beat * 0.75), 0.4); hat(near(t)); hat(near(t + beat * (0.5 + swing)), 0.07) }
            note(near(t), beat * 0.9, listOf(55.0, 55.0, 65.4, 73.4)[i / 4 % 4], if (drums) 0.12 else 0.2)
            if (i % 4 == 0) for (h in listOf(220.0, 277.2, 329.6)) note(near(t), beat * 3.8, h, 0.05)
            if (dice.nextInt(3) > 0) note(near(t + beat * dice.nextInt(4) / 4), beat / 2, 440 * listOf(1.0, 1.125, 1.25, 1.5)[dice.nextInt(4)], 0.08)
            i++
        }
    }

    private fun grid(bpm: Double, first: Double, until: Double = 30.0) = generateSequence(first) { it + 60 / bpm }.takeWhile { it < until }.toList()

    /** Semua tanda jatuh di ketukan yang benar, rata-ratanya tidak meleset, dan hampir tidak ada yang terlewat. [every] 2 berarti temponya boleh terbaca setengahnya. */
    private fun check(name: String, found: List<Double>, right: List<Double>, every: Int = 1) {
        val off = found.map { x -> x - right.minBy { abs(it - x) } }
        assertTrue("$name: hanya ${found.size} dari ${right.size}", found.size >= right.size / every * 0.95 && found.size <= right.size + 2)
        assertTrue("$name: ${off.count { abs(it) >= 0.035 }} salah dari ${off.size}", off.count { abs(it) >= 0.035 } <= 1)
        assertEquals(name, 0.0, off.sorted()[off.size / 2], 0.013)
    }

    @Test fun `ketukan ditemukan di berbagai tempo, dengan dan tanpa drum`() {
        for (bpm in listOf(68.0, 84.0, 100.0, 117.3, 128.0, 140.0, 150.0, 174.0)) {
            val every = if (bpm > 155) 2 else 1
            check("drum $bpm", song(bpm, 0.37).find(), grid(bpm, 0.37), every)
            check("swing $bpm", song(bpm, 1.21, swing = 0.16).find(), grid(bpm, 1.21), every)
            check("tanpa drum $bpm", song(bpm, 0.8, drums = false).find(), grid(bpm, 0.8), every)
        }
    }

    @Test fun `rekaman yang tidak rapi tetap terbaca`() {
        for (bpm in listOf(90.0, 128.0)) {
            check("pemain longgar $bpm", song(bpm, 0.37, loose = 0.02).find(), grid(bpm, 0.37))
            check("berderau $bpm", song(bpm, 0.37).apply { for (i in pcm.indices) pcm[i] += dice.nextDouble(-0.15, 0.15).toFloat() }.find(), grid(bpm, 0.37))
            check("pelan $bpm", song(bpm, 0.37).apply { for (i in pcm.indices) pcm[i] *= 0.03f }.find(), grid(bpm, 0.37))
            check("pecah $bpm", song(bpm, 0.37).apply { for (i in pcm.indices) pcm[i] = (pcm[i] * 5).coerceIn(-1f, 1f) }.find(), grid(bpm, 0.37))
            val drift = generateSequence(0.5 to 0) { (t, i) -> t + 60 / (bpm * (1 + 0.03 * sin(i * 0.1))) to i + 1 }.map { it.first }.takeWhile { it < 30 }.toList()
            check("tempo goyang $bpm", Song(rate, 30.0).apply { drift.forEachIndexed { i, t -> if (i % 2 == 0) kick(t) else snare(t); hat(t) } }.find(), drift)
            check("awal dan akhir hening $bpm", Song(rate, 30.0).apply { grid(bpm, 8.0, 24.0).forEachIndexed { i, t -> if (i % 2 == 0) kick(t) else snare(t) } }.find(), grid(bpm, 8.0, 24.0))
        }
        // Laju rekaman HP, bukan kelipatan laju yang dipakai di dalam.
        val fast = Song(48_000, 20.0).apply { grid(120.0, 0.25, 20.0).forEachIndexed { i, t -> if (i % 2 == 0) kick(t) else snare(t); hat(t + 0.25) } }
        check("48 kHz", fast.find(), grid(120.0, 0.25, 20.0))
    }

    @Test fun `bass dan hi-hat di sela ketukan tidak mengecoh`() {
        for (bpm in listOf(90.0, 128.0)) for ((hat, bass, clap) in listOf(Triple(0.15, 0.25, false), Triple(0.07, 0.12, false), Triple(0.15, 0.25, true))) {
            val beat = 60 / bpm
            check("house $bpm $hat", Song(rate, 30.0).apply { grid(bpm, 0.4).forEachIndexed { i, t -> kick(t); if (clap && i % 2 == 1) snare(t, 0.3); hat(t + beat / 2, hat); note(t + beat / 2, beat / 2, 55.0, bass) } }.find(), grid(bpm, 0.4))
            check("reggaeton $bpm", Song(rate, 30.0).apply { grid(bpm, 0.4).forEachIndexed { i, t -> kick(t); if (i % 2 == 0) { snare(t + 0.75 * beat); snare(t + 1.5 * beat) }; hat(t + beat / 2) } }.find(), grid(bpm, 0.4))
        }
    }

    @Test fun `yang tidak punya ketukan tidak diberi tanda`() {
        for (seed in 1..4) assertEquals("Bicara $seed", 0, Song(rate, 30.0).apply {
            val d = Random(seed); var t = 0.3
            while (t < 29) { val l = d.nextDouble(0.08, 0.28); note(t, l, d.nextDouble(100.0, 180.0), 0.3); if (d.nextInt(3) == 0) hat(t, 0.2); t += l + if (d.nextInt(6) == 0) d.nextDouble(0.3, 0.9) else d.nextDouble(0.01, 0.08) }
        }.find().size)
        assertEquals("Derau", 0, Song(rate, 30.0).apply { for (i in pcm.indices) pcm[i] = dice.nextDouble(-0.3, 0.3).toFloat() }.find().size)
        assertEquals("Satu nada", 0, Song(rate, 30.0).apply { note(0.0, 30.0, 220.0) }.find().size)
        assertEquals("Hening", 0, Song(rate, 10.0).find().size); assertEquals("Terlalu pendek", 0, song(120.0, 0.1, 2.0).find().size)
    }

    /** Ketukan setiap 0,5 detik mulai 0,3 detik, di musik yang dipotong 1 detik di awalnya dan mulai di detik 2. */
    private fun withMusic(main: List<Layer>, step: Int = 2, shift: Int = 0, speed: Int = 100): Project {
        val p = project(main, listOf(Layer("lagu", LayerType.AUDIO, "lagu", sourceIn = S, sourceOut = 21 * S, start = 2 * S, mediaId = "l", beatStep = step, beatShift = shift, speedPercent = speed)))
        return p.copy(media = p.media + Media("l", MediaType.AUDIO, "lagu.mp3", "contoh:lagu", 30 * S, hasAudio = true, beats = List(59) { 3 * S / 10 + it * S / 2 }))
    }
    private fun Project.marks() = marksOf(root.find("lagu")!!).map { it.toDouble() / S }

    @Test fun `tanda mengikuti potongan, kecepatan, jarak, dan geserannya`() {
        val p = withMusic(listOf(clip("a", 30.0)))
        assertEquals(listOf(2.3, 2.8, 3.3), p.marks().take(3)); assertEquals(40, p.marks().size)
        near(0.25, withMusic(listOf(clip("a", 30.0)), step = 1).marks().let { it[1] - it[0] }, 0.02); near(2.0, withMusic(listOf(clip("a", 30.0)), step = 8).marks().let { it[1] - it[0] }, 0.02)
        near(2.55, withMusic(listOf(clip("a", 30.0)), shift = 1).marks().first { it > 2.3 }, 0.02); near(0.25, withMusic(listOf(clip("a", 30.0)), speed = 200).marks().let { it[1] - it[0] }, 0.02)
        assertTrue(withMusic(listOf(clip("a", 30.0)), step = 0).marks().isEmpty())
        assertTrue("Semua di batas frame", p.marksOf(p.root.find("lagu")!!).all { it % p.frame == 0L })
        val cut = p.split(ROOT, "lagu", 10 * S); assertEquals("Setelah dipotong tetap sama", p.marks(), cut.root.layers.flatMap(cut::marksOf).map { it.toDouble() / S }.sorted())
        assertTrue("Klip lain menempel", p.marksOf(p.root.find("lagu")!!).all { it in p.snapPoints(ROOT, "a") }); assertTrue("Musiknya sendiri tidak", p.marksOf(p.root.find("lagu")!!)[3] !in p.snapPoints(ROOT, "lagu"))
    }

    @Test fun `potongan dipindah ke ketukan terdekat`() {
        val p = withMusic(listOf(clip("a", 3.1), clip("b", 1.1), clip("c", 0.2), clip("d", 2.6, from = 57.0).copy(speedPercent = 150), clip("e", 40.0), clip("f", 2.0)))
        val e = p.cutsToBeats(ROOT, "lagu"); val marks = e.project.marksOf(e.project.root.find("lagu")!!)
        for (id in listOf("a", "b", "c", "d")) assertTrue("$id di ${e.project.root.endOf(id, 30).toDouble() / S}", e.project.root.endOf(id, 30) in marks)
        near(3.3, e.project.root.endOf("a", 30).toDouble() / S, 0.02); assertTrue("Tidak ada klip yang habis", e.project.root.mainTrack.all { it.duration(30) >= p.frame })
        near(40.0, e.project.len("e")); assertEquals("Yang jauh dari musiknya dibiarkan", "Moved 4 cuts to the beat.", e.note)
        assertTrue("Sudah pas", e.project.cutsToBeats(ROOT, "lagu").let { it.project == e.project && it.note!!.startsWith("Nothing") })
        val locked = withMusic(listOf(clip("a", 3.1).copy(locked = true), clip("b", 1.0), clip("c", 1.0))).cutsToBeats(ROOT, "lagu").project; near(3.1, locked.len("a")); assertTrue(locked.root.endOf("b", 30) in locked.marksOf(locked.root.find("lagu")!!))
        // Filenya sudah habis di kanan, jadi klipnya dipendekkan ke ketukan sebelumnya.
        val short = withMusic(listOf(clip("a", 3.2, from = 56.8), clip("b", 2.0))).cutsToBeats(ROOT, "lagu").project; near(2.8, short.len("a"), 0.02)
    }
}
