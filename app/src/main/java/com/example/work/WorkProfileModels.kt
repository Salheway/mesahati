package com.example.work

import android.content.ComponentName
import android.os.UserHandle

enum class WorkProfileState {
    MANAGED_BY_MASAHATI_READY,
    MANAGED_BY_MASAHATI_PAUSED,
    EXTERNAL_ORG_MANAGED,
    NOT_PROVISIONED_CAN_SETUP,
    PROVISIONING_UNAVAILABLE,
}

enum class AppCopyStatus {
    COPY_READY,
    WORK_PROFILE_PAUSED,
    CAN_CREATE_DIRECT,
    INSTALL_VIA_WORK_STORE,
    SETUP_REQUIRED,
    UNAVAILABLE_EXPLAINED,
}

enum class AppFilter(val label: String) {
    ALL("All"),
    COPIED("Copied"),
    USER_APPS("User apps"),
    SYSTEM_APPS("System apps"),
}

data class ManagedAppItem(
    val packageName: String,
    val appName: String,
    val personalComponent: ComponentName,
    val workComponent: ComponentName?,
    val isSystemApp: Boolean,
    val copyStatus: AppCopyStatus,
    val limitationReason: String? = null,
) {
    val hasWorkCopy: Boolean
        get() = workComponent != null
}

data class WorkProfileSnapshot(
    val state: WorkProfileState,
    val statusTitle: String,
    val statusMessage: String,
    val provisioningPreconditionDetail: String? = null,
    val isWorkProfilePaused: Boolean = false,
    val hasWorkProfileStore: Boolean = false,
    val isAffiliatedProfileOwner: Boolean = false,
    val isRunningInsideWorkProfile: Boolean = false,
    val personalUserHandle: UserHandle? = null,
    val workUserHandle: UserHandle? = null,
    val apps: List<ManagedAppItem> = emptyList(),
) {
    val copiedCount: Int
        get() = apps.count { it.hasWorkCopy }
}

sealed interface LaunchAppResult {
    data object Launched : LaunchAppResult
    data object WorkProfilePaused : LaunchAppResult
    data class Failed(val errorMessage: String) : LaunchAppResult
}

sealed interface CopyActionPlan {
    data class StartProvisioningFirst(val pendingPackageName: String) : CopyActionPlan
    data class DispatchWorkCommand(
        val intent: android.content.Intent,
        val isStoreInstall: Boolean,
        val targetPackageName: String,
    ) : CopyActionPlan

    data class CompletedDirectly(val message: String) : CopyActionPlan
    data class Blocked(val reason: String) : CopyActionPlan
}
