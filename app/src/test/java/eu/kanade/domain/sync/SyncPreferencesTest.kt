package eu.kanade.domain.sync

import eu.kanade.domain.sync.models.SyncServiceType
import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.data.sync.models.SyncTriggerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class SyncPreferencesTest {

    private val store = FakePreferenceStore()
    private val preferences = SyncPreferences(store)

    @Test
    fun `defaults are safe and point at the public SyncYomi host`() {
        assertEquals(SyncServiceType.NONE.value, preferences.syncService().get())
        assertEquals(SyncServiceType.NONE, preferences.syncServiceType())
        assertEquals("https://sync.tachiyomi.org", preferences.clientHost().get())
        assertEquals(0, preferences.syncInterval().get())
        assertFalse(preferences.isSyncEnabled())
        assertTrue(preferences.libraryEntries().get())
        assertTrue(preferences.history().get())
        assertFalse(preferences.sourceSettings().get())
    }

    @Test
    fun `sync settings round trip every field`() {
        val settings = SyncSettings(
            libraryEntries = false,
            categories = false,
            chapters = false,
            tracking = true,
            history = false,
            appSettings = true,
            sourceSettings = true,
            privateSettings = true,
        )

        preferences.setSyncSettings(settings)

        assertEquals(settings, preferences.getSyncSettings())
    }

    @Test
    fun `history and chapters are independent keys`() {
        preferences.history().set(false)
        preferences.chapters().set(true)

        assertFalse(preferences.getSyncSettings().history)
        assertTrue(preferences.getSyncSettings().chapters)
    }

    @Test
    fun `trigger options round trip every field`() {
        val options = SyncTriggerOptions(
            syncOnChapterRead = true,
            syncOnChapterOpen = true,
            syncOnAppStart = true,
            syncOnAppResume = true,
            syncOnEpisodeSeen = true,
            syncOnEpisodeOpen = true,
        )

        preferences.setSyncTriggerOptions(options)

        assertEquals(options, preferences.getSyncTriggerOptions())
    }

    @Test
    fun `episode trigger does not write the chapter trigger`() {
        preferences.setSyncTriggerOptions(
            SyncTriggerOptions(
                syncOnChapterRead = false,
                syncOnEpisodeSeen = true,
            ),
        )

        assertFalse(preferences.syncOnChapterRead().get())
        assertTrue(preferences.syncOnEpisodeSeen().get())
    }

    @Test
    fun `device id is generated once and kept`() {
        val first = preferences.uniqueDeviceID()
        val second = preferences.uniqueDeviceID()

        assertTrue(first.isNotBlank())
        assertEquals(first, second)
    }

    @Test
    fun `trigger array format stays compatible`() {
        val options = SyncTriggerOptions(
            syncOnChapterRead = true,
            syncOnChapterOpen = false,
            syncOnAppStart = true,
            syncOnAppResume = false,
            syncOnEpisodeSeen = true,
            syncOnEpisodeOpen = false,
        )

        assertEquals(options, SyncTriggerOptions.fromBooleanArray(options.asBooleanArray()))
        assertEquals(
            SyncTriggerOptions(),
            SyncTriggerOptions.fromBooleanArray(booleanArrayOf()),
        )
    }
}

private class FakePreferenceStore : PreferenceStore {
    private val values = mutableMapOf<String, Any?>()

    override fun getString(key: String, defaultValue: String): Preference<String> {
        return FakePreference(key, defaultValue, values)
    }

    override fun getLong(key: String, defaultValue: Long): Preference<Long> {
        return FakePreference(key, defaultValue, values)
    }

    override fun getInt(key: String, defaultValue: Int): Preference<Int> {
        return FakePreference(key, defaultValue, values)
    }

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> {
        return FakePreference(key, defaultValue, values)
    }

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> {
        return FakePreference(key, defaultValue, values)
    }

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> {
        return FakePreference(key, defaultValue, values)
    }

    override fun <T> getObject(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ): Preference<T> {
        return FakeObjectPreference(key, defaultValue, serializer, deserializer, values)
    }

    override fun getAll(): Map<String, *> = values.toMap()
}

private class FakePreference<T>(
    private val key: String,
    private val defaultValue: T,
    private val values: MutableMap<String, Any?>,
) : Preference<T> {
    private val state = MutableStateFlow(get())

    @Suppress("UNCHECKED_CAST")
    override fun get(): T = (values[key] as? T) ?: defaultValue

    override fun set(value: T) {
        values[key] = value
        state.value = value
    }

    override fun isSet(): Boolean = values.containsKey(key)

    override fun delete() {
        values.remove(key)
        state.value = defaultValue
    }

    override fun defaultValue(): T = defaultValue

    override fun changes(): Flow<T> = state

    override fun stateIn(scope: CoroutineScope): StateFlow<T> = state

    override fun key(): String = key
}

private class FakeObjectPreference<T>(
    private val key: String,
    private val defaultValue: T,
    private val serializer: (T) -> String,
    private val deserializer: (String) -> T,
    private val values: MutableMap<String, Any?>,
) : Preference<T> {
    private val state = MutableStateFlow(get())

    @Suppress("UNCHECKED_CAST")
    override fun get(): T {
        val stored = values[key] as? String ?: return defaultValue
        return deserializer(stored)
    }

    override fun set(value: T) {
        values[key] = serializer(value)
        state.value = value
    }

    override fun isSet(): Boolean = values.containsKey(key)

    override fun delete() {
        values.remove(key)
        state.value = defaultValue
    }

    override fun defaultValue(): T = defaultValue

    override fun changes(): Flow<T> = state

    override fun stateIn(scope: CoroutineScope): StateFlow<T> = state

    override fun key(): String = key
}
