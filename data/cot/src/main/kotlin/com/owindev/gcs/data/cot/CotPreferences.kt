package com.owindev.gcs.data.cot

import android.annotation.SuppressLint
import android.content.SharedPreferences
import com.owindev.gcs.core.domain.cot.CotCallsign
import com.owindev.gcs.core.domain.cot.CotDestination
import com.owindev.gcs.core.domain.cot.CotSettings
import com.owindev.gcs.core.domain.cot.CotSettingsRepository
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The output's settings and this installation's UUID, in a preferences file of their own that backups leave out
 * (REQ-071). A stored destination is judged again when read: one that is not valid leaves the output with none.
 */
internal class CotPreferences(
    private val preferences: SharedPreferences,
    private val ioDispatcher: CoroutineDispatcher,
) : CotSettingsRepository {

    /** Made once per installation, from no device identifier. */
    val installation: UUID = storedInstallation() ?: UUID.randomUUID().also {
        preferences.edit().putString(KEY_INSTALLATION, it.toString()).apply()
    }

    private val current = MutableStateFlow(stored())

    override val settings: StateFlow<CotSettings> = current.asStateFlow()

    private val saving = Mutex()

    // commit, not apply: an output turned off must not come back on because the process died before the write. A save
    // that began ends, whatever screen asked for it.
    override suspend fun save(settings: CotSettings): Boolean = withContext(NonCancellable + ioDispatcher) {
        saving.withLock {
            current.value = settings
            store(settings)
        }
    }

    // On the I/O dispatcher, whose write lint cannot see.
    @SuppressLint("ApplySharedPref")
    private fun store(settings: CotSettings): Boolean = preferences.edit()
        .putBoolean(KEY_ENABLED, settings.enabled)
        .putString(KEY_ADDRESS, settings.destination?.address)
        .putInt(KEY_PORT, settings.destination?.port ?: CotDestination.DEFAULT_PORT)
        .putString(KEY_CALLSIGN, settings.callsign.text)
        .commit()

    private fun stored() = CotSettings(
        enabled = preferences.getBoolean(KEY_ENABLED, false),
        destination = preferences.getString(KEY_ADDRESS, null)
            ?.let { CotDestination.of(it, preferences.getInt(KEY_PORT, CotDestination.DEFAULT_PORT)) },
        callsign = preferences.getString(KEY_CALLSIGN, null)?.let(CotCallsign::of) ?: CotCallsign.DEFAULT,
    )

    private fun storedInstallation(): UUID? = preferences.getString(KEY_INSTALLATION, null)?.let {
        try {
            UUID.fromString(it)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    companion object {
        const val FILE = "gcs_cot"

        private const val KEY_INSTALLATION = "installation"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_ADDRESS = "address"
        private const val KEY_PORT = "port"
        private const val KEY_CALLSIGN = "callsign"
    }
}
