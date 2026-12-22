package io.github.profilkontaktsync.sync

import io.github.profilkontaktsync.model.SyncPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

object LoopbackSyncClient {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchFromLocalhost(port: Int, pin: String): Result<SyncPayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = URL("http://127.0.0.1:$port/contacts")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 3500
                    readTimeout = 60_000 // Der Server lädt vor der Antwort alle Kontakte samt Fotos
                    setRequestProperty("X-Sync-PIN", pin)
                    setRequestProperty("Accept", "application/json")
                }

                try {
                    val code = conn.responseCode
                    if (code == 401) {
                        error("Falsche PIN. Gib die PIN ein, die im anderen Profil gerade angezeigt wird.")
                    }
                    if (code != 200) {
                        error("Server antwortete mit HTTP $code.")
                    }
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    json.decodeFromString(SyncPayload.serializer(), body)
                } finally {
                    conn.disconnect()
                }
            }
        }
}
