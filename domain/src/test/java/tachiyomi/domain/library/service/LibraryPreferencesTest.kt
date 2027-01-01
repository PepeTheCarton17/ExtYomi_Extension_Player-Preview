package tachiyomi.domain.library.service

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.library.service.LibraryPreferences.Companion.ENTRY_NON_COMPLETED
import tachiyomi.domain.library.service.LibraryPreferences.Companion.ENTRY_OUTSIDE_RELEASE_PERIOD

class LibraryPreferencesTest {

    private val store = FakePreferenceStore()
    private val preferences = LibraryPreferences(store)

    @Test
    fun `release period restriction applies unless the update skips it`() {
        (ENTRY_OUTSIDE_RELEASE_PERIOD in preferences.entryUpdateRestrictions(manual = false)) shouldBe true
        (ENTRY_OUTSIDE_RELEASE_PERIOD in preferences.entryUpdateRestrictions(manual = true)) shouldBe true
    }

    @Test
    fun `turning off the release period check for manual updates only affects manual updates`() {
        preferences.manualUpdateIgnoresReleasePeriod().set(true)

        (ENTRY_OUTSIDE_RELEASE_PERIOD in preferences.entryUpdateRestrictions(manual = true)) shouldBe false
        (ENTRY_OUTSIDE_RELEASE_PERIOD in preferences.entryUpdateRestrictions(manual = false)) shouldBe true
    }

    @Test
    fun `checking every entry ignores the release period even for scheduled updates`() {
        val restrictions = preferences.entryUpdateRestrictions(manual = false, checkEveryEntry = true)

        (ENTRY_OUTSIDE_RELEASE_PERIOD in restrictions) shouldBe false
        (ENTRY_OUTSIDE_RELEASE_PERIOD in preferences.autoUpdateItemRestrictions().get()) shouldBe true
    }

    @Test
    fun `restrictions keep the other selected entries`() {
        preferences.autoUpdateItemRestrictions().set(setOf(ENTRY_NON_COMPLETED, ENTRY_OUTSIDE_RELEASE_PERIOD))

        val restrictions = preferences.entryUpdateRestrictions(manual = false, checkEveryEntry = true)

        restrictions shouldBe setOf(ENTRY_NON_COMPLETED)
    }
}

private class FakePreferenceStore : PreferenceStore {
    private val values = mutableMapOf<String, Any>()

    override fun getString(key: String, defaultValue: String): Preference<String> =
        FakePreference(key, values, defaultValue)

    override fun getLong(key: String, defaultValue: Long): Preference<Long> =
        FakePreference(key, values, defaultValue)

    override fun getInt(key: String, defaultValue: Int): Preference<Int> =
        FakePreference(key, values, defaultValue)

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> =
        FakePreference(key, values, defaultValue)

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> =
        FakePreference(key, values, defaultValue)

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
        FakePreference(key, values, defaultValue)

    override fun <T> getObject(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ): Preference<T> = FakePreference(key, values, defaultValue)

    override fun getAll(): Map<String, *> = values
}

private class FakePreference<T>(
    private val key: String,
    private val values: MutableMap<String, Any>,
    private val defaultValue: T,
) : Preference<T> {
    override fun key() = key

    @Suppress("UNCHECKED_CAST")
    override fun get(): T = values[key] as T? ?: defaultValue

    override fun set(value: T) {
        values[key] = value as Any
    }

    override fun isSet(): Boolean = key in values

    override fun delete() {
        values.remove(key)
    }

    override fun defaultValue(): T = defaultValue

    override fun changes(): Flow<T> = flow { emit(get()) }

    override fun stateIn(scope: CoroutineScope): StateFlow<T> =
        changes().stateIn(scope, SharingStarted.Eagerly, get())
}
