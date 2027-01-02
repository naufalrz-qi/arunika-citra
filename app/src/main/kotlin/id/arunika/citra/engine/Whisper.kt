package id.arunika.citra.engine

import android.content.Context
import android.content.res.AssetManager
import android.net.Uri
import id.arunika.citra.core.Heard
import id.arunika.citra.core.Lyrics
import id.arunika.citra.core.Media
import id.arunika.citra.core.SECOND
import id.arunika.citra.core.SPEECH_RATE
import id.arunika.citra.core.heard
import java.io.File

/** Suara didengarkan per bagian sepanjang ini, supaya suara berjam-jam tetap muat di memori. ponytail: kata tepat di batasnya bisa terpotong. */
private const val PART = 600 * SECOND

/**
 * Lirik di file [m] dari waktu [from] sampai [to]. Semuanya dikerjakan di HP, karena modelnya ada di dalam APK.
 * ponytail: bahasanya ditebak dari 30 detik pertama. Kalau sering salah, tambahkan pilihan bahasa.
 */
fun findLyrics(context: Context, m: Media, from: Long, to: Long, alive: (Float) -> Unit): Lyrics {
    val found = ArrayList<Heard>()
    for (at in from until to step PART) {
        val end = minOf(at + PART, to)
        val source = AudioSource(at) { it.setDataSource(context, Uri.parse(m.uri), null) }
        val sound = try { source.speech(at, end) { alive(0f) } } finally { source.release() }
        found += Whisper { done -> alive(((at - from) + (end - at) * done) / (to - from)) }.words(context, sound, at)
    }
    return Lyrics(from, to, found)
}

/** Pengenal kata whisper.cpp. [alive] dipanggil sebelum setiap 30 detik suara, dan boleh melempar untuk membatalkannya. */
class Whisper(private val alive: (Float) -> Unit) {
    /** [sound] berisi satu saluran, [SPEECH_RATE] sampel per detik. */
    fun words(context: Context, sound: FloatArray, from: Long): List<Heard> {
        System.loadLibrary("lyrics")
        return heard(listen(context.assets, context.applicationInfo.nativeLibraryDir, sound, fastCores()).toString(Charsets.ISO_8859_1), from)
    }

    private external fun listen(assets: AssetManager, libs: String, sound: FloatArray, threads: Int): ByteArray

    /** Dipanggil dari C++. */
    @Suppress("unused")
    private fun step(percent: Int) = alive(percent / 100f)
}

/** Inti prosesor yang lambat tidak dipakai, karena yang cepat harus menunggunya. */
private fun fastCores(): Int {
    val cores = Runtime.getRuntime().availableProcessors()
    val speeds = (0 until cores).mapNotNull { runCatching { File("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull() }
    return speeds.count { it > speeds.min() }.takeIf { it >= 2 } ?: cores.coerceAtMost(4)
}
