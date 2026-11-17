package com.nasplayer.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * 轻量配置仓库：服务器列表、播放历史、界面偏好。
 * 使用 SharedPreferences + JSON 持久化，避免引入数据库依赖。
 */
class AppStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("nas_player_store", Context.MODE_PRIVATE)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val _data = MutableStateFlow(load())
    val data: StateFlow<AppData> = _data.asStateFlow()

    val current: AppData get() = _data.value

    private fun load(): AppData {
        val raw = prefs.getString(KEY_DATA, null) ?: return AppData()
        return runCatching { json.decodeFromString<AppData>(raw) }.getOrElse { AppData() }
    }

    private fun persist(newData: AppData) {
        _data.value = newData
        prefs.edit().putString(KEY_DATA, json.encodeToString(AppData.serializer(), newData)).apply()
    }

    fun update(transform: (AppData) -> AppData) {
        persist(transform(_data.value))
    }

    fun upsertServer(server: ServerConfig) {
        update { data ->
            val existing = data.servers.indexOfFirst { it.id == server.id }
            val servers = if (existing >= 0) {
                data.servers.toMutableList().also { it[existing] = server }
            } else {
                data.servers + server
            }
            data.copy(servers = servers)
        }
    }

    fun removeServer(id: String) {
        update { data ->
            data.copy(
                servers = data.servers.filterNot { it.id == id },
                history = data.history.filterNot { it.serverId == id }
            )
        }
    }

    fun touchServer(id: String) {
        update { data ->
            data.copy(servers = data.servers.map { if (it.id == id) it.copy(lastConnectedAt = System.currentTimeMillis()) else it })
        }
    }

    fun server(id: String): ServerConfig? = _data.value.servers.firstOrNull { it.id == id }

    fun saveProgress(record: PlaybackRecord) {
        update { data ->
            val filtered = data.history.filterNot { it.serverId == record.serverId && it.path == record.path }
            data.copy(history = (listOf(record) + filtered).take(60))
        }
    }

    fun progressOf(serverId: String, path: String): PlaybackRecord? =
        _data.value.history.firstOrNull { it.serverId == serverId && it.path == path }

    fun clearProgress(serverId: String, path: String) {
        update { data ->
            data.copy(history = data.history.filterNot { it.serverId == serverId && it.path == path })
        }
    }

    fun clearHistory() {
        update { it.copy(history = emptyList()) }
    }

    fun setViewMode(mode: ViewMode) = update { it.copy(viewMode = mode) }

    fun setSort(field: SortField, ascending: Boolean) =
        update { it.copy(sortField = field, sortAscending = ascending) }

    private companion object {
        const val KEY_DATA = "app_data_v1"
    }
}
