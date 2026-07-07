package dev.eastar.pref.demo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.google.common.truth.Truth.assertThat
import dev.eastar.pref.runtime.DataStoreRuntime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class AppSettingsTest {
    @TempDir lateinit var tmp: File

    @BeforeEach fun setUp() {
        val stores = HashMap<String, DataStore<Preferences>>()
        DataStoreRuntime.overrideForTest { name ->
            stores.getOrPut(name) {
                PreferenceDataStoreFactory.create { File(tmp, "$name.preferences_pb") }
            }
        }
    }
    @AfterEach fun tearDown() { DataStoreRuntime.reset() }

    @Test fun `enum flow 기본값과 저장값`() = runTest {
        assertThat(AppSettingsDataStore.theme.first()).isEqualTo(Theme.SYSTEM)
        AppSettingsDataStore.setTheme(Theme.DARK)
        assertThat(AppSettingsDataStore.theme.first()).isEqualTo(Theme.DARK)
        assertThat(AppSettingsDataStore.getTheme()).isEqualTo(Theme.DARK)
    }

    @Test fun `boolean flow 기본값`() = runTest {
        assertThat(AppSettingsDataStore.darkMode.first()).isTrue()
        AppSettingsDataStore.setDarkMode(false)
        assertThat(AppSettingsDataStore.darkMode.first()).isFalse()
    }
}
