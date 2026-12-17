/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageInfoTest {

    private val dump = """
        Latency: 1ms [512B Data Write]
        Data-Free: 52428800K / 244277248K total = 21% free
        Cache-Free: 300000K / 400000K total = 75% free
        System-Free: 800000K / 1000000K total = 80% free
        Metadata-Free: 10000K / 12000K total = 83% free
        File-based Encryption: true
        App Size: 123456789
        App Data Size: 2345678901
        App Cache Size: 345678901
        Photos Size: 1000
        Videos Size: 2000
        Package Names: ["android"]
        App Sizes: [123456789]
        App Data Sizes: [2345678901]
        Cache Sizes: [345678901]
    """.trimIndent()

    @Test
    fun parsesFreeSpaceAndAppTotals() {
        val info = StorageInfoParser.parse(dump)!!
        assertEquals(52428800L * 1024, info.freeBytes)
        assertEquals(244277248L * 1024, info.totalBytes)
        assertEquals(123456789L, info.appBytes)
        assertEquals(2345678901L, info.appDataBytes)
        assertEquals(345678901L, info.cacheBytes)
        assertEquals(123456789L + 2345678901L, info.appsBytes)
        assertTrue(info.hasAppStats)
    }

    @Test
    fun keepsFreeSpaceWhenStatsFileIsEmpty() {
        val info = StorageInfoParser.parse("Data-Free: 100K / 200K total = 50% free")!!
        assertEquals(100L * 1024, info.freeBytes)
        assertEquals(200L * 1024, info.totalBytes)
        assertEquals(0L, info.appsBytes)
        assertFalse(info.hasAppStats)
    }

    @Test
    fun rejectsOutputWithoutDataLine() {
        assertNull(StorageInfoParser.parse("Error: permission denied"))
        assertNull(StorageInfoParser.parse(""))
    }
}
