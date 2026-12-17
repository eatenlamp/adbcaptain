/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.data.repository

import android.content.Context
import android.content.pm.PackageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import adb.captain.domain.model.*
import adb.captain.domain.repository.AdbRepository
import adb.captain.domain.repository.BatteryDetails
import adb.captain.domain.repository.BatteryHealth
import adb.captain.domain.repository.BatteryPowerSource
import adb.captain.domain.repository.BatteryStatus
import adb.captain.domain.repository.CpuInfo
import adb.captain.domain.repository.MemoryInfo
import adb.captain.domain.repository.ProcessInfo
import adb.captain.domain.repository.ForegroundApp
import adb.captain.data.local.ActionLogStore
import adb.captain.data.media.MediaStoreWriter
import adb.captain.util.LogcatParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Реализация репозитория ADB с использованием Shizuku.
 */
class AdbRepositoryImpl @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val mediaStoreWriter: MediaStoreWriter,
    private val actionLog: ActionLogStore
) : AdbRepository {

    private var activeRecordingPath: String? = null

    override suspend fun executeCommand(command: String): String = executeCommand(command, timeoutSeconds = 15)

    private suspend fun executeCommand(command: String, timeoutSeconds: Long): String {
        val result = runCommand(command, timeoutSeconds)
        if (ActionLogFilter.isUserAction(command)) {
            actionLog.record(command, !result.isErrorOutput())
        }
        return result
    }

    private suspend fun runCommand(command: String, timeoutSeconds: Long): String = withContext(Dispatchers.IO) {
        try {
            val process = startShizukuProcess(command)
            
            coroutineScope {
                val out = async { process.inputStream.bufferedReader().use { it.readText() } }
                val err = async { process.errorStream.bufferedReader().use { it.readText() } }
                
                val result = withTimeoutOrNull(timeoutSeconds * 1000) {
                    withContext(Dispatchers.IO) { process.waitFor() }
                    val errorText = err.await()
                    if (errorText.isNotEmpty()) "Error: $errorText" else out.await()
                }
                
                if (result == null) {
                    process.destroy()
                    "Error: Timeout"
                } else {
                    result
                }
            }
        } catch (e: Exception) {
            "Exception: ${e.message}"
        }
    }

    override suspend fun startIntent(spec: IntentSpec): String {
        if (!spec.isRunnable) return "Error: nothing to start"
        return executeCommand(spec.toCommand())
    }

    override fun executeStreamingCommand(command: String): Flow<String> = flow {
        val process = startShizukuProcess(command)
        process.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { emit(it) }
        }
        process.waitFor()
    }.flowOn(Dispatchers.IO)

    override suspend fun getDevices(): List<Device> = withContext(Dispatchers.IO) {
        try {
            coroutineScope {
                val model = async { executeCommand("getprop ro.product.model").trim() }
                val version = async { executeCommand("getprop ro.build.version.release").trim() }
                val api = async { executeCommand("getprop ro.build.version.sdk").trim().toIntOrNull() ?: 0 }
                val serial = async { executeCommand("getprop ro.serialno").trim() }
                val battery = async { getBatteryLevel() }

                listOf(
                    Device(
                        serial = serial.await().ifBlank { "Local Device" },
                        model = model.await().ifBlank { "Android Device" },
                        androidVersion = version.await(),
                        apiLevel = api.await(),
                        status = DeviceStatus.ONLINE,
                        batteryLevel = battery.await()
                    )
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    override suspend fun getApps(system: Boolean?): List<AppInfo> = withContext(Dispatchers.IO) {
        val filter = when (system) {
            true -> "-s"
            false -> "-3"
            else -> ""
        }
        
        try {
            val output = executeCommand("pm list packages $filter")
            if (output.startsWith("Exception") || output.startsWith("Error")) return@withContext emptyList()
            
            val pm = context.packageManager
            output.lines()
                .filter { it.isNotBlank() && it.startsWith("package:") }
                .map { line ->
                    val packageName = line.substringAfter("package:").trim()
                    
                    // Try to get real label and version using local PackageManager
                    var label = packageName
                    var version = "Unknown"
                    var isSystemApp = false
                    var isEnabled = true
                    
                    try {
                        val appInfo = pm.getApplicationInfo(packageName, 0)
                        label = pm.getApplicationLabel(appInfo).toString()
                        val packageInfo = pm.getPackageInfo(packageName, 0)
                        version = packageInfo.versionName ?: "Unknown"
                        isSystemApp = (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                        val enabledState = pm.getApplicationEnabledSetting(packageName)
                        isEnabled = enabledState != PackageManager.COMPONENT_ENABLED_STATE_DISABLED &&
                            enabledState != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER &&
                            enabledState != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
                    } catch (e: Exception) {
                        // Fallback to heuristic label
                        label = packageName.substringAfterLast(".").replaceFirstChar { it.uppercase() }
                    }
                    
                    AppInfo(
                        packageName = packageName, 
                        label = label, 
                        versionName = version,
                        isSystem = isSystemApp,
                        enabled = isEnabled,
                        safetyStatus = categorizePackage(packageName)
                    )
                }.sortedBy { it.label.lowercase() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun categorizePackage(pkg: String): BloatwareStatus {
        val safe = listOf(
            "com.miui.msa.global", "com.miui.analytics", "com.miui.daemon", "com.xiaomi.joyose", 
            "com.miui.systemAdSolution", "com.miui.player", "com.miui.videoplayer", "com.android.browser",
            "com.miui.notes", "com.miui.weather2", "com.miui.yellowpage", "com.miui.cleanmaster",
            "com.miui.compass", "com.miui.calculator", "com.miui.android.fashiongallery",
            "com.samsung.android.bixby.agent", "com.samsung.android.app.spage", "com.sec.android.app.shealth",
            "com.huawei.appmarket", "com.huawei.music", "com.huawei.video", "com.heytap.market", "com.heytap.themestore"
        )
        val critical = listOf(
            "com.miui.securitycenter", "com.miui.home", "com.xiaomi.finddevice", "com.android.updater",
            "com.sec.android.app.launcher", "com.huawei.android.launcher", "com.coloros.safecenter", "com.android.settings"
        )
        val needed = listOf(
            "com.google.android.apps.photos", "com.google.android.youtube", "com.microsoft.skydrive", "com.facebook.system"
        )

        return when {
            pkg in safe -> BloatwareStatus.SAFE_TO_DELETE
            pkg in critical -> BloatwareStatus.NOT_SAFE_TO_DELETE
            pkg in needed -> BloatwareStatus.DELETE_IF_NEEDED
            else -> BloatwareStatus.UNKNOWN
        }
    }

    override fun streamLogcat(level: String?, filter: String?): Flow<LogEntry> = flow {
        val cmd = buildString {
            append("logcat -v threadtime -b main -b events")
            if (level != null) append(" *:$level")
            if (filter != null) append(" | grep \"$filter\"")
        }
        val process = startShizukuProcess(cmd)
        process.inputStream.bufferedReader().useLines { lines ->
            // The "--------- beginning of <buffer>" headers tell us which
            // buffer the following lines belong to.
            var buffer = BUFFER_MAIN
            lines.forEach { line ->
                val header = LogcatParser.bufferFromHeader(line)
                if (header != null) {
                    buffer = header
                    return@forEach
                }
                LogcatParser.parse(line)?.let { emit(it.copy(buffer = buffer)) }
            }
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun clearLogcat() {
        executeCommand("logcat -c")
    }

    override suspend fun forceStopApp(packageName: String) { executeCommand("am force-stop $packageName") }
    override suspend fun clearAppData(packageName: String) { executeCommand("pm clear $packageName") }
    override suspend fun uninstallApp(packageName: String) { executeCommand("pm uninstall --user 0 $packageName") }
    override suspend fun toggleApp(packageName: String, enable: Boolean) {
        val cmd = if (enable) "pm enable" else "pm disable-user"
        executeCommand("$cmd $packageName")
    }

    override suspend fun launchApp(packageName: String, activity: String?): String {
        val target = activity?.let {
            if (it.startsWith(".")) "$packageName$it" else if (it.contains('/')) "$packageName/${it.substringAfter('/')}" else "$packageName/$it"
        }
        val cmd = if (target != null) {
            "am start -n $target"
        } else {
            "monkey -p $packageName -c android.intent.category.LAUNCHER 1"
        }
        return executeCommand(cmd)
    }

    override suspend fun exportApk(packageName: String): String = withContext(Dispatchers.IO) {
        try {
            val out = executeCommand("pm path $packageName")
            val apkPath = out.lines().firstOrNull { it.startsWith("package:") }
                ?.substringAfter("package:")?.trim()
            if (apkPath.isNullOrBlank()) return@withContext "Error: APK not found"
            val dir = "/sdcard/DCIM/ADBCaptain/exports"
            executeCommand("mkdir -p $dir")
            val dest = "$dir/${packageName}.apk"
            val result = executeCommand("cp \"$apkPath\" \"$dest\"")
            if (result.startsWith("Error") || result.startsWith("Exception")) {
                "Error: $result"
            } else {
                dest
            }
        } catch (e: Exception) {
            "Exception: ${e.message}"
        }
    }

    override suspend fun listFiles(path: String): List<FileEntry> = withContext(Dispatchers.IO) {
        // The trailing slash makes toybox `ls` follow a symlinked directory such as
        // /sdcard instead of printing the link itself as the only entry.
        val target = path.trimEnd('/') + "/"
        val output = executeCommand("ls -la \"$target\"")
        if (output.startsWith("Error") || output.startsWith("Exception")) return@withContext emptyList()
        parseLsOutput(output, path)
    }

    override suspend fun deleteFile(path: String) {
        executeCommand("rm -rf \"${path.replace("\"", "")}\"")
    }

    override suspend fun createDirectory(path: String) {
        executeCommand("mkdir -p \"${path.replace("\"", "")}\"")
    }

    override suspend fun copyPath(source: String, destinationDir: String): String =
        withContext(Dispatchers.IO) {
            transferPaths(source, destinationDir, "cp -r")
        }

    override suspend fun movePath(source: String, destinationDir: String): String =
        withContext(Dispatchers.IO) {
            transferPaths(source, destinationDir, "mv")
        }

    override suspend fun renamePath(path: String, newName: String): String =
        withContext(Dispatchers.IO) {
            val clean = newName.trim().replace("\"", "")
            if (clean.isEmpty() || clean.contains('/')) return@withContext "Error: invalid name"
            val parent = path.trimEnd('/').substringBeforeLast('/', "")
            val target = joinPath(parent.ifEmpty { "/" }, clean)
            val result = executeCommand("mv \"$path\" \"$target\"")
            if (result.isErrorOutput()) "Error: ${result.ifBlank { "rename failed" }}" else target
        }

    override suspend fun fileProperties(path: String): String? = withContext(Dispatchers.IO) {
        val output = executeCommand("stat -c '%n|%F|%s|%y|%a|%U:%G' \"$path\"")
        if (output.isErrorOutput() || output.isBlank()) null else output.trim()
    }

    override suspend fun readTextFile(path: String, maxBytes: Long): String? =
        withContext(Dispatchers.IO) {
            val output = executeCommand("head -c $maxBytes \"$path\"")
            if (output.isErrorOutput()) null else output
        }

    override suspend fun writeTextFile(path: String, content: String): String =
        withContext(Dispatchers.IO) {
            writeBytes(path, content.toByteArray())
        }

    override suspend fun pullFile(path: String): ByteArray? = withContext(Dispatchers.IO) {
        val size = executeCommand("stat -c %s \"$path\"").trim().toLongOrNull()
            ?: return@withContext null
        if (size < 0L || size > MAX_TRANSFER_BYTES) return@withContext null
        val out = java.io.ByteArrayOutputStream()
        var offset = 0L
        while (offset < size) {
            val chunk = minOf(CHUNK_BYTES.toLong(), size - offset)
            val encoded = executeCommand(
                "tail -c +${offset + 1} \"$path\" | head -c $chunk | base64 -w0"
            )
            if (encoded.isErrorOutput()) return@withContext null
            val decoded = runCatching {
                android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
            }.getOrNull() ?: return@withContext null
            out.write(decoded)
            offset += chunk
        }
        out.toByteArray()
    }

    override suspend fun pushFile(remotePath: String, bytes: ByteArray): String =
        withContext(Dispatchers.IO) {
            writeBytes(remotePath, bytes)
        }

    private suspend fun transferPaths(source: String, destinationDir: String, command: String): String {
        val name = source.trimEnd('/').substringAfterLast('/')
        if (name.isEmpty()) return "Error: invalid source"
        var target = joinPath(destinationDir, name)
        // Never overwrite: copy and move both get a fresh name when needed.
        if (target == source || pathExists(target)) {
            target = joinPath(destinationDir, freeName(destinationDir, name))
        }
        val result = executeCommand("$command \"$source\" \"$target\"")
        return if (result.isErrorOutput()) "Error: ${result.ifBlank { "operation failed" }}" else target
    }

    private suspend fun pathExists(path: String): Boolean =
        executeCommand("[ -e \"$path\" ] && echo yes").trim() == "yes"

    private suspend fun freeName(dir: String, name: String): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (true) {
            val candidate = if (index == 1) "$base (copy)$ext" else "$base (copy $index)$ext"
            if (!pathExists(joinPath(dir, candidate))) return candidate
            index++
        }
    }

    private suspend fun writeBytes(path: String, bytes: ByteArray): String {
        val truncated = executeCommand(": > \"$path\"")
        if (truncated.isErrorOutput() || bytes.isEmpty()) {
            return if (truncated.isErrorOutput()) "Error: ${truncated.ifBlank { "write failed" }}" else path
        }
        // Binder transactions are limited, so the file is sent in chunks.
        var offset = 0
        while (offset < bytes.size) {
            val end = minOf(offset + CHUNK_BYTES, bytes.size)
            val encoded = android.util.Base64.encodeToString(
                bytes.copyOfRange(offset, end),
                android.util.Base64.NO_WRAP
            )
            val result = executeCommand("printf '%s' '$encoded' | base64 -d >> \"$path\"")
            if (result.isErrorOutput()) return "Error: ${result.ifBlank { "write failed" }}"
            offset = end
        }
        return path
    }

    private fun joinPath(dir: String, name: String): String =
        if (dir == "/") "/$name" else "${dir.trimEnd('/')}/$name"

    private fun String.isErrorOutput(): Boolean {
        val head = trimStart()
        return head.startsWith("Error") || head.startsWith("Exception")
    }

    override suspend fun getShowTouches(): Boolean =
        executeCommand("settings get system show_touches").trim() == "1"

    override suspend fun setShowTouches(enabled: Boolean) {
        executeCommand("settings put system show_touches ${if (enabled) 1 else 0}")
    }

    override suspend fun getAnimationScale(): Float =
        executeCommand("settings get global window_animation_scale").trim().toFloatOrNull() ?: 1f

    override suspend fun setAnimationScale(scale: Float) {
        executeCommand("settings put global window_animation_scale $scale")
        executeCommand("settings put global transition_animation_scale $scale")
        executeCommand("settings put global animator_duration_scale $scale")
    }

    override suspend fun getUsbDebugging(): Boolean =
        executeCommand("settings get global adb_enabled").trim() == "1"

    override suspend fun setUsbDebugging(enabled: Boolean) {
        executeCommand("settings put global adb_enabled ${if (enabled) 1 else 0}")
    }

    override suspend fun getOemUnlock(): Boolean =
        executeCommand("settings get global oem_unlock_allowed").trim() == "1"

    override suspend fun setOemUnlock(enabled: Boolean) {
        executeCommand("settings put global oem_unlock_allowed ${if (enabled) 1 else 0}")
    }

    override suspend fun setWifiAdbEnabled(enabled: Boolean, port: Int) {
        executeCommand("settings put global adb_wifi_enabled ${if (enabled) 1 else 0}")
        if (enabled) {
            executeCommand("cmd connectivity wireless-tethering set-enabled adb true || svc wifi enable")
        }
    }

    override suspend fun getWifiAdbEnabled(): Boolean =
        executeCommand("settings get global adb_wifi_enabled").trim() == "1"

    override suspend fun takeScreenshot(deviceSerial: String): String =
        captureScreenshot()?.displayPath ?: "Error: screenshot failed"

    override suspend fun captureScreenshot(): SavedMedia? = withContext(Dispatchers.IO) {
        if (!hasStoragePermission()) return@withContext null
        val png = readProcessBytes("screencap -p", timeoutSeconds = 30) ?: return@withContext null
        actionLog.record("screencap -p", true)
        mediaStoreWriter.saveScreenshot(png)
    }

    override fun needsStoragePermission(): Boolean = mediaStoreWriter.needsLegacyStoragePermission()

    override fun hasStoragePermission(): Boolean = mediaStoreWriter.hasLegacyStoragePermission()

    override suspend fun rebootDevice(deviceSerial: String) { executeCommand("reboot") }

    override suspend fun rebootToRecovery(deviceSerial: String) { executeCommand("reboot recovery") }

    override suspend fun rebootToBootloader(deviceSerial: String) { executeCommand("reboot bootloader") }

    override suspend fun sideloadApk(apkFile: File): String = withContext(Dispatchers.IO) {
        try {
            val remotePath = "/data/local/tmp/adbcaptain_${System.currentTimeMillis()}.apk"

            // Push the APK into a shell-writable location via stdin
            val pushProcess = startShizukuProcess("sh -c 'cat > $remotePath'")
            val pushErr = async { pushProcess.errorStream.bufferedReader().readText() }
            pushProcess.outputStream.use { stdin ->
                apkFile.inputStream().use { it.copyTo(stdin) }
            }
            pushProcess.waitFor()
            val pushError = pushErr.await()
            if (pushError.isNotBlank()) return@withContext "Error: $pushError"

            // Install the APK (long timeout - large APKs take time)
            val result = executeCommand("pm install -r -t $remotePath", timeoutSeconds = 120)

            // Cleanup
            try { startShizukuProcess("rm -f $remotePath").waitFor() } catch (e: Exception) {}

            result
        } catch (e: Exception) {
            "Exception: ${e.message}"
        }
    }

    override suspend fun installApkAtPath(remotePath: String): String =
        executeCommand("pm install -r -t \"${remotePath.replace("\"", "")}\"", timeoutSeconds = 120)

    override suspend fun startScreenRecording(options: RecordOptions): String = withContext(Dispatchers.IO) {
        val path = "$RECORD_TMP_DIR/rec_${System.currentTimeMillis()}.mp4"
        val sizeArg = options.sizeArg
        val command = buildString {
            append("nohup screenrecord")
            if (sizeArg != null) append(" --size ").append(sizeArg)
            append(" --bit-rate ").append(options.bitRateMbps * 1_000_000)
            append(" \"$path\"")
            append(" >/dev/null 2>&1 &")
        }
        executeCommand("pkill -INT -f \"$RECORD_TMP_DIR/rec_\"")
        executeCommand("mkdir -p $RECORD_TMP_DIR")
        executeCommand("rm -f $RECORD_TMP_DIR/*.mp4")
        executeCommand(command)
        activeRecordingPath = path
        path
    }

    override suspend fun stopScreenRecording(remotePath: String?): SavedMedia? = withContext(Dispatchers.IO) {
        val path = remotePath ?: activeRecordingPath ?: return@withContext null
        activeRecordingPath = null

        executeCommand("pkill -INT -f \"$path\"")
        if (!awaitRecordingFinalized(path)) {
            // screenrecord не ответил на SIGINT — забираем принудительно,
            // иначе временный файл и процесс останутся висеть.
            executeCommand("pkill -KILL -f \"$path\"")
            awaitRecordingFinalized(path)
        }

        val bytes = readProcessBytes("cat \"$path\"", timeoutSeconds = 120)
        executeCommand("rm -f \"$path\"")
        if (!hasStoragePermission() || bytes == null || bytes.isEmpty()) return@withContext null
        mediaStoreWriter.saveRecording(bytes)
    }

    /**
     * screenrecord дописывает mp4 (moov-атом) только после выхода, поэтому
     * ждём, пока процесс действительно исчезнет, иначе файл будет битым.
     * @return true, если процесс завершился.
     */
    private suspend fun awaitRecordingFinalized(path: String): Boolean {
        repeat(60) {
            val alive = executeCommand("pgrep -f \"$path\"", timeoutSeconds = 5).trim()
            if (alive.isEmpty() || alive.startsWith("Error")) return true
            delay(250)
        }
        return false
    }

    /**
     * Читает бинарный stdout процесса (PNG/MP4), а не текст:
     * bufferedReader сломает PNG из-за кодировки.
     */
    private suspend fun readProcessBytes(command: String, timeoutSeconds: Long): ByteArray? =
        withContext(Dispatchers.IO) {
            try {
                val process = startShizukuProcess(command)
                coroutineScope {
                    val out = async { process.inputStream.readBytes() }
                    val err = async { process.errorStream.bufferedReader().use { it.readText() } }

                    val finished = withTimeoutOrNull(timeoutSeconds * 1000) {
                        withContext(Dispatchers.IO) { process.waitFor() }
                    }
                    if (finished == null) {
                        process.destroy()
                        return@coroutineScope null
                    }
                    val errorText = err.await()
                    val bytes = out.await()
                    if (errorText.isNotBlank() || bytes.isEmpty()) null else bytes
                }
            } catch (e: Exception) {
                null
            }
        }

    override suspend fun wakeDevice() { executeCommand("input keyevent KEYCODE_WAKEUP") }

    override suspend fun dismissKeyguard() { executeCommand("wm dismiss-keyguard") }

    override suspend fun setStayAwake(enabled: Boolean) {
        executeCommand("svc power stayon ${if (enabled) "true" else "false"}")
    }

    override suspend fun setWifiEnabled(enabled: Boolean) {
        val state = if (enabled) "enabled" else "disabled"
        executeCommand("cmd wifi set-wifi-enabled $state || svc wifi ${if (enabled) "enable" else "disable"}")
    }

    override suspend fun setBluetoothEnabled(enabled: Boolean) {
        val state = if (enabled) "enable" else "disable"
        executeCommand("cmd bluetooth_manager $state || svc bluetooth $state")
    }

    override suspend fun setAirplaneMode(enabled: Boolean) {
        val value = if (enabled) "1" else "0"
        executeCommand("settings put global airplane_mode_on $value && am broadcast -a android.intent.action.AIRPLANE_MODE --ez state ${if (enabled) "true" else "false"}")
    }

    override suspend fun setMediaVolume(level: Int) {
        executeCommand("media volume --stream 3 --set $level || cmd media_session volume --stream 3 --set $level")
    }

    override suspend fun sendTextInput(text: String) {
        // Escape special characters and spaces for the `input text` command
        val escaped = text
            .replace("'", "")
            .replace("\"", "")
            .replace(";", "")
            .replace("&", "")
            .replace("|", "")
            .replace("`", "")
            .replace("\$", "")
            .replace(" ", "%s")
        executeCommand("input text \"$escaped\"")
    }

    override suspend fun openUrl(url: String) {
        val safe = url.replace("\"", "")
        executeCommand("am start -a android.intent.action.VIEW -d \"$safe\"")
    }

    override suspend fun runInputMacro(script: String): String = withContext(Dispatchers.IO) {
        try {
            val lines = script.lines().map { it.trim() }.filter { it.isNotEmpty() }
            var executed = 0
            for (line in lines) {
                when {
                    line.startsWith("delay ") -> {
                        val ms = line.substringAfter("delay ").toLongOrNull() ?: 500
                        Thread.sleep(ms)
                    }
                    line.startsWith("input ") || line.startsWith("keyevent ") -> {
                        val cmd = if (line.startsWith("keyevent ")) "input $line" else line
                        val res = executeCommand(cmd)
                        if (res.startsWith("Error") || res.startsWith("Exception")) {
                            return@withContext "Error at line $executed: $res"
                        }
                        executed++
                    }
                }
            }
            "Success: executed $executed commands"
        } catch (e: Exception) {
            "Exception: ${e.message}"
        }
    }

    override suspend fun getBatteryDetails(): BatteryDetails? = withContext(Dispatchers.IO) {
        try {
            val output = executeCommand("dumpsys battery")
            if (output.startsWith("Error") || output.startsWith("Exception")) return@withContext null
            val lines = output.lines()

            fun findValue(key: String): String =
                lines.find { it.trim().startsWith(key) }
                    ?.substringAfter(":")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() && it != "unknown" }
                    ?: ""

            val statusNum = findValue("status").toIntOrNull()
            val healthNum = findValue("health").toIntOrNull()
            val pluggedNum = when {
                lines.any { it.contains("AC powered") && it.contains("true") } -> BatteryPowerSource.AC
                lines.any { it.contains("Wireless powered") && it.contains("true") } -> BatteryPowerSource.WIRELESS
                lines.any { it.contains("USB powered") && it.contains("true") } -> BatteryPowerSource.USB
                lines.any { it.contains("Dock powered") && it.contains("true") } -> BatteryPowerSource.DOCK
                else -> BatteryPowerSource.NONE
            }

            BatteryDetails(
                level = findValue("level").toIntOrNull() ?: 0,
                status = batteryStatus(statusNum),
                health = batteryHealth(healthNum),
                technology = findValue("technology"),
                temperature = (findValue("temperature").toIntOrNull() ?: 0) / 10,
                voltage = findValue("voltage").toIntOrNull() ?: 0,
                current = findValue("current now").toIntOrNull() ?: 0,
                capacity = findValue("capacity").toIntOrNull() ?: 0,
                plugged = pluggedNum,
                chargeCounter = findValue("charge counter").toIntOrNull()
            )
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun getCpuInfo(): CpuInfo? = withContext(Dispatchers.IO) {
        try {
            val stat1 = executeCommand("cat /proc/stat").lines()
            Thread.sleep(200)
            val stat2 = executeCommand("cat /proc/stat").lines()

            data class CpuTimes(val idle: Long, val total: Long)
            fun parseLine(line: String): CpuTimes? {
                val parts = line.split("\\s+".toRegex())
                if (parts.size < 5 || !parts[0].startsWith("cpu")) return null
                val nums = parts.drop(1).mapNotNull { it.toLongOrNull() }
                if (nums.size < 4) return null
                val idle = nums[3] + (nums.getOrNull(4) ?: 0)
                return CpuTimes(idle, nums.sum())
            }

            fun usageOf(l1: CpuTimes?, l2: CpuTimes?): Float {
                if (l1 == null || l2 == null) return 0f
                val totalDelta = (l2.total - l1.total).toFloat()
                if (totalDelta <= 0) return 0f
                val idleDelta = (l2.idle - l1.idle).toFloat()
                return ((totalDelta - idleDelta) / totalDelta * 100).coerceIn(0f, 100f)
            }

            val t1 = parseLine(stat1.firstOrNull { it.startsWith("cpu ") } ?: "")
            val t2 = parseLine(stat2.firstOrNull { it.startsWith("cpu ") } ?: "")

            val perCore = mutableListOf<Float>()
            val freqList = mutableListOf<Long>()
            val govList = mutableListOf<String>()
            val coreLines1 = stat1.filter { it.startsWith("cpu") && !it.startsWith("cpu ") }
            val coreLines2 = stat2.filter { it.startsWith("cpu") && !it.startsWith("cpu ") }
            for (i in coreLines1.indices) {
                if (i >= coreLines2.size) break
                val u = usageOf(parseLine(coreLines1[i]), parseLine(coreLines2[i]))
                perCore.add(u)
                val cpuDir = "/sys/devices/system/cpu/cpu$i/cpufreq"
                val freq = executeCommand("cat $cpuDir/scaling_cur_freq").trim().toLongOrNull() ?: 0
                freqList.add(if (freq > 0) freq / 1000 else 0)
                val gov = executeCommand("cat $cpuDir/scaling_governor").trim()
                govList.add(gov.ifBlank { "n/a" })
            }

            CpuInfo(
                totalUsage = usageOf(t1, t2),
                perCoreUsage = perCore,
                frequency = freqList,
                governor = govList
            )
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun getProcesses(): List<ProcessInfo> = withContext(Dispatchers.IO) {
        val out = executeCommand("ps -A -o PID,PPID,USER,RSS,VSZ,NAME,ARGS")
        if (out.startsWith("Error") || out.startsWith("Exception")) return@withContext emptyList()
        parsePsTable(out)
    }

    /**
     * Reads a `ps -A -o ...` table by column offsets taken from the header row,
     * which is the only reliable way to keep values that contain spaces.
     */
    private fun parsePsTable(output: String): List<ProcessInfo> {
        val lines = output.lines().filter { it.isNotBlank() }
        if (lines.size < 2) return emptyList()
        val header = lines.first()
        val starts = mutableListOf<Int>()
        var i = 0
        while (i < header.length) {
            if (!header[i].isWhitespace()) {
                starts.add(i)
                while (i < header.length && !header[i].isWhitespace()) i++
            } else {
                i++
            }
        }
        fun cell(line: String, index: Int): String {
            if (index >= starts.size) return ""
            val from = starts[index]
            val to = if (index + 1 < starts.size) starts[index + 1] else line.length
            if (from >= line.length) return ""
            return line.substring(from, minOf(to, line.length)).trim()
        }
        return lines.drop(1).mapNotNull { line ->
            val pid = cell(line, 0).toIntOrNull() ?: return@mapNotNull null
            ProcessInfo(
                pid = pid,
                ppid = cell(line, 1).toIntOrNull() ?: 0,
                // ps may pad short values, which lets the next column bleed
                // into this one; keep only the first token for text columns.
                user = cell(line, 2).substringBefore(' '),
                memoryUsage = cell(line, 3).toLongOrNull()?.times(1024) ?: 0L,
                virtualMemory = cell(line, 4).toLongOrNull()?.times(1024) ?: 0L,
                name = cell(line, 5).substringBefore(' '),
                cpuUsage = 0f,
                state = "",
                cmdline = cell(line, 6)
            )
        }
    }

    override suspend fun getMemoryInfo(): MemoryInfo? = withContext(Dispatchers.IO) {
        try {
            val output = executeCommand("cat /proc/meminfo")
            if (output.startsWith("Error") || output.startsWith("Exception")) return@withContext null
            val lines = output.lines()
            fun kb(key: String): Long =
                lines.find { it.startsWith(key) }?.substringAfter(":")?.substringBefore(" kB")?.trim()?.toLongOrNull() ?: 0

            val total = kb("MemTotal") * 1024
            val avail = kb("MemAvailable") * 1024
            val free = kb("MemFree") * 1024
            val swapTotal = kb("SwapTotal") * 1024
            val swapFree = kb("SwapFree") * 1024

            MemoryInfo(
                totalMem = total,
                availableMem = avail,
                usedMem = (total - avail).coerceAtLeast(0),
                freeMem = free,
                swapTotal = swapTotal,
                swapFree = swapFree
            )
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun getStorageInfo(): StorageInfo? = withContext(Dispatchers.IO) {
        try {
            val output = executeCommand("dumpsys diskstats")
            if (output.startsWith("Error") || output.startsWith("Exception")) return@withContext null
            StorageInfoParser.parse(output)
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun trimCaches(targetFreeBytes: Long): String =
        executeCommand("pm trim-caches $targetFreeBytes", timeoutSeconds = 60)

    override suspend fun getTopProcesses(limit: Int): List<ProcessInfo> = withContext(Dispatchers.IO) {
        try {
            val output = executeCommand("ps -A -o PID,CPU,RSS,ARGS")
            if (output.startsWith("Error") || output.startsWith("Exception")) return@withContext emptyList()
            output.lines()
                .drop(1)
                .mapNotNull { line ->
                    val parts = line.trim().split("\\s+".toRegex())
                    if (parts.size < 4) return@mapNotNull null
                    val pid = parts[0].toIntOrNull() ?: return@mapNotNull null
                    val cpu = parts[1].toFloatOrNull() ?: 0f
                    val rss = parts[2].toLongOrNull() ?: 0L
                    val name = parts.drop(3).joinToString(" ").trim().ifBlank { parts[3] }
                    ProcessInfo(
                        pid = pid,
                        name = name,
                        cpuUsage = cpu,
                        memoryUsage = rss * 1024,
                        state = ""
                    )
                }
                .sortedByDescending { it.cpuUsage }
                .take(limit)
        } catch (e: Exception) {
            emptyList()
        }
    }


    override suspend fun getCrashReports(limit: Int): List<CrashReport> = withContext(Dispatchers.IO) {
        val out = runCatching { executeCommand("logcat -b crash -d -v threadtime") }.getOrDefault("")
        if (out.startsWith("Error") || out.startsWith("Exception")) return@withContext emptyList()
        LogcatParser.parseCrashes(out.lines()).takeLast(limit).reversed()
    }

    override suspend fun getForegroundApp(): ForegroundApp? = withContext(Dispatchers.IO) {
        try {
            val out = executeCommand("dumpsys activity activities | grep -E 'topResumedActivity|mCurrentFocus|mFocusedApp'")
            if (out.startsWith("Error") || out.startsWith("Exception") || out.isBlank()) return@withContext null
            val line = out.lines().firstOrNull { it.contains('/') } ?: return@withContext null
            val idx = line.indexOf('/')
            val pkgPart = line.substring(0, idx).trim()
            val pkg = pkgPart.substringAfterLast(' ').trim()
            val actPart = line.substring(idx + 1)
            val act = actPart.substringBefore(' ').substringBefore('}').trim()
            if (pkg.isBlank() || !pkg.contains('.')) return@withContext null
            // dumpsys output has no pid=; resolve it with pidof
            val pid = executeCommand("pidof $pkg").trim().lines().firstOrNull()?.trim()?.toIntOrNull() ?: 0
            ForegroundApp(packageName = pkg, activityName = act, pid = pid)
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun setDemoMode(enabled: Boolean) {
        if (enabled) {
            executeCommand("settings put global sysui_demo_allowed 1")
            executeCommand("am broadcast -a com.android.systemui.demo -e command enter")
            executeCommand("am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1200")
            executeCommand("am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false")
            executeCommand("am broadcast -a com.android.systemui.demo -e command network -e wifi show -e wifi level 4 -e mobile show -e mobile datatype lte")
        } else {
            executeCommand("am broadcast -a com.android.systemui.demo -e command exit")
            executeCommand("settings put global sysui_demo_allowed 0")
        }
    }

    override suspend fun getDemoMode(): Boolean =
        executeCommand("settings get global sysui_demo_allowed").trim() == "1"

    override suspend fun createDiagnosticReport(): String = withContext(Dispatchers.IO) {
        try {
            val dir = "/sdcard/DCIM/ADBCaptain/reports"
            executeCommand("mkdir -p $dir")
            val path = "$dir/report_${System.currentTimeMillis()}.txt"
            val sb = StringBuilder()
            sb.appendLine("ADB Captain Diagnostic Report")
            sb.appendLine("Generated: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}")
            sb.appendLine()
            sb.appendLine("=== Device Info ===")
            sb.appendLine(executeCommand("getprop ro.product.manufacturer").trim())
            sb.appendLine(executeCommand("getprop ro.product.model").trim())
            sb.appendLine(executeCommand("getprop ro.build.version.release").trim())
            sb.appendLine(executeCommand("getprop ro.build.version.sdk").trim())
            sb.appendLine()
            sb.appendLine("=== Battery ===")
            sb.appendLine(executeCommand("dumpsys battery"))
            sb.appendLine()
            sb.appendLine("=== Memory ===")
            sb.appendLine(executeCommand("cat /proc/meminfo"))
            sb.appendLine()
            sb.appendLine("=== Storage ===")
            sb.appendLine(executeCommand("df -h /data /sdcard"))
            sb.appendLine()
            sb.appendLine("=== Top Processes ===")
            sb.appendLine(executeCommand("ps -A -o PID,CPU,RSS,NAME"))
            sb.appendLine()
            sb.appendLine("=== CPU ===")
            getCpuInfo()?.let { cpu ->
                sb.appendLine("total usage: ${String.format(java.util.Locale.US, "%.1f", cpu.totalUsage)}%")
                cpu.frequency.forEachIndexed { idx, freq ->
                    sb.appendLine("core$idx: $freq MHz  governor: ${cpu.governor.getOrElse(idx) { "n/a" }}")
                }
            } ?: sb.appendLine("unavailable")
            sb.appendLine()
            sb.appendLine("=== Thermal ===")
            sb.appendLine(executeCommand("dumpsys thermalservice | head -30"))
            sb.appendLine()
            sb.appendLine("=== Sensors ===")
            sb.appendLine(executeCommand("dumpsys sensorservice | head -25"))
            sb.appendLine()
            sb.appendLine("=== Network ===")
            sb.appendLine(executeCommand("dumpsys netstats | head -40"))
            sb.appendLine()
            sb.appendLine("=== Installed Packages (count) ===")
            sb.appendLine("total: ${executeCommand("pm list packages").lines().count { it.startsWith("package:") }}")
            sb.appendLine()
            sb.appendLine("=== System Properties (selected) ===")
            sb.appendLine(executeCommand("getprop | grep -E 'ro.build|ro.product|persist.sys.locale' | head -50"))

            val content = sb.toString().replace("'", "'\\''")
            val result = executeCommand("echo '$content' > \"$path\"")
            if (result.startsWith("Error") || result.startsWith("Exception")) {
                "Error: $result"
            } else {
                path
            }
        } catch (e: Exception) {
            "Exception: ${e.message}"
        }
    }

    override suspend fun getAppDetails(packageName: String): AppDetails? = withContext(Dispatchers.IO) {
        try {
            val output = executeCommand("dumpsys package $packageName")
            if (output.startsWith("Error") || output.startsWith("Exception")) return@withContext null

            val lines = output.lines()

            fun firstMatching(regex: Regex): String? =
                lines.firstNotNullOfOrNull { regex.find(it)?.groupValues?.getOrNull(1) }

            val versionName = firstMatching(Regex("versionName=([^\\s]+)")) ?: "Unknown"
            val versionCode = firstMatching(Regex("versionCode=(\\d+)"))?.toIntOrNull() ?: 0
            val targetSdk = firstMatching(Regex("targetSdk=(\\d+)"))?.toIntOrNull() ?: 0
            val minSdk = firstMatching(Regex("minSdk=(\\d+)"))?.toIntOrNull() ?: 0
            val codePath = firstMatching(Regex("codePath=([^\\s]+)")) ?: ""
            val dataDir = firstMatching(Regex("dataDir=([^\\s]+)")) ?: ""
            val uid = firstMatching(Regex("userId=(\\d+)"))?.toIntOrNull() ?: 0
            val firstInstall = firstMatching(Regex("firstInstallTime=([^\\s]+)"))?.toLongOrNull() ?: 0L
            val lastUpdate = firstMatching(Regex("lastUpdateTime=([^\\s]+)"))?.toLongOrNull() ?: 0L

            val flags = firstMatching(Regex("flags=\\[([^\\]]+)\\]")) ?: ""
            val isDebuggable = flags.contains("DEBUGGABLE")
            val isSystem = flags.contains("SYSTEM")
            val isExternal = flags.contains("EXTERNAL_STORAGE")

            val requestedPermissions = mutableListOf<String>()
            val grantedPermissions = mutableListOf<String>()
            var inRequested = false
            var inGranted = false
            for (line in lines) {
                val t = line.trim()
                when {
                    t.startsWith("requested permissions:") -> { inRequested = true; inGranted = false }
                    t.startsWith("install permissions:") || t.startsWith("runtime permissions:") -> { inRequested = false; inGranted = true }
                    t.isEmpty() || t.startsWith("Package [") -> { inRequested = false; inGranted = false }
                    inRequested && t.startsWith("android.permission.") -> requestedPermissions.add(t)
                    inGranted && t.startsWith("android.permission.") -> grantedPermissions.add(t.split(":").first())
                    inGranted && t.contains("granted=true") && t.contains("android.permission.") -> grantedPermissions.add(t.substringBefore(":").trim())
                }
            }

            val launchableActivities = mutableListOf<String>()
            var inActivityResolver = false
            for (line in lines) {
                if (line.startsWith("Activity Resolver Table:")) inActivityResolver = true
                if (inActivityResolver && line.contains("$packageName/")) {
                    val act = line.trim().substringAfter("$packageName/")
                    if (act.isNotBlank() && act !in launchableActivities) {
                        launchableActivities.add(act)
                    }
                }
            }
            if (launchableActivities.isEmpty()) {
                firstMatching(Regex("$packageName/([^\\s]+)"))?.let { launchableActivities.add(it) }
            }

            var label = packageName
            try {
                val appInfo = context.packageManager.getApplicationInfo(packageName, 0)
                label = context.packageManager.getApplicationLabel(appInfo).toString()
            } catch (e: Exception) {
                // keep packageName
            }

            val components = parseComponents(lines, packageName)
            val dangerous = DANGEROUS_PERMISSIONS
            val permissionsDetailed = (requestedPermissions + grantedPermissions)
                .distinct()
                .map { name ->
                    PermissionEntry(
                        name = name,
                        dangerous = name in dangerous,
                        granted = grantedPermissions.contains(name)
                    )
                }
            val installer = firstMatching(Regex("installerPackageName=([^\\s]+)"))
                ?.takeIf { it != "null" }

            AppDetails(
                packageName = packageName,
                label = label,
                versionName = versionName,
                versionCode = versionCode,
                targetSdk = targetSdk,
                minSdk = minSdk,
                isSystem = isSystem,
                enabled = true,
                installTime = firstInstall,
                updateTime = lastUpdate,
                permissions = grantedPermissions,
                launchableActivities = launchableActivities,
                apkPath = codePath,
                dataDir = dataDir,
                uid = uid,
                targetSandboxVersion = 0,
                isDebuggable = isDebuggable,
                isExternal = isExternal,
                requestedPermissions = requestedPermissions,
                installPermissions = grantedPermissions,
                components = components,
                permissionsDetailed = permissionsDetailed,
                installerPackageName = installer
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Reads Activities/Services/Receivers/Providers out of dumpsys package. */
    private fun parseComponents(lines: List<String>, packageName: String): List<AppComponent> {
        val out = mutableListOf<AppComponent>()
        var type: String? = null
        val entry = Regex("^\\s+[0-9a-f]+\\s+(\\S+)/(\\S+)\\s+filter\\s+[0-9a-f]+(?:\\s+permission\\s+(\\S+))?")
        for (line in lines) {
            val trimmed = line.trim()
            when {
                trimmed.endsWith("Resolver Table:") -> {
                    type = when {
                        trimmed.startsWith("Activity") -> "Activity"
                        trimmed.startsWith("Service") -> "Service"
                        trimmed.startsWith("Receiver") -> "Receiver"
                        trimmed.startsWith("Provider") -> "Provider"
                        else -> null
                    }
                }
                type != null -> {
                    val m = entry.find(line)
                    if (m != null) {
                        val raw = m.groupValues[1] + "/" + m.groupValues[2]
                        val full = if (raw.startsWith("$packageName/")) {
                            if (raw.substringAfter('/').startsWith(".")) {
                                packageName + raw.substringAfter('/')
                            } else {
                                raw
                            }
                        } else {
                            raw
                        }
                        val permission = m.groupValues.getOrNull(3)?.takeIf { it.isNotBlank() }
                        val item = AppComponent(type!!, full, permission)
                        if (out.none { it.name == full && it.type == item.type }) out.add(item)
                    }
                }
            }
        }

        // Apply the per-component enable state reported by the package manager.
        val states = mutableMapOf<String, Boolean>()
        var inBlock = false
        for (line in lines) {
            val trimmed = line.trim()
            when {
                trimmed == "disabledComponents:" -> { inBlock = true }
                trimmed == "enabledComponents:" -> { inBlock = true }
                inBlock && trimmed.startsWith("com.") -> {
                    states[trimmed] = (line.takeWhile { it == ' ' }.length > 6)
                }
                inBlock && trimmed.isEmpty() -> inBlock = false
            }
        }
        return out.map { c -> c.copy(enabled = states[c.name] ?: c.enabled) }
    }

    private val DANGEROUS_PERMISSIONS = setOf(
        "android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR",
        "android.permission.CAMERA", "android.permission.READ_CONTACTS",
        "android.permission.WRITE_CONTACTS", "android.permission.GET_ACCOUNTS",
        "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION",
        "android.permission.ACCESS_BACKGROUND_LOCATION", "android.permission.RECORD_AUDIO",
        "android.permission.READ_PHONE_STATE", "android.permission.READ_PHONE_NUMBERS",
        "android.permission.CALL_PHONE", "android.permission.ANSWER_PHONE_CALLS",
        "android.permission.READ_CALL_LOG", "android.permission.WRITE_CALL_LOG",
        "android.permission.ADD_VOICEMAIL", "android.permission.USE_SIP",
        "android.permission.BODY_SENSORS", "android.permission.SEND_SMS",
        "android.permission.RECEIVE_SMS", "android.permission.READ_SMS",
        "android.permission.RECEIVE_WAP_PUSH", "android.permission.RECEIVE_MMS",
        "android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE",
        "android.permission.ACCESS_MEDIA_LOCATION", "android.permission.ACTIVITY_RECOGNITION",
        "android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO",
        "android.permission.READ_MEDIA_AUDIO", "android.permission.POST_NOTIFICATIONS",
        "android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT",
        "android.permission.BLUETOOTH_ADVERTISE", "android.permission.NEARBY_WIFI_DEVICES",
        "android.permission.POST_SMS", "android.permission.READ_MEDIA_AURAL"
    )

    private fun batteryStatus(status: Int?): BatteryStatus = when (status) {
        1 -> BatteryStatus.UNKNOWN
        2 -> BatteryStatus.CHARGING
        3 -> BatteryStatus.DISCHARGING
        4 -> BatteryStatus.NOT_CHARGING
        5 -> BatteryStatus.FULL
        else -> BatteryStatus.UNKNOWN
    }

    private fun batteryHealth(health: Int?): BatteryHealth = when (health) {
        1 -> BatteryHealth.UNKNOWN
        2 -> BatteryHealth.GOOD
        3 -> BatteryHealth.OVERHEAT
        4 -> BatteryHealth.DEAD
        5 -> BatteryHealth.OVER_VOLTAGE
        6 -> BatteryHealth.FAILURE
        7 -> BatteryHealth.COLD
        else -> BatteryHealth.UNKNOWN
    }

    /**
     * Commands run directly in the device shell (Shizuku), where the host-side
     * `adb` binary is not available. Strip common `adb` invocations so that
     * e.g. `adb shell pm grant ...` is executed as `pm grant ...`.
     */
    private fun normalizeCommand(command: String): String {
        val tokens = command.trim().split(SPACE_REGEX)
        if (tokens.isEmpty()) return command.trim()

        var i = 0

        if (tokens[i].equals("adb", ignoreCase = true)) i++

        while (i < tokens.size && tokens[i].let { it == "-s" || it == "-e" || it == "-d" }) {
            if (tokens[i] == "-d") {
                i++
            } else {
                i += 2
            }
        }

        if (i < tokens.size && tokens[i].equals("shell", ignoreCase = true)) i++

        val rest = tokens.drop(i).joinToString(" ").trim()
        return if (rest.isEmpty()) command.trim() else rest
    }

    private fun startShizukuProcess(command: String): Process {
        return NEW_PROCESS_METHOD.invoke(null, arrayOf("sh", "-c", normalizeCommand(command)), null, null) as Process
    }

    private companion object {
        const val RECORD_TMP_DIR = "/data/local/tmp"

        /** Base64 chunks keep every shell round trip inside the binder limit. */
        const val CHUNK_BYTES = 128 * 1024
        const val MAX_TRANSFER_BYTES = 32L * 1024 * 1024
        val SPACE_REGEX = Regex("\\s+")
        val NEW_PROCESS_METHOD: java.lang.reflect.Method by lazy {
            Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            ).apply { isAccessible = true }
        }
    }

    private suspend fun getBatteryLevel(): Int {
        val output = executeCommand("dumpsys battery")
        return output.lines()
            .find { it.contains("level:") }
            ?.substringAfter("level:")
            ?.trim()
            ?.toIntOrNull() ?: -1
    }

    private fun parseLsOutput(output: String, parentPath: String): List<FileEntry> {
        val entries = mutableListOf<FileEntry>()
        for (line in output.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("total")) continue
            val fields = trimmed.split(SPACE_REGEX)
            // `ls -l` prints: perms, links, owner, group, size, date, time, name.
            // Character and block devices replace the size with "major, minor", which
            // shifts the date by one column.
            if (fields.size < 8) continue
            val perms = fields[0]
            val isDir = perms.startsWith("d")
            val isLink = perms.startsWith("l")
            if (perms.startsWith(".")) continue
            val deviceFile = fields[4].endsWith(",")
            val dateIndex = if (deviceFile) 6 else 5
            if (fields.size < dateIndex + 3) continue
            val size = if (deviceFile) 0L else fields[4].toLongOrNull() ?: 0L
            val modified = "${fields[dateIndex]} ${fields[dateIndex + 1]}"
            // `ls -l` prints symlinks as "name -> target"; keep just the name so the
            // entry stays inside the current directory when it is opened.
            val rawName = fields.drop(dateIndex + 2).joinToString(" ").substringBefore(" -> ")
            val name = rawName.substringAfterLast('/').ifEmpty { rawName }
            if (name == "." || name == ".." || name.isEmpty()) continue
            val parent = parentPath.trimEnd('/')
            entries.add(
                FileEntry(
                    name = name,
                    path = if (parent.isEmpty()) "/$name" else "$parent/$name",
                    isDirectory = isDir || isLink,
                    size = size,
                    modified = modified
                )
            )
        }
        return entries.sortedWith(
            compareByDescending<FileEntry> { it.isDirectory }.thenBy { it.name.lowercase() }
        )
    }

    override suspend fun isNfcEnabled(): Boolean {
        val out = executeCommand("""dumpsys nfc | grep -oE "mState=[a-z]+|mNfcState=[a-z]+|radio_state=[a-z]+" | head -1""").trim()
        return out.contains("on", ignoreCase = true)
    }

    override suspend fun setNfcEnabled(enabled: Boolean): String =
        executeCommand(if (enabled) "svc nfc enable" else "svc nfc disable").ifBlank { "ok" }

    override suspend fun isMobileDataEnabled(): Boolean =
        executeCommand("settings get global mobile_data").trim() == "1"

    override suspend fun setMobileDataEnabled(enabled: Boolean): String {
        val svc = executeCommand(if (enabled) "svc data enable" else "svc data disable").ifBlank { "ok" }
        val settings = executeCommand("settings put global mobile_data ${if (enabled) 1 else 0}").ifBlank { "ok" }
        return if (svc.startsWith("Error") || svc.startsWith("Exception")) svc else settings
    }

    override suspend fun getNightMode(): Int {
        val out = executeCommand("settings get secure ui_night_mode").trim()
        return out.toIntOrNull() ?: 0
    }

    override suspend fun setNightMode(mode: Int): String {
        val word = when (mode) {
            1 -> "no"
            2 -> "yes"
            else -> "auto"
        }
        val cmd = executeCommand("cmd uimode night $word")
        if (cmd.startsWith("Error") || cmd.startsWith("Exception")) {
            executeCommand("settings put secure ui_night_mode $mode")
        }
        return cmd.ifBlank { "ok" }
    }

    override suspend fun setScreenBrightness(percent: Int): String {
        val clamped = percent.coerceIn(1, 100)
        val value = Math.round(255.0 * clamped / 100.0)
        executeCommand("settings put system screen_brightness_mode 0")
        return executeCommand("settings put system screen_brightness $value").ifBlank { "ok" }
    }

    override suspend fun setBatteryLevel(level: Int): String {
        val clamped = level.coerceIn(0, 100)
        return executeCommand("cmd battery set-level $clamped").ifBlank { "ok" }
    }

    override suspend fun resetBattery(): String =
        executeCommand("cmd battery reset").ifBlank { "ok" }

    override suspend fun getDisplayDensity(): Int {
        val out = executeCommand("wm density").lines()
        val override = out.firstOrNull { it.startsWith("Override density") }?.substringAfter(":")
        val physical = out.firstOrNull { it.startsWith("Physical density") }?.substringAfter(":")
        return (override ?: physical)?.trim()?.toIntOrNull() ?: 0
    }

    override suspend fun getDisplaySize(): String? {
        val out = executeCommand("wm size").lines()
        val line = out.firstOrNull { it.contains("size") } ?: return null
        return Regex("(\\d+)x(\\d+)").find(line)?.value
    }

    override suspend fun setDisplayDensity(density: Int): String =
        executeCommand("wm density ${density.coerceIn(100, 640)}").ifBlank { "ok" }

    override suspend fun setDisplaySize(width: Int, height: Int): String =
        executeCommand("wm size ${width.coerceAtLeast(1)}x${height.coerceAtLeast(1)}").ifBlank { "ok" }

    override suspend fun resetDisplay(): String {
        val size = executeCommand("wm size reset").ifBlank { "ok" }
        val density = executeCommand("wm density reset").ifBlank { "ok" }
        return listOf(size, density).joinToString("\n")
    }

    override suspend fun getAppOps(packageName: String): String {
        val out = executeCommand("appops get $packageName")
        return if (out.startsWith("Error") || out.startsWith("Exception")) "" else out
    }

    override suspend fun setAppOp(packageName: String, opName: String, mode: String): String {
        val allowedMode = if (mode in listOf("allow", "deny", "ignore", "default")) mode else "allow"
        return executeCommand("appops set $packageName $opName $allowedMode").ifBlank { "ok" }
    }

    override suspend fun resetAppOps(packageName: String): String =
        executeCommand("appops reset $packageName").ifBlank { "ok" }
}
