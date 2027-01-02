package id.arunika.citra.engine

import android.content.Context
import android.os.Handler
import id.arunika.citra.core.Media
import id.arunika.citra.core.Project
import id.arunika.citra.core.Smooth
import id.arunika.citra.core.VideoNeed
import id.arunika.citra.core.frameTicks
import id.arunika.citra.core.toMicros
import id.arunika.citra.core.videoNeeds
import id.arunika.citra.render.Assets
import java.io.File

/** Decoder yang tetap terbuka setelah tidak dipakai, supaya geser bolak-balik di sambungan dua klip tidak membukanya berulang kali. */
private const val IDLE = 1
/** Decoder yang boleh dibuka lebih awal untuk klip berikutnya. */
private const val EARLY = 2
private const val RETRY_NS = 1_000_000_000L

/**
 * Decoder yang sedang terbuka, satu untuk setiap video yang tampil. Hanya dipakai dari thread GPU.
 * [fps] menentukan jarak antarframe. Kalau kosong, mengikuti proyeknya.
 */
class Videos(private val context: Context, private val assets: Assets, private val callbacks: Handler, private val fps: Int? = null, private val onFail: (Media, Throwable) -> Unit = { _, _ -> }) {
    /** [last] memegang gambar terakhir selama penggantinya belum punya gambar. */
    private class Slot(var source: VideoSource) {
        var last: VideoSource? = null
        var opened = System.nanoTime()
        var seen = 0
        var early = false
        var failed = false
    }

    private val slots = LinkedHashMap<String, Slot>()
    private val smoother = lazy { Smoother() }
    private var round = 0
    /** Sampai frame ini, videonya sudah disiapkan. */
    private var edge = 0L

    /** Video yang tidak bisa diputar di frame terakhir. Gambar terakhirnya ditahan. */
    var stuck = 0; private set
    /** Total waktu menunggu decoder, untuk membedakan decoder yang lambat dari GPU yang lambat. */
    var waitedNs = 0L; private set
    val name: String get() = slots.values.firstOrNull()?.source?.name ?: "none"

    /** Decoder yang punya gambar untuk video ini. */
    operator fun get(key: String): VideoSource? = slots[key]?.let { s -> s.source.takeIf { it.filled } ?: s.last }

    private fun VideoSource.want(v: VideoNeed) { pairs = v.layer.smooth != Smooth.OFF; prepare(toMicros(v.source)) }

    private fun frame(p: Project) = frameTicks(fps ?: p.fps)

    /** Memasang gambar semua video di frame ke-[n]. False kalau ada yang belum siap dalam [waitNs]. Yang gagal tidak ditunggu. */
    fun show(p: Project, compId: String, n: Long, waitNs: Long): Boolean {
        val began = System.nanoTime()
        val needs = p.videoNeeds(compId, n * frame(p))
        round++
        // Semua diminta dulu baru ditunggu, supaya decoder-nya bekerja bersamaan.
        for (v in needs) slot(p, v, needs).apply { seen = round; early = false; source.want(v) }
        var ready = true
        stuck = 0
        for (v in needs) {
            val s = slots.getValue(v.key)
            val ok = s.source.latch(toMicros(v.source), if (s.failed) 0 else began + waitNs - System.nanoTime(), if (s.source.pairs) smoother.value else null)
            // Selama frame barunya belum siap, gambar buatan yang terakhir tetap dipakai.
            if (ok || !s.source.pairs) s.source.smooth(toMicros(v.source), v.layer.smooth, smoother)
            if (s.source.filled) { s.last?.release(); s.last = null }
            val e = s.source.error
            if (e != null && !s.failed) { s.failed = true; onFail(p.media(v.layer.mediaId)!!, e) }
            if (ok) s.failed = false else if (s.failed) stuck++ else ready = false
        }
        waitedNs += System.nanoTime() - began
        // Kalau ada yang tidak kebagian, semua decoder yang tidak sedang tampil dilepas untuknya.
        val idle = slots.entries.filter { (_, s) -> s.seen != round && (stuck > 0 || !s.early) }.sortedBy { it.value.seen }
        for ((key, s) in idle.dropLast(if (stuck > 0) 0 else IDLE)) { close(s); slots -= key }
        return ready
    }

    /** Dipanggil setelah frame ke-[n] tampil: menyiapkan frame berikutnya, dan membuka klip yang tampil dalam satu detik ke depan. */
    fun ahead(p: Project, compId: String, n: Long) {
        for (v in p.videoNeeds(compId, (n + 1) * frame(p))) slots[v.key]?.takeIf { it.seen == round }?.source?.want(v)
        edge = maxOf(edge, n)
        while (edge < n + (fps ?: p.fps) && soon(p, p.videoNeeds(compId, (edge + 1) * frame(p)))) edge++
    }

    /** Membuka video yang sebentar lagi tampil, langsung di gambar pertamanya. False kalau belum boleh membuka lagi. */
    private fun soon(p: Project, needs: List<VideoNeed>): Boolean {
        for (v in needs) {
            val s = slots[v.key]
            if (s != null && (s.early || s.seen == round)) continue
            if (stuck > 0 || slots.values.count { it.early } >= EARLY) return false
            slot(p, v, needs).apply { early = true; source.want(v) }
        }
        return true
    }

    /** Playhead pindah ke frame ke-[n], jadi yang tadinya disiapkan belum tentu dibutuhkan lagi. */
    fun moved(n: Long) { for (s in slots.values) s.early = false; edge = n }

    private fun slot(p: Project, v: VideoNeed, needs: List<VideoNeed>): Slot {
        val uri = p.media(v.layer.mediaId)!!.uri
        var file = assets.proxies[uri] ?: uri
        val s = slots.getOrPut(v.key) { spare(file, needs) ?: Slot(VideoSource(context, file, callbacks)) }
        val now = System.nanoTime()
        val again = s.source.error != null && now - s.opened > RETRY_NS
        // Android boleh membuang proxy saat HP penuh. Kalau itu terjadi, kembali ke file asli.
        if (again && file != uri && !File(file).exists()) { assets.proxies -= uri; file = uri }
        if (s.source.file != file || again) {
            if (s.source.filled) { s.last?.release(); s.last = s.source } else s.source.release()
            s.source = VideoSource(context, file, callbacks); s.opened = now
        }
        return s
    }

    /**
     * Klip lain dari file yang sama, misalnya hasil split, meneruskan decoder yang menganggur.
     * Pindah posisi jauh lebih cepat daripada membuka decoder baru.
     */
    private fun spare(file: String, needs: List<VideoNeed>): Slot? =
        slots.entries.find { (key, s) -> s.source.file == file && s.source.error == null && s.seen != round && !s.early && needs.none { it.key == key } }?.let { slots.remove(it.key) }

    private fun close(s: Slot) { s.source.release(); s.last?.release() }

    /** Ditunggu sampai semua decoder-nya benar-benar lepas. */
    fun release() {
        slots.values.forEach(::close)
        slots.values.forEach { it.source.join(); it.last?.join() }
        slots.clear()
        if (smoother.isInitialized()) smoother.value.release()
    }
}
