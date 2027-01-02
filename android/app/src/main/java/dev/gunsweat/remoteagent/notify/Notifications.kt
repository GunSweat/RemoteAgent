package dev.gunsweat.remoteagent.notify

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.gunsweat.remoteagent.MainActivity
import dev.gunsweat.remoteagent.R

/** Builds and removes the phone's notifications. */
object Notifications {
    const val SERVICE_ID = 1
    private const val ALERT_ID = 2
    private const val CONNECTION = "connection"

    private fun channel(kind: AlertKind) = when (kind) {
        AlertKind.PERMISSION -> "permission"
        AlertKind.QUESTION -> "question"
        AlertKind.DONE, AlertKind.FAILED -> "done"
    }

    fun createChannels(context: Context) {
        fun make(id: String, name: String, importance: Int) =
            NotificationChannelCompat.Builder(id, importance).setName(name).build()
        NotificationManagerCompat.from(context).createNotificationChannelsCompat(
            listOf(
                make("permission", "Permission needed", NotificationManagerCompat.IMPORTANCE_HIGH),
                make("question", "Questions", NotificationManagerCompat.IMPORTANCE_HIGH),
                make("done", "Finished or failed", NotificationManagerCompat.IMPORTANCE_DEFAULT),
                make(CONNECTION, "Listening for alerts", NotificationManagerCompat.IMPORTANCE_MIN),
            ),
        )
    }

    fun listening(context: Context): Notification = NotificationCompat.Builder(context, CONNECTION)
        .setSmallIcon(R.drawable.ic_alert)
        .setContentTitle("Listening for your agents")
        .setContentIntent(open(context, null, null))
        .setOngoing(true)
        .build()

    /** [note] replaces the text when an answer could not be sent. */
    fun post(context: Context, baseUrl: String, alert: Alert, note: String? = null) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val heading = when (alert.kind) {
            AlertKind.PERMISSION -> "Permission needed"
            AlertKind.QUESTION -> "Question"
            AlertKind.DONE -> "Finished"
            AlertKind.FAILED -> "Failed"
        }
        val text = if (note != null) "$note\n${alert.text}" else alert.text
        // A locked screen only says that something happened.
        val public = NotificationCompat.Builder(context, channel(alert.kind))
            .setSmallIcon(R.drawable.ic_alert)
            .setContentTitle(heading)
            .build()
        val builder = NotificationCompat.Builder(context, channel(alert.kind))
            .setSmallIcon(R.drawable.ic_alert)
            .setContentTitle("$heading · ${alert.title}")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(context, baseUrl, alert.sessionID))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setAutoCancel(true)
        if (alert.kind == AlertKind.PERMISSION) {
            if (alert.canAllow) builder.addAction(reply(context, baseUrl, alert, "once", "Allow", unlock = true))
            builder.addAction(reply(context, baseUrl, alert, "reject", "Deny", unlock = false))
        }
        try {
            manager.notify(alert.key, ALERT_ID, builder.build())
        } catch (_: SecurityException) {
            // The permission was taken away a moment ago.
        }
    }

    fun cancel(context: Context, key: String) = NotificationManagerCompat.from(context).cancel(key, ALERT_ID)

    fun cancelAll(context: Context) = NotificationManagerCompat.from(context).cancelAll()

    private fun open(context: Context, baseUrl: String?, sessionID: String?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            // Makes the intents of two chats differ, or Android would reuse the first one.
            .setData(Uri.fromParts("remoteagent-open", sessionID.orEmpty(), null))
            .putExtra(ReplyReceiver.BASE_URL, baseUrl)
            .putExtra(ReplyReceiver.SESSION, sessionID)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun reply(context: Context, baseUrl: String, alert: Alert, decision: String, label: String, unlock: Boolean): NotificationCompat.Action {
        val intent = Intent(context, ReplyReceiver::class.java)
            .setData(Uri.fromParts("remoteagent-reply", "${alert.requestID}/$decision", null))
            .putExtra(ReplyReceiver.BASE_URL, baseUrl)
            .putExtra(ReplyReceiver.SESSION, alert.sessionID)
            .putExtra(ReplyReceiver.REQUEST, alert.requestID)
            .putExtra(ReplyReceiver.DECISION, decision)
            .putExtra(ReplyReceiver.TITLE, alert.title)
            .putExtra(ReplyReceiver.TEXT, alert.text)
            .putExtra(ReplyReceiver.CAN_ALLOW, alert.canAllow)
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Action.Builder(0, label, pending).setAuthenticationRequired(unlock).build()
    }
}
