/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.domain.repository

import adb.captain.domain.model.AppDetails
import adb.captain.domain.model.CrashReport
import adb.captain.domain.model.AppInfo
import adb.captain.domain.model.Device
import adb.captain.domain.model.FileEntry
import adb.captain.domain.model.LogEntry
import adb.captain.domain.model.RecordOptions
import adb.captain.domain.model.SavedMedia
import adb.captain.domain.model.StorageInfo
import kotlinx.coroutines.flow.Flow
import java.io.File

/**
 * Интерфейс для взаимодействия с ADB через Shizuku.
 */
interface AdbRepository {
    suspend fun executeCommand(command: String): String

    /** Starts a hand built intent via `am start`. */
    suspend fun startIntent(spec: adb.captain.domain.model.IntentSpec): String
    fun executeStreamingCommand(command: String): Flow<String>

    suspend fun getDevices(): List<Device>
    suspend fun getApps(system: Boolean? = null): List<AppInfo>
    suspend fun getAppDetails(packageName: String): AppDetails?

    fun streamLogcat(level: String? = null, filter: String? = null): Flow<LogEntry>

    /** Crashes grouped from the logcat crash buffer. */
    suspend fun getCrashReports(limit: Int = 50): List<CrashReport>
    suspend fun clearLogcat()

    suspend fun forceStopApp(packageName: String)
    suspend fun clearAppData(packageName: String)
    suspend fun uninstallApp(packageName: String)
    suspend fun toggleApp(packageName: String, enable: Boolean)
    suspend fun launchApp(packageName: String, activity: String? = null): String
    suspend fun exportApk(packageName: String): String

    suspend fun listFiles(path: String): List<FileEntry>
    suspend fun deleteFile(path: String)
    suspend fun createDirectory(path: String)

    /** Copies [source] into [destinationDir], returning the new path or "Error: …". */
    suspend fun copyPath(source: String, destinationDir: String): String
    suspend fun movePath(source: String, destinationDir: String): String
    suspend fun renamePath(path: String, newName: String): String

    /** Raw `stat` line for the properties sheet. */
    suspend fun fileProperties(path: String): String?
    suspend fun readTextFile(path: String, maxBytes: Long = 262_144): String?
    suspend fun writeTextFile(path: String, content: String): String

    /** Binary transfer through base64, used by the file picker actions. */
    suspend fun pullFile(path: String): ByteArray?
    suspend fun pushFile(remotePath: String, bytes: ByteArray): String

    suspend fun getShowTouches(): Boolean
    suspend fun setShowTouches(enabled: Boolean)
    suspend fun getAnimationScale(): Float
    suspend fun setAnimationScale(scale: Float)
    suspend fun getUsbDebugging(): Boolean
    suspend fun setUsbDebugging(enabled: Boolean)
    suspend fun getOemUnlock(): Boolean
    suspend fun setOemUnlock(enabled: Boolean)

    suspend fun takeScreenshot(deviceSerial: String): String
    suspend fun rebootDevice(deviceSerial: String)
    suspend fun rebootToRecovery(deviceSerial: String)
    suspend fun rebootToBootloader(deviceSerial: String)

    suspend fun sideloadApk(apkFile: File): String
    suspend fun installApkAtPath(remotePath: String): String

    /** Снимок экрана, сохранённый в галерею. */
    suspend fun captureScreenshot(): SavedMedia?

    /** Требуется ли запрос WRITE_EXTERNAL_STORAGE (Android 7-9). */
    fun needsStoragePermission(): Boolean
    fun hasStoragePermission(): Boolean

    /** Запускает запись экрана, возвращает временный путь на устройстве. */
    suspend fun startScreenRecording(options: RecordOptions = RecordOptions.NATIVE_MAX): String

    /** Останавливает запись и кладёт готовый файл в галерею. */
    suspend fun stopScreenRecording(remotePath: String? = null): SavedMedia?
    suspend fun wakeDevice()
    suspend fun dismissKeyguard()
    suspend fun setStayAwake(enabled: Boolean)
    suspend fun setWifiEnabled(enabled: Boolean)
    suspend fun setBluetoothEnabled(enabled: Boolean)
    suspend fun setAirplaneMode(enabled: Boolean)
    suspend fun setMediaVolume(level: Int)
    suspend fun sendTextInput(text: String)
    suspend fun openUrl(url: String)
    suspend fun setWifiAdbEnabled(enabled: Boolean, port: Int = 5555)
    suspend fun getWifiAdbEnabled(): Boolean

    suspend fun getBatteryDetails(): BatteryDetails?
    suspend fun getCpuInfo(): CpuInfo?
    suspend fun getMemoryInfo(): MemoryInfo?
    suspend fun getTopProcesses(limit: Int): List<ProcessInfo>

    /** Free space, app sizes and app cache size via `dumpsys diskstats`. */
    suspend fun getStorageInfo(): StorageInfo?

    /** Runs `pm trim-caches` until the device has [targetFreeBytes] free. */
    suspend fun trimCaches(targetFreeBytes: Long): String

    /** Full process table with user, parent pid and command line. */
    suspend fun getProcesses(): List<ProcessInfo>
    suspend fun getForegroundApp(): ForegroundApp?
    suspend fun setDemoMode(enabled: Boolean)
    suspend fun getDemoMode(): Boolean

    suspend fun createDiagnosticReport(): String

    suspend fun runInputMacro(script: String): String

    // Connectivity quick toggles
    suspend fun isNfcEnabled(): Boolean
    suspend fun setNfcEnabled(enabled: Boolean): String
    suspend fun isMobileDataEnabled(): Boolean
    suspend fun setMobileDataEnabled(enabled: Boolean): String

    // Display / UI mode
    suspend fun getNightMode(): Int
    suspend fun setNightMode(mode: Int): String
    suspend fun setScreenBrightness(percent: Int): String

    // Battery control (like `adb shell cmd battery ...`)
    suspend fun setBatteryLevel(level: Int): String
    suspend fun resetBattery(): String

    // Display size / density (like `adb shell wm ...`)
    suspend fun getDisplayDensity(): Int
    suspend fun getDisplaySize(): String?
    suspend fun setDisplayDensity(density: Int): String
    suspend fun setDisplaySize(width: Int, height: Int): String
    suspend fun resetDisplay(): String

    // App Ops (fine-grained permissions, no root)
    suspend fun getAppOps(packageName: String): String
    suspend fun setAppOp(packageName: String, opName: String, mode: String): String
    suspend fun resetAppOps(packageName: String): String
}

enum class BatteryStatus { UNKNOWN, CHARGING, DISCHARGING, NOT_CHARGING, FULL }

enum class BatteryHealth { UNKNOWN, GOOD, OVERHEAT, DEAD, OVER_VOLTAGE, FAILURE, COLD }

enum class BatteryPowerSource { NONE, AC, USB, WIRELESS, DOCK }

data class BatteryDetails(
    val level: Int,
    val status: BatteryStatus,
    val health: BatteryHealth,
    val technology: String,
    val temperature: Int,
    val voltage: Int,
    val current: Int,
    val capacity: Int,
    val plugged: BatteryPowerSource,
    val chargeCounter: Int? = null
)

data class CpuInfo(
    val totalUsage: Float,
    val perCoreUsage: List<Float>,
    val frequency: List<Long>,
    val governor: List<String>
)

data class MemoryInfo(
    val totalMem: Long,
    val availableMem: Long,
    val usedMem: Long,
    val freeMem: Long,
    val swapTotal: Long,
    val swapFree: Long
)

data class ProcessInfo(
    val pid: Int,
    val name: String,
    val cpuUsage: Float,
    val memoryUsage: Long,
    val state: String,
    val ppid: Int = 0,
    val user: String = "",
    val virtualMemory: Long = 0L,
    val cmdline: String = ""
) {
    /** Package that can be force stopped for this process, when it looks like one. */
    val stoppablePackage: String?
        get() = name.takeIf { it.contains('.') && !it.endsWith(")") }
            ?: cmdline.trim().removePrefix("process:").split(' ').firstOrNull()
                ?.takeIf { it.contains('.') }
}

data class ForegroundApp(
    val packageName: String,
    val activityName: String = "",
    val pid: Int = 0
)

