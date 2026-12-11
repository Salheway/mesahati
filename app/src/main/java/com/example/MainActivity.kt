package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.MasahatiViewModel
import com.example.ui.PendingActivityLaunch
import com.example.ui.screens.InstalledAppsHomeScreen
import com.example.ui.theme.MasahatiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MasahatiTheme {
                val vm: MasahatiViewModel = viewModel(factory = MasahatiViewModel.Factory(applicationContext))
                MasahatiAppRoot(viewModel = vm)
            }
        }
    }
}

@Composable
fun MasahatiAppRoot(
    viewModel: MasahatiViewModel,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var activeWorkCommandPackage by remember { mutableStateOf<String?>(null) }

    val provisioningLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        viewModel.onProvisioningReturned(result.resultCode)
    }

    val workCommandLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val pkg = activeWorkCommandPackage
        activeWorkCommandPackage = null
        if (pkg != null) {
            viewModel.onWorkCommandReturned(pkg, result.data)
        } else {
            viewModel.refreshAppsAndProfile()
        }
    }

    // Refresh copy status whenever the user returns from Android setup, work-profile store, or uninstall
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshAppsAndProfile()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(state.pendingActivityLaunch) {
        when (val request = state.pendingActivityLaunch) {
            is PendingActivityLaunch.ProvisionWorkProfile -> {
                viewModel.consumePendingActivityLaunch()
                runCatching {
                    provisioningLauncher.launch(request.intent)
                }.onFailure { err ->
                    viewModel.reportActivityLaunchFailure(
                        "Unable to start Android work profile provisioning: ${err.localizedMessage ?: "no handler found"}."
                    )
                }
            }

            is PendingActivityLaunch.RunWorkCommand -> {
                viewModel.consumePendingActivityLaunch()
                activeWorkCommandPackage = request.targetPackageName
                runCatching {
                    workCommandLauncher.launch(request.intent)
                }.onFailure { err ->
                    activeWorkCommandPackage = null
                    viewModel.reportActivityLaunchFailure(
                        "Unable to reach Masahati inside the work profile: ${err.localizedMessage ?: "cross-profile command unavailable"}."
                    )
                }
            }

            null -> Unit
        }
    }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            InstalledAppsHomeScreen(
                state = state,
                onSearchChanged = viewModel::updateSearchQuery,
                onFilterSelected = viewModel::selectFilter,
                onRefresh = viewModel::refreshAppsAndProfile,
                onSetupWorkProfile = { viewModel.requestSetupWorkProfile() },
                onResumeWorkProfile = viewModel::onResumeWorkProfileClicked,
                onCreateCopy = viewModel::onCreateCopyClicked,
                onOpenOriginal = viewModel::onOpenOriginalClicked,
                onOpenCopy = viewModel::onOpenCopyClicked,
                onRemoveCopy = viewModel::onRemoveCopyClicked,
                onDismissErrorBanner = viewModel::dismissErrorBanner,
                onConfirmStartProvisioning = viewModel::confirmStartAndroidProvisioning,
                onDismissSetupDialog = viewModel::dismissSetupDialog,
                onDismissPausedDialog = viewModel::dismissPausedDialog,
                modifier = Modifier.widthIn(max = 760.dp),
            )
        }
    }
}
