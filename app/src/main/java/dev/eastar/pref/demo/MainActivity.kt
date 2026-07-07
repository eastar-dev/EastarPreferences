package dev.eastar.pref.demo

import android.app.Activity
import android.os.Bundle

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPreferences.slideInterval = 3000
        AppPreferences.pushEnabled = false
        AppPreferences.sharePush = true
        check(AppPreferences.containsSharePush())
        AppPreferences.removeSharePush()
    }
}
