package com.example

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.work.dpc.GetProvisioningModeActivity
import com.example.work.dpc.MasahatiDeviceAdminReceiver
import com.example.work.dpc.PolicyComplianceActivity
import com.example.work.dpc.WorkProfileCommandActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun appNameIsEnglishMasahatiAndDpcComponentsAreRegistered() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Masahati", context.getString(R.string.app_name))

        val pm = context.packageManager
        assertNotNull(
            pm.getReceiverInfo(ComponentName(context, MasahatiDeviceAdminReceiver::class.java), 0)
        )
        assertNotNull(
            pm.getActivityInfo(ComponentName(context, GetProvisioningModeActivity::class.java), 0)
        )
        assertNotNull(
            pm.getActivityInfo(ComponentName(context, PolicyComplianceActivity::class.java), 0)
        )
        assertNotNull(
            pm.getActivityInfo(ComponentName(context, WorkProfileCommandActivity::class.java), 0)
        )
    }

    @Test
    fun getProvisioningModeActivityReturnsManagedProfileMode() {
        val intent = Intent(DevicePolicyManager.ACTION_GET_PROVISIONING_MODE).apply {
            putIntegerArrayListExtra(
                DevicePolicyManager.EXTRA_PROVISIONING_ALLOWED_PROVISIONING_MODES,
                arrayListOf(DevicePolicyManager.PROVISIONING_MODE_MANAGED_PROFILE),
            )
        }
        val controller = Robolectric.buildActivity(GetProvisioningModeActivity::class.java, intent).create()
        val activity = controller.get()
        val shadow = shadowOf(activity)

        assertEquals(Activity.RESULT_OK, shadow.resultCode)
        assertEquals(
            DevicePolicyManager.PROVISIONING_MODE_MANAGED_PROFILE,
            shadow.resultIntent?.getIntExtra(DevicePolicyManager.EXTRA_PROVISIONING_MODE, -1),
        )
    }
}
