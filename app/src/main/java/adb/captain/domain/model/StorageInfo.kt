/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.domain.model

/**
 * Storage figures reported by `dumpsys diskstats`: live free space plus the
 * app and cache totals Android refreshes about once a day while charging.
 */
data class StorageInfo(
    val totalBytes: Long = 0L,
    val freeBytes: Long = 0L,
    val appBytes: Long = 0L,
    val appDataBytes: Long = 0L,
    val cacheBytes: Long = 0L
) {
    /** Installed code plus app data; [cacheBytes] is already part of the data figure. */
    val appsBytes: Long get() = appBytes + appDataBytes

    /** False until the daily stats file has been filled at least once. */
    val hasAppStats: Boolean get() = appBytes > 0L || appDataBytes > 0L || cacheBytes > 0L
}

/** Parses the text form of `dumpsys diskstats`. */
object StorageInfoParser {

    private val dataFree = Regex("""Data-Free:\s*(\d+)K\s*/\s*(\d+)K""")

    fun parse(output: String): StorageInfo? {
        val match = dataFree.find(output) ?: return null
        val freeKb = match.groupValues[1].toLongOrNull() ?: return null
        val totalKb = match.groupValues[2].toLongOrNull() ?: return null

        fun field(name: String): Long =
            output.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith(name) }
                ?.substringAfter(':')
                ?.trim()
                ?.toLongOrNull()
                ?: 0L

        return StorageInfo(
            totalBytes = totalKb * 1024,
            freeBytes = freeKb * 1024,
            appBytes = field("App Size:"),
            appDataBytes = field("App Data Size:"),
            cacheBytes = field("App Cache Size:")
        )
    }
}
