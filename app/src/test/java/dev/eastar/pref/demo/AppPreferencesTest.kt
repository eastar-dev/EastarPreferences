package dev.eastar.pref.demo

import android.content.SharedPreferences
import com.google.common.truth.Truth.assertThat
import dev.eastar.pref.runtime.PrefsRuntime
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class AppPreferencesTest {
    @BeforeEach fun setUp() {
        val stores = HashMap<String, SharedPreferences>()
        PrefsRuntime.overrideForTest { name -> stores.getOrPut(name) { InMemorySharedPreferences() } }
    }
    @AfterEach fun tearDown() { PrefsRuntime.reset() }

    @Test fun `미저장 시 기본값을 반환한다`() {
        assertThat(AppPreferences.nickname).isNull()
        assertThat(AppPreferences.slideInterval).isEqualTo(2000)
        assertThat(AppPreferences.payment).isEqualTo("F")
        assertThat(AppPreferences.lastSync).isEqualTo(0L)
        assertThat(AppPreferences.pushEnabled).isTrue()
    }

    @Test fun `저장한 값을 그대로 반환한다`() {
        AppPreferences.slideInterval = 3000
        AppPreferences.payment = "T"
        AppPreferences.pushEnabled = false
        assertThat(AppPreferences.slideInterval).isEqualTo(3000)
        assertThat(AppPreferences.payment).isEqualTo("T")
        assertThat(AppPreferences.pushEnabled).isFalse()
    }

    @Test fun `float 기본값과 저장값`() {
        assertThat(AppPreferences.volume).isEqualTo(1.0f)
        AppPreferences.volume = 0.5f
        assertThat(AppPreferences.volume).isEqualTo(0.5f)
    }

    @Test fun `contains와 remove가 동작한다`() {
        assertThat(AppPreferences.containsSharePush()).isFalse()
        AppPreferences.sharePush = true
        assertThat(AppPreferences.containsSharePush()).isTrue()
        AppPreferences.removeSharePush()
        assertThat(AppPreferences.containsSharePush()).isFalse()
    }

    @Test fun `stringSet 기본값과 저장값`() {
        assertThat(AppPreferences.recentTags).isEmpty()
        assertThat(AppPreferences.favoriteIds).isNull()
        AppPreferences.recentTags = setOf("a", "b")
        AppPreferences.favoriteIds = setOf("x")
        assertThat(AppPreferences.recentTags).containsExactly("a", "b")
        assertThat(AppPreferences.favoriteIds).containsExactly("x")
    }
}
