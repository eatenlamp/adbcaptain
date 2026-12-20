/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.domain.model

import java.util.Calendar
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewYearSeasonTest {

    private fun date(year: Int, month: Int, day: Int): Calendar =
        Calendar.getInstance().apply {
            clear()
            set(year, month, day, 12, 0)
        }

    @Test
    fun activeFromDecemberFirstThroughJanuaryFourteenth() {
        assertTrue(NewYearSeason.isActive(date(2026, Calendar.DECEMBER, 1)))
        assertTrue(NewYearSeason.isActive(date(2026, Calendar.DECEMBER, 31)))
        assertTrue(NewYearSeason.isActive(date(2027, Calendar.JANUARY, 1)))
        assertTrue(NewYearSeason.isActive(date(2027, Calendar.JANUARY, 14)))
    }

    @Test
    fun offOutsideTheHolidaySeason() {
        assertFalse(NewYearSeason.isActive(date(2026, Calendar.NOVEMBER, 30)))
        assertFalse(NewYearSeason.isActive(date(2027, Calendar.JANUARY, 15)))
        assertFalse(NewYearSeason.isActive(date(2027, Calendar.FEBRUARY, 1)))
        assertFalse(NewYearSeason.isActive(date(2027, Calendar.JULY, 15)))
    }
}
