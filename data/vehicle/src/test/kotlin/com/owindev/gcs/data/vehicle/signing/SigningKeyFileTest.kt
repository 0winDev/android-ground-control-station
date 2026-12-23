package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.data.vehicle.file.temporary
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import org.amshove.kluent.invoking
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldThrow
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

/** The file against a software AES-GCM that can fail; the real Keystore is in `KeystoreSealerTest`, on a device. */
@Tag("REQ-065")
class SigningKeyFileTest {

    @TempDir
    lateinit var temp: File

    private val directory get() = File(temp, SIGNING_FOLDER)

    private val stored get() = File(directory, SigningKeyFile.FILE_NAME)

    private val sealer = SoftwareSealer()

    private lateinit var keyFile: SigningKeyFile

    @BeforeEach
    fun setUp() {
        keyFile = SigningKeyFile(directory, sealer)
    }

    @Test
    fun `GIVEN nothing stored WHEN reading the keys THEN there is none`() {
        val result = keyFile.read()

        result.described() shouldBeEqualTo "None, null"
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("everyState")
    internal fun `GIVEN keys stored WHEN reading them after a restart THEN they are the same`(keys: Described) {
        keyFile.write(keys.keys)

        val result = SigningKeyFile(directory, sealer).read()

        result.described() shouldBeEqualTo keys.toString()
    }

    @Test
    fun `GIVEN each state stored WHEN measuring the file THEN its length does not tell them apart`() {
        val result = everyState().map {
            keyFile.write(it.keys)
            stored.length()
        }

        result.distinct().size shouldBeEqualTo 1
    }

    @Test
    fun `GIVEN two keys stored WHEN looking at what is on the disk THEN neither is there in clear`() {
        keyFile.write(LinkKeys(ActiveKey.Held(ACTIVE), waiting = WAITING))

        val result = directory.listFiles().orEmpty().map { it.readBytes().toHex() }

        result.filter { ACTIVE.toHex() in it || WAITING.toHex() in it } shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN a file with any one byte changed WHEN reading the keys THEN it is refused, never no key`() {
        keyFile.write(LinkKeys(ActiveKey.Held(ACTIVE)))
        val good = stored.readBytes()

        val result = good.indices.count { index ->
            stored.writeBytes(good.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() })
            runCatching { keyFile.read() }.exceptionOrNull() is GeneralSecurityException
        }

        result shouldBeEqualTo good.size
    }

    @Test
    fun `GIVEN a file cut at any length WHEN reading the keys THEN it is refused, never no key`() {
        keyFile.write(LinkKeys(ActiveKey.Held(ACTIVE)))
        val good = stored.readBytes()

        val result = good.indices.count { length ->
            stored.writeBytes(good.copyOf(length))
            runCatching { keyFile.read() }.exceptionOrNull() is GeneralSecurityException
        }

        result shouldBeEqualTo good.size
    }

    @Test
    fun `GIVEN a file whose sealing key is gone WHEN reading the keys THEN it is refused, never no key`() {
        keyFile.write(LinkKeys(ActiveKey.Held(ACTIVE)))
        sealer.delete()

        val result = invoking { keyFile.read() }

        result shouldThrow GeneralSecurityException::class
    }

    @Test
    fun `GIVEN a sealing key without its file WHEN reading the keys THEN the key is lost, never no key`() {
        keyFile.write(LinkKeys(ActiveKey.Held(ACTIVE)))
        stored.delete()

        val result = keyFile.read()

        result.described() shouldBeEqualTo "Lost, null"
    }

    @Test
    fun `GIVEN a Keystore that does not answer and no file WHEN reading the keys THEN it fails, never no key`() {
        sealer.failure = ProviderException()

        val result = invoking { keyFile.read() }

        result shouldThrow ProviderException::class
    }

    @ParameterizedTest
    @CsvSource("66, 0, 2", "66, 3, 0", "66, -1, 0", "65, 0, 0", "67, 0, 0", "0, 0, 0")
    fun `GIVEN sealed bytes of another format WHEN reading the keys THEN they are refused, never no key`(
        size: Int,
        active: Byte,
        waiting: Byte,
    ) {
        keyFile.write(LinkKeys(ActiveKey.None))
        stored.writeBytes(sealer.seal((byteArrayOf(active, waiting) + ByteArray(MOST_BYTES)).copyOf(size)))

        val result = invoking { keyFile.read() }

        result shouldThrow GeneralSecurityException::class
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 31, 33])
    fun `GIVEN a key that is not 32 bytes WHEN storing it THEN it is refused and nothing is written`(length: Int) {
        val keys = LinkKeys(ActiveKey.Held(ByteArray(length)))

        val result = invoking { keyFile.write(keys) }

        result shouldThrow IllegalStateException::class
        stored.exists() shouldBeEqualTo false
    }

    @Test
    fun `GIVEN a Keystore that does not answer and a file WHEN reading the keys THEN it fails, never no key`() {
        keyFile.write(LinkKeys(ActiveKey.Held(ACTIVE)))
        sealer.failure = ProviderException()

        val result = invoking { keyFile.read() }

        result shouldThrow ProviderException::class
    }

    @Test
    fun `GIVEN a disk that refuses the write WHEN replacing the keys THEN it fails and the old ones stay`() {
        keyFile.write(LinkKeys(ActiveKey.Held(ACTIVE)))
        stored.temporary.mkdir()

        val result = runCatching { keyFile.write(LinkKeys(ActiveKey.None)) }.exceptionOrNull()

        (result is IOException) shouldBeEqualTo true
        keyFile.read().described() shouldBeEqualTo LinkKeys(ActiveKey.Held(ACTIVE)).described()
    }

    @Test
    fun `GIVEN a Keystore that seals wrongly WHEN replacing the keys THEN it fails and the old ones stay`() {
        keyFile.write(LinkKeys(ActiveKey.Held(ACTIVE)))
        sealer.damaging = true

        val result = invoking { keyFile.write(LinkKeys(ActiveKey.None)) }

        result shouldThrow GeneralSecurityException::class
        keyFile.read().described() shouldBeEqualTo LinkKeys(ActiveKey.Held(ACTIVE)).described()
    }

    @Test
    fun `GIVEN keys stored WHEN deleting them THEN there is none, and no file nor sealing key left`() {
        keyFile.write(LinkKeys(ActiveKey.Held(ACTIVE), waiting = WAITING))
        stored.copyTo(stored.temporary)

        keyFile.delete()

        keyFile.read().described() shouldBeEqualTo "None, null"
        directory.list().orEmpty().size shouldBeEqualTo 0
        sealer.exists() shouldBeEqualTo false
    }

    @Test
    fun `GIVEN a Keystore that does not answer WHEN deleting the keys THEN it fails but the file is gone`() {
        keyFile.write(LinkKeys(ActiveKey.Held(ACTIVE)))
        sealer.failure = ProviderException()

        val result = runCatching { keyFile.delete() }.exceptionOrNull()

        (result is ProviderException) shouldBeEqualTo true
        stored.exists() shouldBeEqualTo false
    }

    @Test
    fun `GIVEN keys WHEN printing them THEN no key is there`() {
        val keys = LinkKeys(ActiveKey.Held(ACTIVE), waiting = WAITING)

        val result = "$keys ${keys.active} $keyFile"

        val secrets = listOf(ACTIVE, WAITING).flatMap {
            listOf(it.toHex(), it.joinToString(), Integer.toHexString(it.contentHashCode()))
        }
        secrets.filter { it in result } shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN an active key WHEN printing it THEN only a fixed text shows`() {
        val key = ActiveKey.Held(ACTIVE)

        val result = "$key"

        result shouldBeEqualTo "Held(hidden)"
    }

    /** Printed whole, since neither [LinkKeys] nor [ActiveKey.Held] shows its keys. */
    internal class Described(val keys: LinkKeys) {
        override fun toString(): String = keys.described()
    }

    private companion object {
        const val MOST_BYTES = 67
        val ACTIVE = ByteArray(32) { (it + 1).toByte() }
        val WAITING = ByteArray(32) { (it + 101).toByte() }

        @JvmStatic
        fun everyState(): List<Described> = listOf(ActiveKey.None, ActiveKey.Held(ACTIVE), ActiveKey.Lost)
            .flatMap { listOf(LinkKeys(it), LinkKeys(it, waiting = WAITING)) }
            .map(::Described)

        fun LinkKeys.described(): String {
            val shown = (active as? ActiveKey.Held)?.key?.toHex() ?: active.toString()
            return "$shown, ${waiting?.toHex()}"
        }

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
