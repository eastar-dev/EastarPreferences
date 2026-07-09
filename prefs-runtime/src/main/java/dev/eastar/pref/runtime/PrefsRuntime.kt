package dev.eastar.pref.runtime

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting

/**
 * 생성된 Preferences object가 SharedPreferences를 얻는 중립 진입점.
 *
 * 앱 시작 시 [PrefsContextProvider]가 [install]로 application context를 주입한다.
 * 생성물은 이 런타임만 참조하므로 특정 Application 클래스에 결합되지 않는다.
 * 단위 테스트에서는 [overrideForTest]로 in-memory 구현을 주입할 수 있다.
 */
object PrefsRuntime {
    @Volatile
    private var factory: ((String) -> SharedPreferences)? = null

    /** [PrefsContextProvider]가 앱 시작 시 호출한다. */
    internal fun install(appContext: Context) {
        factory = { name -> appContext.getSharedPreferences(name, Context.MODE_PRIVATE) }
    }

    fun getSharedPreferences(name: String): SharedPreferences =
        (factory ?: error("PrefsRuntime 가 초기화되지 않았습니다. PrefsContextProvider 등록을 확인하세요."))
            .invoke(name)

    /** 단위 테스트 전용: SharedPreferences 생성을 가로챈다. */
    @VisibleForTesting
    fun overrideForTest(factory: (String) -> SharedPreferences) {
        this.factory = factory
    }

    /** 단위 테스트 전용: 주입을 초기 상태로 되돌린다. */
    @VisibleForTesting
    fun reset() {
        factory = null
    }
}
