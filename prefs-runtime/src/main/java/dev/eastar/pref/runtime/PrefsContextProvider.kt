package dev.eastar.pref.runtime

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri

/**
 * [PrefsRuntime]과 [DataStoreRuntime]에 application context를 주입한다.
 *
 * 앱 시작 시 framework가 자동 호출하는 [onCreate]에서 두 런타임에 context를 주입한다.
 *
 * androidx.startup(InitializationProvider) 도 결국 ContentProvider 1개이므로, context 주입만 필요한
 * 이 모듈은 별도 의존성 없이 ContentProvider의 조기 초기화만 직접 사용한다.
 * 데이터 제공 용도가 아니므로 query/insert 등은 no-op이다.
 */
class PrefsContextProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        context?.applicationContext?.let {
            PrefsRuntime.install(it)
            DataStoreRuntime.install(it)
        }
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
