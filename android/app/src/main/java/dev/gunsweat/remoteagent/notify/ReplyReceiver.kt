package dev.gunsweat.remoteagent.notify

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.gunsweat.remoteagent.data.ApiException
import dev.gunsweat.remoteagent.data.OpenCodeApi
import dev.gunsweat.remoteagent.data.SecureStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Sends the Allow or Deny tapped in a notification. */
class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val baseUrl = intent.getStringExtra(BASE_URL) ?: return
        val session = intent.getStringExtra(SESSION) ?: return
        val request = intent.getStringExtra(REQUEST) ?: return
        val decision = intent.getStringExtra(DECISION) ?: return
        val alert = Alert(
            key = "ask:$request",
            kind = AlertKind.PERMISSION,
            sessionID = session,
            text = intent.getStringExtra(TEXT).orEmpty(),
            requestID = request,
            canAllow = intent.getBooleanExtra(CAN_ALLOW, false),
            title = intent.getStringExtra(TITLE).orEmpty(),
        )
        // Before Android 12 a button cannot ask to unlock first.
        val locked = context.getSystemService(KeyguardManager::class.java).isDeviceLocked
        if (decision != "reject" && Build.VERSION.SDK_INT < Build.VERSION_CODES.S && locked) {
            Notifications.post(context, baseUrl, alert, "Unlock your phone, then tap Allow again.")
            return
        }
        val token = SecureStore(context).loadRecents().firstOrNull { it.baseUrl == baseUrl }?.token ?: return
        // Android gives a receiver about ten seconds.
        val http = OpenCodeApi.defaultHttpClient().newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                OpenCodeApi(baseUrl, token, http).replyPermission(session, request, decision)
                Notifications.cancel(context, alert.key)
            } catch (e: Exception) {
                // 404: it was answered somewhere else in the meantime.
                if (e is ApiException && e.statusCode == 404) {
                    Notifications.cancel(context, alert.key)
                } else {
                    Notifications.post(context, baseUrl, alert, "Your answer was not sent. Try again or open the chat.")
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val BASE_URL = "baseUrl"
        const val SESSION = "sessionID"
        const val REQUEST = "requestID"
        const val DECISION = "decision"
        const val TITLE = "title"
        const val TEXT = "text"
        const val CAN_ALLOW = "canAllow"
    }
}
