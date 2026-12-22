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
import io.github.profilkontaktsync.model.MergeAction
import io.github.profilkontaktsync.model.MergePlan
import io.github.profilkontaktsync.model.SyncContact
import io.github.profilkontaktsync.model.SyncPayload
import io.github.profilkontaktsync.sync.ContactMerger
import io.github.profilkontaktsync.sync.LoopbackSyncClient
import io.github.profilkontaktsync.sync.LoopbackSyncService
import io.github.profilkontaktsync.sync.ProfileHelper
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

data class MainUiState(
    val profileLabel: String = "Privatprofil",
    val isWorkProfile: Boolean = false,
    val hasContactPermission: Boolean = false,
    val localContacts: List<LocalContactRecord> = emptyList(),
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val pendingMergePlan: MergePlan? = null,
    val syncPort: Int = LoopbackSyncService.DEFAULT_PORT
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = ContactsRepository(application)
    private val prefs = application.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _uiState = MutableStateFlow(
        MainUiState(
            profileLabel = ProfileHelper.getProfileLabel(application),
            isWorkProfile = ProfileHelper.isWorkProfile(application),
            syncPort = prefs.getInt(KEY_PORT, LoopbackSyncService.DEFAULT_PORT)
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()
    val serverState: StateFlow<LoopbackSyncService.ServerStatus> = LoopbackSyncService.serverState

    /** Geteilte Datei, die auf die Kontaktberechtigung wartet; hier abgelegt, damit sie ein Drehen übersteht. */
    var pendingIncomingUri: Uri? = null

    fun onPermissionStatusChanged(granted: Boolean) {
        _uiState.update { it.copy(hasContactPermission = granted) }
        if (granted) {
            refreshLocalContacts()
        }
    }

    fun refreshLocalContacts() {
        // Läuft gerade ein Import oder Schreibvorgang, lädt der die Liste am Ende selbst neu
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isBusy = true) }
        viewModelScope.launch {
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

    fun updateLoopbackPort(portText: String) {
        val port = portText.toIntOrNull()?.takeIf { it in 1024..65535 } ?: LoopbackSyncService.DEFAULT_PORT
        prefs.edit().putInt(KEY_PORT, port).apply()
        _uiState.update {
            it.copy(
                syncPort = port,
                statusMessage = "Loopback-Einstellungen gespeichert (Port $port)"
            )
        }
    }

    fun buildShareVCardIntent(onReady: (Intent) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val contacts = repo.loadAllLocalContacts()
                    if (contacts.isEmpty()) error("Keine Kontakte in diesem Profil gefunden.")
                    val exportDir = File(getApplication<Application>().cacheDir, "sync_exports").apply {
                        mkdirs()
                    }
                    val fileName = "Kontakte_${_uiState.value.profileLabel}.vcf"
                    val vcfFile = File(exportDir, fileName)
                    vcfFile.outputStream().use { writeVCards(contacts, it) }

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
                    val contacts = repo.loadAllLocalContacts()
                    // "wt" kürzt eine vorhandene, längere Datei; sonst bliebe am Ende alter Inhalt stehen
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { out ->
                        writeVCards(contacts, out)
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

    private fun writeVCards(contacts: List<LocalContactRecord>, out: OutputStream) {
        val writer = out.bufferedWriter(Charsets.UTF_8)
        contacts.forEach { VCardCodec.encodeTo(writer, repo.withPhoto(it)) }
        writer.flush()
    }

    private fun readContacts(input: InputStream): List<SyncContact> {
        val reader = input.bufferedReader(Charsets.UTF_8)
        reader.mark(1)
        var first = reader.read()
        while (first != -1 && (first.toChar().isWhitespace() || first == 0xFEFF)) {
            reader.mark(1)
            first = reader.read()
        }
        if (first == -1) return emptyList()
        reader.reset()
        return if (first.toChar() == '{') {
            json.decodeFromString(SyncPayload.serializer(), reader.readText()).contacts
        } else {
            VCardCodec.decode(reader.lineSequence())
        }
    }

    fun importFromUri(uri: Uri, sourceLabel: String = "Importierte Datei") {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val incomingContacts = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?.use(::readContacts)
                        ?: error("Datei konnte nicht gelesen werden.")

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

    fun pullFromLoopbackServer(pin: String) {
        viewModelScope.launch {
            val state = _uiState.value
            _uiState.update { it.copy(isBusy = true, errorMessage = null, statusMessage = null) }
            val fetchResult = LoopbackSyncClient.fetchFromLocalhost(state.syncPort, pin.trim())

            fetchResult.mapCatching { payload ->
                withContext(Dispatchers.IO) {
                    val existing = repo.loadAllLocalContacts()
                    ContactMerger.buildMergePlan(
                        sourceLabel = "Direktsync von ${payload.sourceProfile}",
                        incomingContacts = payload.contacts,
                        existingContacts = existing
                    )
                }
            }.onSuccess { plan ->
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

    fun setAllMergeItemsSelected(selected: Boolean) {
        _uiState.update { state ->
            val plan = state.pendingMergePlan ?: return@update state
            val updatedItems = plan.items.map { item ->
                if (item.action == MergeAction.SKIP_IDENTICAL) item else item.copy(selected = selected)
            }
            state.copy(pendingMergePlan = plan.copy(items = updatedItems))
        }
    }

    fun dismissMergePlan() {
        _uiState.update { it.copy(pendingMergePlan = null) }
    }

    fun confirmMergePlan() {
        // Plan sofort entnehmen: Ein zweiter Tipp findet keinen mehr und kann nichts doppelt anlegen
        val plan = _uiState.value.pendingMergePlan ?: return
        _uiState.update { it.copy(pendingMergePlan = null, isBusy = true, errorMessage = null) }
        viewModelScope.launch {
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
    }
}
