package id.arunika.citra.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Ukuran gambar kecil yang dibandingkan. */
const val SCENE_WIDTH = 64
const val SCENE_HEIGHT = 36
/** Setiap 4 x 4 piksel dirata-rata, supaya bintik dan goyangan kecil tidak dihitung. */
private const val BLOCK = 4
/** Perubahan dibandingkan dengan sekian frame di kiri dan kanannya. */
private const val AROUND = 6
/** Kilatan lampu paling lama sekian frame. */
private const val FLASH = 5
/** Beda terkecil yang dianggap ganti scene, dari 0 sampai 255. */
private const val LEAST = 9f
/** Scene yang lebih pendek dari ini tidak dihitung. */
private const val SHORTEST = SECOND / 4

/**
 * Mencari pergantian scene. Setiap frame video dimasukkan berurutan lewat [add], lalu [cuts] dipanggil di akhir.
 *
 * Yang dicari adalah perubahan yang jauh lebih besar daripada perubahan di frame sekitarnya, jadi kamera yang bergerak cepat
 * tidak dianggap ganti scene. Kilatan juga tidak, karena gambarnya kembali seperti semula.
 * ponytail: hanya potongan langsung yang ditemukan. Scene yang berganti lewat crossfade panjang butuh pembanding antar frame yang berjauhan.
 */
class SceneFinder {
    private val times = ArrayList<Long>()
    /** Hanya belasan frame terakhir yang disimpan, supaya video sejam pun tidak memenuhi memori. */
    private val frames = ArrayList<ByteArray?>()
    private val change = ArrayList<Float>()
    private val found = ArrayList<Long>()
    private var checked = 1

    /** [rgba] adalah gambar [SCENE_WIDTH] x [SCENE_HEIGHT], 4 byte per piksel. */
    fun add(time: Long, rgba: ByteArray) {
        val across = SCENE_WIDTH / BLOCK
        val sums = IntArray(across * (SCENE_HEIGHT / BLOCK) * 3)
        for (y in 0 until SCENE_HEIGHT) for (x in 0 until SCENE_WIDTH) for (c in 0..2)
            sums[(y / BLOCK * across + x / BLOCK) * 3 + c] += rgba[(y * SCENE_WIDTH + x) * 4 + c].toInt() and 255
        times += time; frames += ByteArray(sums.size) { (sums[it] / (BLOCK * BLOCK)).toByte() }
        val last = frames.lastIndex
        change += if (last == 0) 0f else gap(last - 1, last)
        while (checked + AROUND <= last) check(checked++)
        if (last > 2 * AROUND) frames[last - 2 * AROUND - 1] = null
    }

    private fun gap(i: Int, j: Int): Float {
        val a = frames[i]!!
        val b = frames[j]!!
        var sum = 0
        for (k in a.indices) sum += abs((a[k].toInt() and 255) - (b[k].toInt() and 255))
        return sum.toFloat() / a.size
    }

    private fun check(i: Int) {
        val n = frames.size
        val near = (max(1, i - AROUND)..min(n - 1, i + AROUND)).filter { it != i }
        if (change[i] < LEAST || near.isEmpty() || near.any { change[it] > change[i] }) return
        if (change[i] < LEAST / 2 + 3 * near.map { change[it] }.average()) return
        // Setelah kilatan gambarnya kembali, dan sebelum kilatan gambarnya masih sama dengan sesudahnya.
        if ((i..min(n - 1, i + FLASH)).any { gap(i - 1, it) < change[i] / 2 } || (max(0, i - 1 - FLASH) until i).any { gap(it, i) < change[i] / 2 }) return
        if (times[i] - (found.lastOrNull() ?: times[0]) >= SHORTEST) found += times[i]
    }

    /** Waktu frame pertama setiap scene baru. Awal video tidak dihitung. */
    fun cuts(): List<Long> {
        while (checked < frames.size) check(checked++)
        return found
    }
}

/** Dibulatkan ke atas, supaya frame terakhir scene lama tidak ikut di awal klip yang dipotong di sana. */
internal fun Project.sceneMarks(l: Layer): List<Long> = media(l.mediaId)?.scenes.orEmpty().filter { it > l.sourceIn && it < l.sourceOut }
    .map { l.start - floorToFrame(-((it - l.sourceIn) * 100 / l.speedPercent), fps) }

/** Memotong klip di setiap pergantian scene. */
fun Project.splitAtScenes(compId: String, layerId: String): Edit {
    val l = composition(compId).find(layerId)!!
    val start = composition(compId).startOf(layerId, fps)
    var p = this
    var right = layerId
    var pieces = 1
    for (at in sceneMarks(l.copy(start = start))) {
        if (at <= p.composition(compId).startOf(right, fps) || at >= p.composition(compId).endOf(right, fps)) continue
        val before = p.composition(compId).all.map { it.id }.toSet()
        p = p.split(compId, right, at)
        right = p.composition(compId).all.first { it.id !in before }.id
        pieces++
    }
    return Edit(p, if (pieces == 1) "There is no scene change inside this clip." else "Split into $pieces clips.")
}
