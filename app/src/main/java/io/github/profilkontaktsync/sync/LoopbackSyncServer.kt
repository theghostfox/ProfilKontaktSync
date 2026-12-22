package io.github.profilkontaktsync.sync

import io.github.profilkontaktsync.model.SyncPayload
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Minimaler, streng lokaler HTTP-Server auf 127.0.0.1 (Loopback).
 * Erlaubt Direktabruf zwischen Privat- und Arbeitsprofil ohne Cloud und ohne WLAN-Exposition.
 */
class LoopbackSyncServer(
    private val port: Int,
    private val pin: String,
    private val payloadProvider: () -> SyncPayload,
    /** Kontakte wurden vollständig übertragen. */
    private val onDelivered: () -> Unit,
    /** Zu viele falsche PINs; der Aufrufer muss den Server beenden. */
    private val onLockedOut: () -> Unit
) {
    private val json = Json { prettyPrint = false; encodeDefaults = true }
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val failedAttempts = AtomicInteger(0)

    fun start(scope: CoroutineScope) {
        stop()
        val bindAddress = InetAddress.getByName("127.0.0.1")
        val socket = ServerSocket(port, 10, bindAddress)
        serverSocket = socket

        acceptJob = scope.launch(Dispatchers.IO) {
            while (isActive && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    launch(Dispatchers.IO) {
                        // Ein abgebrochener Client darf den Server nicht mitreißen
                        runCatching { handleClient(client) }
                    }
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 5000
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                writeResponse(sock, 400, "Bad Request", "{\"error\":\"Ungueltige Anfrage\"}")
                return
            }

            val method = parts[0]
            val path = parts[1]
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }

            if (method != "GET") {
                writeResponse(sock, 405, "Method Not Allowed", "{\"error\":\"Nur GET erlaubt\"}")
                return
            }

            if (path == "/ping") {
                writeResponse(sock, 200, "OK", "{\"status\":\"ok\",\"app\":\"ProfilKontaktSync\"}")
                return
            }

            if (path == "/contacts") {
                val providedPin = headers["x-sync-pin"].orEmpty()
                val isLockedOut = failedAttempts.get() >= MAX_FAILED_ATTEMPTS
                if (isLockedOut || !constantTimeEquals(providedPin, pin)) {
                    writeResponse(sock, 401, "Unauthorized", "{\"error\":\"Falsche Sync-PIN\"}")
                    if (failedAttempts.incrementAndGet() == MAX_FAILED_ATTEMPTS) onLockedOut()
                    return
                }

                val payload = payloadProvider()
                val body = json.encodeToString(payload)
                writeResponse(sock, 200, "OK", body)
                onDelivered()
                return
            }

            writeResponse(sock, 404, "Not Found", "{\"error\":\"Nicht gefunden\"}")
        }
    }

    private fun writeResponse(socket: Socket, code: Int, reason: String, jsonBody: String) {
        val bodyBytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }.toByteArray(StandardCharsets.UTF_8)

        val out = socket.getOutputStream()
        out.write(header)
        out.write(bodyBytes)
        out.flush()
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        val ab = a.toByteArray(StandardCharsets.UTF_8)
        val bb = b.toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.isEqual(ab, bb)
    }

    companion object {
        const val MAX_FAILED_ATTEMPTS = 5
    }
}
