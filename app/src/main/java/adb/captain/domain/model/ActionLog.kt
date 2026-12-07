/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.domain.model

/**
 * One change made through the app, kept as the command that would do the same
 * thing over `adb shell`.
 */
data class ActionLogEntry(
    val id: Long,
    val command: String,
    val timestamp: Long,
    val success: Boolean
) {
    /** The line shown to the user and copied to the clipboard. */
    val adbLine: String get() = "adb shell $command"
}

/**
 * Decides which shell calls are worth showing in the action log. Reads
 * (`getprop`, `dumpsys`, `logcat -d`, `ls`, `pm list`, ...) are skipped: the log
 * is about changes, not about every poll the screens make.
 */
object ActionLogFilter {

    private val readOnly = listOf(
        "getprop", "dumpsys", "logcat -d", "logcat -b", "ps ", "ps -", "cat ", "ls ",
        "stat ", "head -c", "tail -c", "df ", "pidof", "pgrep", "echo ", "printf ",
        "pm list", "pm path", "pm dump", "settings get", "which ", "test ", "[ -e",
        "uname", "date", "base64", "grep ", "sed ", "awk ", "wm size", "wm density",
        "cmd wifi status", "dumpsys"
    )

    private val actions = listOf(
        "am ", "pm ", "settings put", "settings delete", "svc ", "cmd ", "input ",
        "mkdir", "rm ", "rmdir", "mv ", "cp ", "touch ", "ln ", "chmod", "chown",
        "reboot", "media ", "wm ", "logcat -c", "pkill", "kill ", "screencap",
        "screenrecord", "nohup", "monkey", "sh -c", "content ", "appops"
    )

    fun isUserAction(command: String): Boolean {
        val line = command.trim()
        if (line.isEmpty()) return false
        if (readOnly.any { line.startsWith(it) }) return false
        return actions.any { line.startsWith(it) }
    }

    /** Hides typed text: it can be a password and has no place in a shared log. */
    fun sanitize(command: String): String {
        val line = command.trim()
        return if (line.startsWith("input text")) "input text <hidden>" else line
    }
}
