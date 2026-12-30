package com.cassiadev.sandboxhost.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cassiadev.sandboxhost.capability.CapabilityDispatcher
import com.cassiadev.sandboxhost.contract.BlockedSecurityEvent
import com.cassiadev.sandboxhost.contract.HostEffect
import com.cassiadev.sandboxhost.contract.HostIntent
import com.cassiadev.sandboxhost.contract.HostUiState
import com.cassiadev.sandboxhost.contract.MiniAppPhase
import com.cassiadev.sandboxhost.contract.SecurityEventClassifier
import com.cassiadev.sandboxhost.model.MiniAppManifest
import com.cassiadev.sandboxhost.model.RuntimeTerminationReason
import com.cassiadev.sandboxhost.model.RuntimeType
import com.cassiadev.sandboxhost.registry.MiniAppRegistry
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class HostReduction(
    val state: HostUiState,
    val effects: List<HostEffect> = emptyList(),
    val invalidateSession: Boolean = false,
)

internal object HostReducer {

    private const val MAX_RETAINED_BLOCKED_EVENTS = 50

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
                    runtimeGeneration = state.runtimeGeneration + 1,
                    blockedRequestCount = 0,
                    blockedEvents = emptyList(),
                    isCapabilityBusy = false,
                ),
                effects = listOf(HostEffect.MountRuntime(manifest)),
                invalidateSession = true,
            )

            RuntimeType.REACT_NATIVE -> HostReduction(
                state = state.copy(
                    phase = MiniAppPhase.UnsupportedRuntime(manifest),
                    blockedRequestCount = 0,
                    blockedEvents = emptyList(),
                    isCapabilityBusy = false,
                ),
                effects = emptyList(),
                invalidateSession = true,
            )
        }
    }

    fun reduceCloseMiniApp(
        state: HostUiState,
    ): HostReduction {
        if (state.phase == MiniAppPhase.Idle) {
            return HostReduction(state = state)
        }
        return HostReduction(
            state = state.copy(
                phase = MiniAppPhase.Idle,
                blockedRequestCount = 0,
                blockedEvents = emptyList(),
                isCapabilityBusy = false,
            ),
            invalidateSession = true,
        )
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
        event: BlockedSecurityEvent,
    ): HostReduction {
        val updatedEvents = (listOf(event) + state.blockedEvents).take(MAX_RETAINED_BLOCKED_EVENTS)
        return HostReduction(
            state = state.copy(
                blockedRequestCount = updatedEvents.size,
                blockedEvents = updatedEvents,
            ),
        )
    }

    fun reduceDismissBlockedEvent(
        state: HostUiState,
        eventId: Long,
    ): HostReduction {
        val remaining = state.blockedEvents.filterNot { it.id == eventId }
        return HostReduction(
            state = state.copy(
                blockedRequestCount = remaining.size,
                blockedEvents = remaining,
            ),
        )
    }

    fun reduceBringBlockedEventToFront(
        state: HostUiState,
        eventId: Long,
    ): HostReduction {
        val target = state.blockedEvents.firstOrNull { it.id == eventId }
            ?: return HostReduction(state = state)
        val reordered = listOf(target) + state.blockedEvents.filterNot { it.id == eventId }
        return HostReduction(
            state = state.copy(blockedEvents = reordered),
        )
    }

    fun reduceClearBlockedEvents(
        state: HostUiState,
    ): HostReduction {
        return HostReduction(
            state = state.copy(
                blockedRequestCount = 0,
                blockedEvents = emptyList(),
            ),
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
                runtimeGeneration = state.runtimeGeneration + 1,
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
    private val clockMillis: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        HostUiState(availableApps = registry.getAll()),
    )
    val uiState: StateFlow<HostUiState> = _uiState.asStateFlow()

    // Channel.UNLIMITED ensures trySend never suspends or reorders burst effects.
    private val _effects = Channel<HostEffect>(Channel.UNLIMITED)
    val effects: Flow<HostEffect> = _effects.receiveAsFlow()

    // Serializes synchronous state/session updates so future Phase 2 RN TurboModule
    // background-thread calls cannot race with Main-thread UI intents.
    private val stateLock = Any()
    private var runtimeSessionId: Long = 0L
    private var nextBlockedEventId: Long = 0L
    private var inFlightCapabilities: Int = 0
    private val activeCapabilityJobs: MutableSet<Job> = mutableSetOf()

    fun onIntent(intent: HostIntent) {
        when (intent) {
            is HostIntent.LaunchApp -> applyReductionLocked { state ->
                HostReducer.reduceLaunchApp(
                    state = state,
                    appId = intent.appId,
                    manifest = registry.findById(intent.appId),
                )
            }

            HostIntent.CloseMiniApp -> applyReductionLocked { state ->
                HostReducer.reduceCloseMiniApp(state)
            }

            is HostIntent.RuntimeReady -> applyReductionLocked { state ->
                HostReducer.reduceRuntimeReady(
                    state = state,
                    appId = intent.appId,
                )
            }

            is HostIntent.SecurityEventBlocked -> applyReductionLocked { state ->
                val activeManifest = state.phase.activeRuntimeManifestOrNull
                    ?: return@applyReductionLocked HostReduction(state = state)
                nextBlockedEventId += 1L
                val event = BlockedSecurityEvent(
                    id = nextBlockedEventId,
                    appId = activeManifest.appId,
                    target = SecurityEventClassifier.cleanTarget(intent.target),
                    category = intent.category,
                    detail = intent.detail,
                    timestampMillis = clockMillis(),
                )
                HostReducer.reduceSecurityEventBlocked(
                    state = state,
                    event = event,
                )
            }

            is HostIntent.DismissBlockedEvent -> applyReductionLocked { state ->
                HostReducer.reduceDismissBlockedEvent(
                    state = state,
                    eventId = intent.eventId,
                )
            }

            is HostIntent.BringBlockedEventToFront -> applyReductionLocked { state ->
                HostReducer.reduceBringBlockedEventToFront(
                    state = state,
                    eventId = intent.eventId,
                )
            }

            HostIntent.ClearBlockedEvents -> applyReductionLocked { state ->
                HostReducer.reduceClearBlockedEvents(state)
            }

            is HostIntent.CapabilityRequested -> handleCapabilityRequested(intent)

            is HostIntent.RuntimeTerminated -> applyReductionLocked { state ->
                HostReducer.reduceRuntimeTerminated(
                    state = state,
                    reason = intent.reason,
                )
            }

            HostIntent.RecoverRuntime -> applyReductionLocked { state ->
                HostReducer.reduceRecoverRuntime(state)
            }
        }
    }

    private fun applyReductionLocked(reducer: (HostUiState) -> HostReduction) {
        val jobsToCancel: List<Job>
        synchronized(stateLock) {
            val reduction = reducer(_uiState.value)
            jobsToCancel = if (reduction.invalidateSession) {
                invalidateRuntimeSessionLocked()
            } else {
                emptyList()
            }
            _uiState.value = reduction.state
            reduction.effects.forEach(::emitEffect)
        }
        jobsToCancel.forEach { it.cancel() }
    }

    private fun handleCapabilityRequested(intent: HostIntent.CapabilityRequested) {
        val activeManifest: MiniAppManifest
        val capturedSessionId: Long
        synchronized(stateLock) {
            val candidate = _uiState.value.phase.activeRuntimeManifestOrNull
            if (candidate == null) {
                val errorJson = capabilityDispatcher.errorReplyJson(
                    requestId = intent.requestId,
                    code = "NO_ACTIVE_APP",
                    message = "No active mini-app runtime available to execute ${intent.action}",
                )
                emitEffect(HostEffect.DeliverCapabilityReply(intent.requestId, errorJson))
                return
            }
            activeManifest = candidate
            capturedSessionId = runtimeSessionId
            inFlightCapabilities += 1
            _uiState.value = HostReducer.reduceCapabilityBusy(_uiState.value, isBusy = true)
        }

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

                synchronized(stateLock) {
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
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                synchronized(stateLock) {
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
                }
            } finally {
                synchronized(stateLock) {
                    if (currentJob != null) {
                        activeCapabilityJobs.remove(currentJob)
                    }
                    if (capturedSessionId == runtimeSessionId) {
                        inFlightCapabilities = (inFlightCapabilities - 1).coerceAtLeast(0)
                        _uiState.value = HostReducer.reduceCapabilityBusy(
                            _uiState.value,
                            isBusy = inFlightCapabilities > 0,
                        )
                    }
                }
            }
        }

        val shouldStart = synchronized(stateLock) {
            if (capturedSessionId == runtimeSessionId) {
                activeCapabilityJobs.add(launchedJob)
                true
            } else {
                false
            }
        }
        if (shouldStart) {
            launchedJob.start()
        } else {
            launchedJob.cancel()
        }
    }

    private fun invalidateRuntimeSessionLocked(): List<Job> {
        runtimeSessionId += 1L
        inFlightCapabilities = 0
        val jobsSnapshot = activeCapabilityJobs.toList()
        activeCapabilityJobs.clear()
        return jobsSnapshot
    }

    private fun emitEffect(effect: HostEffect) {
        _effects.trySend(effect)
    }
}
