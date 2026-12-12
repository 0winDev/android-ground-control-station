package com.owindev.gcs.feature.mission

/**
 * The number an operator typed, with a comma or a point before its decimals whatever the device's language, or `null`
 * if it is anything else or has more than [maxDecimals]. No sign and no thousands separator; without decimals, no
 * separator at all, so "1.000" is never read as 1. ASCII digits only: on Android `\d` takes other scripts' too.
 */
internal fun numberOf(text: String, maxDecimals: Int): Double? {
    val decimals = if (maxDecimals > 0) "([.,][0-9]{0,$maxDecimals})?" else ""
    return text.trim()
        .takeIf(Regex("[0-9]+$decimals")::matches)
        ?.replace(',', '.')
        ?.toDoubleOrNull()
}
