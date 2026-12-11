package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.MasahatiUiState
import com.example.ui.components.AppIconLoader
import com.example.ui.components.MasahatiIcons
import com.example.work.AppCopyStatus
import com.example.work.AppFilter
import com.example.work.ManagedAppItem
import com.example.work.WorkProfileSnapshot
import com.example.work.WorkProfileState

@Composable
fun InstalledAppsHomeScreen(
    state: MasahatiUiState,
    onSearchChanged: (String) -> Unit,
    onFilterSelected: (AppFilter) -> Unit,
    onRefresh: () -> Unit,
    onSetupWorkProfile: () -> Unit,
    onResumeWorkProfile: () -> Unit,
    onCreateCopy: (ManagedAppItem) -> Unit,
    onOpenOriginal: (ManagedAppItem) -> Unit,
    onOpenCopy: (ManagedAppItem) -> Unit,
    onRemoveCopy: (ManagedAppItem) -> Unit,
    onDismissErrorBanner: () -> Unit,
    onConfirmStartProvisioning: () -> Unit,
    onDismissSetupDialog: () -> Unit,
    onDismissPausedDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("installed_apps_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "top_header") {
            TopHeaderRow(
                totalApps = state.snapshot.apps.size,
                copiedCount = state.snapshot.copiedCount,
                isRunningInsideWorkProfile = state.snapshot.isRunningInsideWorkProfile,
                onRefresh = onRefresh,
            )
        }

        item(key = "work_profile_status_banner") {
            WorkProfileStatusBanner(
                snapshot = state.snapshot,
                onSetupClick = onSetupWorkProfile,
                onResumeClick = onResumeWorkProfile,
            )
        }

        item(key = "error_banner") {
            AnimatedVisibility(visible = !state.errorBannerMessage.isNullOrBlank()) {
                ErrorBannerCard(
                    message = state.errorBannerMessage.orEmpty(),
                    onDismiss = onDismissErrorBanner,
                )
            }
        }

        item(key = "search_and_filters") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchChanged,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("apps_search_input"),
                    placeholder = { Text(stringResource(R.string.search_apps_placeholder)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "Search installed apps",
                        )
                    },
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { onSearchChanged("") },
                                modifier = Modifier.testTag("clear_apps_search_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Clear,
                                    contentDescription = "Clear search",
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                )

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(AppFilter.entries) { filter ->
                        FilterChip(
                            selected = state.selectedFilter == filter,
                            onClick = { onFilterSelected(filter) },
                            label = {
                                val countSuffix = when (filter) {
                                    AppFilter.COPIED -> " (${state.snapshot.copiedCount})"
                                    else -> ""
                                }
                                Text("${filter.label}$countSuffix")
                            },
                            modifier = Modifier.testTag("filter_${filter.name.lowercase()}"),
                        )
                    }
                }
            }
        }

        when {
            state.isLoading -> {
                item(key = "loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 40.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }

            state.filteredApps.isEmpty() -> {
                item(key = "empty") {
                    EmptyAppsCard(
                        isSearching = state.searchQuery.isNotBlank() || state.selectedFilter != AppFilter.ALL,
                        onClearFilters = {
                            onSearchChanged("")
                            onFilterSelected(AppFilter.ALL)
                        },
                    )
                }
            }

            else -> {
                items(
                    items = state.filteredApps,
                    key = { it.packageName },
                ) { app ->
                    InstalledAppCard(
                        app = app,
                        canRemoveCopy = state.snapshot.state == WorkProfileState.MANAGED_BY_MASAHATI_READY && app.hasWorkCopy,
                        onCreateCopy = { onCreateCopy(app) },
                        onOpenOriginal = { onOpenOriginal(app) },
                        onOpenCopy = { onOpenCopy(app) },
                        onRemoveCopy = { onRemoveCopy(app) },
                    )
                }
            }
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (state.showSetupDialog) {
        AlertDialog(
            onDismissRequest = onDismissSetupDialog,
            icon = {
                Icon(
                    imageVector = MasahatiIcons.Briefcase,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.setup_dialog_title),
                    style = MaterialTheme.typography.titleLarge,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.setup_dialog_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    onClick = onConfirmStartProvisioning,
                    modifier = Modifier.testTag("confirm_start_provisioning_button"),
                ) {
                    Text(stringResource(R.string.action_continue))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onDismissSetupDialog,
                    modifier = Modifier.testTag("cancel_provisioning_button"),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    state.pausedProfilePromptAppName?.let { appName ->
        AlertDialog(
            onDismissRequest = onDismissPausedDialog,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                )
            },
            title = { Text(stringResource(R.string.status_work_profile_paused)) },
            text = {
                Text(
                    "Cannot open the work-profile copy of $appName while the work profile is paused. Turn on the work profile to launch your copied apps."
                )
            },
            confirmButton = {
                Button(
                    onClick = onResumeWorkProfile,
                    modifier = Modifier.testTag("dialog_resume_work_profile_button"),
                ) {
                    Text(stringResource(R.string.action_resume_work_profile))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissPausedDialog) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun TopHeaderRow(
    totalApps: Int,
    copiedCount: Int,
    isRunningInsideWorkProfile: Boolean,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                if (isRunningInsideWorkProfile) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = "Work Profile",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
            Text(
                text = "$totalApps launchable apps • $copiedCount copied",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        IconButton(
            onClick = onRefresh,
            modifier = Modifier.testTag("refresh_apps_button"),
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = stringResource(R.string.action_refresh),
            )
        }
    }
}

@Composable
private fun WorkProfileStatusBanner(
    snapshot: WorkProfileSnapshot,
    onSetupClick: () -> Unit,
    onResumeClick: () -> Unit,
) {
    val (bg, fg, icon) = when (snapshot.state) {
        WorkProfileState.MANAGED_BY_MASAHATI_READY -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            MasahatiIcons.ShieldCheck,
        )

        WorkProfileState.MANAGED_BY_MASAHATI_PAUSED -> Triple(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            Icons.Rounded.Warning,
        )

        WorkProfileState.NOT_PROVISIONED_CAN_SETUP -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            MasahatiIcons.Briefcase,
        )

        WorkProfileState.EXTERNAL_ORG_MANAGED -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Rounded.Info,
        )

        WorkProfileState.PROVISIONING_UNAVAILABLE -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            Icons.Rounded.Warning,
        )
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = bg),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("work_profile_status_banner"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = snapshot.statusTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = fg,
                )
            }

            Text(
                text = snapshot.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = fg,
            )

            when (snapshot.state) {
                WorkProfileState.NOT_PROVISIONED_CAN_SETUP -> {
                    Button(
                        onClick = onSetupClick,
                        modifier = Modifier.testTag("banner_setup_work_profile_button"),
                    ) {
                        Text(stringResource(R.string.action_setup_work_profile))
                    }
                }

                WorkProfileState.MANAGED_BY_MASAHATI_PAUSED -> {
                    Button(
                        onClick = onResumeClick,
                        modifier = Modifier.testTag("banner_resume_work_profile_button"),
                    ) {
                        Text(stringResource(R.string.action_resume_work_profile))
                    }
                }

                else -> Unit
            }
        }
    }
}

@Composable
private fun ErrorBannerCard(
    message: String,
    onDismiss: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("error_banner"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dismiss_error_banner_button"),
            ) {
                Text(
                    text = stringResource(R.string.action_dismiss),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstalledAppCard(
    app: ManagedAppItem,
    canRemoveCopy: Boolean,
    onCreateCopy: () -> Unit,
    onOpenOriginal: () -> Unit,
    onOpenCopy: () -> Unit,
    onRemoveCopy: () -> Unit,
) {
    val context = LocalContext.current
    val appIcon by produceState<ImageBitmap?>(initialValue = null, key1 = app.packageName) {
        value = AppIconLoader.loadIcon(context, app.packageName)
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (app.hasWorkCopy) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("app_card_${app.packageName}"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (appIcon != null) {
                    Image(
                        bitmap = appIcon!!,
                        contentDescription = "${app.appName} icon",
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = app.appName.take(1).uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.appName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${if (app.isSystemApp) "System app" else "User app"} • ${app.packageName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    CopyStatusBadge(status = app.copyStatus)
                }

                if (canRemoveCopy) {
                    IconButton(
                        onClick = onRemoveCopy,
                        modifier = Modifier.testTag("remove_copy_${app.packageName}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Remove work copy of ${app.appName}",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            if (app.copyStatus == AppCopyStatus.UNAVAILABLE_EXPLAINED && !app.limitationReason.isNullOrBlank()) {
                Text(
                    text = app.limitationReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (app.hasWorkCopy) {
                    Button(
                        onClick = onOpenCopy,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("open_copy_${app.packageName}"),
                    ) {
                        Icon(
                            imageVector = MasahatiIcons.Briefcase,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_open_copy))
                    }
                } else {
                    when (app.copyStatus) {
                        AppCopyStatus.CAN_CREATE_DIRECT,
                        AppCopyStatus.SETUP_REQUIRED -> {
                            Button(
                                onClick = onCreateCopy,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("create_copy_${app.packageName}"),
                            ) {
                                Icon(
                                    imageVector = MasahatiIcons.CopyLayers,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_create_copy))
                            }
                        }

                        AppCopyStatus.INSTALL_VIA_WORK_STORE -> {
                            FilledTonalButton(
                                onClick = onCreateCopy,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                ),
                                modifier = Modifier.testTag("install_work_store_${app.packageName}"),
                            ) {
                                Icon(
                                    imageVector = MasahatiIcons.Briefcase,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_install_in_work_profile))
                            }
                        }

                        AppCopyStatus.WORK_PROFILE_PAUSED -> {
                            FilledTonalButton(
                                onClick = onCreateCopy,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("create_copy_${app.packageName}"),
                            ) {
                                Text(stringResource(R.string.action_create_copy))
                            }
                        }

                        else -> Unit
                    }
                }

                OutlinedButton(
                    onClick = onOpenOriginal,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("open_original_${app.packageName}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.action_open_original))
                }
            }
        }
    }
}

@Composable
private fun CopyStatusBadge(status: AppCopyStatus) {
    val (label, tint, bg) = when (status) {
        AppCopyStatus.COPY_READY -> Triple(
            stringResource(R.string.status_copy_ready),
            Color(0xFF047857),
            Color(0xFF059669).copy(alpha = 0.14f),
        )

        AppCopyStatus.WORK_PROFILE_PAUSED -> Triple(
            stringResource(R.string.status_work_profile_paused),
            Color(0xFFB45309),
            Color(0xFFD97706).copy(alpha = 0.15f),
        )

        AppCopyStatus.CAN_CREATE_DIRECT -> Triple(
            stringResource(R.string.status_not_copied),
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceVariant,
        )

        AppCopyStatus.INSTALL_VIA_WORK_STORE -> Triple(
            stringResource(R.string.status_store_install_needed),
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer,
        )

        AppCopyStatus.SETUP_REQUIRED -> Triple(
            stringResource(R.string.status_setup_required),
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
        )

        AppCopyStatus.UNAVAILABLE_EXPLAINED -> Triple(
            "Unavailable",
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
        )
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (status == AppCopyStatus.COPY_READY) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(12.dp),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(tint),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = tint,
            )
        }
    }
}

@Composable
private fun EmptyAppsCard(
    isSearching: Boolean,
    onClearFilters: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (isSearching) "No matching apps found" else "No launchable apps detected",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = if (isSearching) {
                    "Try a different app name or reset the active filter."
                } else {
                    "Install an app on your phone and tap Refresh to list it here."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (isSearching) {
                OutlinedButton(onClick = onClearFilters) {
                    Text("Reset filters")
                }
            }
        }
    }
}
