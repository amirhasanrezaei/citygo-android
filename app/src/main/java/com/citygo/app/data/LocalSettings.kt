package com.citygo.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.citygo.app.BuildConfig
import com.citygo.app.domain.Account
import com.citygo.app.domain.PendingTopUp
import com.citygo.app.domain.Preferences
import com.citygo.app.domain.Role
import com.citygo.app.domain.Session
import com.citygo.app.domain.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.cityGoPreferences by preferencesDataStore("citygo")

class LocalSettings(context: Context) {
    private val store = context.cityGoPreferences
    private val sessionLock = Mutex()
    private val tokenCipher = TokenCipher()
    private val origin = stringPreferencesKey("origin")
    private val language = stringPreferencesKey("language")
    private val theme = stringPreferencesKey("theme")
    private val encryptedSession = stringPreferencesKey("session")

    val values = store.data.map { stored ->
        val endpoint = stored[origin] ?: BuildConfig.DEFAULT_ORIGIN
        val accountSession = stored[encryptedSession]?.let { encrypted ->
            runCatching {
                val data = JSONObject(tokenCipher.decrypt(encrypted))
                Session(endpoint, data.getString("token"), data.getJSONObject("account").account())
            }.getOrNull()
        }
        Preferences(endpoint, stored[language] ?: "en", stored[theme]?.let(ThemeMode::valueOf) ?: ThemeMode.SYSTEM, accountSession)
    }.flowOn(Dispatchers.IO)

    suspend fun origin(value: String) = sessionLock.withLock {
        store.edit { if (it[encryptedSession] == null) it[origin] = value }
    }

    suspend fun language(value: String) { store.edit { it[language] = value } }
    suspend fun theme(value: ThemeMode) { store.edit { it[theme] = value.name } }

    suspend fun login(session: Session) = sessionLock.withLock {
        val encrypted = encryptSession(session)
        store.edit { it[origin] = session.origin; it[encryptedSession] = encrypted }
    }

    suspend fun update(session: Session, account: Account) = whileActive(session) {
        val encrypted = encryptSession(session.copy(account = account))
        store.edit { it[encryptedSession] = encrypted }
    }

    suspend fun clear(session: Session, then: () -> Unit) = whileActive(session) {
        store.edit { it.remove(encryptedSession) }
        then()
    }

    suspend fun <T> whileActive(session: Session, action: suspend () -> T): T? = sessionLock.withLock {
        if (values.first().session?.token == session.token) action() else null
    }

    fun pending(session: Session) = store.data.map { stored ->
        stored[pendingKey(session)]?.let { key -> stored[amountKey(session)]?.let { PendingTopUp(key, it) } }
    }

    suspend fun pending(session: Session, pending: PendingTopUp?) { store.edit { writePending(it, session, pending) } }

    private fun writePending(stored: MutablePreferences, session: Session, pending: PendingTopUp?) {
        if (pending == null) {
            stored.remove(pendingKey(session)); stored.remove(amountKey(session))
        } else {
            stored[pendingKey(session)] = pending.key; stored[amountKey(session)] = pending.amount
        }
    }

    private fun pendingKey(session: Session) = stringPreferencesKey("topup:${session.cacheKey}:key")
    private fun amountKey(session: Session) = longPreferencesKey("topup:${session.cacheKey}:amount")

    private suspend fun encryptSession(session: Session): String = withContext(Dispatchers.IO) {
        tokenCipher.encrypt(JSONObject().put("token", session.token).put("account", session.account.json()).toString())
    }
}

internal fun JSONObject.account() = Account(getLong("id"), getString("phone"), getString("name"),
    getString("email"), Role.valueOf(getString("role").uppercase(java.util.Locale.ROOT)))
private fun Account.json() = JSONObject().put("id", id).put("phone", phone).put("name", name)
    .put("email", email).put("role", role.name)

private class TokenCipher {
    private val alias = "citygo_session"
    private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")

    @Synchronized private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (keyStore.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    fun encrypt(value: String): String = cipher().run {
        init(Cipher.ENCRYPT_MODE, key())
        Base64.encodeToString(iv + doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    fun decrypt(value: String): String = cipher().run {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
    }
}
