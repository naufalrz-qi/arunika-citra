package id.arunika.citra.core

import kotlinx.serialization.Serializable
import java.text.Normalizer
import kotlin.math.abs

/** Potongan kata yang didengar di waktu [time]. Yang memulai kata diawali spasi, dan yang memulai baris diawali "\n". */
@Serializable
data class Heard(val time: Long, val text: String)

/** Satu baris lirik, dengan waktu di dalam file. */
@Serializable
data class LyricLine(val start: Long, val end: Long, val text: String)

/** Lirik yang didengar di satu file, dari waktu [from] sampai [to]. [lines] bisa sudah dibetulkan pengguna, sedangkan [heard] tidak pernah berubah. */
@Serializable
data class Lyrics(val from: Long, val to: Long, val heard: List<Heard>, val lines: List<LyricLine> = linesOf(heard))

/** Pengenal kata mencatat waktunya sedikit terlambat. Diukur dengan 8 lagu yang waktu barisnya sudah diketahui. */
private const val LATE = SECOND * 14 / 100
private const val LONGEST_LINE = 42
/** Di jeda yang lebih panjang dari ini, tulisannya hilang dulu sebelum baris berikutnya. */
private const val PAUSE = SECOND * 3 / 2
private const val LINGER = SECOND * 4 / 5
private const val SHORTEST_LINE = SECOND / 5
/** Cocokkan lirik butuh satu byte per pasangan huruf. */
private const val MOST_PAIRS = 40_000_000L

/**
 * Membaca hasil pengenal kata: "\u001d" memulai baris, dan setiap potongan berisi waktunya dalam 1/100 detik, "\u001f", tulisannya, lalu "\u001e".
 * [raw] berisi satu karakter per byte, karena satu huruf bisa terbagi ke beberapa potongan. [from] adalah waktu awal suaranya di dalam file.
 */
fun heard(raw: String, from: Long): List<Heard> = raw.split('\u001d').flatMap { row ->
    val found = ArrayList<Heard>()
    val bytes = StringBuilder()
    var time = 0L
    var aside = false
    for (piece in row.split('\u001e')) {
        val cut = piece.indexOf('\u001f')
        if (cut < 0) continue
        if (bytes.isEmpty()) time = piece.take(cut).toLong()
        bytes.append(piece, cut + 1, piece.length)
        val text = bytes.toString().toByteArray(Charsets.ISO_8859_1).toString(Charsets.UTF_8)
        // Huruf yang belum lengkap dan spasi yang berdiri sendiri digabung dengan potongan berikutnya.
        if (text.endsWith('\uFFFD') || text.isBlank()) continue
        bytes.clear()
        // Keterangan suara seperti [Music] dan (applause) bukan lirik.
        if (text.any { it in "[(" }) aside = true
        val clean = text.replace('\n', ' ').replace("♪", "")
        if (!aside && clean.isNotBlank()) found += Heard(from + time * SECOND / 100 - LATE, if (found.isEmpty()) "\n$clean" else clean)
        if (text.any { it in "])" }) aside = false
    }
    found
}

private class Row(val text: String, val start: Long, val last: Long)

internal fun linesOf(heard: List<Heard>): List<LyricLine> {
    val rows = ArrayList<Row>()
    fun add(row: List<Heard>) {
        val size = row.sumOf { it.text.length }
        // Dipotong di awal kata yang paling dekat ke tengah, dan lebih baik lagi kalau tepat setelah tanda baca.
        val cut = if (size <= LONGEST_LINE + 1) null else (1 until row.size).filter { i -> row[i].text[0].let { it == ' ' || it.code >= 0x2E80 } }
            .minByOrNull { i -> abs(row.take(i).sumOf { it.text.length } - size / 2) - if (row[i - 1].text.last() in ",.;:!?、。") 10 else 0 }
        if (cut == null) rows += Row(row.joinToString("") { it.text }.trim(), row.first().time, row.last().time)
        else { add(row.take(cut)); add(row.drop(cut)) }
    }
    var from = 0
    for (i in 1..heard.size) if (i == heard.size || heard[i].text[0] == '\n') { add(heard.subList(from, i)); from = i }
    return timed(rows)
}

/** Setiap baris terlihat sampai baris berikutnya mulai, kecuali ada jeda panjang di antaranya. */
private fun timed(rows: List<Row>): List<LyricLine> {
    var free = 0L
    val starts = rows.map { row -> maxOf(row.start, free).also { free = it + SHORTEST_LINE } }
    return rows.mapIndexed { i, row ->
        val next = starts.getOrNull(i + 1)
        val end = if (next != null && next - row.last < PAUSE) next else row.last + LINGER
        LyricLine(starts[i], maxOf(end, starts[i] + SHORTEST_LINE).coerceAtMost(next ?: Long.MAX_VALUE), row.text)
    }
}

private fun letters(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).filter { it.isLetterOrDigit() }

/**
 * Nomor huruf di [b] yang cocok dengan setiap huruf di [a], atau -1. Urutannya selalu maju, dan ujung keduanya boleh tidak punya pasangan,
 * jadi lirik satu lagu penuh bisa dicocokkan dengan klip yang pendek.
 */
private fun match(a: String, b: String): IntArray {
    val ways = Array(a.length + 1) { ByteArray(b.length + 1) }
    var above = IntArray(b.length + 1)
    var best = 0; var i = 0; var j = 0
    for (y in 1..a.length) {
        val row = IntArray(b.length + 1)
        for (x in 1..b.length) {
            val same = a[y - 1] == b[x - 1]
            val both = above[x - 1] + if (same) 2 else -1
            val skip = maxOf(above[x], row[x - 1]) - 1
            row[x] = maxOf(both, skip)
            ways[y][x] = if (both >= skip) (if (same) 1 else 4) else if (above[x] >= row[x - 1]) 2 else 3
            if ((y == a.length || x == b.length) && row[x] > best) { best = row[x]; i = y; j = x }
        }
        above = row
    }
    val found = IntArray(a.length) { -1 }
    while (i > 0 && j > 0) when (ways[i][j].toInt()) { 1 -> found[--i] = --j; 4 -> { i--; j-- }; 2 -> i--; else -> j-- }
    return found
}

/** Mengganti tulisannya dengan [text], satu baris lirik per baris. Waktunya dicari dengan mencocokkan hurufnya dengan yang didengar. */
fun Lyrics.retext(text: String): Lyrics {
    val rows = text.lines().map { it.trim() }.filter { letters(it).isNotEmpty() }
    val parts = heard.map { letters(it.text) }
    val times = heard.flatMapIndexed { i, h -> List(parts[i].length) { h.time } }
    val sung = parts.joinToString("")
    val written = rows.map { letters(it) }
    val all = written.joinToString("")
    if (all.length.toLong() * sung.length > MOST_PAIRS) throw EditRejected("These lyrics are too long to match at once. Split the sound into shorter clips first.")
    val found = match(all, sung)
    val starts = arrayOfNulls<Long>(rows.size)
    val lasts = arrayOfNulls<Long>(rows.size)
    var at = 0
    for ((k, w) in written.withIndex()) {
        val mine = at until at + w.length
        // Baris yang hanya kebetulan punya beberapa huruf yang sama tidak dihitung.
        if (mine.count { found[it] >= 0 } * 3 >= w.length) {
            val first = mine.firstOrNull { found[it] >= 0 && it + 1 < all.length && found[it + 1] == found[it] + 1 }
            // Huruf yang terlewat di awal baris kira-kira butuh 0,05 detik.
            if (first != null) starts[k] = times[found[first]] - (first - at) * SECOND / 20
            lasts[k] = mine.lastOrNull { found[it] >= 0 }?.let { times[found[it]] }
        }
        at += w.length
    }
    val known = starts.indices.filter { starts[it] != null }
    if (known.isEmpty()) throw EditRejected("These lyrics don't match what was heard, so their timing is unknown.")
    val lines = rows.mapIndexedNotNull { k, row ->
        val before = known.lastOrNull { it <= k }
        val after = known.firstOrNull { it >= k }
        // Baris yang tidak terdengar dibagi rata di antara dua baris yang dikenali. Di ujung, satu baris dikira 3 detik,
        // dan hanya dipakai kalau di situ memang ada yang bernyanyi. Sisanya adalah lirik di luar klip.
        val start = when {
            before == null -> starts[after!!]!! - 3 * SECOND * (after - k)
            after == null -> starts[before]!! + 3 * SECOND * (k - before)
            before == after -> starts[k]!!
            else -> starts[before]!! + (starts[after]!! - starts[before]!!) * (k - before) / (after - before)
        }
        if (start < minOf(heard.first().time, starts[known.first()]!!) || start > heard.last().time) null else Row(row, maxOf(start, from), maxOf(lasts[k] ?: start, start))
    }
    return copy(lines = timed(lines))
}

private fun Project.onTimeline(l: Layer, t: Long) = l.start + roundToFrame((t - l.sourceIn) * 100 / l.speedPercent, fps)

internal fun Project.lyricMarks(l: Layer): List<Long> = media(l.mediaId)?.lyrics?.lines.orEmpty().map { it.start }.filter { it >= l.sourceIn && it < l.sourceOut }.map { onTimeline(l, it) }

/** Baris lirik yang mulai di dalam klip ini. */
fun Project.lyricsIn(l: Layer): List<LyricLine> = media(l.mediaId)?.lyrics?.lines.orEmpty().filter { it.start >= l.sourceIn && it.start < l.sourceOut }

/** Membuat satu layer teks untuk setiap baris lirik di klip [audioId], semuanya di satu baris. Teks yang dibuat sebelumnya diganti, dan gayanya dipakai lagi. */
fun Project.captions(compId: String, audioId: String): Edit {
    val c = composition(compId)
    val l = c.find(audioId)!!.copy(start = c.startOf(audioId, fps))
    val old = c.layers.filter { it.captionOf == audioId }
    val look = old.firstOrNull() ?: Layer("", LayerType.TEXT, "", sourceOut = frame, y = 0.8f, width = 0.9f, text = TextStyle("", size = 0.045f, bold = true, strokeWidth = 0.004f))
    val row = newId()
    val new = lyricsIn(l).map { line ->
        val start = onTimeline(l, line.start)
        look.copy(
            id = newId(), name = line.text.take(24), start = start, sourceIn = 0, sourceOut = (onTimeline(l, minOf(line.end, l.sourceOut)) - start).coerceAtLeast(frame),
            row = row, captionOf = audioId, anchorClipId = null, hidden = false, locked = false, text = look.text!!.copy(text = line.text),
        )
    }
    if (new.isEmpty()) return Edit(this, "No words were found in this clip.")
    val done = edit(compId) { k ->
        val rest = k.layers - old.toSet()
        val at = old.firstOrNull()?.let { k.layers.indexOf(it) } ?: rest.size
        k.copy(layers = rest.take(at) + new + rest.drop(at))
    }
    return Edit(done, "${if (old.isEmpty()) "Added" else "Updated"} ${count(new.size, "line")} of text.")
}

/** Membetulkan lirik di klip [audioId]. Teks yang sudah dibuat dari lirik itu ikut diganti. */
fun Project.retext(compId: String, audioId: String, text: String): Edit {
    val l = composition(compId).find(audioId)!!
    val p = copy(media = media.map { if (it.id == l.mediaId) it.copy(lyrics = it.lyrics?.retext(text)) else it })
    return if (composition(compId).layers.any { it.captionOf == audioId }) p.captions(compId, audioId) else Edit(p)
}
