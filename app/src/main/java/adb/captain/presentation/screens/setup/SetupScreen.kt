/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.presentation.screens.setup

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import adb.captain.R
import adb.captain.ShizukuManager

/**
 * Экран настройки Shizuku: короткое объяснение и проверка окружения, которая
 * показывает, что именно мешает приложению работать.
 */
@Composable
fun SetupScreen(viewModel: DoctorViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val checks by viewModel.checks.collectAsStateWithLifecycle()

    // Coming back from battery or autostart settings should re-run the checks.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(24.dp))

        Icon(
            imageVector = Icons.Default.Security,
            contentDescription = null,
            modifier = Modifier.size(72.dp),
            tint = MaterialTheme.colorScheme.primary
        )

        Spacer(Modifier.height(20.dp))

        Text(
            text = stringResource(R.string.setup_required),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(12.dp))

        Text(
            text = stringResource(R.string.setup_description),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(24.dp))

        DoctorCard(
            checks = checks,
            onRefresh = viewModel::refresh,
            onAction = { check ->
                when (check.action) {
                    DoctorAction.OPEN_SHIZUKU -> ShizukuManager.openShizukuApp(context)
                    DoctorAction.REQUEST_PERMISSION -> {
                        val activity = context as? Activity
                        if (activity != null) {
                            ShizukuManager.requestShizukuPermission(activity)
                        } else {
                            ShizukuManager.openShizukuApp(context)
                        }
                    }
                    DoctorAction.BATTERY -> ShizukuManager.requestIgnoreBatteryOptimizations(context)
                    DoctorAction.AUTOSTART -> ShizukuManager.openAutostartSettings(context)
                    DoctorAction.NONE -> Unit
                }
            }
        )

        Spacer(Modifier.height(24.dp))

        Button(
            onClick = { ShizukuManager.openShizukuApp(context) },
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium
        ) {
            Text(stringResource(R.string.setup_open_button))
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DoctorCard(
    checks: List<DoctorCheck>,
    onRefresh: () -> Unit,
    onAction: (DoctorCheck) -> Unit
) {
    val passed = checks.count { it.status == DoctorStatus.OK }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.doctor_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onRefresh) {
                    Text(stringResource(R.string.doctor_refresh))
                }
            }
            Text(
                text = stringResource(R.string.doctor_ok_count, passed, checks.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            checks.forEach { check ->
                DoctorRow(check = check, onAction = { onAction(check) })
            }
        }
    }
}

@Composable
private fun DoctorRow(check: DoctorCheck, onAction: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = statusIcon(check.status),
            contentDescription = null,
            tint = statusColor(check.status),
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = check.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = check.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (check.action != DoctorAction.NONE) {
                TextButton(
                    onClick = onAction,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 0.dp,
                        vertical = 0.dp
                    )
                ) {
                    Text(check.actionLabel)
                }
            }
        }
    }
}

private fun statusIcon(status: DoctorStatus): ImageVector = when (status) {
    DoctorStatus.OK -> Icons.Default.CheckCircle
    DoctorStatus.WARN -> Icons.Default.Warning
    DoctorStatus.FAIL -> Icons.Default.Error
    DoctorStatus.UNKNOWN -> Icons.AutoMirrored.Filled.HelpOutline
}

@Composable
private fun statusColor(status: DoctorStatus): Color = when (status) {
    DoctorStatus.OK -> MaterialTheme.colorScheme.primary
    DoctorStatus.WARN -> Color(0xFFF9A825)
    DoctorStatus.FAIL -> MaterialTheme.colorScheme.error
    DoctorStatus.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
}
