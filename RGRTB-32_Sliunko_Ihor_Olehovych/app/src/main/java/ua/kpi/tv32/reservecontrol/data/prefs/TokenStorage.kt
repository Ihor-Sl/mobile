package ua.kpi.tv32.reservecontrol.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Сховище токена сесії; інтерфейс дозволяє підставити реалізацію в пам'яті для тестів. */
interface TokenStorage {
    suspend fun read(): String?
    suspend fun save(token: String?)
}

class DataStoreTokenStorage(private val store: DataStore<Preferences>) : TokenStorage {
    override suspend fun read(): String? = store.data.map { it[KEY] }.first()

    override suspend fun save(token: String?) {
        store.edit { if (token == null) it.remove(KEY) else it[KEY] = token }
    }

    private companion object {
        val KEY = stringPreferencesKey("access_token")
    }
}

class MemoryTokenStorage(private var token: String? = null) : TokenStorage {
    override suspend fun read() = token
    override suspend fun save(token: String?) {
        this.token = token
    }
}
