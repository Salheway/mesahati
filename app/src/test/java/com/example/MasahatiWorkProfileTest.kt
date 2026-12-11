package com.example

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.ui.MasahatiViewModel
import com.example.ui.PendingActivityLaunch
import com.example.ui.theme.MasahatiTheme
import com.example.work.AndroidWorkProfileEngine
import com.example.work.AppCopyStatus
import com.example.work.CopyActionPlan
import com.example.work.LaunchAppResult
import com.example.work.ManagedAppItem
import com.example.work.WorkProfileEngine
import com.example.work.WorkProfileSnapshot
import com.example.work.WorkProfileState
import com.example.work.dpc.WorkProfileProtocol
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class FakeWorkProfileEngine(
    var currentSnapshot: WorkProfileSnapshot,
) : WorkProfileEngine {
    val launchedOriginals = mutableListOf<String>()
    val launchedCopies = mutableListOf<String>()
    var failCopyLaunchWith: String? = null
    var resumeRequestedCount = 0

    override fun loadSnapshot(): WorkProfileSnapshot = currentSnapshot

    override fun buildProvisioningIntent(): Intent =
        Intent(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE)

    override fun planCreateCopy(
        app: ManagedAppItem,
        snapshot: WorkProfileSnapshot,
    ): CopyActionPlan {
        if (app.hasWorkCopy) return CopyActionPlan.CompletedDirectly("Already copied")
        return when (snapshot.state) {
            WorkProfileState.NOT_PROVISIONED_CAN_SETUP ->
                CopyActionPlan.StartProvisioningFirst(app.packageName)

            WorkProfileState.MANAGED_BY_MASAHATI_PAUSED ->
                CopyActionPlan.Blocked("Work profile is paused.")

            WorkProfileState.EXTERNAL_ORG_MANAGED ->
                CopyActionPlan.Blocked("Another organization manages this work profile.")

            WorkProfileState.PROVISIONING_UNAVAILABLE ->
                CopyActionPlan.Blocked(snapshot.provisioningPreconditionDetail ?: "Unsupported")

            WorkProfileState.MANAGED_BY_MASAHATI_READY -> {
                if (app.copyStatus == AppCopyStatus.UNAVAILABLE_EXPLAINED) {
                    CopyActionPlan.Blocked(app.limitationReason ?: "Unavailable")
                } else {
                    val isStore = app.copyStatus == AppCopyStatus.INSTALL_VIA_WORK_STORE
                    CopyActionPlan.DispatchWorkCommand(
                        intent = WorkProfileProtocol.buildWorkCommandIntent(
                            if (isStore) WorkProfileProtocol.COMMAND_OPEN_WORK_STORE else WorkProfileProtocol.COMMAND_CREATE_COPY,
                            app.packageName,
                        ),
                        isStoreInstall = isStore,
                        targetPackageName = app.packageName,
                    )
                }
            }
        }
    }

    override fun planRemoveCopy(
        app: ManagedAppItem,
        snapshot: WorkProfileSnapshot,
    ): CopyActionPlan {
        return CopyActionPlan.DispatchWorkCommand(
            intent = WorkProfileProtocol.buildWorkCommandIntent(
                WorkProfileProtocol.COMMAND_UNINSTALL_COPY,
                app.packageName,
            ),
            isStoreInstall = false,
            targetPackageName = app.packageName,
        )
    }

    override fun launchOriginal(
        app: ManagedAppItem,
        snapshot: WorkProfileSnapshot,
    ): LaunchAppResult {
        launchedOriginals.add(app.packageName)
        return LaunchAppResult.Launched
    }

    override fun launchCopy(
        app: ManagedAppItem,
        snapshot: WorkProfileSnapshot,
    ): LaunchAppResult {
        if (snapshot.isWorkProfilePaused) return LaunchAppResult.WorkProfilePaused
        failCopyLaunchWith?.let { return LaunchAppResult.Failed(it) }
        if (!app.hasWorkCopy) return LaunchAppResult.Failed("Copy not installed.")
        launchedCopies.add(app.packageName)
        return LaunchAppResult.Launched
    }

    override fun requestResumeWorkProfile(snapshot: WorkProfileSnapshot): Pair<Boolean, String> {
        resumeRequestedCount++
        return true to "Opened work profile settings."
    }

    override fun registerObservers(onChanged: () -> Unit): () -> Unit = {}
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MasahatiWorkProfileTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleUserApp(hasCopy: Boolean, status: AppCopyStatus): ManagedAppItem = ManagedAppItem(
        packageName = "com.example.notes",
        appName = "Quick Notes",
        personalComponent = ComponentName("com.example.notes", "com.example.notes.MainActivity"),
        workComponent = if (hasCopy) ComponentName("com.example.notes", "com.example.notes.MainActivity") else null,
        isSystemApp = false,
        copyStatus = status,
    )

    private fun sampleSystemApp(hasCopy: Boolean, status: AppCopyStatus): ManagedAppItem = ManagedAppItem(
        packageName = "com.android.calculator2",
        appName = "Calculator",
        personalComponent = ComponentName("com.android.calculator2", "com.android.calculator2.Calculator"),
        workComponent = if (hasCopy) ComponentName("com.android.calculator2", "com.android.calculator2.Calculator") else null,
        isSystemApp = true,
        copyStatus = status,
    )

    @Test
    fun fullUserJourneyProvisioningThenStoreInstallVerificationThenLaunchOriginalAndCopy() {
        val unprovisioned = WorkProfileSnapshot(
            state = WorkProfileState.NOT_PROVISIONED_CAN_SETUP,
            statusTitle = "Work profile setup required",
            statusMessage = "Create a local Android work profile.",
            apps = listOf(
                sampleUserApp(hasCopy = false, status = AppCopyStatus.SETUP_REQUIRED),
                sampleSystemApp(hasCopy = false, status = AppCopyStatus.SETUP_REQUIRED),
            ),
        )
        val engine = FakeWorkProfileEngine(unprovisioned)
        val vm = MasahatiViewModel(engine = engine, ioDispatcher = Dispatchers.Unconfined)

        // 1. Tap Create copy before setup -> opens explanation dialog first
        vm.onCreateCopyClicked(unprovisioned.apps.first())
        assertTrue(vm.uiState.value.showSetupDialog)
        assertEquals("com.example.notes", vm.uiState.value.pendingPackageAfterSetup)

        // 2. Confirm -> emits official ACTION_PROVISION_MANAGED_PROFILE intent
        vm.confirmStartAndroidProvisioning()
        assertFalse(vm.uiState.value.showSetupDialog)
        assertTrue(vm.uiState.value.pendingActivityLaunch is PendingActivityLaunch.ProvisionWorkProfile)
        vm.consumePendingActivityLaunch()

        // 3. If provisioning was canceled, setup is NOT marked complete
        vm.onProvisioningReturned(Activity.RESULT_CANCELED)
        assertEquals(WorkProfileState.NOT_PROVISIONED_CAN_SETUP, vm.uiState.value.snapshot.state)
        assertNotNull(vm.uiState.value.errorBannerMessage)

        // 4. Now simulate Android completing provisioning -> profile ready with work store
        engine.currentSnapshot = WorkProfileSnapshot(
            state = WorkProfileState.MANAGED_BY_MASAHATI_READY,
            statusTitle = "Work profile ready",
            statusMessage = "Ready",
            hasWorkProfileStore = true,
            apps = listOf(
                sampleUserApp(hasCopy = false, status = AppCopyStatus.INSTALL_VIA_WORK_STORE),
                sampleSystemApp(hasCopy = false, status = AppCopyStatus.CAN_CREATE_DIRECT),
            ),
        )
        vm.onProvisioningReturned(Activity.RESULT_OK)
        assertEquals(WorkProfileState.MANAGED_BY_MASAHATI_READY, vm.uiState.value.snapshot.state)

        // 5. Ordinary user app uses work store route (not assuming installExistingPackage works)
        val userApp = vm.uiState.value.snapshot.apps.first { it.packageName == "com.example.notes" }
        vm.onCreateCopyClicked(userApp)
        val cmd = vm.uiState.value.pendingActivityLaunch as? PendingActivityLaunch.RunWorkCommand
        assertNotNull(cmd)
        assertTrue(cmd!!.isStoreInstall)
        assertEquals(
            WorkProfileProtocol.COMMAND_OPEN_WORK_STORE,
            cmd.intent.getStringExtra(WorkProfileProtocol.EXTRA_COMMAND_TYPE),
        )
        vm.consumePendingActivityLaunch()

        // 6. Returning before installation completes MUST NOT claim "Copy ready"
        vm.onWorkCommandReturned(
            targetPackageName = "com.example.notes",
            data = Intent().apply {
                putExtra(WorkProfileProtocol.EXTRA_RESULT_CODE, WorkProfileProtocol.RESULT_OPENED_WORK_STORE)
            },
        )
        assertFalse(vm.uiState.value.snapshot.apps.first { it.packageName == "com.example.notes" }.hasWorkCopy)

        // 7. After user installs exact package in work profile, returning verifies "Copy ready"
        engine.currentSnapshot = engine.currentSnapshot.copy(
            apps = listOf(
                sampleUserApp(hasCopy = true, status = AppCopyStatus.COPY_READY),
                sampleSystemApp(hasCopy = true, status = AppCopyStatus.COPY_READY),
            )
        )
        vm.refreshAppsAndProfile()
        val copiedUserApp = vm.uiState.value.snapshot.apps.first { it.packageName == "com.example.notes" }
        assertEquals(AppCopyStatus.COPY_READY, copiedUserApp.copyStatus)

        // 8. Launch original vs launch copy routes to distinct profiles
        vm.onOpenOriginalClicked(copiedUserApp)
        vm.onOpenCopyClicked(copiedUserApp)
        assertEquals(listOf("com.example.notes"), engine.launchedOriginals)
        assertEquals(listOf("com.example.notes"), engine.launchedCopies)
    }

    @Test
    fun pausedWorkProfileAndCopyLaunchFailureNeverSilentlyOpenPersonalApp() {
        val pausedSnapshot = WorkProfileSnapshot(
            state = WorkProfileState.MANAGED_BY_MASAHATI_PAUSED,
            statusTitle = "Work profile is paused",
            statusMessage = "Turn on the work profile.",
            isWorkProfilePaused = true,
            apps = listOf(sampleUserApp(hasCopy = true, status = AppCopyStatus.WORK_PROFILE_PAUSED)),
        )
        val engine = FakeWorkProfileEngine(pausedSnapshot)
        val vm = MasahatiViewModel(engine = engine, ioDispatcher = Dispatchers.Unconfined)

        vm.onOpenCopyClicked(pausedSnapshot.apps.first())
        assertEquals("Quick Notes", vm.uiState.value.pausedProfilePromptAppName)
        assertTrue(engine.launchedOriginals.isEmpty())
        assertTrue(engine.launchedCopies.isEmpty())

        // Unpause profile, then force copy launch failure -> must show error and NEVER launch original
        engine.currentSnapshot = pausedSnapshot.copy(
            state = WorkProfileState.MANAGED_BY_MASAHATI_READY,
            isWorkProfilePaused = false,
            apps = listOf(sampleUserApp(hasCopy = true, status = AppCopyStatus.COPY_READY)),
        )
        engine.failCopyLaunchWith = "Work profile activity denied"
        vm.refreshAppsAndProfile()

        vm.onOpenCopyClicked(vm.uiState.value.snapshot.apps.first())
        assertEquals("Work profile activity denied", vm.uiState.value.errorBannerMessage)
        assertTrue(engine.launchedOriginals.isEmpty())
    }

    @Test
    fun externalOrganizationManagedProfileIsPreservedAndPreconditionErrorsMapToEnglish() {
        val externalSnapshot = WorkProfileSnapshot(
            state = WorkProfileState.EXTERNAL_ORG_MANAGED,
            statusTitle = "Work profile managed by another organization",
            statusMessage = "Masahati preserves the existing profile and cannot modify it.",
            apps = listOf(
                sampleUserApp(
                    hasCopy = false,
                    status = AppCopyStatus.UNAVAILABLE_EXPLAINED,
                ).copy(limitationReason = "Managed by another organization."),
            ),
        )
        val engine = FakeWorkProfileEngine(externalSnapshot)
        val vm = MasahatiViewModel(engine = engine, ioDispatcher = Dispatchers.Unconfined)

        vm.requestSetupWorkProfile()
        assertFalse(vm.uiState.value.showSetupDialog)
        assertNull(vm.uiState.value.pendingActivityLaunch)
        assertNotNull(vm.uiState.value.errorBannerMessage)

        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val missingFeatureMsg = AndroidWorkProfileEngine.evaluateProvisioningPrecondition(
            supportsManagedUsers = false,
            userManager = null,
            dpm = null,
            pm = context.packageManager,
        )
        assertTrue(missingFeatureMsg?.contains("FEATURE_MANAGED_USERS", ignoreCase = true) == true)

        val missingDpmMsg = AndroidWorkProfileEngine.evaluateProvisioningPrecondition(
            supportsManagedUsers = true,
            userManager = null,
            dpm = null,
            pm = context.packageManager,
        )
        assertTrue(missingDpmMsg?.contains("DevicePolicyManager", ignoreCase = true) == true)
    }

    @Test
    fun installedAppsHomeUiShowsSearchActionsAndEnglishLabels() {
        val readySnapshot = WorkProfileSnapshot(
            state = WorkProfileState.MANAGED_BY_MASAHATI_READY,
            statusTitle = "Work profile ready",
            statusMessage = "Ready to copy apps.",
            hasWorkProfileStore = true,
            apps = listOf(
                sampleSystemApp(hasCopy = true, status = AppCopyStatus.COPY_READY),
                sampleUserApp(hasCopy = false, status = AppCopyStatus.INSTALL_VIA_WORK_STORE),
            ),
        )
        val engine = FakeWorkProfileEngine(readySnapshot)
        val vm = MasahatiViewModel(engine = engine, ioDispatcher = Dispatchers.Unconfined)

        composeRule.setContent {
            MasahatiTheme {
                MasahatiAppRoot(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Masahati").assertIsDisplayed()
        composeRule.onNodeWithText("Work profile ready").assertIsDisplayed()

        composeRule.onNodeWithTag("installed_apps_list")
            .performScrollToNode(hasTestTag("open_copy_com.android.calculator2"))
        composeRule.onNodeWithTag("open_copy_com.android.calculator2").assertIsDisplayed()
        composeRule.onNodeWithTag("open_original_com.android.calculator2").assertIsDisplayed()

        composeRule.onNodeWithTag("installed_apps_list")
            .performScrollToNode(hasTestTag("install_work_store_com.example.notes"))
        composeRule.onNodeWithTag("install_work_store_com.example.notes").assertIsDisplayed()

        // Search filters down to Quick Notes
        composeRule.onNodeWithTag("installed_apps_list")
            .performScrollToNode(hasTestTag("apps_search_input"))
        composeRule.onNodeWithTag("apps_search_input").performTextInput("Quick")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("installed_apps_list")
            .performScrollToNode(hasText("Quick Notes"))
        composeRule.onNodeWithText("Quick Notes").assertIsDisplayed()
        composeRule.onNodeWithText("Calculator").assertDoesNotExist()
    }
}
