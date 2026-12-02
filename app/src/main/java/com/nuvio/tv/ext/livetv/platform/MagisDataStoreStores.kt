package com.nuvio.tv.ext.livetv.platform

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.nuvio.tv.ext.livetv.magis.MagisConfigStore
import com.nuvio.tv.ext.livetv.magis.MagisResult
import com.nuvio.tv.ext.livetv.magis.MagisRuntimeConfig
import com.nuvio.tv.ext.livetv.magis.MagisSession
import com.nuvio.tv.ext.livetv.magis.MagisSessionStore
import com.nuvio.tv.ext.livetv.magis.StoredSession
import com.nuvio.tv.ext.livetv.magis.parseMagisConfig
import com.nuvio.tv.ext.livetv.magis.toJson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The Android persistence behind the Magis ports. Both live OUTSIDE the portable package:
 * DataStore and `Context` are Android decisions, and the mobile client persists the same state
 * its own way (it has no DataStore).
 *
 * Both follow the fork's livetv persistence conventions (`LiveTvStore`/`ProfileDataStoreFactory`
 * store settings as preference keys), but DELIBERATELY use their own standalone files: the Magis
 * device identity and config are DEVICE-scoped, not profile-scoped — two profiles sharing a
 * device must not kick each other out of the portal.
 */

/**
 * Session store. The [StoredSession.userToken] is a cache the portal can kill at any moment;
 * the `sn` is the minted device and the only thing worth persisting forever.
 */
internal class DataStoreMagisSessionStore(context: Context) : MagisSessionStore {

    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { context.preferencesDataStoreFile(FILE) },
    )

    override fun save(s: StoredSession) {
        runBlocking {
            dataStore.edit { prefs ->
                prefs[KEY_USER_ID] = s.userId
                prefs[KEY_USER_TOKEN] = s.userToken
                prefs[KEY_SN] = s.sn
            }
        }
    }

    override fun read(): StoredSession? {
        val prefs = runBlocking {
            withTimeoutOrNull(READ_TIMEOUT_MS) { dataStore.data.first() } ?: emptyPreferences()
        }
        val sn = prefs[KEY_SN] ?: return null
        return StoredSession(
            userId = prefs[KEY_USER_ID].orEmpty(),
            userToken = prefs[KEY_USER_TOKEN].orEmpty(),
            sn = sn,
        )
    }

    /**
     * Drops the WHOLE session, `sn` included: it was minted against the portal that just rotated,
     * and the new hosts don't know it — reusing it is what made the config recovery repeat the
     * same `portal200001`. Deliberately NOT part of [MagisSessionStore]: dropping the identity is
     * a recovery decision (see [StoredSessionRecovery]), not something the session layer does on
     * its own.
     */
    fun clear() {
        runBlocking {
            dataStore.edit { prefs ->
                prefs.remove(KEY_USER_ID)
                prefs.remove(KEY_USER_TOKEN)
                prefs.remove(KEY_SN)
            }
        }
    }

    private companion object {
        const val FILE = "magis_session"
        const val READ_TIMEOUT_MS = 2_000L
        val KEY_USER_ID = stringPreferencesKey("magis_user_id")
        val KEY_USER_TOKEN = stringPreferencesKey("magis_user_token")
        val KEY_SN = stringPreferencesKey("magis_sn")
    }
}

/**
 * [MagisSessionRecovery] over the real store and session. It lives next to the persistence
 * because what it owns is the PERSISTED identity: dropping the old one and minting the new one is
 * a single step — a half-done renewal (old `sn` kept, or `v3/snToken` answered but `v8/active`
 * rejected) is exactly what left the retry failing with the dead credential.
 */
internal class StoredSessionRecovery(
    private val store: MagisSessionStore,
    /** Drops the persisted session; the DataStore-backed store implements it as `clear()`. */
    private val clearStored: () -> Unit,
    /** Resolved lazily: the session is built over the very portal that takes this hook. */
    private val session: () -> MagisSession,
) : MagisSessionRecovery {

    override fun clear() = clearStored()

    override fun current(): StoredSession? = store.read()

    override suspend fun renew(): MagisResult<Unit> {
        // A renewal never inherits a previous identity, even if the caller's invalidation did
        // not reach the disk.
        if (store.read() != null) clearStored()
        val renewed = session().ensureAnonymous()
        // A HALF renewal is worse than none: the next launch would reactivate a device the new
        // portal never confirmed. Only a full one (new `sn` + token) survives.
        if (renewed !is MagisResult.Ok) clearStored()
        return renewed
    }
}

/**
 * Last-known-good remote config. The stored document is the same JSON the remote serves, so a
 * read passes back through [parseMagisConfig]'s all-or-nothing validation: a corrupt or
 * partially written cache yields `null` and the BuildConfig fallback wins, never a half-valid
 * config.
 */
internal class DataStoreMagisConfigStore(context: Context) : MagisConfigStore {

    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { context.preferencesDataStoreFile(FILE) },
    )

    override fun save(config: MagisRuntimeConfig) {
        runBlocking {
            dataStore.edit { prefs -> prefs[KEY_DOC] = config.toJson() }
        }
    }

    override fun read(): MagisRuntimeConfig? {
        val prefs = runBlocking {
            withTimeoutOrNull(READ_TIMEOUT_MS) { dataStore.data.first() } ?: emptyPreferences()
        }
        return prefs[KEY_DOC]?.let { parseMagisConfig(it) }
    }

    private companion object {
        const val FILE = "magis_config"
        const val READ_TIMEOUT_MS = 2_000L
        val KEY_DOC = stringPreferencesKey("magis_config_doc")
    }
}
