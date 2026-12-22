package io.github.profilkontaktsync

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import io.github.profilkontaktsync.ui.MainScreen
import io.github.profilkontaktsync.ui.MainViewModel
import io.github.profilkontaktsync.ui.theme.ProfilKontaktSyncTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val granted = hasContactPermissions()
        viewModel.onPermissionStatusChanged(granted)
        if (granted) {
            viewModel.pendingIncomingUri?.let { uri ->
                viewModel.pendingIncomingUri = null
                viewModel.importFromUri(uri, "Empfangen aus anderem Profil")
            }
        }
    }

    private val openVcfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importFromUri(uri, "Importierte .vcf Datei")
        }
    }

    private val createVcfLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/x-vcard")
    ) { uri ->
        if (uri != null) {
            viewModel.exportVCardToUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val granted = hasContactPermissions()
        viewModel.onPermissionStatusChanged(granted)
        // Nach dem Drehen liegt derselbe Intent noch vor und würde den Import erneut starten
        if (savedInstanceState == null) handleIncomingIntent(intent)

        if (!granted && savedInstanceState == null) {
            requestNeededPermissions()
        }

        setContent {
            ProfilKontaktSyncTheme {
                MainScreen(
                    viewModel = viewModel,
                    onRequestPermissions = { requestNeededPermissions() },
                    onShareContacts = {
                        viewModel.buildShareVCardIntent { chooser ->
                            startActivity(chooser)
                        }
                    },
                    onPickVcfToImport = {
                        openVcfLauncher.launch(arrayOf("text/x-vcard", "text/vcard", "application/json", "*/*"))
                    },
                    onExportVcfBackup = {
                        createVcfLauncher.launch("ProfilKontaktSync_Backup.vcf")
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.onPermissionStatusChanged(hasContactPermissions())
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            }
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }

        if (uri != null) {
            if (hasContactPermissions()) {
                viewModel.importFromUri(uri, "Empfangen aus anderem Profil / Datei")
            } else {
                viewModel.pendingIncomingUri = uri
            }
        }
    }

    private fun hasContactPermissions(): Boolean {
        val read = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        val write = ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        return read && write
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.WRITE_CONTACTS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }
}
