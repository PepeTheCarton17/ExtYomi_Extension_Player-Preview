package eu.kanade.tachiyomi.util.devicesync

import eu.kanade.tachiyomi.ui.library.SeriesGrouping
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.encodeToString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class DeviceSyncSettingsTest {

    @Test
    fun `legacy remote series grouping is ignored`() {
        assertNull(sanitizeRemoteSeriesGrouping(listOf("1:Saga", "2:Saga")))
    }

    @Test
    fun `mixed remote series grouping keeps stable entries only`() {
        val stable = SeriesGrouping.encode(10L, "/one", "Saga")
        assertEquals(
            listOf(stable),
            sanitizeRemoteSeriesGrouping(listOf("2:Saga", stable)),
        )
    }

    @Test
    fun `stable and empty remote series groupings pass through`() {
        val stable = SeriesGrouping.encode(10L, "/one", "Saga")
        assertEquals(listOf(stable), sanitizeRemoteSeriesGrouping(listOf(stable)))
        assertEquals(emptyList<String>(), sanitizeRemoteSeriesGrouping(emptyList()))
    }

    @Test
    fun `snapshot carries current syncable settings but never local device keys`() {
        val store = TestPreferenceStore(
            mutableMapOf(
                "library_sorting_mode" to "ALPHABETICAL",
                "pref_display_mode_library" to "COMPACT",
                "pref_filter_animelib_genres_include" to setOf("Action"),
                "auto_hide_anime_categories" to setOf("1"),
                "pref_player_speed" to 1.5f,
                "pref_audio_lang" to "ja",
                "library_pinned_anime_ids" to setOf("10"),
                "pref_mpv_conf" to "vo=gpu",
                "pref_reader_theme_key" to 1,
                "pref_try_hwdec" to true,
            ),
        )

        val (shared, sharedHashes) = DeviceSyncSettings.snapshot(1000L, false, store)
        val sharedKeys = shared.map { it.key }.toSet()
        assertTrue("setting:library_sorting_mode" in sharedKeys)
        assertTrue("setting:pref_display_mode_library" in sharedKeys)
        assertTrue("setting:pref_filter_animelib_genres_include" in sharedKeys)
        assertTrue("setting:pref_player_speed" !in sharedKeys)
        assertTrue("setting:auto_hide_anime_categories" !in sharedKeys)
        assertTrue("setting:library_pinned_anime_ids" !in sharedKeys)
        assertTrue("setting:pref_mpv_conf" !in sharedKeys)
        assertTrue("setting:pref_reader_theme_key" !in sharedKeys)
        assertTrue("setting:pref_try_hwdec" !in sharedKeys)
        assertTrue("setting:library_sorting_mode" in sharedHashes)

        val (all, _) = DeviceSyncSettings.snapshot(1000L, true, store)
        val allKeys = all.map { it.key }.toSet()
        assertTrue("setting:pref_player_speed" in allKeys)
        assertTrue("setting:pref_audio_lang" in allKeys)
        assertTrue("setting:pref_mpv_conf" !in allKeys)
        assertTrue("setting:library_pinned_anime_ids" !in allKeys)
        assertTrue("setting:pref_try_hwdec" !in allKeys)
    }

    @Test
    fun `collect emits only changed settings and keeps hashes stable`() {
        val store = TestPreferenceStore(
            mutableMapOf(
                "library_sorting_mode" to "ALPHABETICAL",
                "pref_audio_lang" to "ja",
            ),
        )
        val (changes, hashes) = DeviceSyncSettings.collect(emptyMap(), 2000L, false, store)
        assertEquals(setOf("setting:library_sorting_mode"), changes.map { it.key }.toSet())
        val (unchanged, _) = DeviceSyncSettings.collect(hashes, 3000L, false, store)
        assertTrue(unchanged.isEmpty())
        val (portable, _) = DeviceSyncSettings.collect(hashes, 3000L, true, store)
        assertEquals(setOf("setting:pref_audio_lang"), portable.map { it.key }.toSet())
    }

    @Test
    fun `apply accepts allowed portable keys without receiver toggle and rejects local or wrong types`() {
        val store = TestPreferenceStore(
            mutableMapOf(
                "pref_player_speed" to 1.0f,
                "library_sorting_mode" to "ALPHABETICAL",
            ),
        )

        val applied = DeviceSyncSettings.apply(
            filter("pref_player_speed", "f", "2.0"),
            store,
        )
        assertNotNull(applied)
        assertEquals(2.0f, store.values["pref_player_speed"])

        assertNull(
            DeviceSyncSettings.apply(
                filter("library_pinned_anime_ids", "set", "[\"10\"]"),
                store,
            ),
        )
        assertNull(
            DeviceSyncSettings.apply(
                filter("pref_mpv_conf", "s", "vo=gpu"),
                store,
            ),
        )
        assertNull(
            DeviceSyncSettings.apply(
                filter("library_sorting_mode", "b", "true"),
                store,
            ),
        )
        assertEquals("ALPHABETICAL", store.values["library_sorting_mode"])
    }

    private fun filter(key: String, type: String, value: String, updatedAt: Long = 10L) =
        DeviceSyncFilter(
            key = "setting:$key",
            value = deviceSyncJson.encodeToString(DeviceSyncSettingValue(type, value)),
            updatedAt = updatedAt,
        )
}

/** Minimal in-memory store exposing getAll() values the way SharedPreferences does. */
private class TestPreferenceStore(initial: Map<String, Any> = emptyMap()) : PreferenceStore {

    val values: MutableMap<String, Any> = initial.toMutableMap()

    override fun getString(key: String, defaultValue: String): Preference<String> =
        pref(key, defaultValue, { it as? String ?: defaultValue }, { it })

    override fun getLong(key: String, defaultValue: Long): Preference<Long> =
        pref(key, defaultValue, { it as? Long ?: (it as? Int)?.toLong() ?: defaultValue }, { it })

    override fun getInt(key: String, defaultValue: Int): Preference<Int> =
        pref(key, defaultValue, { it as? Int ?: defaultValue }, { it })

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> =
        pref(key, defaultValue, { it as? Float ?: defaultValue }, { it })

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> =
        pref(key, defaultValue, { it as? Boolean ?: defaultValue }, { it })

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
        pref(
            key,
            defaultValue,
            { raw -> (raw as? Set<*>)?.mapNotNull { it as? String }?.toSet() ?: defaultValue },
            { it },
        )

    override fun <T> getObject(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ): Preference<T> = pref(
        key,
        defaultValue,
        { raw ->
            (raw as? String)?.let { runCatching { deserializer(it) }.getOrDefault(defaultValue) } ?: defaultValue
        },
        { serializer(it) },
    )

    override fun getAll(): Map<String, *> = values.toMap()

    private fun <T> pref(
        key: String,
        defaultValue: T,
        read: (Any?) -> T,
        write: (T) -> Any,
    ): Preference<T> = object : Preference<T> {
        override fun key(): String = key
        override fun get(): T = if (values.containsKey(key)) read(values[key]) else defaultValue
        override fun set(value: T) {
            values[key] = write(value)
        }

        override fun isSet(): Boolean = values.containsKey(key)
        override fun delete() {
            values.remove(key)
        }

        override fun defaultValue(): T = defaultValue
        override fun changes(): Flow<T> = flowOf(get())
        override fun stateIn(scope: CoroutineScope): StateFlow<T> = MutableStateFlow(get())
    }
}
