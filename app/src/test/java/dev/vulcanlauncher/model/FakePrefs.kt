package dev.vulcanlauncher.model

import android.content.SharedPreferences

/**
 * A SharedPreferences in memory, for [editSaved] tests. As Android's, a commit puts the change in memory first and then
 * reports whether it reached the disk: false while [failCommit].
 */
class FakePrefs : SharedPreferences {
    val map = HashMap<String, Any?>()
    @Volatile var failCommit = false

    override fun getAll(): Map<String, *> = synchronized(map) { HashMap(map) }

    override fun getString(key: String, defValue: String?) = synchronized(map) { map[key] as String? ?: defValue }

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?) =
        synchronized(map) { map[key] as Set<String>? ?: defValues }

    override fun getInt(key: String, defValue: Int) = synchronized(map) { map[key] as Int? ?: defValue }

    override fun getLong(key: String, defValue: Long) = synchronized(map) { map[key] as Long? ?: defValue }

    override fun getFloat(key: String, defValue: Float) = synchronized(map) { map[key] as Float? ?: defValue }

    override fun getBoolean(key: String, defValue: Boolean) = synchronized(map) { map[key] as Boolean? ?: defValue }

    override fun contains(key: String) = synchronized(map) { key in map }

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {}

    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {}

    private inner class Editor : SharedPreferences.Editor {
        private val puts = LinkedHashMap<String, Any?>()
        private var clear = false

        private fun put(k: String, v: Any?) = apply { puts[k] = v }

        override fun putString(key: String, value: String?) = put(key, value)

        override fun putStringSet(key: String, values: Set<String>?) = put(key, values?.toSet())

        override fun putInt(key: String, value: Int) = put(key, value)

        override fun putLong(key: String, value: Long) = put(key, value)

        override fun putFloat(key: String, value: Float) = put(key, value)

        override fun putBoolean(key: String, value: Boolean) = put(key, value)

        override fun remove(key: String) = put(key, null)

        override fun clear() = apply { clear = true }

        override fun commit(): Boolean {
            apply()
            return !failCommit
        }

        override fun apply() =
            synchronized(map) {
                if (clear) map.clear()
                puts.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
    }
}

/** Preference files by name, each a [FakePrefs], for [editSaved]. */
class FakeFiles {
    val files = HashMap<String, FakePrefs>()

    operator fun get(name: String): FakePrefs = synchronized(files) { files.getOrPut(name) { FakePrefs() } }
}
