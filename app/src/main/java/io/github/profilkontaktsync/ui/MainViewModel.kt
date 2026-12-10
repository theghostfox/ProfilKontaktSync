package io.github.profilkontaktsync.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.profilkontaktsync.data.ContactsRepository
import io.github.profilkontaktsync.data.VCardCodec
import io.github.profilkontaktsync.model.LocalContactRecord
import io.github.profilkontaktsync.model.MergePlan
import io.github.profilkontaktsync.model.SyncPayload
import io.github.profilkontaktsync.sync.ContactMerger
import io.github.profilkontaktsync.sync.LoopbackSyncClient
import io.github.profilkontaktsync.sync.LoopbackSyncService
import io.github.profilkontaktsync.sync.ProfileHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

data class MainUiState(
    val profileLabel: String = "Privatprofil",
    val isWorkProfile: Boolean = false,
    val hasContactPermission: Boolean = false,
    val localContacts: List<LocalContactRecord> = emptyList(),
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val pendingMergePlan: MergePlan? = null,
    val syncPort: Int = LoopbackSyncService.DEFAULT_PORT,
    val syncPin: String = LoopbackSyncService.DEFAULT_PIN
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = ContactsRepository(application)
    private val prefs = application.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _uiState = MutableStateFlow(
        MainUiState(
            profileLabel = ProfileHelper.getProfileLabel(application),
            isWorkProfile = ProfileHelper.isWorkProfile(application),
            syncPort = prefs.getInt(KEY_PORT, LoopbackSyncService.DEFAULT_PORT),
            syncPin = prefs.getString(KEY_PIN, LoopbackSyncService.DEFAULT_PIN)
                ?: LoopbackSyncService.DEFAULT_PIN
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()
    val serverState: StateFlow<LoopbackSyncService.ServerStatus> = LoopbackSyncService.serverState

    fun onPermissionStatusChanged(granted: Boolean) {
        _uiState.update { it.copy(hasContactPermission = granted) }
        if (granted) {
            refreshLocalContacts()
        }
    }

    fun refreshLocalContacts() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val contacts = withContext(Dispatchers.IO) {
                runCatching { repo.loadAllLocalContacts() }.getOrElse { emptyList() }
            }
            _uiState.update {
                it.copy(
                    localContacts = contacts,
                    isBusy = false
                )
            }
        }
    }

    fun updateLoopbackConfig(portText: String, pinText: String) {
        val port = portText.toIntOrNull()?.takeIf { it in 1024..65535 } ?: LoopbackSyncService.DEFAULT_PORT
        val pin = pinText.trim().ifBlank { LoopbackSyncService.DEFAULT_PIN }
        prefs.edit().putInt(KEY_PORT, port).putString(KEY_PIN, pin).apply()
        _uiState.update {
            it.copy(
                syncPort = port,
                syncPin = pin,
                statusMessage = "Loopback-Einstellungen gespeichert (Port $port)"
            )
        }
    }

    fun buildShareVCardIntent(onReady: (Intent) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val contacts = repo.loadAllLocalContacts().map { it.contact }
                    if (contacts.isEmpty()) error("Keine Kontakte in diesem Profil gefunden.")
                    val vcardContent = VCardCodec.encode(contacts)
                    val exportDir = File(getApplication<Application>().cacheDir, "sync_exports").apply {
                        mkdirs()
                    }
                    val fileName = "Kontakte_${_uiState.value.profileLabel}.vcf"
                    val vcfFile = File(exportDir, fileName)
                    vcfFile.writeText(vcardContent, Charsets.UTF_8)

                    val uri = FileProvider.getUriForFile(
                        getApplication(),
                        "${getApplication<Application>().packageName}.fileprovider",
                        vcfFile
                    )

                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/x-vcard"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(
                            Intent.EXTRA_SUBJECT,
                            "Kontakte aus ${_uiState.value.profileLabel} (${contacts.size})"
                        )
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
            }

            _uiState.update { it.copy(isBusy = false) }
            result.onSuccess { shareIntent ->
                onReady(Intent.createChooser(shareIntent, "Ans andere Profil senden (Tab Arbeit / Privat wählen)"))
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.localizedMessage ?: "Export fehlgeschlagen.") }
            }
        }
    }

    fun exportVCardToUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val contacts = repo.loadAllLocalContacts().map { it.contact }
                    val vcard = VCardCodec.encode(contacts)
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(vcard.toByteArray(Charsets.UTF_8))
                    } ?: error("Konnte Datei nicht schreiben.")
                    contacts.size
                }
            }
            _uiState.update { state ->
                result.fold(
                    onSuccess = { count ->
                        state.copy(isBusy = false, statusMessage = "$count Kontakte als .vcf gespeichert.")
                    },
                    onFailure = { err ->
                        state.copy(isBusy = false, errorMessage = err.localizedMessage ?: "Speichern fehlgeschlagen.")
                    }
                )
            }
        }
    }

    fun importFromUri(uri: Uri, sourceLabel: String = "Importierte Datei") {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val rawText = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() }
                        ?: error("Datei konnte nicht gelesen werden.")

                    val trimmed = rawText.trimStart()
                    val incomingContacts = if (trimmed.startsWith("{")) {
                        json.decodeFromString(SyncPayload.serializer(), trimmed).contacts
                    } else {
                        VCardCodec.decode(rawText)
                    }

                    if (incomingContacts.isEmpty()) {
                        error("Keine gültigen Kontakte in der Datei gefunden.")
                    }

                    val existing = repo.loadAllLocalContacts()
                    ContactMerger.buildMergePlan(
                        sourceLabel = sourceLabel,
                        incomingContacts = incomingContacts,
                        existingContacts = existing
                    )
                }
            }

            _uiState.update { state ->
                result.fold(
                    onSuccess = { plan ->
                        state.copy(isBusy = false, pendingMergePlan = plan)
                    },
                    onFailure = { err ->
                        state.copy(isBusy = false, errorMessage = err.localizedMessage ?: "Import fehlgeschlagen.")
                    }
                )
            }
        }
    }

    fun startLoopbackServer() {
        val state = _uiState.value
        val intent = Intent(getApplication(), LoopbackSyncService::class.java).apply {
            action = LoopbackSyncService.ACTION_START
            putExtra(LoopbackSyncService.EXTRA_PORT, state.syncPort)
            putExtra(LoopbackSyncService.EXTRA_PIN, state.syncPin)
            putExtra(LoopbackSyncService.EXTRA_PROFILE_NAME, state.profileLabel)
        }
        ContextCompat.startForegroundService(getApplication(), intent)
    }

    fun stopLoopbackServer() {
        val intent = Intent(getApplication(), LoopbackSyncService::class.java).apply {
            action = LoopbackSyncService.ACTION_STOP
        }
        getApplication<Application>().startService(intent)
    }

    fun pullFromLoopbackServer() {
        viewModelScope.launch {
            val state = _uiState.value
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            val fetchResult = LoopbackSyncClient.fetchFromLocalhost(state.syncPort, state.syncPin)

            fetchResult.onSuccess { payload ->
                val plan = withContext(Dispatchers.IO) {
                    val existing = repo.loadAllLocalContacts()
                    ContactMerger.buildMergePlan(
                        sourceLabel = "Direktsync von ${payload.sourceProfile}",
                        incomingContacts = payload.contacts,
                        existingContacts = existing
                    )
                }
                _uiState.update { it.copy(isBusy = false, pendingMergePlan = plan) }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = "Loopback-Verbindung fehlgeschlagen (${err.localizedMessage ?: "keine Antwort"}). " +
                            "Prüfe, ob der Server im anderen Profil läuft und die Netzwerk-Berechtigung aktiv ist – " +
                            "oder nutze den Cross-Profile-Share-Button (funktioniert immer ohne Netzwerk!)."
                    )
                }
            }
        }
    }

    fun toggleMergeItemSelection(itemId: String) {
        _uiState.update { state ->
            val plan = state.pendingMergePlan ?: return@update state
            val updatedItems = plan.items.map { item ->
                if (item.id == itemId) item.copy(selected = !item.selected) else item
            }
            state.copy(pendingMergePlan = plan.copy(items = updatedItems))
        }
    }

    fun dismissMergePlan() {
        _uiState.update { it.copy(pendingMergePlan = null) }
    }

    fun confirmMergePlan() {
        val plan = _uiState.value.pendingMergePlan ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val applyResult = withContext(Dispatchers.IO) {
                repo.applyMergeItems(plan.items)
            }
            val updatedContacts = withContext(Dispatchers.IO) {
                runCatching { repo.loadAllLocalContacts() }.getOrElse { emptyList() }
            }
            val summary = buildString {
                append("Sync abgeschlossen: ")
                append("${applyResult.created} neu, ")
                append("${applyResult.updated} ergänzt")
                if (applyResult.failed > 0) append(", ${applyResult.failed} fehlgeschlagen")
            }
            _uiState.update {
                it.copy(
                    isBusy = false,
                    pendingMergePlan = null,
                    localContacts = updatedContacts,
                    statusMessage = summary
                )
            }
        }
    }

    fun clearBannerMessages() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    companion object {
        private const val KEY_PORT = "loopback_port"
        private const val KEY_PIN = "loopback_pin"
    }
}
