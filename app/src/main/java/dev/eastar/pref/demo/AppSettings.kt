package dev.eastar.pref.demo

import dev.eastar.pref.annotation.BooleanDefault
import dev.eastar.pref.annotation.DataStore
import dev.eastar.pref.annotation.EnumDefault
import dev.eastar.pref.annotation.Key
import kotlinx.coroutines.flow.Flow

@DataStore(name = "settings", clear = true)
interface AppSettings {
    @BooleanDefault(true)
    val darkMode: Flow<Boolean>

    @Key("theme")
    @EnumDefault("SYSTEM")
    val theme: Flow<Theme>
}
