package com.owindev.gcs.feature.mission

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.util.Locale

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

/** [value] without trailing zeros, at most [decimals], with [locale]'s comma or point: what [numberOf] reads back. */
internal fun textOf(value: Double, decimals: Int, locale: Locale): String {
    val separator = if (DecimalFormatSymbols.getInstance(locale).decimalSeparator == ',') ',' else '.'
    val rounded = BigDecimal.valueOf(value).setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros()
    return rounded.toPlainString().replace('.', separator)
}
