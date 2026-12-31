package com.cassiadev.sandboxhost.capability

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

object CapabilityAction {
    const val SAVE_IMAGE = "SAVE_IMAGE"
    const val STORAGE_SET = "STORAGE_SET"
    const val STORAGE_GET = "STORAGE_GET"
    const val SHOW_TOAST = "SHOW_TOAST"
}

data class CapabilityDispatchResult(
    val replyJson: String,
    val toastMessage: String? = null,
)

/**
 * Runtime-agnostic native capability router shared by Phase 1 (Web) and Phase 2 (RN).
 * Always encodes results as structured JSON so every bridge request receives a deterministic reply.
 */
class CapabilityDispatcher(
    private val isolatedStorage: IsolatedStorage,
    private val mediaStoreSaver: MediaStoreSaver,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    fun dispatch(
        appId: String,
        requestId: String,
        action: String,
        payload: String,
    ): CapabilityDispatchResult {
        val payloadObject = parsePayloadObject(payload)
            ?: return CapabilityDispatchResult(
                replyJson = errorReplyJson(
                    requestId = requestId,
                    code = "INVALID_PAYLOAD",
                    message = "Payload must be a valid JSON object",
                ),
            )

        return when (action) {
            CapabilityAction.STORAGE_SET -> handleStorageSet(appId, requestId, payloadObject)
            CapabilityAction.STORAGE_GET -> handleStorageGet(appId, requestId, payloadObject)
            CapabilityAction.SAVE_IMAGE -> handleSaveImage(appId, requestId, payloadObject)
            CapabilityAction.SHOW_TOAST -> handleShowToast(requestId, payloadObject)
            else -> CapabilityDispatchResult(
                replyJson = errorReplyJson(
                    requestId = requestId,
                    code = "UNKNOWN_ACTION",
                    message = "Unsupported capability action: $action",
                ),
            )
        }
    }

    fun errorReplyJson(
        requestId: String,
        code: String,
        message: String,
    ): String {
        val envelope = buildJsonObject {
            put("requestId", requestId)
            put("ok", false)
            putJsonObject("error") {
                put("code", code)
                put("message", message)
            }
        }
        return json.encodeToString(JsonObject.serializer(), envelope)
    }

    private fun handleStorageSet(
        appId: String,
        requestId: String,
        payload: JsonObject,
    ): CapabilityDispatchResult {
        val key = payload.stringOrNull("key")
        val value = payload.stringOrNull("value")
        if (key.isNullOrBlank() || value == null) {
            return CapabilityDispatchResult(
                replyJson = errorReplyJson(
                    requestId = requestId,
                    code = "INVALID_PAYLOAD",
                    message = "STORAGE_SET requires non-blank 'key' and string 'value'",
                ),
            )
        }

        return try {
            isolatedStorage.set(appId = appId, key = key, value = value)
            CapabilityDispatchResult(
                replyJson = successReplyJson(
                    requestId = requestId,
                    data = buildJsonObject {
                        put("key", key)
                        put("saved", true)
                    },
                ),
            )
        } catch (e: Exception) {
            CapabilityDispatchResult(
                replyJson = errorReplyJson(
                    requestId = requestId,
                    code = "STORAGE_ERROR",
                    message = e.message ?: "Failed to write isolated storage",
                ),
            )
        }
    }

    private fun handleStorageGet(
        appId: String,
        requestId: String,
        payload: JsonObject,
    ): CapabilityDispatchResult {
        val key = payload.stringOrNull("key")
        if (key.isNullOrBlank()) {
            return CapabilityDispatchResult(
                replyJson = errorReplyJson(
                    requestId = requestId,
                    code = "INVALID_PAYLOAD",
                    message = "STORAGE_GET requires non-blank 'key'",
                ),
            )
        }

        return try {
            val value = isolatedStorage.get(appId = appId, key = key)
            CapabilityDispatchResult(
                replyJson = successReplyJson(
                    requestId = requestId,
                    data = buildJsonObject {
                        put("key", key)
                        put("found", value != null)
                        if (value != null) {
                            put("value", value)
                        } else {
                            put("value", JsonNull)
                        }
                    },
                ),
            )
        } catch (e: Exception) {
            CapabilityDispatchResult(
                replyJson = errorReplyJson(
                    requestId = requestId,
                    code = "STORAGE_ERROR",
                    message = e.message ?: "Failed to read isolated storage",
                ),
            )
        }
    }

    private fun handleSaveImage(
        appId: String,
        requestId: String,
        payload: JsonObject,
    ): CapabilityDispatchResult {
        val base64 = payload.stringOrNull("base64") ?: payload.stringOrNull("dataUrl")
        val fileName = payload.stringOrNull("fileName")
        if (base64.isNullOrBlank()) {
            return CapabilityDispatchResult(
                replyJson = errorReplyJson(
                    requestId = requestId,
                    code = "INVALID_PAYLOAD",
                    message = "SAVE_IMAGE requires non-blank 'base64' (or 'dataUrl')",
                ),
            )
        }

        return try {
            val saved = mediaStoreSaver.saveBase64Png(
                appId = appId,
                base64Input = base64,
                requestedFileName = fileName,
            )
            CapabilityDispatchResult(
                replyJson = successReplyJson(
                    requestId = requestId,
                    data = buildJsonObject {
                        put("uri", saved.uri)
                        put("displayName", saved.displayName)
                        put("byteSize", saved.byteSize)
                    },
                ),
            )
        } catch (e: Exception) {
            CapabilityDispatchResult(
                replyJson = errorReplyJson(
                    requestId = requestId,
                    code = "IMAGE_SAVE_FAILED",
                    message = e.message ?: "Failed to save PNG image",
                ),
            )
        }
    }

    private fun handleShowToast(
        requestId: String,
        payload: JsonObject,
    ): CapabilityDispatchResult {
        val message = payload.stringOrNull("message")
        if (message.isNullOrBlank()) {
            return CapabilityDispatchResult(
                replyJson = errorReplyJson(
                    requestId = requestId,
                    code = "INVALID_PAYLOAD",
                    message = "SHOW_TOAST requires non-blank 'message'",
                ),
            )
        }

        return CapabilityDispatchResult(
            replyJson = successReplyJson(
                requestId = requestId,
                data = buildJsonObject {
                    put("shown", true)
                },
            ),
            toastMessage = message,
        )
    }

    private fun parsePayloadObject(payload: String): JsonObject? {
        if (payload.isBlank()) return JsonObject(emptyMap())
        return runCatching {
            val element: JsonElement = json.parseToJsonElement(payload)
            element.jsonObject
        }.getOrNull()
    }

    private fun successReplyJson(
        requestId: String,
        data: JsonObject,
    ): String {
        val envelope = buildJsonObject {
            put("requestId", requestId)
            put("ok", true)
            put("data", data)
        }
        return json.encodeToString(JsonObject.serializer(), envelope)
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.contentOrNull else null
    }
}
