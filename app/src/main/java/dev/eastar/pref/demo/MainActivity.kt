package dev.eastar.pref.demo

import android.app.Activity
import android.os.Bundle

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPreferencesPreferences.slideInterval = 3000
        AppPreferencesPreferences.pushEnabled = false
        AppPreferencesPreferences.sharePush = true
        check(AppPreferencesPreferences.containsSharePush())
        AppPreferencesPreferences.removeSharePush()
    }
}
