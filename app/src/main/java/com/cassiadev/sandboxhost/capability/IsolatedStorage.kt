package com.cassiadev.sandboxhost.capability

import java.util.concurrent.ConcurrentHashMap

interface KeyValueStore {
    fun putString(key: String, value: String)
    fun getString(key: String): String?
    fun remove(key: String)
}

class InMemoryKeyValueStore : KeyValueStore {
    private val entries = ConcurrentHashMap<String, String>()

    override fun putString(key: String, value: String) {
        entries[key] = value
    }

    override fun getString(key: String): String? = entries[key]

    override fun remove(key: String) {
        entries.remove(key)
    }
}

/**
 * Enforces an immutable host-owned [appId] namespace prefix for every key-value operation
 * so mini-apps cannot read or overwrite another mini-app's persisted data.
 */
class IsolatedStorage(
    private val store: KeyValueStore,
) {
    fun set(appId: String, key: String, value: String) {
        require(value.length <= MAX_VALUE_LENGTH) {
            "Storage value exceeds maximum allowed length ($MAX_VALUE_LENGTH chars)"
        }
        store.putString(scopedKey(appId, key), value)
    }

    fun get(appId: String, key: String): String? {
        return store.getString(scopedKey(appId, key))
    }

    fun remove(appId: String, key: String) {
        store.remove(scopedKey(appId, key))
    }

    internal fun scopedKey(appId: String, key: String): String {
        val normalizedAppId = appId.trim()
        require(VALID_APP_ID_REGEX.matches(normalizedAppId)) {
            "Invalid appId for isolated storage: $appId"
        }
        require(key.isNotBlank()) {
            "Storage key must not be blank"
        }
        require(key.length <= MAX_KEY_LENGTH) {
            "Storage key exceeds maximum allowed length ($MAX_KEY_LENGTH chars)"
        }
        return "miniapp:$normalizedAppId:$key"
    }

    companion object {
        const val MAX_KEY_LENGTH = 128
        const val MAX_VALUE_LENGTH = 64 * 1024
        private val VALID_APP_ID_REGEX = Regex("^[a-zA-Z0-9._-]+$")
    }
}
