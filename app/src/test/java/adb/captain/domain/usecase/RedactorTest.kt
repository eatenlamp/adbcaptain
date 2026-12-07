/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.domain.usecase

import adb.captain.domain.model.RedactionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorTest {

    @Test
    fun removesSerialImeiAndSsid() {
        val input = """
            [ro.serialno]: [R58M123ABC]
            Serial: R58M123ABC
            mDeviceId=356938035643809
            SSID: "Home Wi-Fi", BSSID: aa:bb:cc:dd:ee:ff
        """.trimIndent()

        val result = Redactor.redact(input)

        assertFalse(result.text.contains("R58M123ABC"))
        assertFalse(result.text.contains("356938035643809"))
        assertFalse(result.text.contains("Home Wi-Fi"))
        assertFalse(result.text.contains("aa:bb:cc:dd:ee:ff"))
        assertTrue(result.text.contains("<serial>"))
        assertTrue(result.text.contains("<imei>"))
        assertTrue(result.text.contains("<ssid>"))
        assertTrue(result.text.contains("<mac>"))
        assertEquals(2, result.counts[RedactionKind.SERIAL])
        assertEquals(1, result.counts[RedactionKind.IMEI])
        assertEquals(1, result.counts[RedactionKind.SSID])
        assertEquals(1, result.counts[RedactionKind.MAC])
    }

    @Test
    fun removesAccountsAndEmail() {
        val input = "Account {name=person@example.com, type=com.google}\n" +
            "user=person@example.com"

        val result = Redactor.redact(input)

        assertFalse(result.text.contains("person@example.com"))
        assertTrue(result.text.contains("<account>"))
        assertTrue(result.text.contains("<email>"))
        assertEquals(2, result.counts[RedactionKind.ACCOUNT])
    }

    @Test
    fun hidesOnlyTheBaseOfHomePaths() {
        val result = Redactor.redact("/storage/emulated/0/DCIM/crash.txt and /data/user/0/adb.captain/files")

        assertEquals("<home>/DCIM/crash.txt and <data>/adb.captain/files", result.text)
        assertEquals(2, result.counts[RedactionKind.HOME_PATH])
    }

    @Test
    fun keepsTextWithoutPersonalDataUntouched() {
        val input = "ro.product.model=POCO F6\nversionName=1.9"

        val result = Redactor.redact(input)

        assertEquals(input, result.text)
        assertTrue(result.counts.isEmpty())
    }
}
