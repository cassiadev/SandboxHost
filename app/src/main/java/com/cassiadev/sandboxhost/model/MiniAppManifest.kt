package com.cassiadev.sandboxhost.model

enum class RuntimeType {
    WEB_HTML,
    REACT_NATIVE,
}

data class MiniAppManifest(
    val appId: String,
    val title: String,
    val runtimeType: RuntimeType,
    val entryPoint: String,
)

data class RuntimeTerminationReason(
    val didCrash: Boolean,
    val detail: String,
)

enum class SecurityBlockCategory(val displayLabel: String) {
    CSP_POLICY("CSP 정책 차단"),
    EXTERNAL_REQUEST("외부 통신 403"),
    SCHEME_OR_NAVIGATION("스킴·이동 차단"),
    PATH_TRAVERSAL("경로 탈출 차단"),
    LOCAL_RESOURCE("로컬 리소스 차단"),
    BRIDGE_SECURITY("브릿지 보안 차단"),
}
