package com.example.work.dpc

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.example.R

object WorkProfileProtocol {
    const val ACTION_WORK_PROFILE_COMMAND = "com.aistudio.masahati.ACTION_WORK_PROFILE_COMMAND"
    const val EXTRA_COMMAND_TYPE = "extra_command_type"
    const val EXTRA_TARGET_PACKAGE = "extra_target_package"
    const val EXTRA_RESULT_CODE = "extra_result_code"
    const val EXTRA_RESULT_MESSAGE = "extra_result_message"

    const val COMMAND_CREATE_COPY = "create_copy"
    const val COMMAND_OPEN_WORK_STORE = "open_work_store"
    const val COMMAND_UNINSTALL_COPY = "uninstall_copy"

    const val RESULT_ALREADY_INSTALLED = "already_installed"
    const val RESULT_COPIED_SYSTEM_APP = "copied_system_app"
    const val RESULT_COPIED_EXISTING_PACKAGE = "copied_existing_package"
    const val RESULT_OPENED_WORK_STORE = "opened_work_store"
    const val RESULT_UNINSTALL_REQUESTED = "uninstall_requested"
    const val RESULT_UNSUPPORTED_ROUTE = "unsupported_route"
    const val RESULT_NOT_PROFILE_OWNER = "not_profile_owner"
    const val RESULT_FAILED = "failed"

    private val COMMON_WORK_STORE_PACKAGES = listOf(
        "com.android.vending", // Google Play Store
    )

    /**
     * Finalizes Masahati's managed profile inside the work profile process:
     * names and enables the profile, registers the cross-profile bridge intent filter so the
     * personal Masahati instance can send copy/install/uninstall commands to the Profile Owner,
     * and enables a preinstalled system app store inside the work profile when present.
     */
    fun configureManagedProfile(
        context: Context,
        dpm: DevicePolicyManager,
        admin: ComponentName,
    ): Boolean {
        if (!dpm.isProfileOwnerApp(context.packageName)) {
            return false
        }

        runCatching {
            dpm.setProfileName(admin, context.getString(R.string.work_profile_default_name))
        }

        // Allow personal Masahati to dispatch explicit copy/store/uninstall requests into
        // the work-profile Profile Owner activity.
        runCatching {
            val filter = IntentFilter(ACTION_WORK_PROFILE_COMMAND).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addCrossProfileIntentFilter(
                admin,
                filter,
                DevicePolicyManager.FLAG_PARENT_CAN_ACCESS_MANAGED,
            )
        }

        // Enable preinstalled Play Store inside the work profile so user-installed apps can
        // be installed via the official work-profile store when direct cloning is restricted.
        for (storePkg in COMMON_WORK_STORE_PACKAGES) {
            runCatching {
                dpm.enableSystemApp(admin, storePkg)
            }
        }

        runCatching {
            dpm.setProfileEnabled(admin)
        }
        return true
    }

    fun buildWorkCommandIntent(commandType: String, targetPackage: String): Intent {
        return Intent(ACTION_WORK_PROFILE_COMMAND).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            putExtra(EXTRA_COMMAND_TYPE, commandType)
            putExtra(EXTRA_TARGET_PACKAGE, targetPackage)
        }
    }
}
