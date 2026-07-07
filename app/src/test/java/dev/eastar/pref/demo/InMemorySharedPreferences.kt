package dev.eastar.pref.demo

import android.content.SharedPreferences

/**
 * 단위 테스트용 in-memory SharedPreferences. HashMap 하나로 저장/조회를 모사하고,
 * 변경 리스너는 flush 시점에 변경된 키별로 동기 호출한다 (`change = true` codegen 검증용).
 */
class InMemorySharedPreferences : SharedPreferences {
    private val store = HashMap<String, Any?>()
    private val listeners = LinkedHashSet<SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun getAll(): MutableMap<String, *> = HashMap(store)

    override fun getString(key: String?, defValue: String?): String? = (store[key] as? String) ?: defValue

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
        val value = store[key] as? Set<*> ?: return defValues
        return value.filterIsInstance<String>().toMutableSet()
    }

    override fun getInt(key: String?, defValue: Int): Int = (store[key] as? Int) ?: defValue

    override fun getLong(key: String?, defValue: Long): Long = (store[key] as? Long) ?: defValue

    override fun getFloat(key: String?, defValue: Float): Float = (store[key] as? Float) ?: defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (store[key] as? Boolean) ?: defValue

    override fun contains(key: String?): Boolean = store.containsKey(key)

    override fun edit(): SharedPreferences.Editor = EditorImpl()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {
        listener?.let { listeners.add(it) }
    }

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {
        listener?.let { listeners.remove(it) }
    }

    private inner class EditorImpl : SharedPreferences.Editor {
        private val pending = HashMap<String, Any?>()
        private val removals = mutableSetOf<String>()
        private var clearAll = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor =
            if (value == null) remove(key) else put(key, value)

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor =
            if (values == null) remove(key) else put(key, values)
        override fun putInt(key: String?, value: Int) = put(key, value)
        override fun putLong(key: String?, value: Long) = put(key, value)
        override fun putFloat(key: String?, value: Float) = put(key, value)
        override fun putBoolean(key: String?, value: Boolean) = put(key, value)

        override fun remove(key: String?): SharedPreferences.Editor {
            if (key != null) removals.add(key)
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            clearAll = true
            return this
        }

        override fun commit(): Boolean {
            flush()
            return true
        }

        override fun apply() = flush()

        private fun put(key: String?, value: Any?): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        private fun flush() {
            if (clearAll) store.clear()
            removals.forEach { store.remove(it) }
            store.putAll(pending)
            // Android 동작 모사: clear 는 null 키 1회, 나머지는 변경된 키별로 통지한다.
            val changedKeys = buildList {
                if (clearAll) add(null)
                addAll(removals)
                addAll(pending.keys)
            }
            pending.clear()
            removals.clear()
            clearAll = false
            changedKeys.forEach { key ->
                listeners.toList().forEach { it.onSharedPreferenceChanged(this@InMemorySharedPreferences, key) }
            }
        }
    }
}
