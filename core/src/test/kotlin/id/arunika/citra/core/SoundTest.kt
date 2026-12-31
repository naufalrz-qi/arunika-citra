package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class SoundTest {
    /** File buatan: isinya [wave] menurut waktu dalam detik, dan hanya bisa dibaca maju seperti decoder sungguhan. */
    private class Tone(override val rate: Int, val length: Double, val wave: (Double) -> Double) : SoundFile {
        var next = Long.MIN_VALUE
        var closed = false
        override fun read(into: FloatArray, offset: Int, at: Long, frames: Int) {
            check(!closed); check(at >= next) { "mundur dari $next ke $at" }; next = at + frames
            for (i in 0 until frames) { val t = (at + i).toDouble() / rate; if (t >= 0 && t < length) for (side in 0..1) into[(offset + i) * 2 + side] = wave(t).toFloat() }
        }
        override fun release() { closed = true }
    }

    private val opened = mutableListOf<Pair<Tone, Long>>()
    private fun Project.mixer(rate: Int = RATE, wave: (Double) -> Double) = Mixer(strands(ROOT), { m, from -> Tone(rate, m.duration.toDouble() / S, wave).also { opened += it to from } }, { _, e -> throw e })

    /** Saluran kiri antara dua waktu, dibaca per blok seperti pemutarnya. */
    private fun Mixer.left(from: Double, to: Double, block: Int = 1000): FloatArray {
        val a = Math.round(from * RATE); val all = FloatArray((Math.round(to * RATE) - a).toInt())
        for (i in all.indices step block) { val out = FloatArray(block * 2); mix(out, a + i, block); for (k in 0 until minOf(block, all.size - i)) { all[i + k] = out[k * 2]; assertEquals("kiri dan kanan sama", out[k * 2], out[k * 2 + 1], 0f) } }
        return all
    }
    private fun sine(hz: Double) = { t: Double -> 0.5 * sin(2 * PI * hz * t) }
    /** Kuatnya nada [hz], 1 untuk gelombang penuh. */
    private fun FloatArray.level(hz: Double): Double {
        var a = 0.0; var b = 0.0
        for (i in indices) { val w = 1 - cos(2 * PI * i / size); a += this[i] * w * sin(2 * PI * hz * i / RATE); b += this[i] * w * cos(2 * PI * hz * i / RATE) }
        return hypot(a, b) * 2 / size
    }
    private fun FloatArray.peak() = maxOf { abs(it) }

    @Test fun `48 kHz tanpa perubahan lewat persis apa adanya`() {
        val m = project(listOf(clip("a", 4.0, from = 2.0))).mixer(wave = sine(440.0))
        val out = m.left(0.0, 1.0); for (i in out.indices step 97) assertEquals(0.5 * sin(2 * PI * 440 * (2 + i / 48000.0)), out[i].toDouble(), 1e-6)
    }

    @Test fun `44,1 kHz ke 48 kHz menjaga nada dan tidak menambah bunyi lain`() {
        for (hz in listOf(1000.0, 10_000.0)) {
            val out = project(listOf(clip("a", 4.0, from = 1.0))).mixer(44_100, sine(hz)).left(0.5, 1.5)
            assertEquals("$hz Hz", 0.5, out.level(hz), 0.005)
            assertTrue("bayangan ${out.level(48_000 - (44_100 - hz))}", out.level(48_000 - (44_100 - hz)) < 0.0015)
        }
    }

    @Test fun `kecepatan mengubah nada`() {
        for ((percent, hz) in listOf(25 to 250.0, 50 to 500.0, 200 to 2000.0, 400 to 4000.0)) for (rate in listOf(44_100, 48_000)) {
            val out = project(listOf(clip("a", 20.0).copy(speedPercent = percent))).mixer(rate, sine(1000.0)).left(1.0, 2.0)
            assertEquals("$percent% di $rate", 0.5, out.level(hz), 0.005); assertTrue(out.level(1000.0) < 0.002)
        }
        // Nada 18 kHz di 2x akan menjadi 36 kHz. Tanpa penyaring, bunyinya berbalik menjadi 12 kHz.
        assertTrue(project(listOf(clip("a", 20.0).copy(speedPercent = 200))).mixer(48_000, sine(18_000.0)).left(1.0, 2.0).peak() < 0.01)
    }

    @Test fun `potongan, urutan klip, dan akhir proyek tepat sampai sampelnya`() {
        // Isi file adalah waktunya sendiri, jadi setiap sampel ketahuan berasal dari detik berapa.
        val music = Layer("l", LayerType.AUDIO, "l", sourceOut = 50 * S, start = 6 * S, mediaId = "m")
        val p = project(listOf(clip("a", 2.0, from = 5.0), clip("b", 3.0, from = 20.0).copy(speedPercent = 150), clip("c", 3.0, from = 40.0).copy(volume = 0f)), listOf(music.copy(sourceIn = 10 * S)))
        assertEquals(7.0, p.total(), 1e-9)
        val out = p.mixer { t -> t / 100 }.left(0.0, 8.0)
        fun at(s: Double) = out[Math.round(s * RATE).toInt()] * 100.0
        near(5.0, at(0.0)); near(7.0, at(2.0 - 1.0 / RATE), 2e-3); near(20.0, at(2.0), 0.35); near(20.75, at(2.5), 2e-3); near(22.25, at(3.5), 2e-3)
        near(0.0, at(4.5)); near(10.0, at(6.0), 0.2); near(10.5, at(6.5), 2e-3); near(0.0, at(7.0)); near(0.0, at(7.9))
    }

    @Test fun `volume, keyframe volume, dan fade`() {
        val fade = clip("a", 10.0).copy(volume = 0.8f, fadeIn = 2 * S, fadeOut = 4 * S)
        val out = project(listOf(fade)).mixer { 1.0 }.left(0.0, 10.0)
        for ((t, g) in listOf(0.0 to 0.0, 0.5 to 0.2, 1.0 to 0.4, 2.0 to 0.8, 5.0 to 0.8, 8.0 to 0.4, 9.5 to 0.1)) near(g, out[(t * RATE).toInt()].toDouble(), 1e-3)
        for (i in 1 until out.size) assertTrue("loncat di $i", abs(out[i] - out[i - 1]) < 1e-4)
        val keys = clip("a", 10.0).copy(keyframes = listOf(Keyframe(Prop.VOLUME, 2 * S, 0f), Keyframe(Prop.VOLUME, 4 * S, 2f)))
        val moved = project(listOf(keys)).mixer { 0.5 }.left(0.0, 6.0)
        for ((t, g) in listOf(1.0 to 0.0, 3.0 to 0.5, 5.0 to 1.0)) near(g, moved[(t * RATE).toInt()].toDouble(), 1e-3)
    }

    @Test fun `composition mengalikan kecepatan dan volume, dan memotong isinya`() {
        val p = project(listOf(clip("a", 4.0), clip("b", 4.0, from = 30.0)))
        val (g, id) = p.group(ROOT, setOf("a", "b"), "Dalam")
        val q = g.setSpeed(ROOT, id, 200).trimStart(ROOT, id, S).change(ROOT, id) { it.copy(volume = 0.5f) }
        val s = q.strands(ROOT); assertEquals(listOf(0L to S, S to 3 * S), s.map { it.from to it.to }); assertEquals(listOf(2.0, 2.0), s.map { it.speed })
        assertEquals(listOf(2 * S, 30 * S), s.map { it.sourceAt(it.from) }); assertEquals(0.5f, s[0].gainAt(0), 0f)
        near(0.5, q.mixer(wave = sine(1000.0)).left(0.2, 0.9).level(2000.0) * 2, 0.01)
    }

    @Test fun `yang disembunyikan, hilang, atau tanpa suara tidak berbunyi`() {
        val p = project(listOf(clip("a", 4.0)))
        assertEquals(1, p.strands(ROOT).size); assertEquals(0, project(listOf(clip("a", 4.0).copy(hidden = true))).strands(ROOT).size)
        assertEquals(0, p.copy(media = p.media.map { it.copy(missing = true) }).strands(ROOT).size); assertEquals(0, p.copy(media = p.media.map { it.copy(hasAudio = false) }).strands(ROOT).size)
    }

    @Test fun `setiap file dibuka di awal potongannya, sekali, lalu ditutup`() {
        val m = project(listOf(clip("a", 1.0, from = 3.0), clip("b", 1.0, from = 9.0))).mixer { 0.1 }
        m.left(0.5, 2.0); assertEquals(listOf(seconds(3.5), 9 * S), opened.map { it.second }); assertEquals(listOf(true, false), opened.map { it.first.closed })
        m.release(); assertTrue(opened.all { it.first.closed })
    }

    @Test fun `diedit selagi diputar`() {
        val p = project(listOf(clip("a", 20.0))); val m = p.mixer { t -> t / 100 }
        m.left(0.0, 2.0); m.strands = p.change(ROOT, "a") { it.copy(volume = 0.5f) }.strands(ROOT); near(1.05, m.left(2.0, 2.2)[4800] * 100.0, 1e-3); assertEquals(1, opened.size)
        m.strands = p.trimStart(ROOT, "a", 5 * S).strands(ROOT); near(7.3, m.left(2.2, 2.4)[4800] * 100.0, 1e-3)
        m.strands = p.strands(ROOT); near(2.5, m.left(2.4, 2.6)[4800] * 100.0, 1e-3); assertEquals("mundur membuka filenya lagi", 3, opened.size)
    }

    @Test fun `file yang gagal dibuka hanya membuat hening dan dilaporkan sekali`() {
        var failed = 0
        val m = Mixer(project(listOf(clip("a", 4.0))).strands(ROOT), { _, _ -> error("rusak") }, { _, _ -> failed++ })
        assertEquals(0f, m.left(0.0, 1.0).peak(), 0f); assertEquals(1, failed)
    }
}
