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
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionLogFilterTest {

    @Test
    fun skipsReads() {
        listOf(
            "getprop ro.serialno",
            "dumpsys battery",
            "dumpsys diskstats",
            "logcat -d -t 200",
            "pm list packages",
            "settings get global adb_enabled",
            "ls -la /sdcard/",
            "cat /proc/meminfo"
        ).forEach { assertFalse(it, ActionLogFilter.isUserAction(it)) }
    }

    @Test
    fun keepsChanges() {
        listOf(
            "pm uninstall --user 0 com.example.app",
            "pm disable-user com.example.app",
            "pm trim-caches 52428800000",
            "settings put global adb_enabled 1",
            "am force-stop com.example.app",
            "rm -rf \"/sdcard/Download/test\"",
            "input keyevent KEYCODE_WAKEUP"
        ).forEach { assertTrue(it, ActionLogFilter.isUserAction(it)) }
    }

    @Test
    fun hidesTypedText() {
        assertEquals(
            "input text <hidden>",
            ActionLogFilter.sanitize("input text \"my-password\"")
        )
        assertEquals("input keyevent 3", ActionLogFilter.sanitize("input keyevent 3"))
    }
}
