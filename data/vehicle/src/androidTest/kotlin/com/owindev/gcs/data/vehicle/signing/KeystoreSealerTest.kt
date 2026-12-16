package com.owindev.gcs.data.vehicle.signing

import androidx.test.platform.app.InstrumentationRegistry
import com.owindev.gcs.core.domain.signing.MakeKeyResult
import com.owindev.gcs.data.vehicle.file.syncFolder
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.amshove.kluent.invoking
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldNotBeEqualTo
import org.amshove.kluent.shouldThrow
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * [KeystoreSealer] on the device's own Keystore (REQ-065). Names use underscores: DEX before API 30 (minSdk 26) refuses
 * spaces in method names.
 */
class KeystoreSealerTest {

    private val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, SIGNING_FOLDER)

    private lateinit var sealer: KeystoreSealer

    @Before
    fun setUp() {
        directory.deleteRecursively()
        sealer = KeystoreSealer(ALIAS)
        sealer.delete()
    }

    @After
    fun tearDown() {
        sealer.delete()
        directory.deleteRecursively()
    }

    @Test
    fun `GIVEN_sealed_bytes_WHEN_opening_them_after_a_restart_THEN_they_are_the_same`() {
        val sealed = sealer.seal(PLAIN)

        val result = KeystoreSealer(ALIAS).open(sealed)

        result.toList() shouldBeEqualTo PLAIN.toList()
    }

    @Test
    fun `GIVEN_the_same_bytes_WHEN_sealing_them_twice_THEN_nothing_repeats`() {
        val first = sealer.seal(PLAIN)

        val result = sealer.seal(PLAIN)

        result.take(IV_LENGTH) shouldNotBeEqualTo first.take(IV_LENGTH)
        result.drop(IV_LENGTH) shouldNotBeEqualTo first.drop(IV_LENGTH)
    }

    @Test
    fun `GIVEN_a_sealing_key_WHEN_asking_the_Keystore_for_its_bytes_THEN_it_gives_none`() {
        sealer.seal(PLAIN)

        val result = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ALIAS, null)

        (result != null && result.encoded == null) shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_sealed_bytes_changed_or_cut_WHEN_opening_them_THEN_they_are_refused`() {
        val sealed = sealer.seal(PLAIN)
        val broken = listOf(0, IV_LENGTH, sealed.size - 1).map { index ->
            sealed.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
        } + listOf(0, IV_LENGTH, IV_LENGTH + 1, sealed.size - 1).map { sealed.copyOf(it) }

        val result = broken.count { runCatching { sealer.open(it) }.exceptionOrNull() is GeneralSecurityException }

        result shouldBeEqualTo broken.size
    }

    @Test
    fun `GIVEN_sealed_bytes_WHEN_the_sealing_key_is_replaced_THEN_they_cannot_be_opened`() {
        val sealed = sealer.seal(PLAIN)
        sealer.delete()
        sealer.seal(PLAIN)

        val result = invoking { sealer.open(sealed) }

        result shouldThrow GeneralSecurityException::class
    }

    @Test
    fun `GIVEN_a_sealing_key_WHEN_deleting_it_twice_THEN_it_is_gone_and_nothing_fails`() {
        sealer.seal(PLAIN)
        sealer.delete()
        sealer.delete()

        val result = sealer.exists()

        result shouldBeEqualTo false
    }

    @Test
    fun `GIVEN_keys_stored_WHEN_reading_the_file_after_a_restart_THEN_they_are_the_same`() {
        SigningKeyFile(directory, sealer).write(LinkKeys(ActiveKey.Lost, waiting = KEY))

        val result = SigningKeyFile(directory, KeystoreSealer(ALIAS)).read()

        result.active shouldBeEqualTo ActiveKey.Lost
        result.waiting?.toList() shouldBeEqualTo KEY.toList()
    }

    @Test
    fun `GIVEN_keys_stored_WHEN_the_Keystore_loses_the_sealing_key_THEN_reading_them_fails`() {
        val keyFile = SigningKeyFile(directory, sealer)
        keyFile.write(LinkKeys(ActiveKey.Held(KEY)))
        sealer.delete()

        val result = invoking { keyFile.read() }

        result shouldThrow GeneralSecurityException::class
    }

    @Test
    fun `GIVEN_a_key_made_and_active_WHEN_the_app_restarts_THEN_it_is_the_key_of_the_text_shown`() = runBlocking<Unit> {
        val repository = repository()
        val text = (repository.make() as MakeKeyResult.Made).text
        repository.activate(SigningKeyText.keyOf(text))

        val result = repository().keys.first { it.active != ActiveKey.Loading }.active

        (result as ActiveKey.Held).key.toList() shouldBeEqualTo SigningKeyText.keyOf(text).toList()
    }

    @Test
    fun `GIVEN_the_keys_folder_WHEN_putting_its_names_on_the_disk_THEN_the_device_can`() {
        directory.mkdirs()

        val result = directory.syncFolder()

        result shouldBeEqualTo true
    }

    private fun repository() = DefaultSigningKeyRepository(
        file = SigningKeyFile(directory, KeystoreSealer(ALIAS)),
        random = SecureRandom(),
        ioDispatcher = Dispatchers.IO,
        scope = CoroutineScope(Dispatchers.Default),
    )

    private companion object {
        const val ALIAS = "keystore-sealer-test"
        const val IV_LENGTH = 12
        val PLAIN = ByteArray(66) { it.toByte() }
        val KEY = ByteArray(32) { (it + 1).toByte() }
    }
}
