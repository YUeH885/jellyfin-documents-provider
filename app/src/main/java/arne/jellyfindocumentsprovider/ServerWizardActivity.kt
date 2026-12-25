package arne.jellyfindocumentsprovider

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import arne.jellyfindocumentsprovider.ui.serverWizard.LibrarySelectionScreen
import arne.jellyfindocumentsprovider.ui.serverWizard.ServerInfoScreen
import arne.jellyfindocumentsprovider.ui.serverWizard.ServerWizardViewModel
import arne.jellyfindocumentsprovider.ui.theme.JellyfinDocumentsProviderTheme

class ServerWizardActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            JellyfinDocumentsProviderTheme {
                Content()
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Content() {
        val model: ServerWizardViewModel = viewModel()
        val account = model.selectedAccount
        BackHandler(enabled = account != null) { model.backToLogin() }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (account == null) "Add Server" else "Select Libraries") },
                    navigationIcon = {
                        IconButton(onClick = { if (account == null) finish() else model.backToLogin() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                )
            }
        ) { padding ->
            Box(Modifier.padding(padding).padding(horizontal = 16.dp)) {
                if (account == null) {
                    ServerInfoScreen(viewModel = model, next = model::selectLibraries)
                } else {
                    LibrarySelectionScreen(
                        server = account.server,
                        accessToken = account.accessToken,
                        onSaved = { finish() }
                    )
                }
            }
        }
    }
}
