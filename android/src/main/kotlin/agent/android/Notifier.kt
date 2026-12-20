package agent.android

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Native status notifications: turn finished / failed and "waiting for
 * approval / answer". Tapping opens the conversation; lockscreen text is
 * hidden when the user enabled lock-screen privacy (visibility private/secret).
 */
object Notifier {
    private const val CHANNEL = "agent_status"

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(CHANNEL) == null) {
                val ch = NotificationChannel(CHANNEL, "Agent 状态", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "任务完成、出错、等待确认或回答"
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
                }
                mgr.createNotificationChannel(ch)
            }
        }
    }

    private fun openIntent(context: Context, sessionId: String?): PendingIntent {
        val i = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (!sessionId.isNullOrBlank()) putExtra(MainActivity.EXTRA_OPEN_SESSION, sessionId)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getActivity(context, sessionId?.hashCode() ?: 0, i, flags)
    }

    private fun notify(context: Context, tag: String, sessionId: String?, title: String, body: String) {
        ensureChannel(context)
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val text = body.replace(Regex("\\s+"), " ").trim().take(160)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openIntent(context, sessionId))
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_chat)
                    .setContentTitle("KotHarness")
                    .setContentText("任务状态已更新")
                    .build()
            )
            .build()
        try {
            NotificationManagerCompat.from(context).notify(tag, 1000 + (sessionId?.hashCode() ?: 0), n)
        } catch (_: SecurityException) {
        }
    }

    private fun tag(sessionId: String?, kind: String) = "agent_${kind}_${sessionId ?: "current"}"

    fun notifyDone(context: Context, sessionId: String, title: String, text: String) =
        notify(context, tag(sessionId, "done"), sessionId, "已完成 · ${title.take(40)}", text.ifBlank { "任务已完成" })

    fun notifyError(context: Context, sessionId: String, title: String, error: String) =
        notify(context, tag(sessionId, "done"), sessionId, "出错 · ${title.take(40)}", error)

    fun notifyPending(context: Context, sessionId: String?, title: String, detail: String) =
        notify(context, tag(sessionId, "pending"), sessionId, title, detail)

    fun clear(context: Context, sessionId: String) {
        try {
            val nm = NotificationManagerCompat.from(context)
            nm.cancel(tag(sessionId, "done"), 1000 + sessionId.hashCode())
            nm.cancel(tag(sessionId, "pending"), 1000 + sessionId.hashCode())
        } catch (_: Exception) {
        }
    }
}
