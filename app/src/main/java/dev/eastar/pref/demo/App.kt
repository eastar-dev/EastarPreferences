package dev.eastar.pref.demo

import dev.eastar.pref.annotation.BooleanDefault
import dev.eastar.pref.annotation.Contains
import dev.eastar.pref.annotation.EnumDefault
import dev.eastar.pref.annotation.Flow
import dev.eastar.pref.annotation.FloatDefault
import dev.eastar.pref.annotation.IntDefault
import dev.eastar.pref.annotation.Key
import dev.eastar.pref.annotation.LongDefault
import dev.eastar.pref.annotation.Preferences
import dev.eastar.pref.annotation.Remove
import dev.eastar.pref.annotation.StringDefault

@Preferences(name = "app", clear = true)
interface App {
    var nickname: String?

    @Key("slideshow_interval")
    @IntDefault(2000)
    var slideInterval: Int

    @StringDefault("F")
    var payment: String

    @LongDefault(0)
    var lastSync: Long

    @FloatDefault(1.0f)
    var volume: Float

    @Flow
    @BooleanDefault(true)
    var pushEnabled: Boolean

    @Contains
    @Remove
    @Key("invite_noti")
    var sharePush: Boolean

    @Key("recent_tags")
    var recentTags: Set<String>
    var favoriteIds: Set<String>?

    @EnumDefault("SYSTEM")
    var theme: Theme
    var fallbackTheme: Theme?
}
