package app.morningroutine.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/** Simple JSON-file backed store for settings and reward state. Process-wide singleton. */
class Store private constructor(private val ctx: Context) {

    private val settingsFile = File(ctx.filesDir, "settings.json")
    private val rewardsFile = File(ctx.filesDir, "rewards.json")
    private val recentFile = File(ctx.filesDir, "recent-lines.json")

    private val _settings = MutableStateFlow(load(settingsFile) { json.decodeFromString(Settings.serializer(), it).migrated() } ?: Settings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _rewards = MutableStateFlow(load(rewardsFile) { json.decodeFromString(RewardState.serializer(), it) } ?: RewardState())
    val rewards: StateFlow<RewardState> = _rewards.asStateFlow()

    private val listeners = mutableListOf<(Settings) -> Unit>()

    @Synchronized
    fun update(change: (Settings) -> Settings) {
        val next = change(_settings.value).migrated()
        _settings.value = next
        atomicWrite(settingsFile, json.encodeToString(Settings.serializer(), next))
        listeners.forEach { it(next) }
    }

    @Synchronized
    fun replace(next: Settings) = update { next }

    fun settingsJson(): String = json.encodeToString(Settings.serializer(), _settings.value)

    fun onSettingsChanged(l: (Settings) -> Unit) { listeners += l }

    @Synchronized
    fun updateRewards(change: (RewardState) -> RewardState) {
        val next = change(_rewards.value)
        _rewards.value = next
        atomicWrite(rewardsFile, json.encodeToString(RewardState.serializer(), next))
    }

    @Synchronized
    fun recentLines(): MutableList<String> =
        load(recentFile) { json.decodeFromString(STRINGS, it) }?.toMutableList() ?: mutableListOf()

    @Synchronized
    fun saveRecentLines(list: List<String>) =
        atomicWrite(recentFile, json.encodeToString(STRINGS, list.takeLast(400)))

    private fun <T> load(f: File, parse: (String) -> T): T? =
        try { if (f.exists()) parse(f.readText()) else null } catch (e: Exception) { null }

    private fun atomicWrite(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) {
            // Rename can fail on some file systems when the target exists: copy over it instead.
            tmp.copyTo(f, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        private val STRINGS = ListSerializer(String.serializer())
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

        @Volatile private var instance: Store? = null
        fun get(ctx: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(ctx.applicationContext).also { instance = it }
        }
    }
}
