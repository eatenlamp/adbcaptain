/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.data.local

import android.content.Context
import android.util.Base64
import adb.captain.domain.model.ActionLogEntry
import adb.captain.domain.model.ActionLogFilter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the last [MAX_ENTRIES] changes on disk so the log survives a restart.
 * The format is one `timestamp|success|base64(command)` line per entry: plain
 * text commands can contain `|` and newlines, base64 sidesteps both.
 */
@Singleton
class ActionLogStore @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val file = File(context.filesDir, "action_log.txt")
    private val lock = Any()
    private val ids = AtomicLong(System.currentTimeMillis() * 1000L)

    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<ActionLogEntry>> = _entries.asStateFlow()

    fun record(command: String, success: Boolean) {
        val clean = ActionLogFilter.sanitize(command)
        if (clean.isEmpty()) return
        val entry = ActionLogEntry(
            id = ids.incrementAndGet(),
            command = clean,
            timestamp = System.currentTimeMillis(),
            success = success
        )
        synchronized(lock) {
            val updated = (_entries.value + entry).takeLast(MAX_ENTRIES)
            _entries.value = updated
            persist(updated)
        }
    }

    fun clear() {
        synchronized(lock) {
            _entries.value = emptyList()
            runCatching { file.delete() }
        }
    }

    /** Plain text for the clipboard and the export file. */
    fun exportText(): String {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return buildString {
            appendLine("# ADB Captain action log")
            appendLine("# " + format.format(Date()))
            _entries.value.forEach { entry ->
                append(format.format(Date(entry.timestamp)))
                append(if (entry.success) "  ok    " else "  failed ")
                appendLine(entry.adbLine)
            }
        }
    }

    private fun load(): List<ActionLogEntry> = runCatching {
        if (!file.exists()) return@runCatching emptyList()
        file.readLines()
            .mapNotNull { line ->
                val parts = line.split('|', limit = 3)
                if (parts.size != 3) return@mapNotNull null
                val timestamp = parts[0].toLongOrNull() ?: return@mapNotNull null
                val success = parts[1] == "1"
                val command = String(Base64.decode(parts[2], Base64.NO_WRAP))
                ActionLogEntry(
                    id = ids.incrementAndGet(),
                    command = command,
                    timestamp = timestamp,
                    success = success
                )
            }
            .takeLast(MAX_ENTRIES)
    }.getOrDefault(emptyList())

    private fun persist(entries: List<ActionLogEntry>) {
        runCatching {
            file.writeText(
                entries.joinToString("\n") { entry ->
                    val encoded = Base64.encodeToString(entry.command.toByteArray(), Base64.NO_WRAP)
                    "${entry.timestamp}|${if (entry.success) 1 else 0}|$encoded"
                }
            )
        }
    }

    private companion object {
        const val MAX_ENTRIES = 200
    }
}
