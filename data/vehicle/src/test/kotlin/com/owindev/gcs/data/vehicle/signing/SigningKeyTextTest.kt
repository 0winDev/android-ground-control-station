package com.owindev.gcs.data.vehicle.signing

import java.security.SecureRandom
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldMatch
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-065")
class SigningKeyTextTest {

    private lateinit var keyText: SigningKeyText

    @BeforeEach
    fun setUp() {
        keyText = SigningKeyText
    }

    @Test
    fun `GIVEN random numbers that go through the alphabet WHEN making a text THEN each gives its own character`() {
        val counting = object : SecureRandom() {
            private var next = 0

            override fun nextInt(bound: Int): Int = next++ % bound
        }

        val result = keyText.random(counting)

        result shouldBeEqualTo TEXT
    }

    @Test
    fun `GIVEN a secure source WHEN making a text THEN it is 13 groups of 4 with no 0, 1, 8 or 9`() {
        val random = SecureRandom()

        val result = keyText.random(random)

        result shouldMatch "[A-Z2-7]{4}(-[A-Z2-7]{4}){12}"
    }

    @Test
    fun `GIVEN a secure source WHEN making many texts THEN none repeats`() {
        val random = SecureRandom()

        val result = List(MANY) { keyText.random(random) }

        result.distinct().size shouldBeEqualTo MANY
    }

    @Test
    fun `GIVEN a text WHEN taking its key THEN it is the SHA-256 of all of it, hyphens included`() {
        val text = TEXT

        val result = keyText.keyOf(text)

        result.joinToString("") { "%02x".format(it) } shouldBeEqualTo TEXT_SHA_256
    }

    private companion object {
        const val MANY = 1_000
        const val TEXT = "ABCD-EFGH-IJKL-MNOP-QRST-UVWX-YZ23-4567-ABCD-EFGH-IJKL-MNOP-QRST"

        // Python's hashlib.sha256 of TEXT.
        const val TEXT_SHA_256 = "1b0dc610eca2cbd1eb41409b62fab9dd34d7e1603ac51cf7898243e5d626cdeb"
    }
}
