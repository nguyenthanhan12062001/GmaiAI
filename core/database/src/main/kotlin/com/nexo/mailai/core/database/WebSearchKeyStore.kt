package com.nexo.mailai.core.database

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.nexo.mailai.core.model.SearchKeyPool
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.searchKeyDataStore: DataStore<Preferences> by preferencesDataStore(name = "mailai_search_keys")

/**
 * Stores per-provider Web Search API key pools in app-private DataStore so keys stay isolated
 * from backups/prompts and can rotate or cooldown independently.
 */
@Singleton
class WebSearchKeyStore @Inject constructor(
  @ApplicationContext private val context: Context,
  private val json: Json,
) {
  private fun keyFor(providerId: String) = stringPreferencesKey("pool_${providerId.trim().lowercase()}")

  fun observeAllPools(): Flow<Map<String, SearchKeyPool>> = context.searchKeyDataStore.data.map { prefs ->
    buildMap {
      prefs.asMap().forEach { (k, v) ->
        val name = k.name
        if (name.startsWith("pool_") && v is String) {
          val provider = name.removePrefix("pool_")
          runCatching { json.decodeFromString<SearchKeyPool>(v) }.getOrNull()?.let { pool ->
            put(provider, pool)
          }
        }
      }
    }
  }

  suspend fun getAllPools(): Map<String, SearchKeyPool> = observeAllPools().first()

  suspend fun getPool(providerId: String): SearchKeyPool {
    val clean = providerId.trim().lowercase()
    val raw = context.searchKeyDataStore.data.first()[keyFor(clean)] ?: return SearchKeyPool()
    return runCatching { json.decodeFromString<SearchKeyPool>(raw) }.getOrDefault(SearchKeyPool())
  }

  suspend fun putPool(providerId: String, pool: SearchKeyPool) {
    val clean = providerId.trim().lowercase()
    if (clean.isEmpty()) return
    context.searchKeyDataStore.edit { prefs ->
      val nonBlank = pool.copy(entries = pool.entries.filter { it.key.isNotBlank() })
      if (nonBlank.entries.isEmpty()) {
        prefs.remove(keyFor(clean))
      } else {
        prefs[keyFor(clean)] = json.encodeToString(nonBlank)
      }
    }
  }

  suspend fun removePool(providerId: String) {
    val clean = providerId.trim().lowercase()
    if (clean.isEmpty()) return
    context.searchKeyDataStore.edit { it.remove(keyFor(clean)) }
  }
}
