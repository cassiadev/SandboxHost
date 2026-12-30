package com.cassiadev.sandboxhost.runtime.web

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.cassiadev.sandboxhost.contract.SecurityBlockCategory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal data class ParsedBridgeRequest(
    val requestId: String,
    val action: String,
    val payloadJson: String,
)

internal enum class PendingReplyRegistration {
    ACCEPTED,
    DUPLICATE_REQUEST_ID,
    CAPACITY_EXCEEDED,
}

internal class PendingReplyRegistry<T : Any>(
    private val maxPending: Int,
) {
    private val lock = Any()
    private val entries = HashMap<String, T>()

    fun register(requestId: String, reply: T): PendingReplyRegistration = synchronized(lock) {
        if (entries.containsKey(requestId)) {
            return PendingReplyRegistration.DUPLICATE_REQUEST_ID
        }
        if (entries.size >= maxPending) {
            return PendingReplyRegistration.CAPACITY_EXCEEDED
        }
        entries[requestId] = reply
        PendingReplyRegistration.ACCEPTED
    }

    fun consume(requestId: String): T? = synchronized(lock) {
        entries.remove(requestId)
    }

    fun clear() = synchronized(lock) {
        entries.clear()
    }

    fun size(): Int = synchronized(lock) {
        entries.size
    }
}

internal object WebBridgeMessageParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(rawMessage: String?): ParsedBridgeRequest? {
        if (rawMessage.isNullOrBlank()) return null

        val root = try {
            json.parseToJsonElement(rawMessage).jsonObject
        } catch (_: Exception) {
            return null
        }

        val requestId = (root["requestId"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.trim()
            .orEmpty()
        val action = (root["action"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.trim()
            .orEmpty()

        if (requestId.isEmpty() || action.isEmpty()) return null

        val payloadJson = when (val payloadElement = root["payload"]) {
            null -> "{}"
            is JsonPrimitive -> {
                if (payloadElement.isString) payloadElement.content else return null
            }
            is JsonObject -> json.encodeToString(JsonElement.serializer(), payloadElement)
            else -> return null
        }

        return ParsedBridgeRequest(
            requestId = requestId,
            action = action,
            payloadJson = payloadJson,
        )
    }

    fun errorJson(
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

    fun invalidMessageErrorJson(message: String): String =
        errorJson(
            requestId = "",
            code = "INVALID_BRIDGE_MESSAGE",
            message = message,
        )
}

/**
 * Safe WebView message bridge built strictly on [WebViewCompat.addWebMessageListener]
 * (never `@JavascriptInterface`).
 *
 * Accepts messages only when `isMainFrame == true` and `sourceOrigin` exactly matches
 * the mini-app's virtual origin `https://{appId}.sandboxhost.local`.
 * Always clears [pendingReplies] on detach/remount/disposal.
 */
class WebMessageBridge(
    private val appId: String,
    private val onCapabilityRequested: (requestId: String, action: String, payload: String) -> Unit,
    private val onSecurityEventBlocked: (target: String, category: SecurityBlockCategory) -> Unit,
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
) {
    private val allowedOrigin: String = SandboxPolicy.allowedOrigin(appId)
    private val pendingReplies = PendingReplyRegistry<JavaScriptReplyProxy>(MAX_PENDING_REPLIES)
    private val callbackToken = Any()

    @Volatile
    private var detached: Boolean = false

    private val messageListener =
        WebViewCompat.WebMessageListener { _, message, sourceOrigin, isMainFrame, replyProxy ->
            if (detached) return@WebMessageListener

            if (!isMainFrame) {
                postToMain {
                    onSecurityEventBlocked("non-main-frame:$sourceOrigin", SecurityBlockCategory.BRIDGE_SECURITY)
                }
                return@WebMessageListener
            }

            if (!sourceOrigin.toString().equals(allowedOrigin, ignoreCase = true)) {
                postToMain {
                    onSecurityEventBlocked("origin-mismatch:$sourceOrigin", SecurityBlockCategory.BRIDGE_SECURITY)
                }
                return@WebMessageListener
            }

            val parsed = WebBridgeMessageParser.parse(message.data)
            if (parsed == null) {
                safePostReply(
                    replyProxy,
                    WebBridgeMessageParser.invalidMessageErrorJson(
                        "Bridge message must be JSON containing non-blank 'requestId' and 'action'",
                    ),
                )
                return@WebMessageListener
            }

            when (pendingReplies.register(parsed.requestId, replyProxy)) {
                PendingReplyRegistration.DUPLICATE_REQUEST_ID -> {
                    safePostReply(
                        replyProxy,
                        WebBridgeMessageParser.errorJson(
                            requestId = parsed.requestId,
                            code = "DUPLICATE_REQUEST_ID",
                            message = "A bridge request with requestId '${parsed.requestId}' is already in flight",
                        ),
                    )
                    return@WebMessageListener
                }

                PendingReplyRegistration.CAPACITY_EXCEEDED -> {
                    safePostReply(
                        replyProxy,
                        WebBridgeMessageParser.errorJson(
                            requestId = parsed.requestId,
                            code = "TOO_MANY_REQUESTS",
                            message = "Too many pending bridge requests",
                        ),
                    )
                    return@WebMessageListener
                }

                PendingReplyRegistration.ACCEPTED -> Unit
            }

            postToMain {
                onCapabilityRequested(parsed.requestId, parsed.action, parsed.payloadJson)
            }
        }

    fun attach(webView: WebView): Boolean {
        detached = false
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            return false
        }
        WebViewCompat.addWebMessageListener(
            webView,
            BRIDGE_NAME,
            setOf(allowedOrigin),
            messageListener,
        )
        return true
    }

    fun deliverReply(requestId: String, jsonResult: String) {
        if (detached) return
        val replyProxy = pendingReplies.consume(requestId) ?: return
        postToMain {
            safePostReply(replyProxy, jsonResult)
        }
    }

    fun clearPendingReplies() {
        pendingReplies.clear()
    }

    fun detach(webView: WebView?) {
        detached = true
        pendingReplies.clear()
        mainHandler.removeCallbacksAndMessages(callbackToken)
        if (webView != null && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            try {
                WebViewCompat.removeWebMessageListener(webView, BRIDGE_NAME)
            } catch (_: Throwable) {
                // WebView may already be destroyed or detached.
            }
        }
    }

    private fun safePostReply(replyProxy: JavaScriptReplyProxy, jsonResult: String) {
        try {
            replyProxy.postMessage(jsonResult)
        } catch (_: Throwable) {
            // Renderer may have terminated before the reply could be delivered.
        }
    }

    private fun postToMain(block: () -> Unit) {
        if (detached) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!detached) {
                block()
            }
        } else {
            mainHandler.postAtTime(
                {
                    if (!detached) {
                        block()
                    }
                },
                callbackToken,
                SystemClock.uptimeMillis(),
            )
        }
    }

    companion object {
        const val BRIDGE_NAME = "SandboxHostBridge"
        internal const val MAX_PENDING_REPLIES = 128
    }
}
