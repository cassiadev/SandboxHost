package com.cassiadev.sandboxhost.platform

import android.content.SharedPreferences
import com.cassiadev.sandboxhost.capability.KeyValueStore

/**
 * Android [SharedPreferences] adapter for [com.cassiadev.sandboxhost.capability.IsolatedStorage].
 * Kept outside `capability/` so the capability package remains pure Kotlin with zero Android imports.
 */
class SharedPreferencesKeyValueStore(
    private val preferences: SharedPreferences,
) : KeyValueStore {

    override fun putString(key: String, value: String) {
        preferences.edit().putString(key, value).commit()
    }

    override fun getString(key: String): String? {
        return preferences.getString(key, null)
    }

    override fun remove(key: String) {
        preferences.edit().remove(key).commit()
    }
}
