package id.arunika.citra.engine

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

/** Nilai di bawah [share] bagian dari data, misalnya 0,95. */
fun percentile(values: List<Long>, share: Double): Long =
    values.sorted().let { if (it.isEmpty()) 0 else it[((it.size - 1) * share).toInt()] }
