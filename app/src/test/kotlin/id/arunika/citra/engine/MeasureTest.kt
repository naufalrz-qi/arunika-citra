package id.arunika.citra.engine

import id.arunika.citra.core.LayerType
import id.arunika.citra.core.RATE
import id.arunika.citra.core.SECOND
import id.arunika.citra.core.itemsAt
import id.arunika.citra.core.videoNeeds
import id.arunika.citra.core.videosAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasureTest {
    private val frameUs = 1_000_000L / 30

    /** Meniru decoder yang mengeluarkan frame 0, 1, 2, dan seterusnya, lalu mencatat frame mana yang tampil. */
    private class FakeDecoder(val total: Int, val frameUs: Long) {
        val released = mutableListOf<Int>()
        var shown = -1
        private var next = 0
        private val picker = FramePicker { i, show -> released += i; if (show) shown = i }
        val shownUs get() = picker.shownUs
        fun at(us: Long): Int {
            while (!picker.settle(us)) if (next < total) { picker.offer(next, next * frameUs); next++ } else picker.end()
            return shown
        }
    }

    @Test fun `setiap waktu menampilkan frame yang tepat`() {
        val d = FakeDecoder(100, frameUs)
        for (n in 0 until 100) assertEquals(n, d.at(n * frameUs))
        assertEquals("setiap buffer dikembalikan tepat satu kali", (0 until 100).toList(), d.released)
        assertEquals(99 * frameUs, d.shownUs)
    }

    @Test fun `waktu yang melompat membuang frame di antaranya`() {
        val d = FakeDecoder(100, frameUs)
        assertEquals(0, d.at(0))
        assertEquals(10, d.at(10 * frameUs + 5))
        assertEquals("waktu yang sama tidak memajukan video", 10, d.at(10 * frameUs + 6))
        assertEquals(11, d.at(11 * frameUs))
    }

    @Test fun `setelah video habis frame terakhir ditahan`() {
        val d = FakeDecoder(5, frameUs)
        assertEquals(4, d.at(SECOND))
        assertEquals(4, d.at(2 * SECOND))
        assertEquals(listOf(0, 1, 2, 3, 4), d.released)
    }

    @Test fun `video yang mulai belakangan menampilkan frame pertamanya dulu`() {
        val shown = mutableListOf<Int>()
        val p = FramePicker { i, show -> if (show) shown += i }
        assertEquals(false, p.settle(0)); p.offer(7, 50_000)
        assertTrue(p.settle(0))
        assertEquals(listOf(7), shown)
    }

    @Test fun `smooth motion selalu mendapat dua frame di sekitar waktunya`() {
        val released = mutableListOf<Int>(); val shown = mutableListOf<Int>()
        val p = FramePicker { i, show -> released += i; if (show) shown += i }.apply { pairs = true }
        var next = 0
        fun at(us: Long): List<Int> { while (!p.settle(us)) if (next < 20) { p.offer(next, next * 100L); next++ } else p.end(); return shown.takeLast(2) }
        assertEquals(listOf(0, 1), at(0)); assertEquals(listOf(0, 1), at(99)); assertEquals("Frame yang sudah tampil tidak diulang", listOf(0, 1), shown)
        assertEquals(listOf(1, 2), at(100)); assertEquals(100L, p.shownUs); assertEquals(listOf(7, 8), at(750)); assertEquals(700L, p.shownUs)
        assertEquals("Di ujung video frame terakhir ditahan", listOf(18, 19), at(1850)); assertEquals(19, at(1900).last()); assertEquals(19, at(9000).last())
        assertEquals("Setiap buffer dikembalikan tepat satu kali", (0 until 20).toList(), released); assertEquals(listOf(0, 1, 2, 7, 8, 18, 19), shown)
    }

    @Test fun `frame yang selesai lewat jadwal dihitung terlambat satu kali`() {
        val p = Pace(1_000, 4, 10) // satu frame setiap 100 milidetik
        val ms = 1_000_000L
        assertEquals(0, p.next(0)); p.ready(0, 1_000)
        assertEquals(0, p.late)
        assertEquals(1, p.next(50 * ms)); p.ready(1, 101 * ms)
        assertEquals(1, p.late)
        // Frame 2 jatuh di 200 dan sudah lewat satu giliran penuh pada 310, jadi dilompati.
        assertEquals(3, p.next(310 * ms)); p.ready(3, 299 * ms)
        assertEquals(2, p.late); assertEquals(1, p.skipped)
        assertNull(p.next(320 * ms))
    }

    @Test fun `bip ditemukan tepat di awal setiap detik`() {
        val sound = FloatArray(5 * RATE) { beep(it.toLong()) / 32768f }
        assertEquals((0L until 5L).map { it * RATE }, onsets(sound))
        assertEquals(emptyList<Long>(), onsets(FloatArray(RATE)))
    }

    @Test fun `selisih kilat dan bunyi`() {
        val flashes = listOf(0L, 1_000_000L, 2_000_000L, 3_000_000L)
        val late = listOf(960L, RATE + 960L, 2L * RATE - 480) // 20 milidetik terlambat dua kali, lalu 10 milidetik terlalu cepat
        assertEquals(listOf(20_000L, 20_000L, -10_000L, null), soundDelays(flashes, late))
    }

    @Test fun `jeda encoder AAC dibuang supaya suara tepat waktu`() {
        // Satu paket berisi 1.024 sampel, dan isi aslinya baru mulai di paket ketiga.
        val times = (0L until 5L).map { soundTime(it * 1_024 * 1_000_000 / RATE) }
        assertEquals(listOf(null, null, 0L, 21_334L, 42_667L), times)
        assertEquals("pembulatan encoder tidak membuang paket pertama yang berisi", 0L, soundTime(42_660))
    }

    @Test fun `nomor frame dibaca dari kotak`() {
        for (n in listOf(0, 1, 30, 1799)) {
            val cells = ByteArray(STRIP_CELLS * 4)
            for (i in 0 until STRIP_BITS) if ((n shr i) and 1 == 1) cells[i * 4] = 235.toByte() else cells[i * 4] = 16
            if (n % 30 == 0) cells[STRIP_BITS * 4] = 235.toByte()
            assertEquals(n, frameNumber(cells)); assertEquals(n % 30 == 0, isFlash(cells))
        }
        assertTrue("nomor frame terakhir muat di kotaknya", TEST_FRAMES <= 1 shl STRIP_BITS)
    }

    /** GPU Mali menolak nama yang dipakai dua kali dalam satu fungsi, termasuk nama di dalam for. Compiler lain meloloskannya. */
    @Test fun `tidak ada nama yang dipakai dua kali di satu fungsi shader`() {
        val name = Regex("""\b(?:int|float|bool|[ib]?vec[234]|mat[234])\s+(\w+)\s*(?=[=;,)])""")
        for ((label, source) in listOf("vertex" to VERTEX, "gambar" to layerShader(false), "video" to layerShader(true), "efek gambar" to layerShader(false, true), "efek video" to layerShader(true, true), "pola" to TEST_PATTERN, "pasangan" to PAIR, "arah" to SEARCH, "antara" to BETWEEN, "antara vertex" to BETWEEN_VERTEX)) {
            // Setiap fungsi ditutup kurung kurawal di awal baris.
            for (body in source.split("\n}")) {
                val names = name.findAll(body.lines().filterNot { it.startsWith("uniform") || it.startsWith("in ") || it.startsWith("out ") }.joinToString("\n")).map { it.groupValues[1] }.toList()
                assertEquals("$label: ${names.groupingBy { it }.eachCount().filter { it.value > 1 }.keys}", names.distinct(), names)
            }
        }
    }

    @Test fun `suara yang terlalu keras dipotong`() {
        val out = ShortArray(3)
        toPcm(floatArrayOf(2f, -2f, 0.5f), out, 3)
        assertEquals(listOf<Short>(32767, -32768, 16384), out.toList())
    }

    @Test fun `adegan uji sesuai PRD`() {
        val p = testScene("x")
        val all = p.root.all
        assertEquals(60 * SECOND, p.duration)
        assertEquals(3, p.videosAt("root", 30 * SECOND))
        assertEquals(5, all.count { it.type == LayerType.TEXT || it.type == LayerType.SHAPE })
        assertEquals(1, all.count { it.mask != null }); assertEquals(1, all.count { it.type == LayerType.ADJUSTMENT })
        assertEquals("semua layer tampil dari awal sampai akhir", listOf(9, 9), listOf(0L, p.duration - p.frame).map { p.itemsAt("root", it).size })
    }

    @Test fun `dua klip uji bersambung dari tengah file, dan yang kedua dua kali lebih cepat`() {
        val p = cutScene("x")
        assertEquals(CUT_FRAMES * p.frame, p.duration)
        fun frames(n: Int) = p.videoNeeds("root", n * p.frame).map { (it.source / p.frame).toInt() }
        assertEquals(listOf(60), frames(0)); assertEquals(listOf(284 + 60), frames(284))
        assertEquals("di tengah transisi keduanya tampil", listOf(360, 600), frames(300))
        assertEquals(listOf(600 + 2 * 100), frames(400)); assertEquals(listOf(600 + 2 * 299), frames(599))
    }

    @Test fun `ukuran preview dan proxy genap dengan sisi pendek 540`() {
        assertEquals(540 to 960, smallSize(1080, 1920)); assertEquals(960 to 540, smallSize(3840, 2160))
        assertEquals(540 to 540, smallSize(1000, 1000)); assertEquals("sangat lebar", 1920 to 480, smallSize(4000, 1000))
        for (w in 700..900 step 7) smallSize(w, 1601).let { (a, b) -> assertTrue("$a x $b", a % 2 == 0 && b % 2 == 0) }
    }

    @Test fun `jam diam sampai suara terdengar, lalu mengikuti suara`() {
        val c = SoundClock(5 * SECOND)
        assertEquals(5 * SECOND, c.at(123_000_000_000))
        // Sampel ke-4800, yaitu 0,1 detik sesudah mulai, terdengar di detik ke-200.
        c.hear(4_800, 200_000_000_000)
        assertEquals(5 * SECOND + SECOND / 10, c.at(200_000_000_000)); assertEquals(6 * SECOND, c.at(200_900_000_000))
        assertEquals(200_900_000_000, c.due(6 * SECOND))
        assertEquals("tidak pernah mundur ke sebelum mulai", 5 * SECOND, c.at(199_000_000_000))
    }

    @Test fun `goyangan kecil diratakan, tetapi suara yang terputus langsung diikuti`() {
        val c = SoundClock(0)
        c.hear(0, 1_000_000_000)
        c.hear(RATE.toLong(), 2_008_000_000)
        assertEquals("seperempat dari 8 milidetik", 1_002_000_000, c.due(0))
        c.hear(2L * RATE, 3_502_000_000)
        assertEquals(1_502_000_000, c.due(0))
    }

    @Test fun `setelah pindah posisi frame yang dipegang dilupakan`() {
        val released = mutableListOf<Pair<Int, Boolean>>()
        val picker = FramePicker { i, show -> released += i to show }
        picker.offer(0, 0); assertEquals("frame sesudahnya belum terlihat", false, picker.settle(0))
        picker.reset(); released.clear()
        picker.offer(7, 900_000); picker.settle(950_000); picker.offer(8, 933_333); picker.settle(950_000); picker.offer(9, 966_666)
        assertTrue(picker.settle(950_000)); assertEquals(listOf(7 to false, 8 to true), released); assertEquals(933_333, picker.shownUs)
    }
}
