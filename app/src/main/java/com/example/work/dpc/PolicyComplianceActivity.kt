package com.example.work.dpc

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * Handles Android 12+ (API 31+) ACTION_ADMIN_POLICY_COMPLIANCE inside the newly provisioned
 * work profile to finalize Masahati's profile configuration and return RESULT_OK to Setup.
 */
class PolicyComplianceActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        if (dpm != null) {
            WorkProfileProtocol.configureManagedProfile(
                context = this,
                dpm = dpm,
                admin = MasahatiDeviceAdminReceiver.getComponentName(this),
            )
        }

        setResult(Activity.RESULT_OK)
        finish()
    }
}
