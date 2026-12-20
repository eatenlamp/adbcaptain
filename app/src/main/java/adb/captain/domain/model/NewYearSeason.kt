/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.domain.model

import java.util.Calendar

/**
 * When the festive decoration turns itself on: December and the first two
 * weeks of January (through Old New Year).
 */
object NewYearSeason {

    fun isActive(now: Calendar = Calendar.getInstance()): Boolean {
        val month = now.get(Calendar.MONTH)
        return month == Calendar.DECEMBER ||
            (month == Calendar.JANUARY && now.get(Calendar.DAY_OF_MONTH) <= 14)
    }
}
