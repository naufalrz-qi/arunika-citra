package id.arunika.citra

import android.content.Context
import android.os.Build
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit

private fun now() = "${Instant.now().truncatedTo(ChronoUnit.MILLIS)}"
private fun device() = "Arunika Citra ${BuildConfig.VERSION_NAME}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}"

/** Menyimpan crash terakhir di HP, supaya bisa dibagikan manual dari Pengaturan. */
object CrashLog {
    private fun file(c: Context) = File(c.filesDir, "crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file(app).writeText("${device()}\n${now()} (UTC)\n\n${error.stackTraceToString()}") }
            EventLog.add(app, "crash", "$error")
            previous?.uncaughtException(thread, error)
        }
    }

    fun read(c: Context): String? = file(c).takeIf { it.exists() }?.readText()
    fun clear(c: Context) { file(c).delete() }
}

/**
 * Catatan buka, simpan, export, dan error beserta waktunya dalam UTC. Hanya keluar dari HP kalau dibagikan pengguna,
 * jadi yang ditulis ID proyek, bukan namanya.
 */
object EventLog {
    /** Muat dibagikan sebagai teks: Android menolak kiriman antaraplikasi yang mendekati 1 MB. */
    private const val LIMIT = 100_000L

    private fun file(c: Context) = File(c.filesDir, "events.txt")

    /** Kegagalan mencatat tidak boleh menggagalkan pekerjaan yang sedang dicatat. */
    @Synchronized fun add(c: Context, what: String, detail: String) {
        runCatching {
            val f = file(c)
            if (f.length() > LIMIT) f.writeText(f.readText().takeLast(LIMIT.toInt() / 2).substringAfter('\n'))
            f.appendText("${now()} $what: ${detail.replace('\n', ' ')}\n")
        }
    }

    @Synchronized fun read(c: Context): String = "${device()}\nTimes are in UTC\n\n" + (file(c).takeIf { it.exists() }?.readText() ?: "")
}
