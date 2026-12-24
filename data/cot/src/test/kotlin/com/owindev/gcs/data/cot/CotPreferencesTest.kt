package com.owindev.gcs.data.cot

import android.content.SharedPreferences
import com.owindev.gcs.core.domain.cot.CotCallsign
import com.owindev.gcs.core.domain.cot.CotDestination
import com.owindev.gcs.core.domain.cot.CotSettings
import com.owindev.gcs.core.testing.verifyOnce
import io.mockk.Runs as runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.amshove.kluent.shouldNotBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** The preferences keep what is written in a map; a new [CotPreferences] on them is a restart. */
@Tag("REQ-071")
class CotPreferencesTest {

    private val stored = mutableMapOf<String, Any?>()
    private val file: SharedPreferences = mockk()
    private val editor: SharedPreferences.Editor = mockk()

    private lateinit var preferences: CotPreferences

    @BeforeEach
    fun setUp() {
        every { file.getString(any(), any()) } answers { stored[firstArg()] as String? ?: secondArg() }
        every { file.getBoolean(any(), any()) } answers { stored[firstArg()] as Boolean? ?: secondArg() }
        every { file.getInt(any(), any()) } answers { stored[firstArg()] as Int? ?: secondArg() }
        every { file.edit() } returns editor
        every { editor.putString(any(), any()) } answers { editor.also { stored[firstArg()] = secondArg() } }
        every { editor.putBoolean(any(), any()) } answers { editor.also { stored[firstArg()] = secondArg() } }
        every { editor.putInt(any(), any()) } answers { editor.also { stored[firstArg()] = secondArg() } }
        every { editor.apply() } just runs
        every { editor.commit() } returns true
        preferences = CotPreferences(file, Dispatchers.Unconfined)
    }

    @Test
    fun `GIVEN a fresh install WHEN reading the settings THEN the output is off with no destination`() {
        val result = preferences.settings.value

        result shouldBeEqualTo CotSettings(enabled = false, destination = null, callsign = CotCallsign.DEFAULT)
    }

    @Test
    fun `GIVEN saved settings WHEN the app restarts THEN they are the same`() = runTest {
        preferences.save(ON)

        val result = CotPreferences(file, Dispatchers.Unconfined).settings.value

        result shouldBeEqualTo ON
    }

    @Test
    fun `GIVEN new settings WHEN saving them THEN they are published`() = runTest {
        preferences.save(ON)

        val result = preferences.settings.value

        result shouldBeEqualTo ON
    }

    @Test
    fun `GIVEN a stored multicast address WHEN the app restarts THEN there is nowhere to send`() = runTest {
        preferences.save(ON)
        stored["address"] = "239.2.3.1"

        val result = CotPreferences(file, Dispatchers.Unconfined).settings.value.activeDestination

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a disk that refuses the write WHEN turning the output off THEN is off now and not kept`() = runTest {
        preferences.save(ON)
        every { editor.commit() } returns false

        val result = preferences.save(ON.copy(enabled = false))

        result shouldBeEqualTo false
        preferences.settings.value.enabled shouldBeEqualTo false
    }

    @Test
    fun `GIVEN new settings WHEN saving them THEN they are on the disk before it returns`() = runTest {
        val result = preferences.save(ON)

        result shouldBeEqualTo true
        verifyOnce {
            editor.commit()
        }
    }

    @Tag("REQ-069")
    @Test
    fun `GIVEN an installation WHEN the app restarts THEN keeps its UUID`() {
        val first = preferences.installation

        val result = CotPreferences(file, Dispatchers.Unconfined).installation

        result shouldBeEqualTo first
    }

    @Tag("REQ-069")
    @Test
    fun `GIVEN a stored UUID that is not one WHEN the app restarts THEN makes another`() {
        val first = preferences.installation
        stored["installation"] = "not a UUID"

        val result = CotPreferences(file, Dispatchers.Unconfined).installation

        result shouldNotBeEqualTo first
    }

    private companion object {
        val ON = CotSettings(
            enabled = true,
            destination = CotDestination.of("192.168.1.20", 6969),
            callsign = checkNotNull(CotCallsign.of("HALCON")),
        )
    }
}
