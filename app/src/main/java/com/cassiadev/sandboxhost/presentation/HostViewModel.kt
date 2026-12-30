package com.cassiadev.sandboxhost.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cassiadev.sandboxhost.capability.CapabilityDispatcher
import com.cassiadev.sandboxhost.contract.HostEffect
import com.cassiadev.sandboxhost.contract.HostIntent
import com.cassiadev.sandboxhost.contract.HostUiState
import com.cassiadev.sandboxhost.contract.MiniAppPhase
import com.cassiadev.sandboxhost.model.MiniAppManifest
import com.cassiadev.sandboxhost.model.RuntimeTerminationReason
import com.cassiadev.sandboxhost.model.RuntimeType
import com.cassiadev.sandboxhost.registry.MiniAppRegistry
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class HostReduction(
    val state: HostUiState,
    val effects: List<HostEffect> = emptyList(),
    val invalidateSession: Boolean = false,
)

internal object HostReducer {

    fun reduceLaunchApp(
        state: HostUiState,
        appId: String,
        manifest: MiniAppManifest?,
    ): HostReduction {
        if (manifest == null) {
            return HostReduction(
                state = state,
                effects = listOf(HostEffect.ShowToast("Unknown mini-app: $appId")),
            )
        }

        return when (manifest.runtimeType) {
            RuntimeType.WEB_HTML -> HostReduction(
                state = state.copy(
                    phase = MiniAppPhase.Loading(manifest),
                    blockedRequestCount = 0,
                    isCapabilityBusy = false,
                ),
                effects = listOf(HostEffect.MountRuntime(manifest)),
                invalidateSession = true,
            )

            RuntimeType.REACT_NATIVE -> HostReduction(
                state = state.copy(
                    phase = MiniAppPhase.UnsupportedRuntime(manifest),
                    blockedRequestCount = 0,
                    isCapabilityBusy = false,
                ),
                effects = emptyList(),
                invalidateSession = true,
            )
        }
    }

    fun reduceRuntimeReady(
        state: HostUiState,
        appId: String,
    ): HostReduction {
        val currentPhase = state.phase
        if (currentPhase !is MiniAppPhase.Loading || currentPhase.manifest.appId != appId) {
            return HostReduction(state = state)
        }
        return HostReduction(
            state = state.copy(phase = MiniAppPhase.Running(currentPhase.manifest)),
        )
    }

    fun reduceSecurityEventBlocked(
        state: HostUiState,
    ): HostReduction {
        return HostReduction(
            state = state.copy(blockedRequestCount = state.blockedRequestCount + 1),
        )
    }

    fun reduceRuntimeTerminated(
        state: HostUiState,
        reason: RuntimeTerminationReason,
    ): HostReduction {
        val manifest = when (val phase = state.phase) {
            is MiniAppPhase.Loading -> phase.manifest
            is MiniAppPhase.Running -> phase.manifest
            is MiniAppPhase.Crashed -> phase.manifest
            MiniAppPhase.Idle, is MiniAppPhase.UnsupportedRuntime -> return HostReduction(state = state)
        }

        return HostReduction(
            state = state.copy(
                phase = MiniAppPhase.Crashed(manifest = manifest, reason = reason),
                isCapabilityBusy = false,
            ),
            invalidateSession = true,
        )
    }

    fun reduceRecoverRuntime(
        state: HostUiState,
    ): HostReduction {
        val crashedPhase = state.phase as? MiniAppPhase.Crashed ?: return HostReduction(state = state)
        return HostReduction(
            state = state.copy(
                phase = MiniAppPhase.Loading(crashedPhase.manifest),
                isCapabilityBusy = false,
            ),
            effects = listOf(HostEffect.RemountRuntime(crashedPhase.manifest)),
            invalidateSession = true,
        )
    }

    fun reduceCapabilityBusy(
        state: HostUiState,
        isBusy: Boolean,
    ): HostUiState = state.copy(isCapabilityBusy = isBusy)
}

/**
 * Pure MVI state machine (StateFlow + Channel) decoupled from any WebView/RN runtime handle.
 */
class HostViewModel(
    private val registry: MiniAppRegistry,
    private val capabilityDispatcher: CapabilityDispatcher,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        HostUiState(availableApps = registry.getAll()),
    )
    val uiState: StateFlow<HostUiState> = _uiState.asStateFlow()

    private val _effects = Channel<HostEffect>(Channel.BUFFERED)
    val effects: Flow<HostEffect> = _effects.receiveAsFlow()

    private var runtimeSessionId: Long = 0L
    private var inFlightCapabilities: Int = 0
    private val activeCapabilityJobs: MutableSet<Job> =
        Collections.synchronizedSet(mutableSetOf())

    fun onIntent(intent: HostIntent) {
        when (intent) {
            is HostIntent.LaunchApp -> applyReduction(
                HostReducer.reduceLaunchApp(
                    state = _uiState.value,
                    appId = intent.appId,
                    manifest = registry.findById(intent.appId),
                ),
            )

            is HostIntent.RuntimeReady -> applyReduction(
                HostReducer.reduceRuntimeReady(
                    state = _uiState.value,
                    appId = intent.appId,
                ),
            )

            is HostIntent.SecurityEventBlocked -> applyReduction(
                HostReducer.reduceSecurityEventBlocked(_uiState.value),
            )

            is HostIntent.CapabilityRequested -> handleCapabilityRequested(intent)

            is HostIntent.RuntimeTerminated -> applyReduction(
                HostReducer.reduceRuntimeTerminated(
                    state = _uiState.value,
                    reason = intent.reason,
                ),
            )

            HostIntent.RecoverRuntime -> applyReduction(
                HostReducer.reduceRecoverRuntime(_uiState.value),
            )
        }
    }

    private fun applyReduction(reduction: HostReduction) {
        if (reduction.invalidateSession) {
            invalidateRuntimeSession()
        }
        _uiState.value = reduction.state
        reduction.effects.forEach(::emitEffect)
    }

    private fun handleCapabilityRequested(intent: HostIntent.CapabilityRequested) {
        val activeManifest = _uiState.value.phase.activeRuntimeManifestOrNull
        if (activeManifest == null) {
            val errorJson = capabilityDispatcher.errorReplyJson(
                requestId = intent.requestId,
                code = "NO_ACTIVE_APP",
                message = "No active mini-app runtime available to execute ${intent.action}",
            )
            emitEffect(HostEffect.DeliverCapabilityReply(intent.requestId, errorJson))
            return
        }

        val capturedSessionId = runtimeSessionId
        inFlightCapabilities += 1
        _uiState.update { HostReducer.reduceCapabilityBusy(it, isBusy = true) }

        val launchedJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                val dispatchResult = withContext(ioDispatcher) {
                    capabilityDispatcher.dispatch(
                        appId = activeManifest.appId,
                        requestId = intent.requestId,
                        action = intent.action,
                        payload = intent.payload,
                    )
                }

                if (capturedSessionId == runtimeSessionId) {
                    dispatchResult.toastMessage?.let { message ->
                        emitEffect(HostEffect.ShowToast(message))
                    }
                    emitEffect(
                        HostEffect.DeliverCapabilityReply(
                            requestId = intent.requestId,
                            jsonResult = dispatchResult.replyJson,
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (capturedSessionId == runtimeSessionId) {
                    val errorJson = capabilityDispatcher.errorReplyJson(
                        requestId = intent.requestId,
                        code = "INTERNAL_ERROR",
                        message = e.message ?: "Unexpected capability execution failure",
                    )
                    emitEffect(
                        HostEffect.DeliverCapabilityReply(
                            requestId = intent.requestId,
                            jsonResult = errorJson,
                        ),
                    )
                }
            } finally {
                if (currentJob != null) {
                    activeCapabilityJobs.remove(currentJob)
                }
                if (capturedSessionId == runtimeSessionId) {
                    inFlightCapabilities = (inFlightCapabilities - 1).coerceAtLeast(0)
                    _uiState.update {
                        HostReducer.reduceCapabilityBusy(it, isBusy = inFlightCapabilities > 0)
                    }
                }
            }
        }
        activeCapabilityJobs.add(launchedJob)
        launchedJob.start()
    }

    private fun invalidateRuntimeSession() {
        runtimeSessionId += 1L
        inFlightCapabilities = 0
        val jobsSnapshot = synchronized(activeCapabilityJobs) {
            activeCapabilityJobs.toList().also { activeCapabilityJobs.clear() }
        }
        jobsSnapshot.forEach { it.cancel() }
    }

    private fun emitEffect(effect: HostEffect) {
        val result = _effects.trySend(effect)
        if (!result.isSuccess) {
            viewModelScope.launch {
                _effects.send(effect)
            }
        }
    }
}
