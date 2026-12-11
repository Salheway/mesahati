# Masahati — Android Work Profile App Duplicator

Masahati is a lightweight native Android app written in Kotlin and Jetpack Compose that lists your installed launchable apps, provisions a local Android work profile through official Android Device Policy Controller (DPC) flows, creates independent work-profile copies where Android allows, and launches either the personal original or the work-profile copy with separate app data.

## Build & Test (Clean Checkout Ready)

```bash
# Run unit and Robolectric tests
./gradlew :app:testDebugUnitTest

# Build standard debug APK (automatically generates debug.keystore if absent on a clean checkout)
./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Architecture Overview

- **Installed Apps Home (`InstalledAppsHomeScreen`)**: Lists all launchable personal apps via `LauncherApps`, loads real icons asynchronously on demand (`AppIconLoader`), supports live search and filtering (`All`, `Copied`, `User apps`, `System apps`), and exposes clear actions (`Create copy` / `Install in work profile`, `Open original`, `Open copy`, and `Remove copy`).
- **Official Android DPC Provisioning (`com.example.work.dpc`)**:
  - `MasahatiDeviceAdminReceiver`: Handles `ACTION_PROFILE_PROVISIONING_COMPLETE`, names and enables the work profile, registers the cross-profile bridge intent filter, and enables Google Play Store inside the work profile when preinstalled.
  - `GetProvisioningModeActivity` & `PolicyComplianceActivity`: Required Android 12+ (API 31+) provisioning callbacks protected by `android.permission.BIND_DEVICE_ADMIN`.
  - `WorkProfileCommandActivity`: Executes inside the work profile as Profile Owner to enable system apps (`enableSystemApp`), use `installExistingPackage` **only** when Android's affiliated-user prerequisites are met, open the work-profile app store (`market://details?id=...`) for ordinary user-installed apps, or trigger work-profile uninstall (`ACTION_DELETE`).
- **Strict Instance Launching**:
  - `Open original` launches via `LauncherApps.startMainActivity` in the personal profile.
  - `Open copy` checks `UserManager.isQuietModeEnabled` first; if paused, displays **“Work profile is paused”** with a system resume action. If launching fails, Masahati displays the error and never silently falls back to the personal installation.
- **Live Status Refresh**: Observes `LauncherApps.Callback`, managed profile broadcasts, and `ON_RESUME` so copy statuses update immediately after installation, removal, or pausing/unpausing the work profile.

## Physical Device Verification Checklist

1. Install `app-debug.apk` on a physical Android phone (Android 9–16) without an existing corporate work profile.
2. Open **Masahati** → select an installed app → tap **Create copy** → read the explanation → complete Android's official Work Profile consent flow.
3. Test a **system app** (e.g., Calculator / Chrome): tap **Create copy** (`enableSystemApp`), verify **Copy ready**, and launch both **Open original** and **Open copy**.
4. Test an **ordinary user-installed app**: tap **Install in work profile** to install via the work-profile store, return to Masahati to verify **Copy ready**, save distinct data in the original vs. the copy, reboot the phone, verify both retain independent data, then remove only the copy and verify the original remains intact.
5. Pause the work profile from Quick Settings and tap **Open copy** to confirm Masahati shows **“Work profile is paused”** and never silently opens the personal app.
