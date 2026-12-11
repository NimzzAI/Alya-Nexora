package com.alya.nexora.network.alya

import android.content.Context
import java.io.File
import kotlinx.serialization.Serializable

@Serializable
data class StoredSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
)

interface TokenStore {
    fun load(): StoredSession?
    fun save(session: StoredSession)
    fun clear()
}

class MemoryTokenStore(initial: StoredSession? = null) : TokenStore {
    @Volatile
    private var current: StoredSession? = initial

    override fun load(): StoredSession? = current

    override fun save(session: StoredSession) {
        current = session
    }

    override fun clear() {
        current = null
    }
}

class FileTokenStore(private val file: File) : TokenStore {
    override fun load(): StoredSession? {
        if (!file.isFile) return null
        return try {
            ApiJson.decodeFromString(StoredSession.serializer(), file.readText())
        } catch (e: Exception) {
            null
        }
    }

    override fun save(session: StoredSession) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(ApiJson.encodeToString(StoredSession.serializer(), session))
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "Could not write session file" }
        }
    }

    override fun clear() {
        file.delete()
        File(file.path + ".tmp").delete()
    }
}

class PrefsTokenStore(context: Context, name: String = "alyanexora_session") : TokenStore {
    private val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun load(): StoredSession? {
        val access = prefs.getString(KEY_ACCESS, null) ?: return null
        val refresh = prefs.getString(KEY_REFRESH, null) ?: return null
        val user = prefs.getString(KEY_USER, null) ?: return null
        return StoredSession(access, refresh, user)
    }

    override fun save(session: StoredSession) {
        prefs.edit()
            .putString(KEY_ACCESS, session.accessToken)
            .putString(KEY_REFRESH, session.refreshToken)
            .putString(KEY_USER, session.userId)
            .commit()
    }

    override fun clear() {
        prefs.edit().clear().commit()
    }

    private companion object {
        const val KEY_ACCESS = "access"
        const val KEY_REFRESH = "refresh"
        const val KEY_USER = "user"
    }
}
