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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.obinot.app.MainActivity

/**
 * Runa 1.0.4 — mantiene vivo el procesado local (Whisper / Qwen) con una notificación.
 *
 * Sin esto, capas como Funtouch (Vivo), MIUI o One UI congelan o matan la app en cuanto sales
 * de ella o apagas la pantalla, y la nota se queda "pensando" para siempre. Con un servicio en
 * primer plano Android la deja trabajar. Se enciende al empezar a transcribir/procesar y se apaga
 * sola poco después de terminar (cuenta de trabajos activos + pequeño margen para no parpadear
 * entre el título y el resumen).
 */
class ProcessingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            LocalAi.requestCancel()
            return START_NOT_STICKY
        }
        createChannel(this)
        try {
            val n = build(this, intent?.getStringExtra(EXTRA_TEXT) ?: "Procesando la nota…")
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(NOTIF_ID, n)
        } catch (_: Exception) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    companion object {
        private const val CHANNEL_ID = "runa_processing_channel"
        private const val NOTIF_ID = 4202
        private const val EXTRA_TEXT = "text"
        private const val ACTION_CANCEL = "com.blackarchmm.runa.action.CANCEL_PROCESSING"
        private const val STOP_DELAY_MS = 3000L

        private val main = Handler(Looper.getMainLooper())
        private var active = 0
        private var running = false
        private var appCtx: Context? = null
        private val stopper = Runnable {
            if (active == 0 && running) {
                appCtx?.let { it.stopService(Intent(it, ProcessingService::class.java)) }
                running = false
            }
        }

        /** Llamar al empezar un trabajo largo (transcribir, procesar). Seguro desde cualquier hilo. */
        fun begin(ctx: Context) {
            val app = ctx.applicationContext
            main.post {
                appCtx = app
                active++
                main.removeCallbacks(stopper)
                if (!running) {
                    try {
                        val i = Intent(app, ProcessingService::class.java)
                        if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i) else app.startService(i)
                        running = true
                    } catch (_: Exception) {
                        // Android no deja arrancarlo ahora (app en segundo plano): se sigue sin él.
                    }
                }
            }
        }

        /** Llamar al terminar (en un finally). */
        fun end() {
            main.post {
                active = (active - 1).coerceAtLeast(0)
                if (active == 0) main.postDelayed(stopper, STOP_DELAY_MS)
            }
        }

        /** Actualiza el texto de la notificación ("Cargando Qwen 4B…", "Leyendo parte 2 de 3…"). */
        fun update(ctx: Context, text: String) {
            if (!running) return
            try {
                ctx.getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, build(ctx.applicationContext, text))
            } catch (_: Exception) {}
        }

        private fun createChannel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Procesado de notas con IA", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }

        private fun build(ctx: Context, text: String): Notification {
            val open = PendingIntent.getActivity(ctx, 42, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val cancel = PendingIntent.getService(
                ctx, 43, Intent(ctx, ProcessingService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE
            )
            return Notification.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_popup_sync)
                .setContentTitle("Runa está procesando una nota")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(0, 0, true)
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(null, "Cancelar", cancel).build())
                .build()
        }
    }
}
