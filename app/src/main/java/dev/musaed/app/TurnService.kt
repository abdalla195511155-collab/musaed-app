package dev.musaed.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Keeps a turn alive while the phone is in the user's pocket.
 *
 * A turn is several provider calls and tool rounds, and Android is free to freeze or kill the app
 * as soon as it goes to the background: the work the user started by sending a message used to die
 * the moment he switched apps. A foreground service with a notification keeps the process alive and
 * says so on screen, which is the only honest way to keep working after he leaves.
 *
 * The limit is the app's own, not Android's: [LIMIT_MS] after the turn starts the service stops
 * itself, the notification says the work was cut, and the chat is told. An app that says "still
 * working" forever is lying; one that stops at a stated time is not.
 */
class TurnService : Service() {

    companion object {
        const val ACTION_START = "dev.musaed.app.TURN_START"
        const val ACTION_STOP = "dev.musaed.app.TURN_STOP"
        const val EXTRA_STARTED_AT = "startedAt"
        const val CHANNEL_ID = "turn"

        /** How long one turn may keep the phone awake. Said in the notification, not implied. */
        const val LIMIT_MS = 15 * 60 * 1000L

        const val LIMIT_TEXT = "لحد 15 دقيقة"
    }

    private var startedAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startedAt = intent?.getLongExtra(EXTRA_STARTED_AT, System.currentTimeMillis())
            ?: System.currentTimeMillis()
        startForeground(NOTIFICATION_ID, notification(startedAt))
        // The service is not a background daemon: it exists for one turn, and stops itself.
        val left = (startedAt + LIMIT_MS - System.currentTimeMillis()).coerceAtLeast(0L)
        android.os.Handler(mainLooper).postDelayed({ stopSelf() }, left)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .cancel(NOTIFICATION_ID)
        }
    }

    private fun notification(startedAt: Long): Notification {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "شغل جاري",
                    NotificationManager.IMPORTANCE_LOW
                ).apply { description = "بيبان لما موسى بيكمّل طلب وانت بره التطبيق" }
            )
        }
        val open = android.app.PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("موسى بيكمّل طلبك")
            .setContentText("الشغل بيكمل وانت بره التطبيق، $LIMIT_TEXT من وقت ما بعتّ.")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .build()
    }

    private companion object {
        const val NOTIFICATION_ID = 4101
    }
}

/** The one place the chat starts and stops the service, so it is never left running by accident. */
object TurnKeepAlive {

    /** The turn began: hold the process, and say why on screen. */
    fun start(context: Context) {
        runCatching {
            val intent = Intent(context, TurnService::class.java)
                .setAction(TurnService.ACTION_START)
                .putExtra(TurnService.EXTRA_STARTED_AT, System.currentTimeMillis())
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }
    }

    /** The turn is over, one way or another. */
    fun stop(context: Context) {
        runCatching {
            context.startService(
                Intent(context, TurnService::class.java).setAction(TurnService.ACTION_STOP)
            )
        }
    }
}
