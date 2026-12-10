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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class LoopbackSyncService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: LoopbackSyncServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopServerAndSelf()
            return START_NOT_STICKY
        }

        val port = intent?.getIntExtra(EXTRA_PORT, DEFAULT_PORT) ?: DEFAULT_PORT
        val pin = intent?.getStringExtra(EXTRA_PIN) ?: DEFAULT_PIN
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
            server = LoopbackSyncServer(port = port, pin = pin) {
                val contacts = repo.loadAllLocalContacts().map { it.contact }
                SyncPayload(
                    sourceProfile = profileName,
                    contacts = contacts
                )
            }
            server?.start(serviceScope)
            _serverState.value = ServerStatus(running = true, port = port, pin = pin, error = null)
        } catch (e: Exception) {
            _serverState.value = ServerStatus(
                running = false,
                port = port,
                pin = pin,
                error = "Server-Start fehlgeschlagen: ${e.localizedMessage ?: e.javaClass.simpleName}"
            )
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun stopServerAndSelf() {
        server?.stop()
        server = null
        _serverState.value = _serverState.value.copy(running = false)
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
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stoppen", stopIntent)
            .build()
    }

    data class ServerStatus(
        val running: Boolean = false,
        val port: Int = DEFAULT_PORT,
        val pin: String = DEFAULT_PIN,
        val error: String? = null
    )

    companion object {
        const val ACTION_START = "io.github.profilkontaktsync.START_SERVER"
        const val ACTION_STOP = "io.github.profilkontaktsync.STOP_SERVER"
        const val EXTRA_PORT = "extra_port"
        const val EXTRA_PIN = "extra_pin"
        const val EXTRA_PROFILE_NAME = "extra_profile_name"

        const val DEFAULT_PORT = 18472
        const val DEFAULT_PIN = "246810"
        private const val CHANNEL_ID = "loopback_sync_channel"
        private const val NOTIFICATION_ID = 4201

        private val _serverState = MutableStateFlow(ServerStatus())
        val serverState: StateFlow<ServerStatus> = _serverState
    }
}
