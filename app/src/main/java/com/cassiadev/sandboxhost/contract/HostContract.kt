package com.cassiadev.sandboxhost.contract

import com.cassiadev.sandboxhost.model.MiniAppManifest
import com.cassiadev.sandboxhost.model.RuntimeTerminationReason

enum class SecurityBlockCategory(val displayLabel: String) {
    CSP_POLICY("CSP 정책 차단"),
    EXTERNAL_REQUEST("외부 통신 403"),
    SCHEME_OR_NAVIGATION("스킴·이동 차단"),
    PATH_TRAVERSAL("경로 탈출 차단"),
    LOCAL_RESOURCE("로컬 리소스 차단"),
    BRIDGE_SECURITY("브릿지 보안 차단"),
}

data class BlockedSecurityEvent(
    val id: Long,
    val appId: String,
    val target: String,
    val category: SecurityBlockCategory,
    val detail: String,
    val timestampMillis: Long,
)

object SecurityEventClassifier {
    fun classify(rawTarget: String): SecurityBlockCategory {
        val lower = rawTarget.lowercase()
        return when {
            lower.startsWith("csp:") -> SecurityBlockCategory.CSP_POLICY
            lower.startsWith("path-traversal:") -> SecurityBlockCategory.PATH_TRAVERSAL
            lower.startsWith("local-resource:") -> SecurityBlockCategory.LOCAL_RESOURCE
            lower.startsWith("bridge:") -> SecurityBlockCategory.BRIDGE_SECURITY
            lower.startsWith("nav:") ||
                lower.startsWith("intent:") ||
                lower.startsWith("tel:") ||
                lower.startsWith("file:") ||
                lower.startsWith("javascript:") -> SecurityBlockCategory.SCHEME_OR_NAVIGATION
            else -> SecurityBlockCategory.EXTERNAL_REQUEST
        }
    }

    private val INTERNAL_PREFIXES = listOf(
        "csp:",
        "path-traversal:",
        "local-resource:",
        "bridge:",
        "nav:",
    )

    fun cleanTarget(rawTarget: String): String {
        val matchedPrefix = INTERNAL_PREFIXES.firstOrNull { prefix ->
            rawTarget.startsWith(prefix, ignoreCase = true)
        }
        val stripped = if (matchedPrefix != null) {
            rawTarget.substring(matchedPrefix.length)
        } else {
            rawTarget
        }
        return stripped.trim()
    }

    fun describe(rawTarget: String, category: SecurityBlockCategory): String {
        return when (category) {
            SecurityBlockCategory.CSP_POLICY ->
                "응답 헤더 Content-Security-Policy(connect-src 'none' / default-src 'self')가 렌더러 단계에서 외부 데이터 유출을 선제 차단했습니다."
            SecurityBlockCategory.EXTERNAL_REQUEST ->
                "shouldInterceptRequest가 허용된 가상 Origin 외의 외부 요청을 HTTP 403 빈 응답으로 차단했습니다."
            SecurityBlockCategory.SCHEME_OR_NAVIGATION ->
                "shouldOverrideUrlLoading이 외부 도메인 이동 또는 위험 스킴(intent://, tel:, file:// 등) 실행을 차단했습니다."
            SecurityBlockCategory.PATH_TRAVERSAL ->
                "Path Traversal(../, %2e%2e 등) 또는 미니앱 루트 밖 경로 접근 시도를 차단해 타 미니앱 에셋 유출을 방지했습니다."
            SecurityBlockCategory.LOCAL_RESOURCE ->
                "HTTPS 가상 Origin에서 로컬 파일(file://) 리소스를 열려는 시도가 브라우저 보안 정책에 의해 차단되었습니다."
            SecurityBlockCategory.BRIDGE_SECURITY ->
                "WebMessageBridge가 메인 프레임이 아니거나 허용 Origin이 일치하지 않는 브릿지 메시지를 거부했습니다."
        }
    }
}

sealed interface MiniAppPhase {
    data object Idle : MiniAppPhase
    data class Loading(val manifest: MiniAppManifest) : MiniAppPhase
    data class Running(val manifest: MiniAppManifest) : MiniAppPhase
    data class Crashed(
        val manifest: MiniAppManifest,
        val reason: RuntimeTerminationReason,
    ) : MiniAppPhase
    data class UnsupportedRuntime(val manifest: MiniAppManifest) : MiniAppPhase

    val manifestOrNull: MiniAppManifest?
        get() = when (this) {
            Idle -> null
            is Loading -> manifest
            is Running -> manifest
            is Crashed -> manifest
            is UnsupportedRuntime -> manifest
        }

    val activeRuntimeManifestOrNull: MiniAppManifest?
        get() = when (this) {
            is Loading -> manifest
            is Running -> manifest
            Idle, is Crashed, is UnsupportedRuntime -> null
        }
}

data class HostUiState(
    val availableApps: List<MiniAppManifest> = emptyList(),
    val phase: MiniAppPhase = MiniAppPhase.Idle,
    val runtimeGeneration: Int = 0,
    val blockedRequestCount: Int = 0,
    val blockedEvents: List<BlockedSecurityEvent> = emptyList(),
    val isCapabilityBusy: Boolean = false,
)

sealed interface HostIntent {
    data class LaunchApp(val appId: String) : HostIntent
    data object CloseMiniApp : HostIntent
    data class RuntimeReady(val appId: String) : HostIntent
    data class SecurityEventBlocked(
        val target: String,
        val category: SecurityBlockCategory = SecurityEventClassifier.classify(target),
        val detail: String = SecurityEventClassifier.describe(target, category),
    ) : HostIntent
    data class DismissBlockedEvent(val eventId: Long) : HostIntent
    data class BringBlockedEventToFront(val eventId: Long) : HostIntent
    data object ClearBlockedEvents : HostIntent
    data class CapabilityRequested(
        val requestId: String,
        val action: String,
        val payload: String,
    ) : HostIntent
    data class RuntimeTerminated(val reason: RuntimeTerminationReason) : HostIntent
    data object RecoverRuntime : HostIntent
}

sealed interface HostEffect {
    data class MountRuntime(val manifest: MiniAppManifest) : HostEffect
    data class RemountRuntime(val manifest: MiniAppManifest) : HostEffect
    data class DeliverCapabilityReply(
        val requestId: String,
        val jsonResult: String,
    ) : HostEffect
    data class ShowToast(val message: String) : HostEffect
}
