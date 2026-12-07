/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.presentation.screens.apps

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import adb.captain.ui.theme.ExpressiveProgress
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.rememberSaveable
import adb.captain.ui.theme.JetBrainsMono
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import adb.captain.R
import adb.captain.domain.model.AppComponent
import adb.captain.presentation.components.ConfirmDialog
import adb.captain.presentation.components.shareFile
import adb.captain.domain.model.AppDetails
import adb.captain.domain.model.IntentSpec
import adb.captain.domain.model.PermissionEntry
import adb.captain.domain.model.AppInfo
import adb.captain.domain.model.BloatwareStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppsScreen(
    viewModel: AppsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val exportSaved = stringResource(R.string.apps_export_saved)
    val exportFailed = stringResource(R.string.apps_export_failed)
    val appOpsApplied = stringResource(R.string.appop_applied)
    val filteredApps = remember(uiState.apps, uiState.searchQuery, uiState.enabledFilter) {
        uiState.apps.filter { app ->
            val matchesQuery = app.packageName.contains(uiState.searchQuery, ignoreCase = true) ||
                app.label.contains(uiState.searchQuery, ignoreCase = true)
            val matchesEnabled = uiState.enabledFilter?.let { it == app.enabled } ?: true
            matchesQuery && matchesEnabled
        }
    }

    val shareIntent = androidx.compose.ui.platform.LocalContext.current

    var showIntentLauncher by remember { mutableStateOf(false) }
    var uninstallPackage by remember { mutableStateOf<String?>(null) }
    var disablePackages by remember { mutableStateOf<List<String>?>(null) }
    if (showIntentLauncher) {
        IntentLauncherDialog(
            onDismiss = { showIntentLauncher = false },
            onRun = { spec ->
                viewModel.startIntent(spec)
                showIntentLauncher = false
            }
        )
    }

    LaunchedEffect(uiState.exportMessage) {
        uiState.exportMessage?.let { message ->
            val text = if (message.startsWith("Error") || message.startsWith("Exception")) {
                exportFailed.format(message)
            } else {
                exportSaved.format(message)
            }
            snackbarHostState.showSnackbar(text, duration = SnackbarDuration.Long)
            viewModel.clearExportMessage()
        }
    }

    LaunchedEffect(uiState.appOpsMessage) {
        uiState.appOpsMessage?.let { message ->
            snackbarHostState.showSnackbar(
                if (message.startsWith("Error") || message.startsWith("Exception")) message
                else appOpsApplied,
                duration = SnackbarDuration.Short
            )
            viewModel.clearAppOpsMessage()
        }
    }

    LaunchedEffect(uiState.exportCsv) {
        uiState.exportCsv?.let { content ->
            shareFile(shareIntent, content, "apps.csv", "text/csv")
            viewModel.clearExportContent()
        }
    }
    LaunchedEffect(uiState.exportJson) {
        uiState.exportJson?.let { content ->
            shareFile(shareIntent, content, "apps.json", "application/json")
            viewModel.clearExportContent()
        }
    }

    uiState.details?.let { details ->
        AppDetailsDialog(
            details = details,
            isLoading = uiState.isLoadingDetails,
            onDismiss = { viewModel.clearDetails() },
            onExport = { viewModel.exportApk(details.packageName) },
            onLaunch = { viewModel.launchApp(details.packageName, details.launchableActivities.firstOrNull()) },
            appOps = uiState.appOps,
            isLoadingAppOps = uiState.isLoadingAppOps,
            onLoadAppOps = { viewModel.loadAppOps(details.packageName) },
            onSetAppOp = { mode, op -> viewModel.setAppOp(details.packageName, op, mode) },
            onClearAppOps = { viewModel.clearAppOps(details.packageName) }
        )
    }

    uninstallPackage?.let { packageName ->
        ConfirmDialog(
            title = stringResource(R.string.apps_delete),
            text = stringResource(R.string.apps_uninstall_confirm, packageName),
            confirmLabel = stringResource(R.string.confirm_uninstall),
            onConfirm = {
                viewModel.uninstallApp(packageName)
                uninstallPackage = null
            },
            onDismiss = { uninstallPackage = null }
        )
    }

    disablePackages?.let { packages ->
        ConfirmDialog(
            title = stringResource(R.string.apps_disable),
            text = if (packages.size == 1) {
                stringResource(R.string.apps_disable_confirm, packages.first())
            } else {
                stringResource(R.string.apps_disable_many_confirm, packages.size)
            },
            confirmLabel = stringResource(R.string.confirm_disable),
            onConfirm = {
                if (packages.size == 1) {
                    viewModel.toggleEnabled(packages.first(), false)
                } else {
                    viewModel.batchDisable()
                }
                disablePackages = null
            },
            onDismiss = { disablePackages = null }
        )
    }

    val isSelectMode = uiState.selected.isNotEmpty()

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = { viewModel.searchApps(it) },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.apps_search_placeholder)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )
                IconButton(onClick = { viewModel.selectAll(filteredApps.map { it.packageName }) }) {
                    Icon(Icons.Default.SelectAll, contentDescription = stringResource(R.string.apps_select_all))
                }
                IconButton(onClick = { showIntentLauncher = true }) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.intent_title))
                }
                Box {
                    var exportMenu by remember { mutableStateOf(false) }
                    IconButton(onClick = { exportMenu = true }) {
                        Icon(Icons.Default.Share, contentDescription = stringResource(R.string.apps_export_list))
                    }
                    DropdownMenu(expanded = exportMenu, onDismissRequest = { exportMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.apps_export_csv)) },
                            onClick = { exportMenu = false; viewModel.exportListAsCsv() }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.apps_export_json)) },
                            onClick = { exportMenu = false; viewModel.exportListAsJson() }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                FilterChip(
                    selected = uiState.systemFilter == null,
                    onClick = { viewModel.loadApps(null) },
                    label = { Text(stringResource(R.string.apps_filter_all)) }
                )
                Spacer(Modifier.width(8.dp))
                FilterChip(
                    selected = uiState.systemFilter == false,
                    onClick = { viewModel.loadApps(false) },
                    label = { Text(stringResource(R.string.apps_filter_user)) }
                )
                Spacer(Modifier.width(8.dp))
                FilterChip(
                    selected = uiState.systemFilter == true,
                    onClick = { viewModel.loadApps(true) },
                    label = { Text(stringResource(R.string.apps_filter_system)) }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                FilterChip(
                    selected = uiState.enabledFilter == null,
                    onClick = { viewModel.setEnabledFilter(null) },
                    label = { Text(stringResource(R.string.apps_filter_enabled_all)) }
                )
                Spacer(Modifier.width(8.dp))
                FilterChip(
                    selected = uiState.enabledFilter == true,
                    onClick = { viewModel.setEnabledFilter(true) },
                    label = { Text(stringResource(R.string.apps_filter_enabled)) }
                )
                Spacer(Modifier.width(8.dp))
                FilterChip(
                    selected = uiState.enabledFilter == false,
                    onClick = { viewModel.setEnabledFilter(false) },
                    label = { Text(stringResource(R.string.apps_filter_disabled)) }
                )
            }

            if (isSelectMode) {
                BatchActionBar(
                    count = uiState.selected.size,
                    onForceStop = { viewModel.batchForceStop() },
                    onDisable = { disablePackages = uiState.selected.toList() },
                    onEnable = { viewModel.batchEnable() },
                    onExport = { viewModel.batchExport() },
                    onClear = { viewModel.clearSelection() }
                )
            }

            if (uiState.isLoading) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    ExpressiveProgress.contained()
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 80.dp, start = 16.dp, end = 16.dp, top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(filteredApps, key = { it.packageName }) { app ->
                        AppItem(
                            app = app,
                            exporting = uiState.isExporting,
                            isSelected = app.packageName in uiState.selected,
                            onLongClick = { viewModel.toggleSelection(app.packageName) },
                            onClick = { viewModel.loadDetails(app.packageName) },
                            onForceStop = { viewModel.forceStop(app.packageName) },
                            onClearData = { viewModel.clearData(app.packageName) },
                            onToggle = {
                                if (app.enabled) {
                                    disablePackages = listOf(app.packageName)
                                } else {
                                    viewModel.toggleEnabled(app.packageName, true)
                                }
                            },
                            onDelete = { uninstallPackage = app.packageName },
                            onExport = { viewModel.exportApk(app.packageName) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BatchActionBar(
    count: Int,
    onForceStop: () -> Unit,
    onDisable: () -> Unit,
    onEnable: () -> Unit,
    onExport: () -> Unit,
    onClear: () -> Unit
) {
    val countText = stringResource(R.string.apps_selected_count, count)
    Surface(color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(countText, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onClear) { Text(stringResource(R.string.apps_cancel)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SmallButton(Icons.Default.Power, stringResource(R.string.apps_force_stop), onForceStop)
                SmallButton(Icons.Default.Block, stringResource(R.string.apps_disable), onDisable)
                SmallButton(Icons.Default.CheckCircle, stringResource(R.string.apps_enable), onEnable)
                SmallButton(Icons.Default.FileDownload, stringResource(R.string.apps_export_apk), onExport)
            }
        }
    }
}

@Composable
fun SmallButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun AppItem(
    app: AppInfo,
    exporting: Boolean = false,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onForceStop: () -> Unit,
    onClearData: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
            else MaterialTheme.colorScheme.surfaceColorAtElevation(2.dp)
        )
    ) {
        Column(
            modifier = Modifier
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = app.packageName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.apps_more))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.apps_details)) },
                            onClick = { menuExpanded = false; onClick() }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.apps_force_stop)) },
                            onClick = { menuExpanded = false; onForceStop() }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.apps_clear_data)) },
                            onClick = { menuExpanded = false; onClearData() }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (app.enabled) stringResource(R.string.apps_disable)
                                    else stringResource(R.string.apps_enable)
                                )
                            },
                            onClick = { menuExpanded = false; onToggle() }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.apps_delete)) },
                            onClick = { menuExpanded = false; onDelete() }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (exporting) stringResource(R.string.apps_exporting)
                                    else stringResource(R.string.apps_export_apk)
                                )
                            },
                            onClick = { menuExpanded = false; onExport() },
                            enabled = !exporting
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.apps_version, app.versionName),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                )
                if (!app.enabled) {
                    AppStateBadge(stringResource(R.string.apps_badge_disabled), Color(0xFF9E9E9E))
                    Spacer(Modifier.width(6.dp))
                }
                BloatwareBadge(app.safetyStatus)
            }

            Text(
                stringResource(R.string.apps_tap_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
fun AppDetailsDialog(
    details: AppDetails,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onExport: () -> Unit,
    onLaunch: () -> Unit,
    appOps: String?,
    isLoadingAppOps: Boolean,
    onLoadAppOps: () -> Unit,
    onSetAppOp: (mode: String, op: String) -> Unit,
    onClearAppOps: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(details.label) },
        text = {
            if (isLoading) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    ExpressiveProgress.contained()
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        DetailRow(stringResource(R.string.apps_details_package), details.packageName)
                    }
                    item {
                        DetailRow(stringResource(R.string.apps_details_version), "${details.versionName} (${details.versionCode})")
                    }
                    item {
                        DetailRow(stringResource(R.string.apps_details_target_sdk), details.targetSdk.toString())
                    }
                    item {
                        DetailRow(stringResource(R.string.apps_details_min_sdk), details.minSdk.toString())
                    }
                    item {
                        DetailRow(stringResource(R.string.apps_details_path), details.apkPath)
                    }
                    item {
                        DetailRow(stringResource(R.string.apps_details_data_dir), details.dataDir)
                    }
                    if (details.launchableActivities.isNotEmpty()) {
                        item {
                            DetailRow(stringResource(R.string.apps_details_launch_activity), details.launchableActivities.first())
                        }
                    }
                    item {
                        DetailRow(
                            stringResource(
                                R.string.inspector_install_source,
                                details.installerPackageName ?: stringResource(R.string.inspector_sideloaded)
                            ),
                            ""
                        )
                    }
                    if (details.components.isNotEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.inspector_components, details.components.size),
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        items(details.components) { comp ->
                            ComponentRow(comp)
                        }
                    }
                    if (details.permissionsDetailed.isNotEmpty()) {
                        item {
                            Text(
                                stringResource(
                                    R.string.inspector_permissions_count,
                                    details.permissionsDetailed.size,
                                    details.permissionsDetailed.count { it.dangerous }
                                ),
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        items(details.permissionsDetailed) { perm ->
                            PermissionRow(perm)
                        }
                    }
                    item {
                        AppOpsSection(
                            packageName = details.packageName,
                            appOps = appOps,
                            isLoading = isLoadingAppOps,
                            onLoad = onLoadAppOps,
                            onSet = onSetAppOp,
                            onClear = onClearAppOps
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row {
                Button(onClick = onLaunch, enabled = details.launchableActivities.isNotEmpty()) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.apps_run))
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = onExport) {
                    Text(stringResource(R.string.apps_export_apk))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.apps_close))
            }
        }
    )
}

@Composable
private fun ComponentRow(component: AppComponent) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = component.type,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 6.dp)
            )
            Text(
                text = component.name,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            if (!component.enabled) {
                Text(
                    text = stringResource(R.string.inspector_disabled),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
        if (!component.permission.isNullOrBlank()) {
            Text(
                text = stringResource(R.string.inspector_requires, component.permission!!),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PermissionRow(permission: PermissionEntry) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = permission.name,
            style = MaterialTheme.typography.bodySmall,
            color = if (permission.granted) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.weight(1f)
        )
        if (permission.dangerous) {
            Text(
                text = stringResource(R.string.inspector_dangerous),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(end = 6.dp)
            )
        }
        Text(
            text = stringResource(
                if (permission.granted) R.string.inspector_granted else R.string.inspector_denied
            ),
            style = MaterialTheme.typography.labelSmall,
            color = if (permission.granted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

@Composable
fun AppOpsSection(
    packageName: String,
    appOps: String?,
    isLoading: Boolean,
    onLoad: () -> Unit,
    onSet: (mode: String, op: String) -> Unit,
    onClear: () -> Unit
) {
    var expanded by remember { mutableStateOf(appOps != null) }
    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.appop_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = {
            if (expanded && appOps != null) { expanded = false } else { expanded = true; onLoad() }
        }) {
            Text(stringResource(if (expanded) R.string.appop_hide else R.string.appop_show))
        }
    }

    if (expanded) {
        Text(
            stringResource(R.string.appop_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline
        )
        Spacer(Modifier.height(8.dp))

        val quickOps = listOf(
            "WRITE_SECURE_SETTINGS" to stringResource(R.string.appop_write_secure_settings),
            "WRITE_SETTINGS" to stringResource(R.string.appop_write_settings),
            "GET_USAGE_STATS" to stringResource(R.string.appop_get_usage_stats),
            "READ_PHONE_STATE" to stringResource(R.string.appop_read_phone_state),
            "RUN_IN_BACKGROUND" to stringResource(R.string.appop_run_in_background),
            "SYSTEM_ALERT_WINDOW" to stringResource(R.string.appop_system_alert)
        )
        quickOps.forEach { (op, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { onSet("allow", op) }) { Text(stringResource(R.string.appop_allow)) }
                TextButton(onClick = { onSet("deny", op) }) { Text(stringResource(R.string.appop_deny)) }
            }
        }

        Row {
            TextButton(onClick = { onSet("ignore", "RUN_IN_BACKGROUND") }) {
                Text(stringResource(R.string.appop_ignore_background))
            }
            TextButton(onClick = onClear) { Text(stringResource(R.string.appop_reset)) }
        }

        if (isLoading) {
            Spacer(Modifier.height(8.dp))
            ExpressiveProgress.indeterminateBar(Modifier.fillMaxWidth())
        }

        appOps?.let { ops ->
            Spacer(Modifier.height(8.dp))
            val lines = ops.lines().take(18)
            Text(
                text = lines.joinToString("\n"),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (ops.lines().size > 18) {
                Text(
                    stringResource(R.string.appop_truncated, ops.lines().size - 18),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }
    }
}

@Composable
fun DetailRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun AppStateBadge(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.15f),
        contentColor = color,
        shape = MaterialTheme.shapes.extraSmall
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun BloatwareBadge(status: BloatwareStatus) {
    val (textRes, color) = when (status) {
        BloatwareStatus.SAFE_TO_DELETE -> R.string.apps_safe_to_delete to Color(0xFF4CAF50)
        BloatwareStatus.NOT_SAFE_TO_DELETE -> R.string.apps_not_safe_to_delete to Color(0xFFF44336)
        BloatwareStatus.DELETE_IF_NEEDED -> R.string.apps_delete_if_needed to Color(0xFFFF9800)
        BloatwareStatus.UNKNOWN -> return
    }

    Surface(
        color = color.copy(alpha = 0.15f),
        contentColor = color,
        shape = MaterialTheme.shapes.extraSmall
    ) {
        Text(
            text = stringResource(textRes),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun IntentLauncherDialog(
    onDismiss: () -> Unit,
    onRun: (IntentSpec) -> Unit
) {
    var action by rememberSaveable { mutableStateOf("android.intent.action.VIEW") }
    var data by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf("") }
    var component by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    var flags by rememberSaveable { mutableStateOf("") }
    var extras by rememberSaveable { mutableStateOf("") }

    val presets = listOf(
        stringResource(R.string.intent_open_url) to IntentSpec(
            action = "android.intent.action.VIEW",
            data = "https://"
        ),
        stringResource(R.string.intent_send_text) to IntentSpec(
            action = "android.intent.action.SEND",
            type = "text/plain"
        ),
        stringResource(R.string.intent_dial) to IntentSpec(action = "android.intent.action.DIAL"),
        stringResource(R.string.intent_settings) to IntentSpec(action = "android.settings.SETTINGS")
    )

    val spec = IntentSpec(
        action = action.trim(),
        data = data.trim(),
        type = type.trim(),
        component = component.trim(),
        category = category.trim(),
        flags = flags.trim(),
        extras = extras.lines().map { it.trim() }.filter { it.isNotEmpty() }
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.intent_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Row {
                    presets.forEach { (label, preset) ->
                        SuggestionChip(
                            onClick = {
                                action = preset.action
                                data = preset.data
                                type = preset.type
                            },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                IntentField(stringResource(R.string.intent_action), action) { action = it }
                IntentField(stringResource(R.string.intent_data), data) { data = it }
                IntentField(stringResource(R.string.intent_type), type) { type = it }
                IntentField(stringResource(R.string.intent_component), component) { component = it }
                IntentField(stringResource(R.string.intent_category), category) { category = it }
                IntentField(stringResource(R.string.intent_flags), flags) { flags = it }
                IntentField(stringResource(R.string.intent_extras), extras) { extras = it }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = spec.toCommand(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = JetBrainsMono
                )
            }
        },
        confirmButton = {
            Button(onClick = { onRun(spec) }, enabled = spec.isRunnable) {
                Text(stringResource(R.string.intent_run))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.apps_cancel)) } }
    )
}

@Composable
private fun IntentField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
    )
}
