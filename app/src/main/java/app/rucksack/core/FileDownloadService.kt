package app.rucksack.core

import app.rucksack.core.tr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import app.rucksack.MainActivity
import app.rucksack.R
import app.rucksack.RucksackApp

/**
 * Hält Wikipedia- und Modell-Downloads am Laufen, auch im Hintergrund und bei ausgeschaltetem Bildschirm.
 * Arbeitet die Warteschlange der Reihe nach ab und zeigt Fortschritt und Tempo als Mitteilung.
 */
class FileDownloadService : Service() {
    private val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "file-download") }
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val n = notification("Downloads", tr("Wird vorbereitet …", "Preparing …"), null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, n)
        }
        acquireLocks()
        executor.execute {
            drain()
            if (stopSelfResult(startId)) releaseLocks()
        }
        return START_NOT_STICKY
    }

    private fun drain() {
        val dl = RucksackApp.instance.downloads
        var waitedForNetwork = 0L
        while (true) {
            val job = dl.nextJob()
            if (job != null) {
                waitedForNetwork = 0
                update(job.title, tr("Verbindet …", "Connecting …"), null)
                dl.run(job) { j ->
                    val text = when {
                        j.note != null -> j.note
                        else -> buildString {
                            append(formatBytes(j.done)).append(tr(" von ", " of ")).append(formatBytes(j.total))
                            if (j.speed > 0) {
                                append(" · ").append(formatBytes(j.speed)).append("/s")
                                append(tr(" · noch ", " · ")).append(formatDuration((j.total - j.done) / j.speed))
                            }
                        }
                    }
                    update(j.title, text, if (j.total > 0) (j.done * 1000 / j.total).toInt() else null)
                }
                continue
            }
            // Ohne Internet eine Weile warten und dann weitermachen
            if (dl.hasJobsWaitingForNetwork() && waitedForNetwork < 30 * 60_000L) {
                update("Downloads", tr("Wartet auf Internet …", "Waiting for internet …"), null)
                Thread.sleep(5000)
                waitedForNetwork += 5000
                continue
            }
            break
        }
    }

    /** Android 15+: Datensynchronisation darf nicht unbegrenzt laufen. Dann anhalten. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        RucksackApp.instance.downloads.pauseAll()
    }

    override fun onDestroy() {
        releaseLocks()
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun acquireLocks() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rucksack:downloads").apply { acquire(6 * 60 * 60 * 1000L) }
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "rucksack:downloads").apply { acquire() }
        } catch (_: Exception) {
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
            wifiLock?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        wifiLock = null
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(title: String, text: String, progressPermille: Int?): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
        if (progressPermille != null) b.setProgress(1000, progressPermille, false) else b.setProgress(0, 0, true)
        return b.build()
    }

    private var lastUpdate = 0L

    private fun update(title: String, text: String, progressPermille: Int?) {
        val now = System.currentTimeMillis()
        if (progressPermille != null && now - lastUpdate < 1000) return
        lastUpdate = now
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(title, text, progressPermille))
    }

    companion object {
        private const val CHANNEL = "downloads"
        private const val NOTIF_ID = 43
    }
}
