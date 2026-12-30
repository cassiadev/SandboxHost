package com.cassiadev.sandboxhost.contract

import com.cassiadev.sandboxhost.model.MiniAppManifest
import com.cassiadev.sandboxhost.model.RuntimeTerminationReason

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
    val blockedRequestCount: Int = 0,
    val isCapabilityBusy: Boolean = false,
)

sealed interface HostIntent {
    data class LaunchApp(val appId: String) : HostIntent
    data class RuntimeReady(val appId: String) : HostIntent
    data class SecurityEventBlocked(val target: String) : HostIntent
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
