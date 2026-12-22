package io.github.profilkontaktsync.sync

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.profilkontaktsync.MainActivity
import io.github.profilkontaktsync.data.ContactsRepository
import io.github.profilkontaktsync.model.SyncPayload
import java.security.SecureRandom
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LoopbackSyncService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: LoopbackSyncServer? = null
    private var autoStopJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopServerAndSelf()
            return START_NOT_STICKY
        }

        val port = intent?.getIntExtra(EXTRA_PORT, DEFAULT_PORT) ?: DEFAULT_PORT
        // Bei jedem Start neu: Eine feste PIN könnte jede andere App auf dem Gerät kennen
        val pin = generatePin()
        val profileName = intent?.getStringExtra(EXTRA_PROFILE_NAME) ?: "Profil"

        createNotificationChannel()
        val notification = buildNotification(port, pin, profileName)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        try {
            val repo = ContactsRepository(applicationContext)
            server?.stop()
            server = LoopbackSyncServer(
                port = port,
                pin = pin,
                payloadProvider = {
                    SyncPayload(
                        sourceProfile = profileName,
                        contacts = repo.loadAllLocalContacts().map(repo::withPhoto)
                    )
                },
                onDelivered = { finishFromServerThread("Kontakte übertragen – Server beendet.") },
                onLockedOut = {
                    finishFromServerThread("Zu viele falsche PIN-Eingaben – Server zur Sicherheit beendet.", isError = true)
                }
            )
            server?.start(serviceScope)
            _serverState.value = ServerStatus(running = true, port = port, pin = pin)
            autoStopJob?.cancel()
            autoStopJob = serviceScope.launch {
                delay(AUTO_STOP_MS)
                finishFromServerThread("Nicht abgerufen – Server nach ${AUTO_STOP_MS / 60_000} Minuten beendet.")
            }
        } catch (e: Exception) {
            _serverState.value = ServerStatus(
                running = false,
                port = port,
                error = "Server-Start fehlgeschlagen: ${e.localizedMessage ?: e.javaClass.simpleName}"
            )
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun finishFromServerThread(message: String, isError: Boolean = false) {
        mainExecutor.execute {
            if (server == null) return@execute
            stopServerAndSelf(
                ServerStatus(message = message.takeUnless { isError }, error = message.takeIf { isError })
            )
        }
    }

    /** Android 15+ begrenzt dataSync-Dienste zeitlich und beendet die App, wenn sie darauf nicht reagiert. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopServerAndSelf()
    }

    private fun stopServerAndSelf(finalStatus: ServerStatus = ServerStatus()) {
        autoStopJob?.cancel()
        server?.stop()
        server = null
        _serverState.value = finalStatus
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        _serverState.value = _serverState.value.copy(running = false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Lokaler Kontakt-Sync",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Zeigt an, wenn der lokale 127.0.0.1 Sync-Server aktiv ist"
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(port: Int, pin: String, profileName: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LoopbackSyncService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Kontakt-Sync bereit ($profileName)")
            .setContentText("Lokal 127.0.0.1:$port · PIN: $pin")
            .setOngoing(true)
            // PIN nicht auf dem Sperrbildschirm zeigen
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stoppen", stopIntent)
            .build()
    }

    data class ServerStatus(
        val running: Boolean = false,
        val port: Int = DEFAULT_PORT,
        /** Nur gesetzt, solange der Server läuft. */
        val pin: String? = null,
        val message: String? = null,
        val error: String? = null
    )

    companion object {
        const val ACTION_START = "io.github.profilkontaktsync.START_SERVER"
        const val ACTION_STOP = "io.github.profilkontaktsync.STOP_SERVER"
        const val EXTRA_PORT = "extra_port"
        const val EXTRA_PROFILE_NAME = "extra_profile_name"

        const val DEFAULT_PORT = 18472
        private const val CHANNEL_ID = "loopback_sync_channel"
        private const val NOTIFICATION_ID = 4201
        private const val AUTO_STOP_MS = 5 * 60_000L

        private fun generatePin(): String = "%06d".format(Locale.US, SecureRandom().nextInt(1_000_000))

        private val _serverState = MutableStateFlow(ServerStatus())
        val serverState: StateFlow<ServerStatus> = _serverState

        fun clearMessages() {
            _serverState.update { it.copy(message = null, error = null) }
        }
    }
}
