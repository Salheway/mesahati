package com.example.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.work.AndroidWorkProfileEngine
import com.example.work.AppFilter
import com.example.work.CopyActionPlan
import com.example.work.LaunchAppResult
import com.example.work.ManagedAppItem
import com.example.work.WorkProfileEngine
import com.example.work.WorkProfileSnapshot
import com.example.work.WorkProfileState
import com.example.work.dpc.WorkProfileProtocol
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface PendingActivityLaunch {
    data class ProvisionWorkProfile(val intent: Intent) : PendingActivityLaunch
    data class RunWorkCommand(
        val intent: Intent,
        val targetPackageName: String,
        val isStoreInstall: Boolean,
    ) : PendingActivityLaunch
}

data class MasahatiUiState(
    val snapshot: WorkProfileSnapshot = WorkProfileSnapshot(
        state = WorkProfileState.NOT_PROVISIONED_CAN_SETUP,
        statusTitle = "Checking work profile…",
        statusMessage = "Inspecting installed apps and Android work profile availability.",
    ),
    val isLoading: Boolean = true,
    val searchQuery: String = "",
    val selectedFilter: AppFilter = AppFilter.ALL,
    val showSetupDialog: Boolean = false,
    val pendingPackageAfterSetup: String? = null,
    val pendingVerificationPackage: String? = null,
    val pausedProfilePromptAppName: String? = null,
    val errorBannerMessage: String? = null,
    val snackbarMessage: String? = null,
    val pendingActivityLaunch: PendingActivityLaunch? = null,
) {
    val filteredApps: List<ManagedAppItem>
        get() {
            val query = searchQuery.trim()
            return snapshot.apps.filter { app ->
                val matchesFilter = when (selectedFilter) {
                    AppFilter.ALL -> true
                    AppFilter.COPIED -> app.hasWorkCopy
                    AppFilter.USER_APPS -> !app.isSystemApp
                    AppFilter.SYSTEM_APPS -> app.isSystemApp
                }
                val matchesQuery = query.isEmpty() ||
                    app.appName.contains(query, ignoreCase = true) ||
                    app.packageName.contains(query, ignoreCase = true)
                matchesFilter && matchesQuery
            }
        }
}

class MasahatiViewModel(
    private val engine: WorkProfileEngine,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MasahatiUiState())
    val uiState: StateFlow<MasahatiUiState> = _uiState.asStateFlow()

    private val unregisterObservers: () -> Unit

    init {
        unregisterObservers = engine.registerObservers {
            refreshAppsAndProfile()
        }
        refreshAppsAndProfile()
    }

    override fun onCleared() {
        unregisterObservers()
        super.onCleared()
    }

    fun refreshAppsAndProfile() {
        viewModelScope.launch {
            val freshSnapshot = withContext(ioDispatcher) {
                engine.loadSnapshot()
            }

            var verificationMessage: String? = null
            var clearPendingVerification = false

            val pendingVerifyPkg = _uiState.value.pendingVerificationPackage
            if (pendingVerifyPkg != null) {
                val matched = freshSnapshot.apps.firstOrNull { it.packageName == pendingVerifyPkg }
                if (matched != null && matched.hasWorkCopy) {
                    verificationMessage = "Copy ready: ${matched.appName} is now installed in the work profile."
                    clearPendingVerification = true
                }
            }

            _uiState.update { current ->
                current.copy(
                    snapshot = freshSnapshot,
                    isLoading = false,
                    pendingVerificationPackage = if (clearPendingVerification) null else current.pendingVerificationPackage,
                    snackbarMessage = verificationMessage ?: current.snackbarMessage,
                )
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun selectFilter(filter: AppFilter) {
        _uiState.update { it.copy(selectedFilter = filter) }
    }

    fun requestSetupWorkProfile(pendingPackageName: String? = null) {
        val state = _uiState.value.snapshot.state
        if (state == WorkProfileState.PROVISIONING_UNAVAILABLE) {
            _uiState.update {
                it.copy(
                    errorBannerMessage = it.snapshot.provisioningPreconditionDetail
                        ?: it.snapshot.statusMessage
                )
            }
            return
        }
        if (state == WorkProfileState.EXTERNAL_ORG_MANAGED) {
            _uiState.update { it.copy(errorBannerMessage = it.snapshot.statusMessage) }
            return
        }
        _uiState.update {
            it.copy(
                showSetupDialog = true,
                pendingPackageAfterSetup = pendingPackageName,
                errorBannerMessage = null,
            )
        }
    }

    fun dismissSetupDialog() {
        _uiState.update { it.copy(showSetupDialog = false) }
    }

    fun confirmStartAndroidProvisioning() {
        val intent = engine.buildProvisioningIntent()
        if (intent == null) {
            _uiState.update {
                it.copy(
                    showSetupDialog = false,
                    errorBannerMessage = "Android Managed Provisioning is unavailable on this device.",
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                showSetupDialog = false,
                pendingActivityLaunch = PendingActivityLaunch.ProvisionWorkProfile(intent),
            )
        }
    }

    /**
     * Called after Android's provisioning flow returns. Setup is ONLY considered complete once
     * we re-inspect the device and confirm that Masahati's work profile is provisioned and active.
     */
    fun onProvisioningReturned(resultCode: Int) {
        viewModelScope.launch {
            val freshSnapshot = withContext(ioDispatcher) {
                engine.loadSnapshot()
            }
            val pendingPkg = _uiState.value.pendingPackageAfterSetup

            when (freshSnapshot.state) {
                WorkProfileState.MANAGED_BY_MASAHATI_READY -> {
                    val targetApp = pendingPkg?.let { pkg ->
                        freshSnapshot.apps.firstOrNull { it.packageName == pkg }
                    }
                    _uiState.update {
                        it.copy(
                            snapshot = freshSnapshot,
                            isLoading = false,
                            pendingPackageAfterSetup = null,
                            errorBannerMessage = null,
                            snackbarMessage = if (targetApp != null) {
                                "Work profile is ready. Continuing copy for ${targetApp.appName}…"
                            } else {
                                "Work profile setup complete and ready."
                            },
                        )
                    }
                    if (targetApp != null) {
                        onCreateCopyClicked(targetApp)
                    }
                }

                WorkProfileState.MANAGED_BY_MASAHATI_PAUSED -> {
                    _uiState.update {
                        it.copy(
                            snapshot = freshSnapshot,
                            isLoading = false,
                            pendingPackageAfterSetup = null,
                            snackbarMessage = "Work profile created, but it is currently paused. Turn it on to continue.",
                        )
                    }
                }

                else -> {
                    val message = if (resultCode == Activity.RESULT_CANCELED) {
                        "Work profile setup was canceled before completion."
                    } else {
                        "Work profile provisioning did not complete yet. Verify Android setup finished and tap Refresh."
                    }
                    _uiState.update {
                        it.copy(
                            snapshot = freshSnapshot,
                            isLoading = false,
                            pendingPackageAfterSetup = null,
                            errorBannerMessage = message,
                        )
                    }
                }
            }
        }
    }

    fun onCreateCopyClicked(app: ManagedAppItem) {
        val currentSnapshot = _uiState.value.snapshot
        when (val plan = engine.planCreateCopy(app, currentSnapshot)) {
            is CopyActionPlan.StartProvisioningFirst -> {
                requestSetupWorkProfile(pendingPackageName = plan.pendingPackageName)
            }

            is CopyActionPlan.DispatchWorkCommand -> {
                _uiState.update {
                    it.copy(
                        errorBannerMessage = null,
                        pendingVerificationPackage = plan.targetPackageName,
                        pendingActivityLaunch = PendingActivityLaunch.RunWorkCommand(
                            intent = plan.intent,
                            targetPackageName = plan.targetPackageName,
                            isStoreInstall = plan.isStoreInstall,
                        ),
                    )
                }
            }

            is CopyActionPlan.CompletedDirectly -> {
                _uiState.update {
                    it.copy(
                        errorBannerMessage = null,
                        snackbarMessage = plan.message,
                    )
                }
                refreshAppsAndProfile()
            }

            is CopyActionPlan.Blocked -> {
                if (currentSnapshot.state == WorkProfileState.MANAGED_BY_MASAHATI_PAUSED) {
                    _uiState.update { it.copy(pausedProfilePromptAppName = app.appName) }
                } else {
                    _uiState.update { it.copy(errorBannerMessage = plan.reason) }
                }
            }
        }
    }

    fun onRemoveCopyClicked(app: ManagedAppItem) {
        val currentSnapshot = _uiState.value.snapshot
        when (val plan = engine.planRemoveCopy(app, currentSnapshot)) {
            is CopyActionPlan.DispatchWorkCommand -> {
                _uiState.update {
                    it.copy(
                        errorBannerMessage = null,
                        pendingActivityLaunch = PendingActivityLaunch.RunWorkCommand(
                            intent = plan.intent,
                            targetPackageName = plan.targetPackageName,
                            isStoreInstall = false,
                        ),
                    )
                }
            }

            is CopyActionPlan.Blocked -> {
                _uiState.update { it.copy(errorBannerMessage = plan.reason) }
            }

            else -> refreshAppsAndProfile()
        }
    }

    fun onWorkCommandReturned(targetPackageName: String, data: Intent?) {
        val resultCode = data?.getStringExtra(WorkProfileProtocol.EXTRA_RESULT_CODE)
        val resultMsg = data?.getStringExtra(WorkProfileProtocol.EXTRA_RESULT_MESSAGE)

        viewModelScope.launch {
            val freshSnapshot = withContext(ioDispatcher) {
                engine.loadSnapshot()
            }
            val matched = freshSnapshot.apps.firstOrNull { it.packageName == targetPackageName }
            val verifiedInstalled = matched?.hasWorkCopy == true

            val (bannerError, toast) = when (resultCode) {
                WorkProfileProtocol.RESULT_COPIED_SYSTEM_APP,
                WorkProfileProtocol.RESULT_COPIED_EXISTING_PACKAGE,
                WorkProfileProtocol.RESULT_ALREADY_INSTALLED -> {
                    if (verifiedInstalled) {
                        null to "Copy ready: ${matched?.appName ?: targetPackageName} is installed in the work profile."
                    } else {
                        "Installation returned without a launchable copy for $targetPackageName in the work profile." to null
                    }
                }

                WorkProfileProtocol.RESULT_OPENED_WORK_STORE -> {
                    if (verifiedInstalled) {
                        null to "Copy ready: ${matched?.appName ?: targetPackageName} is now installed in the work profile."
                    } else {
                        null to (resultMsg ?: "Install the app in the work-profile store, then return here to verify.")
                    }
                }

                WorkProfileProtocol.RESULT_UNINSTALL_REQUESTED -> {
                    if (!verifiedInstalled) {
                        null to "Removed the work-profile copy. The personal installation remains intact."
                    } else {
                        null to "Uninstall screen closed. Refreshing copy status…"
                    }
                }

                WorkProfileProtocol.RESULT_UNSUPPORTED_ROUTE,
                WorkProfileProtocol.RESULT_NOT_PROFILE_OWNER,
                WorkProfileProtocol.RESULT_FAILED -> {
                    (resultMsg ?: "Could not install $targetPackageName inside the work profile.") to null
                }

                else -> {
                    if (verifiedInstalled) {
                        null to "Copy ready: ${matched?.appName ?: targetPackageName}."
                    } else {
                        null to null
                    }
                }
            }

            _uiState.update {
                it.copy(
                    snapshot = freshSnapshot,
                    isLoading = false,
                    pendingVerificationPackage = if (verifiedInstalled || bannerError != null) null else targetPackageName,
                    errorBannerMessage = bannerError,
                    snackbarMessage = toast,
                )
            }
        }
    }

    fun onOpenOriginalClicked(app: ManagedAppItem) {
        when (val result = engine.launchOriginal(app, _uiState.value.snapshot)) {
            is LaunchAppResult.Launched -> {
                _uiState.update { it.copy(errorBannerMessage = null) }
            }

            is LaunchAppResult.Failed -> {
                _uiState.update { it.copy(errorBannerMessage = result.errorMessage) }
            }

            is LaunchAppResult.WorkProfilePaused -> Unit
        }
    }

    fun onOpenCopyClicked(app: ManagedAppItem) {
        when (val result = engine.launchCopy(app, _uiState.value.snapshot)) {
            is LaunchAppResult.Launched -> {
                _uiState.update { it.copy(errorBannerMessage = null) }
            }

            is LaunchAppResult.WorkProfilePaused -> {
                // Explicitly surface paused work profile state; NEVER fall back to personal app
                _uiState.update {
                    it.copy(
                        pausedProfilePromptAppName = app.appName,
                        errorBannerMessage = "Work profile is paused. Turn it on before opening the copy of ${app.appName}.",
                    )
                }
            }

            is LaunchAppResult.Failed -> {
                // Keep user on current screen and show exact failure; NEVER silently open personal app
                _uiState.update { it.copy(errorBannerMessage = result.errorMessage) }
            }
        }
    }

    fun onResumeWorkProfileClicked() {
        val (_, message) = engine.requestResumeWorkProfile(_uiState.value.snapshot)
        _uiState.update {
            it.copy(
                pausedProfilePromptAppName = null,
                snackbarMessage = message,
            )
        }
        refreshAppsAndProfile()
    }

    fun dismissPausedDialog() {
        _uiState.update { it.copy(pausedProfilePromptAppName = null) }
    }

    fun dismissErrorBanner() {
        _uiState.update { it.copy(errorBannerMessage = null) }
    }

    fun consumePendingActivityLaunch() {
        _uiState.update { it.copy(pendingActivityLaunch = null) }
    }

    fun reportActivityLaunchFailure(message: String) {
        _uiState.update {
            it.copy(
                pendingActivityLaunch = null,
                errorBannerMessage = message,
            )
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    class Factory(private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MasahatiViewModel(
                engine = AndroidWorkProfileEngine(context.applicationContext),
            ) as T
        }
    }
}
