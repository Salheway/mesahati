package com.example.work.dpc

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * Runs inside the Masahati work profile where Masahati is the Profile Owner.
 * Executes verified app copy/enable, work-profile app store handoff, or work-profile uninstall
 * requests dispatched by the personal-profile Masahati UI.
 */
class WorkProfileCommandActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val command = intent?.getStringExtra(WorkProfileProtocol.EXTRA_COMMAND_TYPE).orEmpty()
        val targetPackage = intent?.getStringExtra(WorkProfileProtocol.EXTRA_TARGET_PACKAGE).orEmpty().trim()

        if (targetPackage.isEmpty()) {
            finishWithResult(WorkProfileProtocol.RESULT_FAILED, "No package name was provided.")
            return
        }

        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        if (dpm == null || !dpm.isProfileOwnerApp(packageName)) {
            finishWithResult(
                WorkProfileProtocol.RESULT_NOT_PROFILE_OWNER,
                "Masahati is not the profile owner of this work profile and cannot modify its apps.",
            )
            return
        }

        when (command) {
            WorkProfileProtocol.COMMAND_CREATE_COPY -> handleCreateCopy(dpm, targetPackage)
            WorkProfileProtocol.COMMAND_OPEN_WORK_STORE -> handleOpenWorkStore(targetPackage)
            WorkProfileProtocol.COMMAND_UNINSTALL_COPY -> handleUninstallCopy(targetPackage)
            else -> finishWithResult(WorkProfileProtocol.RESULT_FAILED, "Unsupported work profile command.")
        }
    }

    private fun handleCreateCopy(dpm: DevicePolicyManager, targetPackage: String) {
        val admin = MasahatiDeviceAdminReceiver.getComponentName(this)

        // 1. Already installed and launchable in work profile?
        if (isLaunchableInCurrentProfile(targetPackage)) {
            finishWithResult(
                WorkProfileProtocol.RESULT_ALREADY_INSTALLED,
                "Copy is already installed in the work profile.",
            )
            return
        }

        // 2. System app route: enableSystemApp works reliably for preinstalled system apps
        if (isSystemPackageInProfileImage(targetPackage)) {
            val enabledOk = runCatching {
                dpm.enableSystemApp(admin, targetPackage)
                true
            }.getOrDefault(false)

            if (enabledOk && isLaunchableInCurrentProfile(targetPackage)) {
                finishWithResult(
                    WorkProfileProtocol.RESULT_COPIED_SYSTEM_APP,
                    "Enabled system app inside the work profile.",
                )
                return
            }
        }

        // 3. Affiliated profile owner route: installExistingPackage (API 28+ ONLY when affiliated!)
        // On a standard BYOD unmanaged personal phone, isAffiliatedUser is typically false, so we
        // explicitly check prerequisites instead of assuming installExistingPackage works.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && isAffiliatedUserSafely(dpm)) {
            val installedExisting = runCatching {
                dpm.installExistingPackage(admin, targetPackage)
            }.getOrDefault(false)

            if (installedExisting && isLaunchableInCurrentProfile(targetPackage)) {
                finishWithResult(
                    WorkProfileProtocol.RESULT_COPIED_EXISTING_PACKAGE,
                    "Installed existing package inside the work profile.",
                )
                return
            }
        }

        // 4. Fallback to work-profile app store (e.g., Play Store inside work profile)
        if (tryLaunchWorkStoreListing(targetPackage)) {
            finishWithResult(
                WorkProfileProtocol.RESULT_OPENED_WORK_STORE,
                "Opened app store inside the work profile. Complete installation and return to Masahati.",
            )
            return
        }

        // 5. No supported installation route available for this package
        finishWithResult(
            WorkProfileProtocol.RESULT_UNSUPPORTED_ROUTE,
            "Android restricts direct cloning of ordinary user-installed apps unless the work profile is affiliated with a device owner, and no app store is available inside this work profile to install $targetPackage.",
        )
    }

    private fun handleOpenWorkStore(targetPackage: String) {
        if (tryLaunchWorkStoreListing(targetPackage)) {
            finishWithResult(
                WorkProfileProtocol.RESULT_OPENED_WORK_STORE,
                "Opened app listing in the work-profile store.",
            )
        } else {
            finishWithResult(
                WorkProfileProtocol.RESULT_UNSUPPORTED_ROUTE,
                "No app store is available inside the work profile to install $targetPackage.",
            )
        }
    }

    private fun handleUninstallCopy(targetPackage: String) {
        val uninstallIntent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$targetPackage")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val started = runCatching {
            startActivity(uninstallIntent)
            true
        }.getOrDefault(false)

        if (started) {
            finishWithResult(
                WorkProfileProtocol.RESULT_UNINSTALL_REQUESTED,
                "Opened work-profile uninstall confirmation for $targetPackage.",
            )
        } else {
            finishWithResult(
                WorkProfileProtocol.RESULT_FAILED,
                "Unable to open uninstall screen inside the work profile.",
            )
        }
    }

    private fun isLaunchableInCurrentProfile(pkg: String): Boolean {
        return packageManager.getLaunchIntentForPackage(pkg) != null
    }

    private fun isSystemPackageInProfileImage(pkg: String): Boolean {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getApplicationInfo(
                    pkg,
                    PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_UNINSTALLED_PACKAGES.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
            }
            (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        } catch (_: Throwable) {
            false
        }
    }

    private fun isAffiliatedUserSafely(dpm: DevicePolicyManager): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { dpm.isAffiliatedUser }.getOrDefault(false)
        } else {
            false
        }
    }

    private fun tryLaunchWorkStoreListing(pkg: String): Boolean {
        val storeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (storeIntent.resolveActivity(packageManager) == null) {
            return false
        }
        return runCatching {
            startActivity(storeIntent)
            true
        }.getOrDefault(false)
    }

    private fun finishWithResult(code: String, message: String) {
        setResult(
            Activity.RESULT_OK,
            Intent().apply {
                putExtra(WorkProfileProtocol.EXTRA_RESULT_CODE, code)
                putExtra(WorkProfileProtocol.EXTRA_RESULT_MESSAGE, message)
            },
        )
        finish()
    }
}
