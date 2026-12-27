package com.owindev.gcs.core.domain.cot

/** The name the vehicle shows in a TAK client, empty for the default one; never printed, so no log can hold it. */
@JvmInline
value class CotCallsign private constructor(val text: String) {

    override fun toString(): String = "CotCallsign(hidden)"

    companion object {
        const val MAX_LENGTH = 32

        val DEFAULT = CotCallsign("")

        private const val NOT_A_CHARACTER = 0xFFFE

        /** [text] without the spaces around it, or `null` if it is too long or holds what XML 1.0 or a name cannot. */
        fun of(text: String): CotCallsign? =
            text.trim().takeIf { it.length <= MAX_LENGTH && it.codePoints().allMatch(::isAllowed) }?.let(::CotCallsign)

        // codePoints() gives half a surrogate pair as itself, and no text may hold one.
        private fun isAllowed(codePoint: Int): Boolean = !Character.isISOControl(codePoint) &&
            Character.getType(codePoint) != Character.SURROGATE.toInt() &&
            codePoint and NOT_A_CHARACTER != NOT_A_CHARACTER
    }
}
