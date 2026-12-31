package id.arunika.citra.engine

import id.arunika.citra.core.RATE
import id.arunika.citra.core.fromMicros
import id.arunika.citra.core.toMicros
import kotlin.math.abs

/**
 * Jadwal tampil frame. Frame yang belum siap pada waktunya dihitung terlambat.
 * Frame yang sudah lewat satu giliran penuh dilompati, seperti pemutar sungguhan, dan tetap dihitung terlambat.
 */
class Pace(private val start: Long, private val total: Int, fps: Int) {
    private val period = 1_000_000_000L / fps
    private var next = 0
    var late = 0; private set
    var skipped = 0; private set

    fun due(frame: Int): Long = start + frame * period

    /** Frame berikutnya yang masih layak digambar, atau null kalau sudah selesai. */
    fun next(now: Long): Int? {
        while (next < total && now > due(next) + period) { late++; skipped++; next++ }
        return if (next < total) next++ else null
    }

    fun ready(frame: Int, now: Long) { if (now > due(frame)) late++ }
}

/** Nomor frame dari kotak hitam putih di video uji. Yang dibaca nilai merah dari setiap piksel RGBA. */
fun frameNumber(cells: ByteArray): Int = (0 until STRIP_BITS).sumOf { if (lit(cells, it)) 1 shl it else 0 }
fun isFlash(cells: ByteArray): Boolean = lit(cells, STRIP_BITS)
private fun lit(cells: ByteArray, i: Int) = (cells[i * 4].toInt() and 0xFF) > 127

/** Untuk setiap kilat: berapa mikrodetik bunyinya datang sesudahnya. Null kalau tidak ada bunyi dalam setengah detik. */
fun soundDelays(flashesUs: List<Long>, onsets: List<Long>): List<Long?> = flashesUs.map { flash ->
    onsets.map { it * 1_000_000 / RATE - flash }.minByOrNull { abs(it) }?.takeIf { abs(it) < 500_000 }
}

/** Sisi kotak yang dirata-rata, dalam piksel gambar 540p. */
private const val CELL = 20

/**
 * Beda dua gambar, dalam skala 0 sampai 255. [mean] dan [worst] adalah rata-rata dan yang terbesar dari semua kotak, dan ([x], [y]) letak kotak terburuk itu
 * dari kiri atas dalam persen. [shift] adalah geseran merah, hijau, dan biru: positif berarti gambar kedua lebih terang.
 */
class Difference(val mean: Double, val worst: Double, val x: Int, val y: Int, val shift: List<Double>) {
    /** Batasnya di atas sisa kompresi, tetapi di bawah salah frame, layer yang bergeser, atau warna yang salah dibaca. */
    val same: Boolean get() = mean <= MAX_MEAN && worst <= MAX_WORST

    companion object { const val MAX_MEAN = 4; const val MAX_WORST = 24 }
}

/**
 * Membandingkan dua gambar RGBA selebar [width], baris teratas lebih dulu. Dibandingkan per kotak, bukan per piksel,
 * karena kompresi video mengubah hampir setiap piksel tanpa terlihat.
 */
fun difference(a: ByteArray, b: ByteArray, width: Int): Difference {
    require(a.size == b.size)
    val height = a.size / 4 / width
    val shift = DoubleArray(3)
    var total = 0.0
    var worst = 0.0
    var at = 0 to 0
    val columns = width / CELL
    val rows = height / CELL
    for (row in 0 until rows) for (column in 0 until columns) for (c in 0..2) {
        var sum = 0
        for (y in row * CELL until (row + 1) * CELL) for (x in column * CELL until (column + 1) * CELL) {
            val i = (y * width + x) * 4 + c
            sum += (b[i].toInt() and 0xFF) - (a[i].toInt() and 0xFF)
        }
        val d = sum.toDouble() / (CELL * CELL)
        shift[c] += d; total += abs(d)
        if (abs(d) > worst) { worst = abs(d); at = (column * 2 + 1) * 50 / columns to (row * 2 + 1) * 50 / rows }
    }
    val cells = rows * columns
    return Difference(total / (cells * 3), worst, at.first, at.second, shift.map { it / cells })
}

/** Nilai di bawah [share] bagian dari data, misalnya 0,95. */
fun percentile(values: List<Long>, share: Double): Long =
    values.sorted().let { if (it.isEmpty()) 0 else it[((it.size - 1) * share).toInt()] }

/** Suara yang menyimpang lebih dari ini berarti sempat terputus atau pindah speaker, jadi jamnya langsung disetel ulang. */
private const val BREAK_NS = 50_000_000L

/** Waktu timeline menurut suara yang sedang keluar, mulai [from]. Diam di sana sampai suara pertamanya benar-benar terdengar. */
class SoundClock(private val from: Long) {
    /** Saat sampel pertama keluar, dalam nanodetik. */
    @Volatile private var zero = 0L
    @Volatile var running = false; private set

    /** Sampel ke-[sample] keluar pada [ns]. Selisih kecil diratakan, karena catatan Android sendiri sedikit bergoyang. */
    fun hear(sample: Long, ns: Long) {
        val now = ns - sample * 1_000_000_000 / RATE
        zero = if (!running || abs(now - zero) > BREAK_NS) now else zero + (now - zero) / 4
        running = true
    }

    fun at(ns: Long): Long = if (running) from + fromMicros((ns - zero).coerceAtLeast(0) / 1000) else from
    fun due(t: Long): Long = zero + toMicros(t - from) * 1000
}
