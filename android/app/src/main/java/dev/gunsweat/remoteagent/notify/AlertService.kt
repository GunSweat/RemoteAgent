package dev.gunsweat.remoteagent.notify

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.gunsweat.remoteagent.data.ApiException
import dev.gunsweat.remoteagent.data.EventSignal
import dev.gunsweat.remoteagent.data.OpenCodeApi
import dev.gunsweat.remoteagent.data.RecentConnection
import dev.gunsweat.remoteagent.data.SecureStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Keeps listening to the computer while the app is not on screen. */
class AlertService : Service() {
    // Everything runs on the main thread, so the rules need no locks.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var rules = AlertRules()
    private var listening: Job? = null
    private var target: RecentConnection? = null
    private var network: Network? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(available: Network) {
            val before = network
            network = available
            // The old connection is dead after a switch from Wi-Fi to mobile data.
            if (before != null && before != available) scope.launch { listen() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networkCallback)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        // Android may refuse when it restarts the service by itself. Opening the app starts it again.
        val shown = runCatching { ServiceCompat.startForeground(this, Notifications.SERVICE_ID, Notifications.listening(this), type) }
        val wanted = wanted(this).takeIf { shown.isSuccess }
        if (wanted == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (wanted.baseUrl != target?.baseUrl || wanted.token != target?.token) {
            if (target != null) Notifications.cancelAll(this)
            target = wanted
            rules = AlertRules()
            listen()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkCallback)
        scope.cancel()
        super.onDestroy()
    }

    private fun listen() {
        val computer = target ?: return
        listening?.cancel()
        // The computer sends something every 15 seconds, so a silent minute means a dead link.
        val api = OpenCodeApi(computer.baseUrl, computer.token, eventReadTimeoutSeconds = 60)
        listening = scope.launch {
            var attempt = 0
            while (isActive) {
                try {
                    api.eventStream().collect { signal ->
                        when (signal) {
                            // Events that arrive meanwhile wait their turn.
                            EventSignal.Connected -> {
                                attempt = 0
                                catchUp(api)
                            }
                            is EventSignal.Event -> apply(api, rules.event(signal.event))
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is ApiException && e.unauthorized) {
                        unpaired(computer)
                        return@launch
                    }
                }
                attempt++
                delay(minOf(15_000L, 1_000L shl (attempt - 1).coerceIn(0, 4)))
            }
        }
    }

    private suspend fun catchUp(api: OpenCodeApi) {
        val active = load { api.activeSessions().data.filterValues { it.type == "running" }.keys }
        // OpenCode lists requests per folder, so the busy and waiting chats are asked one by one.
        val chats = rules.sessionsToCheck(active.orEmpty()).take(50)
        var permissions = load { api.permissions().data }
        var forms = load { api.forms().data }
        for (id in chats) {
            val asked = load { api.sessionPermissions(id).data }
            val questions = load { api.sessionForms(id).data }
            permissions = if (asked == null) null else permissions?.plus(asked)
            forms = if (questions == null) null else forms?.plus(questions)
        }
        apply(api, rules.snapshot(permissions?.distinctBy { it.id }, forms?.distinctBy { it.id }, active))
    }

    /** Null if it could not be loaded. A chat that is gone has nothing. */
    private suspend fun <T> load(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is ApiException && e.unauthorized) throw e
        null
    }

    private suspend fun apply(api: OpenCodeApi, actions: List<AlertAction>) {
        for (action in actions) {
            when (action) {
                is AlertAction.Cancel -> Notifications.cancel(this, action.key)
                is AlertAction.Show -> {
                    if (appOnScreen) continue
                    val session = load { api.session(action.alert.sessionID).data }
                    val alert = rules.describe(action.alert, session) ?: continue
                    Notifications.post(this, api.baseUrl, alert)
                }
            }
        }
    }

    private fun unpaired(computer: RecentConnection) {
        SecureStore(this).setAlertsTarget(null)
        Notifications.post(
            this,
            computer.baseUrl,
            Alert("unpaired", AlertKind.FAILED, "", "This phone is no longer connected. Scan a new code.", title = computer.label),
        )
        stopSelf()
    }

    companion object {
        /** No alerts while you are looking at the app anyway. */
        @Volatile
        var appOnScreen = false

        private fun wanted(context: Context): RecentConnection? {
            val store = SecureStore(context)
            if (!store.alertsEnabled()) return null
            val url = store.alertsTarget() ?: return null
            return store.loadRecents().firstOrNull { it.baseUrl == url }
        }

        /** Starts or stops listening to match the switch and the connected computer. Call while the app is on screen. */
        fun sync(context: Context) {
            val intent = Intent(context, AlertService::class.java)
            if (wanted(context) != null) {
                runCatching { ContextCompat.startForegroundService(context, intent) }
            } else {
                context.stopService(intent)
                Notifications.cancelAll(context)
            }
        }
    }
}
