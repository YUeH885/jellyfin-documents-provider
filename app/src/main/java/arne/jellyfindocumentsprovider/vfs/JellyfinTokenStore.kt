package arne.jellyfindocumentsprovider.vfs

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.util.concurrent.ConcurrentHashMap

internal object JellyfinTokenStore {
    private val cache = ConcurrentHashMap<String, String>()
    @Volatile private var prefs: SharedPreferences? = null

    private fun key(userId: String) = "jellyfin_token_$userId"

    private fun encryptedPrefs(context: Context): SharedPreferences = prefs ?: synchronized(this) {
        prefs ?: createEncryptedPrefs(context.applicationContext).also { prefs = it }
    }

    fun save(context: Context, userId: String, token: String) {
        require(token.isNotBlank()) { "Empty access token" }
        encryptedPrefs(context).edit().putString(key(userId), token).apply()
        cache[userId] = token
    }

    fun remove(context: Context, userId: String) {
        encryptedPrefs(context).edit().remove(key(userId)).apply()
        cache.remove(userId)
    }

    fun resolve(context: Context, server: JellyfinServer): String =
        cache[server.uuid] ?: requireNotNull(
            encryptedPrefs(context).getString(key(server.uuid), null)
        ) {
            "Sign in to Jellyfin again"
        }.also { cache[server.uuid] = it }
}

private fun createEncryptedPrefs(context: Context): SharedPreferences {
    val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
    return EncryptedSharedPreferences.create(
        context,
        "jellyfin_secure_prefs",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )
}
