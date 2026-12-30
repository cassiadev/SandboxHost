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
