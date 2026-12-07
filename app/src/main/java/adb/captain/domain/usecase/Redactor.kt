/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.domain.usecase

import adb.captain.domain.model.RedactedEntries
import adb.captain.domain.model.RedactedText
import adb.captain.domain.model.RedactionKind

/**
 * Replaces device identifiers and personal data in a bug report with readable
 * placeholders. The shape of the output is kept: a path still shows its
 * folders, only the device-specific base is hidden, which keeps reports useful.
 */
object Redactor {

    private class Rule(
        val kind: RedactionKind,
        val regex: Regex,
        val replacement: (MatchResult) -> String
    )

    private val rules = listOf(
        Rule(
            RedactionKind.ACCOUNT,
            Regex("""(?i)Account\s*\{name=([^,}]*),?\s*type=([^}]*)\}""")
        ) { "Account {name=<account>, type=<account_type>}" },
        Rule(
            RedactionKind.ACCOUNT,
            Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
        ) { "<email>" },
        Rule(
            RedactionKind.SERIAL,
            Regex("""(?i)\[?((?:ro\.(?:boot\.)?serialno|serial_?no|serial(?:_number)?|android_id))\s*\]?\s*[=:]\s*\[?\s*"?([A-Za-z0-9._:-]{4,})"?\]?""")
        ) { match -> "${match.groupValues[1]}=<serial>" },
        Rule(
            RedactionKind.IMEI,
            Regex("""(?i)(imei|meid|device_?id|iccid|subscriber_?id)\s*[=:]\s*"?([0-9A-Fa-f]{6,})"?""")
        ) { match -> "${match.groupValues[1]}=<imei>" },
        Rule(
            RedactionKind.SSID,
            Regex("""(?i)\b(ssid|wifi_ssid)\b\s*[=:]\s*(?:"([^"\n]*)"|([^,;\n]*))""")
        ) { "ssid=<ssid>" },
        Rule(
            RedactionKind.HOME_PATH,
            Regex("""/storage/emulated/\d+|/storage/self/primary|/sdcard|/data/media/\d+""")
        ) { "<home>" },
        Rule(
            RedactionKind.HOME_PATH,
            Regex("""/data/(?:user|data)/\d+|/data/data""")
        ) { "<data>" },
        Rule(
            RedactionKind.MAC,
            Regex("""\b(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}\b""")
        ) { "<mac>" }
    )

    fun redact(text: String): RedactedText {
        var current = text
        val counts = LinkedHashMap<RedactionKind, Int>()
        rules.forEach { rule ->
            var found = 0
            current = rule.regex.replace(current) { match ->
                found++
                rule.replacement(match)
            }
            if (found > 0) counts[rule.kind] = (counts[rule.kind] ?: 0) + found
        }
        return RedactedText(current, counts)
    }

    fun redact(entries: Map<String, String>): RedactedEntries {
        val out = LinkedHashMap<String, String>()
        val totals = LinkedHashMap<RedactionKind, Int>()
        val perFile = LinkedHashMap<String, Map<RedactionKind, Int>>()
        entries.forEach { (name, content) ->
            val result = redact(content)
            out[name] = result.text
            if (result.counts.isNotEmpty()) {
                perFile[name] = result.counts
                result.counts.forEach { (kind, count) ->
                    totals[kind] = (totals[kind] ?: 0) + count
                }
            }
        }
        return RedactedEntries(out, totals, perFile)
    }
}
