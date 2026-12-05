package com.obinot.app.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.obinot.app.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Mantiene viva la descarga de modelos si sales de la app o apagas la pantalla, con una
 * notificación de progreso y un botón Cancelar. Se para sola cuando no queda ninguna descarga.
 * Basado en DownloadService de Open Essential (MIT).
 */
class ModelDownloadService : Service() {
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            LocalModels.cancelAll()
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel()
        val n = notification(0, 0)
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(NOTIF_ID, n)
        } catch (_: Exception) {
            // Android no deja arrancarlo ahora; la descarga sigue mientras la app esté abierta.
            stopSelf()
            return START_NOT_STICKY
        }
        if (watcher?.isActive != true) watcher = LocalModels.scope.launch {
            delay(500)
            val nm = getSystemService(NotificationManager::class.java)
            while (LocalModels.anyDownloading()) {
                val (done, total) = LocalModels.progress()
                try { nm.notify(NOTIF_ID, notification(done, total)) } catch (_: Exception) {}
                delay(1000)
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android 15 limita las transferencias en segundo plano: paramos limpio, el .part se reanuda luego. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        LocalModels.cancelAll()
        stopSelf()
    }

    override fun onDestroy() {
        watcher?.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Descarga de modelos de IA", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun notification(done: Long, total: Long): Notification {
        val open = PendingIntent.getActivity(this, 40, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(
            this, 41, Intent(this, ModelDownloadService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Descargando modelos de IA local")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Cancelar", cancel).build())
        if (total > 0) {
            b.setContentText("${done / 1_000_000} de ${total / 1_000_000} MB")
            b.setProgress(1000, ((done * 1000) / total).toInt(), false)
        } else b.setProgress(0, 0, true)
        return b.build()
    }

    companion object {
        private const val CHANNEL_ID = "obinot_models_channel"
        private const val NOTIF_ID = 4201
        private const val ACTION_CANCEL = "com.blackarchmm.runa.action.CANCEL_MODEL_DOWNLOAD"

        fun start(ctx: Context) {
            try {
                val i = Intent(ctx, ModelDownloadService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (_: Exception) {
                // No permitido ahora (app en segundo plano); la descarga sigue con la app abierta.
            }
        }
    }
}
