package id.arunika.citra.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import id.arunika.citra.R
import kotlin.concurrent.thread

private const val CHANNEL = "export"
private const val RUNNING = 1
private const val RESULT = 2
private const val CANCEL = "cancel"
/** Android 15 ke atas memberi paling lama 6 jam per hari untuk layanan jenis ini. */
private const val LIMIT_MS = 6 * 3_600_000L

/** Menjaga [Export.current] tetap jalan saat aplikasi diminimalkan, dengan notifikasi kemajuan dan tombol batal. */
class ExportService : Service() {
    private val notes by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val job = Export.current?.takeIf { it.running }
        when {
            // Tombol di notifikasi yang sudah basi.
            job == null -> stopSelf()
            intent?.action == CANCEL -> job.cancel()
            else -> begin(job)
        }
        return START_NOT_STICKY
    }

    private fun begin(job: Export) {
        notes.createNotificationChannel(NotificationChannel(CHANNEL, "Export", NotificationManager.IMPORTANCE_LOW))
        notes.cancel(RESULT)
        // Jenis mediaProcessing baru ada sejak Android 15. Sebelumnya, mengolah file di HP termasuk dataSync.
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        try { startForeground(RUNNING, working(job, 0f), type) } catch (e: RuntimeException) { job.refused(this, e); return stopSelf() }
        thread(name = "export") { work(job) }
    }

    private fun work(job: Export) {
        // Layanan latar depan tidak menahan CPU. Tanpa ini, export berhenti saat layar mati.
        val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ArunikaCitra:export")
        awake.acquire(LIMIT_MS)
        var shown = 0L
        try {
            job.work(this) {
                // Android membuang notifikasi yang terlalu sering diperbarui.
                val now = SystemClock.elapsedRealtime()
                if (now - shown >= 500 && !job.stopping) { shown = now; notes.notify(RUNNING, working(job, it)) }
            }
        } finally {
            stopForeground(STOP_FOREGROUND_REMOVE)
            notes.cancel(RUNNING)
            result(job)?.let { notes.notify(RESULT, it) }
            if (awake.isHeld) awake.release()
            stopSelf()
            // Paling akhir, supaya export berikutnya tidak ikut dihentikan oleh baris di atas.
            job.finish()
        }
    }

    private fun base(title: String, text: String): Notification.Builder {
        val open = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ikon_notifikasi).setContentTitle(title).setContentText(text).setContentIntent(open)
    }

    private fun working(job: Export, done: Float): Notification {
        val percent = (done * 100).toInt()
        val cancel = PendingIntent.getService(this, 0, Intent(this, ExportService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE)
        return base("Exporting “${job.project.name}”", "$percent%").setProgress(100, percent, false).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ikon_notifikasi), "Cancel", cancel).build()).build()
    }

    /** Null kalau pengguna membatalkannya. */
    private fun result(job: Export): Notification? {
        val (title, text) = when {
            job.saved != null -> "Export complete" to "“${job.project.name}” is in ${job.saved}."
            job.problem != null -> "Export failed" to job.problem!!
            else -> return null
        }
        return base(title, text).setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).build()
    }

    /** Hanya dipanggil Android 15 ke atas. Layanannya harus berhenti dalam beberapa detik. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Export.current?.cancel("Android stopped this export because the app exported in the background for 6 hours today. Keep the app open and try again.")
        stopSelf()
    }

    companion object {
        /** Hasilnya sudah terlihat di layar, jadi notifikasinya tidak perlu lagi. */
        fun seen(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(RESULT)
    }
}
