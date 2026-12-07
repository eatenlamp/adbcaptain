/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.domain.model

/** Personal data the bug pack removes before the ZIP leaves the phone. */
enum class RedactionKind {
    SERIAL,
    IMEI,
    SSID,
    ACCOUNT,
    HOME_PATH,
    MAC
}

/** What one [adb.captain.domain.usecase.Redactor] pass found and replaced. */
data class RedactedText(
    val text: String,
    val counts: Map<RedactionKind, Int>
) {
    val total: Int get() = counts.values.sum()
}

/** A whole bug pack after redaction, with per-file counts for the preview. */
data class RedactedEntries(
    val entries: Map<String, String>,
    val counts: Map<RedactionKind, Int>,
    val perFile: Map<String, Map<RedactionKind, Int>>
) {
    val total: Int get() = counts.values.sum()
}
