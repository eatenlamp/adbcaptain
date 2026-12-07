/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.presentation.screens.setup

import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import adb.captain.R
import adb.captain.ShizukuManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

enum class DoctorStatus { OK, WARN, FAIL, UNKNOWN }

/** What the user can do about a failed check. */
enum class DoctorAction { NONE, OPEN_SHIZUKU, REQUEST_PERMISSION, BATTERY, AUTOSTART }

data class DoctorCheck(
    val title: String,
    val detail: String,
    val status: DoctorStatus,
    val action: DoctorAction = DoctorAction.NONE,
    val actionLabel: String = ""
)

/**
 * Turns the Shizuku setup into a checklist: what works, what blocks the app and
 * which screen fixes it. Autostart cannot be read, so it stays a manual item.
 */
@HiltViewModel
class DoctorViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context
) : ViewModel() {

    private val _checks = MutableStateFlow(evaluate())
    val checks: StateFlow<List<DoctorCheck>> = _checks.asStateFlow()

    fun refresh() {
        _checks.value = evaluate()
    }

    private fun evaluate(): List<DoctorCheck> {
        val checks = mutableListOf<DoctorCheck>()
        val sdk = Build.VERSION.SDK_INT
        val release = Build.VERSION.RELEASE ?: sdk.toString()

        checks += if (sdk >= 30) {
            DoctorCheck(
                title = context.getString(R.string.doctor_android),
                detail = context.getString(R.string.doctor_android_ok, release, sdk),
                status = DoctorStatus.OK
            )
        } else {
            DoctorCheck(
                title = context.getString(R.string.doctor_android),
                detail = context.getString(R.string.doctor_android_old, release, sdk),
                status = DoctorStatus.WARN
            )
        }

        val installed = ShizukuManager.isShizukuInstalled(context)
        checks += DoctorCheck(
            title = context.getString(R.string.doctor_installed),
            detail = context.getString(
                if (installed) R.string.doctor_installed_ok else R.string.doctor_installed_missing
            ),
            status = if (installed) DoctorStatus.OK else DoctorStatus.FAIL,
            action = if (installed) DoctorAction.NONE else DoctorAction.OPEN_SHIZUKU,
            actionLabel = if (installed) "" else context.getString(R.string.doctor_action_install)
        )

        val running = ShizukuManager.isShizukuRunning()
        checks += DoctorCheck(
            title = context.getString(R.string.doctor_running),
            detail = context.getString(
                if (running) R.string.doctor_running_ok else R.string.doctor_running_off
            ),
            status = if (running) DoctorStatus.OK else DoctorStatus.FAIL,
            action = if (running) DoctorAction.NONE else DoctorAction.OPEN_SHIZUKU,
            actionLabel = if (running) "" else context.getString(R.string.doctor_action_open_shizuku)
        )

        val granted = running && ShizukuManager.checkShizukuPermission()
        checks += when {
            !running -> DoctorCheck(
                title = context.getString(R.string.doctor_permission),
                detail = context.getString(R.string.doctor_permission_unknown),
                status = DoctorStatus.UNKNOWN
            )
            granted -> DoctorCheck(
                title = context.getString(R.string.doctor_permission),
                detail = context.getString(R.string.doctor_permission_ok),
                status = DoctorStatus.OK
            )
            else -> DoctorCheck(
                title = context.getString(R.string.doctor_permission),
                detail = context.getString(R.string.doctor_permission_off),
                status = DoctorStatus.FAIL,
                action = DoctorAction.REQUEST_PERMISSION,
                actionLabel = context.getString(R.string.doctor_action_grant)
            )
        }

        val batteryFree = ShizukuManager.isIgnoringBatteryOptimizations(context)
        checks += if (batteryFree) {
            DoctorCheck(
                title = context.getString(R.string.doctor_battery),
                detail = context.getString(R.string.doctor_battery_ok),
                status = DoctorStatus.OK
            )
        } else {
            DoctorCheck(
                title = context.getString(R.string.doctor_battery),
                detail = context.getString(R.string.doctor_battery_off),
                status = DoctorStatus.WARN,
                action = DoctorAction.BATTERY,
                actionLabel = context.getString(R.string.doctor_action_battery)
            )
        }

        checks += DoctorCheck(
            title = context.getString(R.string.doctor_autostart),
            detail = context.getString(R.string.doctor_autostart_detail),
            status = DoctorStatus.UNKNOWN,
            action = DoctorAction.AUTOSTART,
            actionLabel = context.getString(R.string.doctor_action_autostart)
        )

        return checks
    }
}
