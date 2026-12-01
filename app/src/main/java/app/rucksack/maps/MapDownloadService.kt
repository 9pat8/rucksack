package app.rucksack.maps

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
import app.rucksack.core.formatBytes

/**
 * Hält grosse Karten-Downloads am Laufen, auch wenn die App im Hintergrund ist oder der Bildschirm aus ist.
 * Arbeitet die Warteschlange der Reihe nach ab und zeigt den Fortschritt als Mitteilung.
 */
class MapDownloadService : Service() {
    private val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "map-download") }
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val n = notification(tr("Karten werden vorbereitet …", "Preparing maps …"), null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, n)
        }
        acquireLocks()
        // Jeder Start hängt einen Durchlauf an. Der Dienst endet erst, wenn der letzte Durchlauf fertig ist.
        executor.execute {
            drain()
            if (stopSelfResult(startId)) releaseLocks()
        }
        return START_NOT_STICKY
    }

    private fun drain() {
        val lib = RucksackApp.instance.mapLibrary
        while (true) {
            val job = lib.nextWaiting() ?: break
            update(tr("${job.name} wird vorbereitet …", "Preparing ${job.name} …"), null)
            lib.run(job) { j ->
                val part = if (j.parts > 1) tr(" (Teil ${j.part}/${j.parts})", " (part ${j.part}/${j.parts})") else ""
                update(tr("${j.name}$part: ${formatBytes(j.done)} von ${formatBytes(j.total)}", "${j.name}$part: ${formatBytes(j.done)} of ${formatBytes(j.total)}"), (j.progress * 1000).toInt())
            }
        }
    }

    /** Android 15+: Datensynchronisation darf nicht unbegrenzt laufen. Dann pausieren. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        RucksackApp.instance.mapLibrary.pauseAll()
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
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rucksack:maps").apply { acquire(6 * 60 * 60 * 1000L) }
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "rucksack:maps").apply { acquire() }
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
            nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Karten-Downloads", "Map downloads"), NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(text: String, progressPermille: Int?): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr("Offline-Karten", "Offline maps"))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
        if (progressPermille != null) b.setProgress(1000, progressPermille, false) else b.setProgress(0, 0, true)
        return b.build()
    }

    private var lastUpdate = 0L

    private fun update(text: String, progressPermille: Int?) {
        val now = System.currentTimeMillis()
        if (progressPermille != null && now - lastUpdate < 1000) return
        lastUpdate = now
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(text, progressPermille))
    }

    companion object {
        private const val CHANNEL = "maps"
        private const val NOTIF_ID = 42
    }
}
