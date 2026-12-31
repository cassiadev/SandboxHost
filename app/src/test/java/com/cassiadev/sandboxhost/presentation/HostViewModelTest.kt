package com.cassiadev.sandboxhost.presentation

import app.cash.turbine.test
import com.cassiadev.sandboxhost.capability.CapabilityAction
import com.cassiadev.sandboxhost.capability.CapabilityDispatcher
import com.cassiadev.sandboxhost.capability.FakePendingImageStore
import com.cassiadev.sandboxhost.capability.InMemoryKeyValueStore
import com.cassiadev.sandboxhost.capability.IsolatedStorage
import com.cassiadev.sandboxhost.capability.MediaStoreSaver
import com.cassiadev.sandboxhost.contract.HostEffect
import com.cassiadev.sandboxhost.contract.HostIntent
import com.cassiadev.sandboxhost.contract.MiniAppPhase
import com.cassiadev.sandboxhost.model.RuntimeTerminationReason
import com.cassiadev.sandboxhost.model.RuntimeType
import com.cassiadev.sandboxhost.model.SecurityBlockCategory
import com.cassiadev.sandboxhost.registry.BuiltInMiniAppRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HostViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var registry: BuiltInMiniAppRegistry
    private lateinit var viewModel: HostViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        registry = BuiltInMiniAppRegistry()
        val dispatcher = CapabilityDispatcher(
            isolatedStorage = IsolatedStorage(InMemoryKeyValueStore()),
            mediaStoreSaver = MediaStoreSaver(FakePendingImageStore()),
        )
        viewModel = HostViewModel(
            registry = registry,
            capabilityDispatcher = dispatcher,
            ioDispatcher = testDispatcher,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun initialStateExposesBuiltInAppsInIdlePhase() {
        val state = viewModel.uiState.value
        assertEquals(3, state.availableApps.size)
        assertEquals(listOf("qa-lab", "qa-lab-b", "rn-demo-placeholder"), state.availableApps.map { it.appId })
        assertEquals(MiniAppPhase.Idle, state.phase)
        assertEquals(0, state.blockedRequestCount)
        assertFalse(state.isCapabilityBusy)
    }

    @Test
    fun launchingWebHtmlAppTransitionsToLoadingEmitsMountAndBecomesRunningOnReady() = runTest(testDispatcher) {
        val qaLab = registry.findById("qa-lab")!!

        viewModel.effects.test {
            viewModel.onIntent(HostIntent.LaunchApp("qa-lab"))

            assertEquals(MiniAppPhase.Loading(qaLab), viewModel.uiState.value.phase)
            assertEquals(HostEffect.MountRuntime(qaLab), awaitItem())

            // Stale ready callback for another app must be ignored
            viewModel.onIntent(HostIntent.RuntimeReady("qa-lab-b"))
            assertEquals(MiniAppPhase.Loading(qaLab), viewModel.uiState.value.phase)

            viewModel.onIntent(HostIntent.RuntimeReady("qa-lab"))
            assertEquals(MiniAppPhase.Running(qaLab), viewModel.uiState.value.phase)

            expectNoEvents()
        }
    }

    @Test
    fun launchingReactNativeAppTransitionsToUnsupportedRuntimeWithoutMounting() = runTest(testDispatcher) {
        val rnDemo = registry.findById("rn-demo-placeholder")!!
        assertEquals(RuntimeType.REACT_NATIVE, rnDemo.runtimeType)

        viewModel.effects.test {
            viewModel.onIntent(HostIntent.LaunchApp("rn-demo-placeholder"))

            assertEquals(MiniAppPhase.UnsupportedRuntime(rnDemo), viewModel.uiState.value.phase)
            expectNoEvents()
        }
    }

    @Test
    fun securityEventBlockedAccumulatesCategorizedEventsAndSupportsStackManagement() = runTest(testDispatcher) {
        viewModel.onIntent(HostIntent.LaunchApp("qa-lab"))
        viewModel.onIntent(HostIntent.RuntimeReady("qa-lab"))

        viewModel.onIntent(
            HostIntent.SecurityEventBlocked(
                target = "Refused to connect to 'https://example.com/exfil'",
                category = SecurityBlockCategory.CSP_POLICY,
            ),
        )
        viewModel.onIntent(
            HostIntent.SecurityEventBlocked(
                target = "intent://settings#Intent;end",
                category = SecurityBlockCategory.SCHEME_OR_NAVIGATION,
            ),
        )
        viewModel.onIntent(
            HostIntent.SecurityEventBlocked(
                target = "https://qa-lab.sandboxhost.local/%252e%252e/qa-lab-b/index.html",
                category = SecurityBlockCategory.PATH_TRAVERSAL,
            ),
        )

        val stateAfterBlocks = viewModel.uiState.value
        assertEquals(3, stateAfterBlocks.blockedRequestCount)
        assertEquals(3, stateAfterBlocks.blockedEvents.size)
        // Newest blocked event sits at front (index 0)
        assertEquals(SecurityBlockCategory.PATH_TRAVERSAL, stateAfterBlocks.blockedEvents[0].category)
        assertEquals(
            "https://qa-lab.sandboxhost.local/%252e%252e/qa-lab-b/index.html",
            stateAfterBlocks.blockedEvents[0].target,
        )
        assertEquals(SecurityBlockCategory.SCHEME_OR_NAVIGATION, stateAfterBlocks.blockedEvents[1].category)
        assertEquals(SecurityBlockCategory.CSP_POLICY, stateAfterBlocks.blockedEvents[2].category)

        val oldestId = stateAfterBlocks.blockedEvents[2].id
        viewModel.onIntent(HostIntent.BringBlockedEventToFront(oldestId))
        assertEquals(oldestId, viewModel.uiState.value.blockedEvents.first().id)

        viewModel.onIntent(HostIntent.DismissBlockedEvent(oldestId))
        assertEquals(2, viewModel.uiState.value.blockedRequestCount)
        assertEquals(2, viewModel.uiState.value.blockedEvents.size)
        assertTrue(viewModel.uiState.value.blockedEvents.none { it.id == oldestId })

        viewModel.onIntent(HostIntent.ClearBlockedEvents)
        assertEquals(0, viewModel.uiState.value.blockedRequestCount)
        assertTrue(viewModel.uiState.value.blockedEvents.isEmpty())
    }

    @Test
    fun closeMiniAppReturnsToIdleLauncherAndCancelsInFlightCapabilities() = runTest(testDispatcher) {
        viewModel.effects.test {
            viewModel.onIntent(HostIntent.LaunchApp("qa-lab"))
            assertTrue(awaitItem() is HostEffect.MountRuntime)
            viewModel.onIntent(HostIntent.RuntimeReady("qa-lab"))
            viewModel.onIntent(HostIntent.SecurityEventBlocked("nav:https://example.com"))
            viewModel.onIntent(
                HostIntent.CapabilityRequested(
                    requestId = "in-flight-before-back",
                    action = CapabilityAction.SHOW_TOAST,
                    payload = """{"message":"should not deliver after exit"}""",
                ),
            )
            assertTrue(viewModel.uiState.value.isCapabilityBusy)

            viewModel.onIntent(HostIntent.CloseMiniApp)

            val state = viewModel.uiState.value
            assertEquals(MiniAppPhase.Idle, state.phase)
            assertEquals(0, state.blockedRequestCount)
            assertTrue(state.blockedEvents.isEmpty())
            assertFalse(state.isCapabilityBusy)

            advanceUntilIdle()
            expectNoEvents()
        }
    }

    @Test
    fun capabilityRequestEmitsReplyAndToastEffectsAndIsolatesStorageAcrossApps() = runTest(testDispatcher) {
        viewModel.effects.test {
            viewModel.onIntent(HostIntent.LaunchApp("qa-lab"))
            assertTrue(awaitItem() is HostEffect.MountRuntime)
            viewModel.onIntent(HostIntent.RuntimeReady("qa-lab"))

            // 1. STORAGE_SET in qa-lab
            viewModel.onIntent(
                HostIntent.CapabilityRequested(
                    requestId = "req-set-1",
                    action = CapabilityAction.STORAGE_SET,
                    payload = """{"key":"user_secret","value":"from-qa-lab"}""",
                ),
            )
            assertTrue(viewModel.uiState.value.isCapabilityBusy)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isCapabilityBusy)

            val setReply = awaitItem() as HostEffect.DeliverCapabilityReply
            assertEquals("req-set-1", setReply.requestId)
            assertTrue(json.parseToJsonElement(setReply.jsonResult).jsonObject["ok"]!!.jsonPrimitive.boolean)

            // 2. SHOW_TOAST emits both ShowToast and DeliverCapabilityReply
            viewModel.onIntent(
                HostIntent.CapabilityRequested(
                    requestId = "req-toast-1",
                    action = CapabilityAction.SHOW_TOAST,
                    payload = """{"message":"Hello from mini-app"}""",
                ),
            )
            advanceUntilIdle()

            assertEquals(HostEffect.ShowToast("Hello from mini-app"), awaitItem())
            val toastReply = awaitItem() as HostEffect.DeliverCapabilityReply
            assertEquals("req-toast-1", toastReply.requestId)
            assertTrue(json.parseToJsonElement(toastReply.jsonResult).jsonObject["ok"]!!.jsonPrimitive.boolean)

            // 3. Switch to qa-lab-b and verify storage isolation
            viewModel.onIntent(HostIntent.LaunchApp("qa-lab-b"))
            assertTrue(awaitItem() is HostEffect.MountRuntime)
            viewModel.onIntent(HostIntent.RuntimeReady("qa-lab-b"))

            viewModel.onIntent(
                HostIntent.CapabilityRequested(
                    requestId = "req-get-b",
                    action = CapabilityAction.STORAGE_GET,
                    payload = """{"key":"user_secret"}""",
                ),
            )
            advanceUntilIdle()

            val getReply = awaitItem() as HostEffect.DeliverCapabilityReply
            val getJson = json.parseToJsonElement(getReply.jsonResult).jsonObject
            assertTrue(getJson["ok"]!!.jsonPrimitive.boolean)
            assertFalse(getJson["data"]!!.jsonObject["found"]!!.jsonPrimitive.boolean)
            assertEquals(JsonNull, getJson["data"]!!.jsonObject["value"])

            expectNoEvents()
        }
    }

    @Test
    fun runtimeTerminatedTransitionsToCrashedAndRecoverRuntimeEmitsRemount() = runTest(testDispatcher) {
        val qaLab = registry.findById("qa-lab")!!
        val crashReason = RuntimeTerminationReason(
            didCrash = true,
            detail = "Renderer OOM killed by OS",
        )

        viewModel.effects.test {
            viewModel.onIntent(HostIntent.LaunchApp("qa-lab"))
            assertEquals(HostEffect.MountRuntime(qaLab), awaitItem())
            viewModel.onIntent(HostIntent.RuntimeReady("qa-lab"))
            assertEquals(MiniAppPhase.Running(qaLab), viewModel.uiState.value.phase)

            viewModel.onIntent(HostIntent.RuntimeTerminated(crashReason))
            assertEquals(MiniAppPhase.Crashed(qaLab, crashReason), viewModel.uiState.value.phase)

            viewModel.onIntent(HostIntent.RecoverRuntime)
            assertEquals(MiniAppPhase.Loading(qaLab), viewModel.uiState.value.phase)
            assertEquals(HostEffect.RemountRuntime(qaLab), awaitItem())

            viewModel.onIntent(HostIntent.RuntimeReady("qa-lab"))
            assertEquals(MiniAppPhase.Running(qaLab), viewModel.uiState.value.phase)

            expectNoEvents()
        }
    }

    @Test
    fun switchingAppsDropsInFlightCapabilityRepliesFromPreviousSession() = runTest(testDispatcher) {
        viewModel.effects.test {
            viewModel.onIntent(HostIntent.LaunchApp("qa-lab"))
            assertTrue(awaitItem() is HostEffect.MountRuntime)
            viewModel.onIntent(HostIntent.RuntimeReady("qa-lab"))

            // Queue capability without advancing scheduler yet
            viewModel.onIntent(
                HostIntent.CapabilityRequested(
                    requestId = "stale-req",
                    action = CapabilityAction.SHOW_TOAST,
                    payload = """{"message":"stale"}""",
                ),
            )
            assertTrue(viewModel.uiState.value.isCapabilityBusy)

            // Switch to qa-lab-b before stale capability completes
            viewModel.onIntent(HostIntent.LaunchApp("qa-lab-b"))
            val remount = awaitItem() as HostEffect.MountRuntime
            assertEquals("qa-lab-b", remount.manifest.appId)
            assertFalse(viewModel.uiState.value.isCapabilityBusy)

            advanceUntilIdle()
            expectNoEvents()
        }
    }

    @Test
    fun recoverRuntimeIsNoOpOutsideCrashedPhase() = runTest(testDispatcher) {
        viewModel.effects.test {
            viewModel.onIntent(HostIntent.RecoverRuntime)
            assertEquals(MiniAppPhase.Idle, viewModel.uiState.value.phase)
            expectNoEvents()
        }
    }

    @Test
    fun ignoresStaleSecurityEventsOutsideActiveRuntimePhases() = runTest(testDispatcher) {
        // 1. Idle phase
        viewModel.onIntent(HostIntent.SecurityEventBlocked("https://evil.example/idle"))
        assertEquals(0, viewModel.uiState.value.blockedRequestCount)
        assertTrue(viewModel.uiState.value.blockedEvents.isEmpty())

        // 2. UnsupportedRuntime phase
        viewModel.onIntent(HostIntent.LaunchApp("rn-demo-placeholder"))
        viewModel.onIntent(HostIntent.SecurityEventBlocked("https://evil.example/rn"))
        assertEquals(0, viewModel.uiState.value.blockedRequestCount)
        assertTrue(viewModel.uiState.value.blockedEvents.isEmpty())

        // 3. Crashed phase
        viewModel.onIntent(HostIntent.LaunchApp("qa-lab"))
        viewModel.onIntent(HostIntent.RuntimeReady("qa-lab"))
        viewModel.onIntent(
            HostIntent.RuntimeTerminated(
                RuntimeTerminationReason(didCrash = true, detail = "OOM"),
            ),
        )
        viewModel.onIntent(HostIntent.SecurityEventBlocked("https://evil.example/after-crash"))
        assertEquals(0, viewModel.uiState.value.blockedRequestCount)
        assertTrue(viewModel.uiState.value.blockedEvents.isEmpty())
    }

    @Test
    fun runtimeGenerationIncrementsOnWebLaunchAndRecovery() = runTest(testDispatcher) {
        assertEquals(0, viewModel.uiState.value.runtimeGeneration)

        viewModel.onIntent(HostIntent.LaunchApp("qa-lab"))
        assertEquals(1, viewModel.uiState.value.runtimeGeneration)

        // Relaunching same app increments generation for a clean WebView remount
        viewModel.onIntent(HostIntent.LaunchApp("qa-lab"))
        assertEquals(2, viewModel.uiState.value.runtimeGeneration)

        viewModel.onIntent(
            HostIntent.RuntimeTerminated(
                RuntimeTerminationReason(didCrash = true, detail = "OOM"),
            ),
        )
        assertEquals(2, viewModel.uiState.value.runtimeGeneration)

        viewModel.onIntent(HostIntent.RecoverRuntime)
        assertEquals(3, viewModel.uiState.value.runtimeGeneration)
    }

    @Test
    fun launchingUnknownAppEmitsToastWithoutChangingCurrentPhase() = runTest(testDispatcher) {
        viewModel.effects.test {
            viewModel.onIntent(HostIntent.LaunchApp("does-not-exist"))

            assertEquals(MiniAppPhase.Idle, viewModel.uiState.value.phase)
            assertEquals(HostEffect.ShowToast("Unknown mini-app: does-not-exist"), awaitItem())
            expectNoEvents()
        }
    }

    @Test
    fun capabilityRequestWithoutActiveRuntimeReturnsNoActiveAppError() = runTest(testDispatcher) {
        viewModel.effects.test {
            viewModel.onIntent(
                HostIntent.CapabilityRequested(
                    requestId = "req-idle",
                    action = CapabilityAction.STORAGE_GET,
                    payload = """{"key":"k"}""",
                ),
            )

            val reply = awaitItem() as HostEffect.DeliverCapabilityReply
            assertEquals("req-idle", reply.requestId)
            val replyJson = json.parseToJsonElement(reply.jsonResult).jsonObject
            assertFalse(replyJson["ok"]!!.jsonPrimitive.boolean)
            assertEquals("NO_ACTIVE_APP", replyJson["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
            assertFalse(viewModel.uiState.value.isCapabilityBusy)
            expectNoEvents()
        }
    }

    @Test
    fun blockedEventsCapAtFiftyAndIgnoreUnknownBringToFrontIds() = runTest(testDispatcher) {
        viewModel.onIntent(HostIntent.LaunchApp("qa-lab"))
        viewModel.onIntent(HostIntent.RuntimeReady("qa-lab"))

        repeat(55) { index ->
            viewModel.onIntent(HostIntent.SecurityEventBlocked("https://evil.example/leak/$index"))
        }

        val state = viewModel.uiState.value
        assertEquals(50, state.blockedRequestCount)
        assertEquals(50, state.blockedEvents.size)
        // Newest event (#55) sits at front; oldest retained is #6
        assertEquals("https://evil.example/leak/54", state.blockedEvents.first().target)
        assertEquals("https://evil.example/leak/5", state.blockedEvents.last().target)

        val snapshotOrder = state.blockedEvents.map { it.id }
        viewModel.onIntent(HostIntent.BringBlockedEventToFront(999_999L))
        assertEquals(snapshotOrder, viewModel.uiState.value.blockedEvents.map { it.id })
    }

    @Test
    fun runtimeTerminatedIsNoOpInIdleAndUnsupportedRuntimePhases() = runTest(testDispatcher) {
        val reason = RuntimeTerminationReason(didCrash = true, detail = "Stray signal")

        viewModel.onIntent(HostIntent.RuntimeTerminated(reason))
        assertEquals(MiniAppPhase.Idle, viewModel.uiState.value.phase)

        val rnDemo = registry.findById("rn-demo-placeholder")!!
        viewModel.onIntent(HostIntent.LaunchApp("rn-demo-placeholder"))
        viewModel.onIntent(HostIntent.RuntimeTerminated(reason))
        assertEquals(MiniAppPhase.UnsupportedRuntime(rnDemo), viewModel.uiState.value.phase)
    }

    @Test
    fun typedSecurityEventPreservesCustomSchemePrefixesWithoutStripping() = runTest(testDispatcher) {
        viewModel.onIntent(HostIntent.LaunchApp("qa-lab"))
        viewModel.onIntent(HostIntent.RuntimeReady("qa-lab"))

        viewModel.onIntent(
            HostIntent.SecurityEventBlocked(
                target = "nav://custom-app/open",
                category = SecurityBlockCategory.SCHEME_OR_NAVIGATION,
            ),
        )
        viewModel.onIntent(
            HostIntent.SecurityEventBlocked(
                target = "bridge://external/call",
                category = SecurityBlockCategory.SCHEME_OR_NAVIGATION,
            ),
        )

        val events = viewModel.uiState.value.blockedEvents
        assertEquals(2, events.size)
        assertEquals("bridge://external/call", events[0].target)
        assertEquals(SecurityBlockCategory.SCHEME_OR_NAVIGATION, events[0].category)
        assertEquals("nav://custom-app/open", events[1].target)
        assertEquals(SecurityBlockCategory.SCHEME_OR_NAVIGATION, events[1].category)
    }
}
