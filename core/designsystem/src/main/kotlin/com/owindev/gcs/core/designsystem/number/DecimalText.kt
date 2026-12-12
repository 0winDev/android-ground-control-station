package com.owindev.gcs.core.designsystem.number

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * [value] without trailing zeros and with at most [maxDecimals], with [locale]'s comma or point and no thousands
 * separator, so the same value reads the same in a list, in a field and on the map.
 */
fun decimalText(value: Double, maxDecimals: Int, locale: Locale): String {
    val separator = if (DecimalFormatSymbols.getInstance(locale).decimalSeparator == ',') ',' else '.'
    val rounded = BigDecimal.valueOf(value).setScale(maxDecimals, RoundingMode.HALF_UP).stripTrailingZeros()
    return rounded.toPlainString().replace('.', separator)
}
