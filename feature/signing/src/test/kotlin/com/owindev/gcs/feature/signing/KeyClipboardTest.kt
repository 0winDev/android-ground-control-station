package com.owindev.gcs.feature.signing

import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

@Tag("REQ-065")
class KeyClipboardTest {

    @Test
    fun `GIVEN the app's label and the copy's time WHEN judged THEN the clipboard holds the copy`() {
        val result = holdsCopy(LABEL, COPIED_AT, COPIED_AT)

        result shouldBeEqualTo true
    }

    @ParameterizedTest
    @MethodSource("others")
    fun `GIVEN another label or another time WHEN judged THEN the clipboard holds something else`(
        label: CharSequence?,
        timestamp: Long,
    ) {
        val result = holdsCopy(label, timestamp, COPIED_AT)

        result shouldBeEqualTo false
    }

    private companion object {
        const val LABEL = "GCS signing key"
        const val COPIED_AT = 1_765_000_000_123L

        @JvmStatic
        fun others() = listOf(
            Arguments.of("host clipboard", COPIED_AT),
            Arguments.of(null, COPIED_AT),
            Arguments.of(LABEL, COPIED_AT + 3),
        )
    }
}
