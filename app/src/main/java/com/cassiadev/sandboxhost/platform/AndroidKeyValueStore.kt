package com.cassiadev.sandboxhost.platform

import android.content.SharedPreferences
import com.cassiadev.sandboxhost.capability.KeyValueStore
import java.io.IOException

/**
 * Android [SharedPreferences] adapter for [com.cassiadev.sandboxhost.capability.IsolatedStorage].
 * Kept outside `capability/` so the capability package remains pure Kotlin with zero Android imports.
 */
class SharedPreferencesKeyValueStore(
    private val preferences: SharedPreferences,
) : KeyValueStore {

    override fun putString(key: String, value: String) {
        val committed = preferences.edit().putString(key, value).commit()
        if (!committed) {
            throw IOException("Failed to persist isolated storage key")
        }
    }

    override fun getString(key: String): String? {
        return preferences.getString(key, null)
    }

    override fun remove(key: String) {
        val committed = preferences.edit().remove(key).commit()
        if (!committed) {
            throw IOException("Failed to remove isolated storage key")
        }
    }
}
