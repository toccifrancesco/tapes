package dev.claudio.tapes.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.widget.RemoteViews
import dev.claudio.tapes.MainActivity
import dev.claudio.tapes.R

/** The two notifications share this: black, a line, big time, a ring, keys in words. Silent, and whole on the lock screen. */
class Notice(private val c: Service, val channel: String, private val name: String, private val open: String) {
    val manager: NotificationManager = c.getSystemService(NotificationManager::class.java)

    fun make(layout: Int, state: String, live: Boolean, what: String, liveColor: Int, ring: Int, ms: Long, runs: Boolean, keys: List<Pair<String, String>>, ongoing: Boolean, gone: String? = null, more: RemoteViews.() -> Unit = {}): Notification {
        manager.createNotificationChannel(NotificationChannel(channel, name, NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null); enableVibration(false); setShowBadge(false); lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
        val views = RemoteViews(c.packageName, layout).apply {
            setTextViewText(R.id.state, state); setTextColor(R.id.state, if (live) liveColor else 0xFF8A8A8A.toInt())
            setTextViewText(R.id.what, what)
            setChronometer(R.id.time, SystemClock.elapsedRealtime() - ms, null, runs)
            setInt(R.id.ring, "setColorFilter", ring)
            more()
        }
        return Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_stat_tapes).setStyle(Notification.DecoratedCustomViewStyle()).setCustomContentView(views)
            .setColorized(true).setColor(Color.BLACK).setOngoing(ongoing).setOnlyAlertOnce(true).setShowWhen(false).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(PendingIntent.getActivity(c, open.hashCode(), Intent(c, MainActivity::class.java).setAction(open).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
            .apply {
                for ((label, action) in keys) addAction(Notification.Action.Builder(null, label, tell(action)).build())
                if (gone != null) setDeleteIntent(tell(gone))
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }.build()
    }

    private fun tell(action: String) = PendingIntent.getService(c, action.hashCode(), Intent(c, c.javaClass).setAction(action), PendingIntent.FLAG_IMMUTABLE)
}
