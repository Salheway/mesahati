package com.example.work.dpc

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.example.MainActivity

class MasahatiDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return
        val admin = getComponentName(context)

        WorkProfileProtocol.configureManagedProfile(
            context = context,
            dpm = dpm,
            admin = admin,
        )

        // Launch Masahati inside the newly provisioned profile to complete user handoff
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching {
            context.startActivity(launchIntent)
        }
    }

    companion object {
        fun getComponentName(context: Context): ComponentName {
            return ComponentName(context.applicationContext, MasahatiDeviceAdminReceiver::class.java)
        }
    }
}
