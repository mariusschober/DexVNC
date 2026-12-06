package io.github.mariusschober.dexvnc.session

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.viewer.ViewerActivity

/**
 * Foreground service (type connectedDevice) that keeps the process — and with it
 * the native session — alive and unfrozen while the viewer window is minimised
 * or another DeX window has focus. It holds no state of its own.
 */
class SessionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            disconnectHandler?.invoke()
            stopSelf()
            return START_NOT_STICKY
        }
        val name = intent?.getStringExtra(EXTRA_NAME) ?: getString(R.string.app_name)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.session_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, ViewerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, SessionService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.session_connected, name))
            .setContentText(getString(R.string.session_tap))
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.session_disconnect), stop).build())
            .build()
        try {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) {
            Log.w("DexVNC/Service", "startForeground failed: $e")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "session"
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_NAME = "name"
        private const val ACTION_DISCONNECT = "io.github.mariusschober.dexvnc.DISCONNECT"

        /** Set by the viewer while a session is open; invoked by the notification action. */
        @Volatile var disconnectHandler: (() -> Unit)? = null

        fun start(context: Context, name: String) {
            try {
                context.startForegroundService(Intent(context, SessionService::class.java).putExtra(EXTRA_NAME, name))
            } catch (e: Exception) {
                Log.w("DexVNC/Service", "cannot start foreground service: $e")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SessionService::class.java))
        }
    }
}
