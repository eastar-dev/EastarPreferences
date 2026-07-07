package dev.eastar.pref.runtime

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import java.util.concurrent.ConcurrentHashMap

/**
 * 생성된 DataStore object가 [DataStore]<[Preferences]>를 얻는 중립 진입점.
 *
 * DataStore는 같은 파일에 활성 인스턴스가 2개면 IllegalStateException이 나므로
 * name당 1개를 [stores] 캐시로 보장한다. 앱 시작 시 [PrefsContextProvider]가 [install]로
 * application context를 주입하고, 단위 테스트에서는 [overrideForTest]로 파일 생성을 가로챈다.
 */
object DataStoreRuntime {
    @Volatile
    private var factory: ((String) -> DataStore<Preferences>)? = null
    private val stores = ConcurrentHashMap<String, DataStore<Preferences>>()

    /** [PrefsContextProvider]가 앱 시작 시 호출한다. */
    internal fun install(appContext: Context) {
        factory = { name ->
            PreferenceDataStoreFactory.create { appContext.preferencesDataStoreFile(name) }
        }
    }

    fun getDataStore(name: String): DataStore<Preferences> =
        stores[name] ?: synchronized(stores) {
            stores.getOrPut(name) {
                (factory ?: error("DataStoreRuntime 가 초기화되지 않았습니다. PrefsContextProvider 등록을 확인하세요."))
                    .invoke(name)
            }
        }

    /** 단위 테스트 전용: DataStore 생성을 가로챈다. 이전 테스트의 캐시도 함께 비운다. */
    @VisibleForTesting
    fun overrideForTest(factory: (String) -> DataStore<Preferences>) {
        stores.clear()
        this.factory = factory
    }

    /** 단위 테스트 전용: 주입·캐시를 초기 상태로 되돌린다. */
    @VisibleForTesting
    fun reset() {
        factory = null
        stores.clear()
    }
}
