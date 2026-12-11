package com.example.work.dpc

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * Handles Android 12+ (API 31+) ACTION_GET_PROVISIONING_MODE during DPC provisioning.
 * Masahati only provisions a local work profile (PROVISIONING_MODE_MANAGED_PROFILE) and
 * never requests full device-owner control.
 */
class GetProvisioningModeActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val allowedModes = intent?.getIntegerArrayListExtra(
                DevicePolicyManager.EXTRA_PROVISIONING_ALLOWED_PROVISIONING_MODES
            )
            val managedProfileAllowed = allowedModes == null ||
                allowedModes.contains(DevicePolicyManager.PROVISIONING_MODE_MANAGED_PROFILE)

            if (managedProfileAllowed) {
                val result = Intent().apply {
                    putExtra(
                        DevicePolicyManager.EXTRA_PROVISIONING_MODE,
                        DevicePolicyManager.PROVISIONING_MODE_MANAGED_PROFILE,
                    )
                }
                setResult(Activity.RESULT_OK, result)
            } else {
                setResult(Activity.RESULT_CANCELED)
            }
        } else {
            setResult(Activity.RESULT_CANCELED)
        }
        finish()
    }
}
