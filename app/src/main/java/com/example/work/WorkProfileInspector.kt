package com.example.work

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.CrossProfileApps
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import com.example.work.dpc.MasahatiDeviceAdminReceiver
import com.example.work.dpc.WorkProfileProtocol

interface WorkProfileEngine {
    fun loadSnapshot(): WorkProfileSnapshot
    fun buildProvisioningIntent(): Intent?
    fun planCreateCopy(app: ManagedAppItem, snapshot: WorkProfileSnapshot): CopyActionPlan
    fun planRemoveCopy(app: ManagedAppItem, snapshot: WorkProfileSnapshot): CopyActionPlan
    fun launchOriginal(app: ManagedAppItem, snapshot: WorkProfileSnapshot): LaunchAppResult
    fun launchCopy(app: ManagedAppItem, snapshot: WorkProfileSnapshot): LaunchAppResult
    fun requestResumeWorkProfile(snapshot: WorkProfileSnapshot): Pair<Boolean, String>
    fun registerObservers(onChanged: () -> Unit): () -> Unit
}

class AndroidWorkProfileEngine(
    private val context: Context,
) : WorkProfileEngine {

    private val appContext = context.applicationContext

    override fun loadSnapshot(): WorkProfileSnapshot {
        val pm = appContext.packageManager
        val userManager = appContext.getSystemService(Context.USER_SERVICE) as? UserManager
        val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val launcherApps = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps

        val myHandle = Process.myUserHandle()
        val isProfileOwnerHere = runCatching {
            dpm?.isProfileOwnerApp(appContext.packageName) == true
        }.getOrDefault(false)

        val supportsManagedUsers = runCatching {
            pm.hasSystemFeature(PackageManager.FEATURE_MANAGED_USERS)
        }.getOrDefault(false)

        val allProfiles: List<UserHandle> = runCatching {
            userManager?.userProfiles ?: listOf(myHandle)
        }.getOrDefault(listOf(myHandle))

        val crossProfileTargets: List<UserHandle> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                appContext.getSystemService(CrossProfileApps::class.java)?.targetUserProfiles ?: emptyList()
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val otherProfile = (allProfiles.filter { it != myHandle } + crossProfileTargets).firstOrNull()
        val personalHandle = if (isProfileOwnerHere) (otherProfile ?: myHandle) else myHandle
        val workHandle = if (isProfileOwnerHere) myHandle else otherProfile

        val isOrgOwnedWithManagedProfile = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { dpm?.isOrganizationOwnedDeviceWithManagedProfile == true }.getOrDefault(false)
        } else {
            false
        }

        val isWorkProfilePaused = if (workHandle != null && userManager != null) {
            runCatching { userManager.isQuietModeEnabled(workHandle) }.getOrDefault(false)
        } else {
            false
        }

        val workActivities: List<LauncherActivityInfo> = if (workHandle != null && launcherApps != null) {
            runCatching { launcherApps.getActivityList(null, workHandle) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val personalActivities: List<LauncherActivityInfo> = if (launcherApps != null) {
            runCatching { launcherApps.getActivityList(null, personalHandle) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        // Determine if Masahati owns the existing work profile:
        // Either we are running as profile owner, or Masahati's cross-profile command intent
        // resolves AND Masahati is installed in that work profile without an org-owned lock.
        val masahatiInWorkProfile = isProfileOwnerHere ||
            workActivities.any { it.applicationInfo.packageName == appContext.packageName }
        val canResolveWorkBridge = isProfileOwnerHere ||
            pm.resolveActivity(
                WorkProfileProtocol.buildWorkCommandIntent(
                    WorkProfileProtocol.COMMAND_CREATE_COPY,
                    appContext.packageName,
                ),
                PackageManager.MATCH_DEFAULT_ONLY,
            ) != null

        val isMasahatiManaged = workHandle != null &&
            !isOrgOwnedWithManagedProfile &&
            (isProfileOwnerHere || (masahatiInWorkProfile && canResolveWorkBridge))

        val isAffiliated = if (isProfileOwnerHere && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dpm != null) {
            runCatching { dpm.isAffiliatedUser }.getOrDefault(false)
        } else {
            false
        }

        // Check if a work-profile app store (such as Play Store) is installed in the work profile
        val hasWorkStore = if (workHandle != null) {
            workActivities.any { info ->
                val pkg = info.applicationInfo.packageName
                pkg == "com.android.vending" ||
                    pkg.contains("vending", ignoreCase = true) ||
                    pkg.contains("appstore", ignoreCase = true) ||
                    pkg.contains("finsky", ignoreCase = true) ||
                    pkg.contains("fdroid", ignoreCase = true)
            } || (isProfileOwnerHere && hasStoreInCurrentProfile(pm))
        } else {
            false
        }

        // Evaluate official Android provisioning preconditions when no work profile exists
        val preconditionReason = evaluateProvisioningPrecondition(
            supportsManagedUsers = supportsManagedUsers,
            userManager = userManager,
            dpm = dpm,
            pm = pm,
        )

        val state = when {
            workHandle != null && isMasahatiManaged && isWorkProfilePaused ->
                WorkProfileState.MANAGED_BY_MASAHATI_PAUSED

            workHandle != null && isMasahatiManaged ->
                WorkProfileState.MANAGED_BY_MASAHATI_READY

            workHandle != null ->
                WorkProfileState.EXTERNAL_ORG_MANAGED

            preconditionReason == null ->
                WorkProfileState.NOT_PROVISIONED_CAN_SETUP

            else ->
                WorkProfileState.PROVISIONING_UNAVAILABLE
        }

        val (title, message) = describeState(state, preconditionReason, hasWorkStore)

        val workByPackage = LinkedHashMap<String, ComponentName>()
        for (activity in workActivities) {
            val pkg = activity.applicationInfo.packageName
            if (!workByPackage.containsKey(pkg)) {
                workByPackage[pkg] = activity.componentName
            }
        }

        val seenPersonal = LinkedHashSet<String>()
        val items = mutableListOf<ManagedAppItem>()
        for (activity in personalActivities) {
            val pkg = activity.applicationInfo.packageName
            if (pkg == appContext.packageName) continue
            if (!seenPersonal.add(pkg)) continue

            val label = activity.label?.toString()?.trim().orEmpty().ifBlank { pkg }
            val isSystem = (activity.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val workComponent = workByPackage[pkg]

            val (copyStatus, reason) = resolveCopyStatus(
                profileState = state,
                hasWorkCopy = workComponent != null,
                isSystemApp = isSystem,
                isAffiliated = isAffiliated,
                hasWorkStore = hasWorkStore,
                preconditionDetail = preconditionReason,
            )

            items.add(
                ManagedAppItem(
                    packageName = pkg,
                    appName = label,
                    personalComponent = activity.componentName,
                    workComponent = workComponent,
                    isSystemApp = isSystem,
                    copyStatus = copyStatus,
                    limitationReason = reason,
                )
            )
        }

        items.sortWith(
            compareByDescending<ManagedAppItem> { it.hasWorkCopy }
                .thenBy { it.appName.lowercase() }
        )

        return WorkProfileSnapshot(
            state = state,
            statusTitle = title,
            statusMessage = message,
            provisioningPreconditionDetail = preconditionReason,
            isWorkProfilePaused = isWorkProfilePaused,
            hasWorkProfileStore = hasWorkStore,
            isAffiliatedProfileOwner = isAffiliated,
            isRunningInsideWorkProfile = isProfileOwnerHere,
            personalUserHandle = personalHandle,
            workUserHandle = workHandle,
            apps = items,
        )
    }

    override fun buildProvisioningIntent(): Intent? {
        val pm = appContext.packageManager
        val intent = Intent(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE).apply {
            putExtra(
                DevicePolicyManager.EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME,
                MasahatiDeviceAdminReceiver.getComponentName(appContext),
            )
        }
        return if (intent.resolveActivity(pm) != null) intent else null
    }

    override fun planCreateCopy(
        app: ManagedAppItem,
        snapshot: WorkProfileSnapshot,
    ): CopyActionPlan {
        if (app.hasWorkCopy) {
            return CopyActionPlan.CompletedDirectly("${app.appName} already has a copy in the work profile.")
        }

        return when (snapshot.state) {
            WorkProfileState.NOT_PROVISIONED_CAN_SETUP ->
                CopyActionPlan.StartProvisioningFirst(app.packageName)

            WorkProfileState.MANAGED_BY_MASAHATI_PAUSED ->
                CopyActionPlan.Blocked("Work profile is paused. Turn on the work profile first to copy ${app.appName}.")

            WorkProfileState.EXTERNAL_ORG_MANAGED ->
                CopyActionPlan.Blocked("Another organization manages this device’s work profile. Masahati cannot install apps into it.")

            WorkProfileState.PROVISIONING_UNAVAILABLE ->
                CopyActionPlan.Blocked(
                    snapshot.provisioningPreconditionDetail
                        ?: "This device does not support Android work profile provisioning."
                )

            WorkProfileState.MANAGED_BY_MASAHATI_READY -> {
                if (app.copyStatus == AppCopyStatus.UNAVAILABLE_EXPLAINED) {
                    return CopyActionPlan.Blocked(
                        app.limitationReason
                            ?: "No supported installation route is available for ${app.appName} in this work profile."
                    )
                }

                // If running inside the work profile itself as Profile Owner, execute directly
                if (snapshot.isRunningInsideWorkProfile) {
                    return executeDirectInProfileOwner(app)
                }

                val commandType = if (app.copyStatus == AppCopyStatus.INSTALL_VIA_WORK_STORE) {
                    WorkProfileProtocol.COMMAND_OPEN_WORK_STORE
                } else {
                    WorkProfileProtocol.COMMAND_CREATE_COPY
                }

                val commandIntent = WorkProfileProtocol.buildWorkCommandIntent(
                    commandType = commandType,
                    targetPackage = app.packageName,
                )

                CopyActionPlan.DispatchWorkCommand(
                    intent = commandIntent,
                    isStoreInstall = app.copyStatus == AppCopyStatus.INSTALL_VIA_WORK_STORE,
                    targetPackageName = app.packageName,
                )
            }
        }
    }

    override fun planRemoveCopy(
        app: ManagedAppItem,
        snapshot: WorkProfileSnapshot,
    ): CopyActionPlan {
        if (!app.hasWorkCopy) {
            return CopyActionPlan.Blocked("${app.appName} does not have a work-profile copy.")
        }
        if (snapshot.state == WorkProfileState.MANAGED_BY_MASAHATI_PAUSED) {
            return CopyActionPlan.Blocked("Work profile is paused. Turn it on before removing a copy.")
        }
        if (snapshot.state != WorkProfileState.MANAGED_BY_MASAHATI_READY) {
            return CopyActionPlan.Blocked("Masahati cannot remove apps from a work profile managed by another organization.")
        }
        val intent = WorkProfileProtocol.buildWorkCommandIntent(
            commandType = WorkProfileProtocol.COMMAND_UNINSTALL_COPY,
            targetPackage = app.packageName,
        )
        return CopyActionPlan.DispatchWorkCommand(
            intent = intent,
            isStoreInstall = false,
            targetPackageName = app.packageName,
        )
    }

    private fun executeDirectInProfileOwner(app: ManagedAppItem): CopyActionPlan {
        val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return CopyActionPlan.Blocked("DevicePolicyManager is unavailable.")
        val admin = MasahatiDeviceAdminReceiver.getComponentName(appContext)
        if (app.isSystemApp) {
            val enabled = runCatching {
                dpm.enableSystemApp(admin, app.packageName)
                true
            }.getOrDefault(false)
            if (enabled) {
                return CopyActionPlan.CompletedDirectly("Enabled ${app.appName} inside the work profile.")
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && runCatching { dpm.isAffiliatedUser }.getOrDefault(false)) {
            val installed = runCatching { dpm.installExistingPackage(admin, app.packageName) }.getOrDefault(false)
            if (installed) {
                return CopyActionPlan.CompletedDirectly("Installed ${app.appName} inside the work profile.")
            }
        }
        val storeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${app.packageName}"))
        return if (storeIntent.resolveActivity(appContext.packageManager) != null) {
            CopyActionPlan.DispatchWorkCommand(
                intent = storeIntent,
                isStoreInstall = true,
                targetPackageName = app.packageName,
            )
        } else {
            CopyActionPlan.Blocked(
                "No app store is available in the work profile and Android restricts direct cloning for ${app.appName}."
            )
        }
    }

    override fun launchOriginal(
        app: ManagedAppItem,
        snapshot: WorkProfileSnapshot,
    ): LaunchAppResult {
        val launcherApps = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            ?: return LaunchAppResult.Failed("Android LauncherApps service is unavailable.")
        val handle = snapshot.personalUserHandle ?: Process.myUserHandle()
        return try {
            launcherApps.startMainActivity(app.personalComponent, handle, null, null)
            LaunchAppResult.Launched
        } catch (e: Throwable) {
            LaunchAppResult.Failed("Could not open original ${app.appName}: ${e.localizedMessage ?: "launch failed"}")
        }
    }

    override fun launchCopy(
        app: ManagedAppItem,
        snapshot: WorkProfileSnapshot,
    ): LaunchAppResult {
        // Strictly check paused state first; NEVER silently launch the personal instance.
        if (snapshot.isWorkProfilePaused) {
            return LaunchAppResult.WorkProfilePaused
        }
        val workHandle = snapshot.workUserHandle
            ?: return LaunchAppResult.Failed("No active work profile was found to open ${app.appName}.")
        val workComponent = app.workComponent
            ?: return LaunchAppResult.Failed("${app.appName} is not installed in the work profile.")
        val launcherApps = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            ?: return LaunchAppResult.Failed("Android LauncherApps service is unavailable.")

        return try {
            launcherApps.startMainActivity(workComponent, workHandle, null, null)
            LaunchAppResult.Launched
        } catch (e: Throwable) {
            LaunchAppResult.Failed(
                "Could not open work-profile copy of ${app.appName}: ${e.localizedMessage ?: "launch denied by system"}."
            )
        }
    }

    override fun requestResumeWorkProfile(snapshot: WorkProfileSnapshot): Pair<Boolean, String> {
        val workHandle = snapshot.workUserHandle
            ?: return false to "No work profile found."
        val userManager = appContext.getSystemService(Context.USER_SERVICE) as? UserManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && userManager != null) {
            val resumedDirectly = runCatching {
                userManager.requestQuietModeEnabled(false, workHandle)
            }.getOrDefault(false)
            if (resumedDirectly) {
                return true to "Turning work profile back on…"
            }
        }

        // Open Android's accounts/work settings so the user can unpause the work profile cleanly
        val settingsIntents = listOf(
            Intent(Settings.ACTION_SYNC_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in settingsIntents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (intent.resolveActivity(appContext.packageManager) != null) {
                val opened = runCatching {
                    appContext.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (opened) {
                    return true to "Opened Android settings. Turn the Work profile switch back on, then return to Masahati."
                }
            }
        }

        return false to "Use the Android Quick Settings “Work apps” tile or Settings → Passwords & accounts to turn the work profile back on."
    }

    override fun registerObservers(onChanged: () -> Unit): () -> Unit {
        val launcherApps = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
        val launcherCallback = object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String?, user: UserHandle?) = onChanged()
            override fun onPackageAdded(packageName: String?, user: UserHandle?) = onChanged()
            override fun onPackageChanged(packageName: String?, user: UserHandle?) = onChanged()
            override fun onPackagesAvailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) = onChanged()
            override fun onPackagesUnavailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) = onChanged()
        }

        runCatching { launcherApps?.registerCallback(launcherCallback) }

        val profileReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                onChanged()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
            addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNLOCKED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(profileReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                appContext.registerReceiver(profileReceiver, filter)
            }
        }

        return {
            runCatching { launcherApps?.unregisterCallback(launcherCallback) }
            runCatching { appContext.unregisterReceiver(profileReceiver) }
        }
    }

    private fun hasStoreInCurrentProfile(pm: PackageManager): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${appContext.packageName}"))
        return intent.resolveActivity(pm) != null
    }

    companion object {
        internal fun evaluateProvisioningPrecondition(
            supportsManagedUsers: Boolean,
            userManager: UserManager?,
            dpm: DevicePolicyManager?,
            pm: PackageManager,
        ): String? {
            if (!supportsManagedUsers) {
                return "Android reports this device does not support managed users (FEATURE_MANAGED_USERS is missing)."
            }
            if (dpm == null) {
                return "Android DevicePolicyManager is unavailable on this device."
            }

            if (userManager != null) {
                val isSystemUser = runCatching { userManager.isSystemUser }.getOrDefault(true)
                if (!isSystemUser) {
                    return "Android only allows creating a work profile from the primary user account."
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val disallowManagedProfile = runCatching {
                        userManager.hasUserRestriction(UserManager.DISALLOW_ADD_MANAGED_PROFILE)
                    }.getOrDefault(false)
                    if (disallowManagedProfile) {
                        return "Android blocked work profile creation because DISALLOW_ADD_MANAGED_PROFILE is active on this device."
                    }
                }
                val disallowAddUser = runCatching {
                    userManager.hasUserRestriction(UserManager.DISALLOW_ADD_USER)
                }.getOrDefault(false)
                if (disallowAddUser) {
                    return "Android blocked work profile creation because adding users or profiles is restricted (DISALLOW_ADD_USER)."
                }
            }

            val allowed = runCatching {
                dpm.isProvisioningAllowed(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE)
            }.getOrDefault(false)

            if (!allowed) {
                return "Android declined work profile provisioning (isProvisioningAllowed returned false). The device may already have a device owner, reached its user limit, or restricted managed profiles."
            }

            val provisionIntent = Intent(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE)
            if (provisionIntent.resolveActivity(pm) == null) {
                return "No Android Managed Provisioning handler is installed on this device."
            }

            return null
        }

        internal fun resolveCopyStatus(
            profileState: WorkProfileState,
            hasWorkCopy: Boolean,
            isSystemApp: Boolean,
            isAffiliated: Boolean,
            hasWorkStore: Boolean,
            preconditionDetail: String?,
        ): Pair<AppCopyStatus, String?> {
            if (hasWorkCopy) {
                return if (profileState == WorkProfileState.MANAGED_BY_MASAHATI_PAUSED) {
                    AppCopyStatus.WORK_PROFILE_PAUSED to "Work profile is paused."
                } else {
                    AppCopyStatus.COPY_READY to null
                }
            }

            return when (profileState) {
                WorkProfileState.NOT_PROVISIONED_CAN_SETUP ->
                    AppCopyStatus.SETUP_REQUIRED to "Set up the Masahati work profile to create a copy."

                WorkProfileState.MANAGED_BY_MASAHATI_PAUSED ->
                    AppCopyStatus.WORK_PROFILE_PAUSED to "Turn on the work profile to install or open copies."

                WorkProfileState.EXTERNAL_ORG_MANAGED ->
                    AppCopyStatus.UNAVAILABLE_EXPLAINED to
                        "Managed by another organization. Masahati preserves that work profile and cannot install copies into it."

                WorkProfileState.PROVISIONING_UNAVAILABLE ->
                    AppCopyStatus.UNAVAILABLE_EXPLAINED to
                        (preconditionDetail ?: "Work profile provisioning is not supported on this device.")

                WorkProfileState.MANAGED_BY_MASAHATI_READY -> {
                    when {
                        isSystemApp || isAffiliated ->
                            AppCopyStatus.CAN_CREATE_DIRECT to null

                        hasWorkStore ->
                            AppCopyStatus.INSTALL_VIA_WORK_STORE to
                                "Android requires installing ordinary user apps via the work-profile app store."

                        else ->
                            AppCopyStatus.UNAVAILABLE_EXPLAINED to
                                "Android restricts direct cloning of user-installed apps on an unaffiliated work profile, and no app store is available in the work profile."
                    }
                }
            }
        }

        internal fun describeState(
            state: WorkProfileState,
            preconditionReason: String?,
            hasWorkStore: Boolean,
        ): Pair<String, String> = when (state) {
            WorkProfileState.MANAGED_BY_MASAHATI_READY ->
                "Work profile ready" to if (hasWorkStore) {
                    "System apps can be copied directly; user-installed apps open in the work-profile store for installation with isolated data."
                } else {
                    "System apps can be enabled directly. No app store was detected inside the work profile for ordinary user apps."
                }

            WorkProfileState.MANAGED_BY_MASAHATI_PAUSED ->
                "Work profile is paused" to
                    "Copied apps cannot be opened while the work profile is paused. Turn it back on to resume access."

            WorkProfileState.EXTERNAL_ORG_MANAGED ->
                "Work profile managed by another organization" to
                    "This device already has a work profile managed by another organization. Masahati cannot manage or modify it, and preserves the existing profile and its apps."

            WorkProfileState.NOT_PROVISIONED_CAN_SETUP ->
                "Work profile setup required" to
                    "Create a local Android work profile to run independent copies of installed apps without root."

            WorkProfileState.PROVISIONING_UNAVAILABLE ->
                "Work profile unavailable on this device" to
                    (preconditionReason ?: "Android reported that managed profile provisioning is not available on this device.")
        }
    }
}
