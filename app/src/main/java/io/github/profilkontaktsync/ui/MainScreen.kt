package io.github.profilkontaktsync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.profilkontaktsync.model.MergeAction
import io.github.profilkontaktsync.model.MergeItem
import io.github.profilkontaktsync.model.MergePlan

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onRequestPermissions: () -> Unit,
    onShareContacts: () -> Unit,
    onPickVcfToImport: () -> Unit,
    onExportVcfBackup: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val serverState by viewModel.serverState.collectAsState()
    var showSettingsDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("ProfilKontaktSync", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Aktiv in: ${state.profileLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                actions = {
                    IconButton(onClick = { viewModel.refreshLocalContacts() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Aktualisieren")
                    }
                    IconButton(onClick = { showSettingsDialog = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Loopback-Einstellungen")
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Status- / Profilkarte
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (state.isWorkProfile) Icons.Default.Work else Icons.Default.Person,
                            contentDescription = null,
                            modifier = Modifier.size(36.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.profileLabel,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (state.hasContactPermission) {
                                    "${state.localContacts.size} Kontakte in diesem Profil"
                                } else {
                                    "Kontakt-Berechtigung noch nicht erteilt"
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }

                // Berechtigungs-Hinweis (GrapheneOS-freundlich)
                if (!state.hasContactPermission) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Kontaktzugriff erforderlich",
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            Text(
                                "Bitte gib der App vollen Kontaktzugriff (unter GrapheneOS nicht 'Kontaktbereiche / Contact Scopes'), " +
                                    "damit sie Kontakte lesen und duplikatfrei zusammenführen kann.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Button(onClick = onRequestPermissions) {
                                Text("Kontaktzugriff erlauben")
                            }
                        }
                    }
                }

                // Status- & Fehlermeldungen
                state.statusMessage?.let { msg ->
                    StatusBanner(
                        text = msg,
                        isError = false,
                        onDismiss = { viewModel.clearBannerMessages() }
                    )
                }
                state.errorMessage?.let { err ->
                    StatusBanner(
                        text = err,
                        isError = true,
                        onDismiss = { viewModel.clearBannerMessages() }
                    )
                }

                // WEG 1: Cross-Profile Share (Empfohlen, komplett offline ohne Netzwerk-Recht)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "1. Cross-Profile-Sync (Empfohlen · 100 % Offline)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Funktioniert komplett ohne Netzwerk-Berechtigung und auf jeder Android-/GrapheneOS-Version. " +
                                "Tippe im Teilen-Menü oben auf den Tab '${if (state.isWorkProfile) "Privat" else "Arbeit"}' und wähle ProfilKontaktSync.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onShareContacts,
                            enabled = state.hasContactPermission && !state.isBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Kontakte ans andere Profil senden")
                        }
                    }
                }

                // WEG 2: Lokaler Loopback-Direktsync (127.0.0.1)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "2. Lokaler Direktsync (127.0.0.1)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            AssistChip(
                                onClick = { showSettingsDialog = true },
                                label = { Text("PIN: ${state.syncPin}") }
                            )
                        }
                        Text(
                            text = "Starte im Quellprofil den lokalen Server (nur 127.0.0.1:${state.syncPort}, nie im WLAN/Internet) " +
                                "und rufe die Kontakte im anderen Profil per Klick ab. (Benötigt GrapheneOS-Netzwerk-Berechtigung.)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (serverState.running) {
                                Button(
                                    onClick = { viewModel.stopLoopbackServer() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error
                                    ),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Stop, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Server stoppen")
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = { viewModel.startLoopbackServer() },
                                    enabled = state.hasContactPermission && !state.isBusy,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Bereitstellen")
                                }
                            }

                            Button(
                                onClick = { viewModel.pullFromLoopbackServer() },
                                enabled = state.hasContactPermission && !state.isBusy && !serverState.running,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Sync, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Abrufen")
                            }
                        }

                        if (serverState.running) {
                            Text(
                                text = "Server aktiv auf 127.0.0.1:${serverState.port} · Jetzt ins andere Profil wechseln und 'Abrufen' tippen.",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                // WEG 3: .vcf Import / Export (auch ideal für WhatsApp-Export)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "3. vCard (.vcf) Import & Backup",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Importiert beliebige .vcf-Dateien (z. B. aus dem beiliegenden WhatsApp-Web-Extraktor oder einem Backup) duplikatfrei in dieses Profil.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onPickVcfToImport,
                                enabled = state.hasContactPermission && !state.isBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.UploadFile, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(".vcf importieren")
                            }
                            OutlinedButton(
                                onClick = onExportVcfBackup,
                                enabled = state.hasContactPermission && !state.isBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(".vcf sichern")
                            }
                        }
                    }
                }

                // Hinweisbox zur Funktionsweise
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Kein Löschen, keine Duplikate: Bestehende Kontakte werden per normalisierter Telefonnummer oder Name erkannt. Nur neue Kontakte und fehlende Nummern/E-Mails werden ergänzt.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
            }

            if (state.isBusy) {
                Surface(
                    color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.25f),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            }
        }
    }

    // Merge-Vorschau-Dialog
    state.pendingMergePlan?.let { plan ->
        MergePreviewDialog(
            plan = plan,
            onToggleItem = { viewModel.toggleMergeItemSelection(it) },
            onConfirm = { viewModel.confirmMergePlan() },
            onDismiss = { viewModel.dismissMergePlan() }
        )
    }

    // Loopback-Einstellungen
    if (showSettingsDialog) {
        LoopbackSettingsDialog(
            currentPort = state.syncPort,
            currentPin = state.syncPin,
            onSave = { port, pin ->
                viewModel.updateLoopbackConfig(port, pin)
                showSettingsDialog = false
            },
            onDismiss = { showSettingsDialog = false }
        )
    }
}

@Composable
private fun StatusBanner(
    text: String,
    isError: Boolean,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isError) Icons.Default.Warning else Icons.Default.CheckCircle,
                contentDescription = null,
                tint = if (isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                }
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = "Schließen")
            }
        }
    }
}

@Composable
private fun MergePreviewDialog(
    plan: MergePlan,
    onToggleItem: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Abgleich-Vorschau", fontWeight = FontWeight.Bold)
                Text(
                    text = "${plan.sourceLabel} · ${plan.newCount} Neu · ${plan.updateCount} Ergänzen · ${plan.skipCount} Identisch",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            if (plan.newCount == 0 && plan.updateCount == 0) {
                Text("Alle ${plan.skipCount} Kontakte sind in diesem Profil bereits vollständig vorhanden. Es gibt nichts zu ändern.")
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(plan.items, key = { it.id }) { item ->
                        MergeRow(item = item, onToggle = { onToggleItem(item.id) })
                        HorizontalDivider(thickness = 0.5.dp)
                    }
                }
            }
        },
        confirmButton = {
            if (plan.selectedCount > 0) {
                Button(onClick = onConfirm) {
                    Text("${plan.selectedCount} übernehmen")
                }
            } else {
                Button(onClick = onDismiss) {
                    Text("OK")
                }
            }
        },
        dismissButton = {
            if (plan.newCount > 0 || plan.updateCount > 0) {
                TextButton(onClick = onDismiss) {
                    Text("Abbrechen")
                }
            }
        }
    )
}

@Composable
private fun MergeRow(item: MergeItem, onToggle: () -> Unit) {
    val isActionable = item.action != MergeAction.SKIP_IDENTICAL
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isActionable) {
            Checkbox(checked = item.selected, onCheckedChange = { onToggle() })
        } else {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .size(20.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.action == MergeAction.CREATE_NEW) {
                    Icon(
                        Icons.Default.PersonAdd,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(4.dp))
                } else if (item.action == MergeAction.UPDATE_EXISTING) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = item.incoming.displayName.ifBlank { "Unbenannt" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
            }
            val detailText = when (item.action) {
                MergeAction.CREATE_NEW -> {
                    val tel = item.incoming.phones.joinToString(", ") { it.number }
                    if (tel.isNotBlank()) "Neu: $tel" else "Neuer Kontakt"
                }
                MergeAction.UPDATE_EXISTING -> {
                    val parts = mutableListOf<String>()
                    if (item.addedPhones.isNotEmpty()) {
                        parts.add("+Tel: ${item.addedPhones.joinToString { it.number }}")
                    }
                    if (item.addedEmails.isNotEmpty()) {
                        parts.add("+Mail: ${item.addedEmails.joinToString { it.address }}")
                    }
                    if (!item.addedOrganization.isNullOrBlank()) {
                        parts.add("+Firma: ${item.addedOrganization}")
                    }
                    if (!item.addedNote.isNullOrBlank()) {
                        parts.add("+Notiz")
                    }
                    "Ergänzen: ${parts.joinToString(" · ")}"
                }
                MergeAction.SKIP_IDENTICAL -> "Bereits vorhanden (übersprungen)"
            }
            Text(
                text = detailText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun LoopbackSettingsDialog(
    currentPort: Int,
    currentPin: String,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var port by remember { mutableStateOf(currentPort.toString()) }
    var pin by remember { mutableStateOf(currentPin) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Loopback-Sync Einstellungen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "In beiden Profilen müssen Port und PIN identisch sein.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Lokaler Port (1024–65535)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it },
                    label = { Text("Gemeinsame Sync-PIN") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(port, pin) }) {
                Text("Speichern")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Abbrechen")
            }
        }
    )
}
