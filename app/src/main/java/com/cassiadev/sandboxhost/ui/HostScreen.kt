package com.cassiadev.sandboxhost.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cassiadev.sandboxhost.contract.HostEffect
import com.cassiadev.sandboxhost.contract.HostIntent
import com.cassiadev.sandboxhost.contract.HostUiState
import com.cassiadev.sandboxhost.contract.MiniAppPhase
import com.cassiadev.sandboxhost.model.MiniAppManifest
import com.cassiadev.sandboxhost.model.RuntimeTerminationReason
import com.cassiadev.sandboxhost.model.RuntimeType
import com.cassiadev.sandboxhost.model.SecurityBlockCategory
import com.cassiadev.sandboxhost.presentation.HostViewModel
import com.cassiadev.sandboxhost.runtime.MiniAppRuntimeHost
import com.cassiadev.sandboxhost.runtime.web.HostWebThemePalette
import com.cassiadev.sandboxhost.runtime.web.WebRuntimeContainer
import com.cassiadev.sandboxhost.ui.theme.LocalSandboxDarkTheme

private const val RUNTIME_COVER_FADE_OUT_MS = 220

internal object HostScreenTestTags {
    const val TOP_HOME_TITLE = "top_home_title"
    const val TOP_PHASE_BADGE = "top_phase_badge"
    const val TOP_BLOCKED_BADGE = "top_blocked_badge"
    const val RUNTIME_LOADING_COVER = "runtime_loading_cover"
    const val CRASH_RECOVER_BUTTON = "crash_recover_button"
    const val UNSUPPORTED_SWITCH_WEB_BUTTON = "unsupported_switch_web_button"
    fun topAppChip(appId: String): String = "top_app_chip_$appId"
    fun launcherCard(appId: String): String = "launcher_card_$appId"
}

private class RuntimeHostHolder {
    var current: MiniAppRuntimeHost? = null

    fun attach(host: MiniAppRuntimeHost) {
        current = host
    }

    fun detach(host: MiniAppRuntimeHost) {
        if (current === host) {
            current = null
        }
    }
}

@Composable
fun HostScreen(
    viewModel: HostViewModel,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val runtimeHostHolder = remember { RuntimeHostHolder() }
    var showBlockedEventsDialog by rememberSaveable { mutableStateOf(false) }

    val fallbackWebAppId = remember(uiState.availableApps) {
        uiState.availableApps.firstOrNull { it.runtimeType == RuntimeType.WEB_HTML }?.appId ?: "qa-lab"
    }

    // System back gesture hierarchy:
    // 1. BlockedEventsDialog handles back first when open.
    // 2. Active mini-app consumes back if it has internal history (WebView.canGoBack).
    // 3. Otherwise return to the Host Launcher (Idle) instead of exiting the app.
    // 4. On Idle launcher, BackHandler is disabled so system back exits cleanly.
    BackHandler(enabled = !showBlockedEventsDialog && uiState.phase != MiniAppPhase.Idle) {
        val handledInsideRuntime = runtimeHostHolder.current?.navigateBack() == true
        if (!handledInsideRuntime) {
            viewModel.onIntent(HostIntent.CloseMiniApp)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is HostEffect.MountRuntime,
                is HostEffect.RemountRuntime,
                -> Unit // Mounting is driven deterministically by uiState.phase + uiState.runtimeGeneration.

                is HostEffect.DeliverCapabilityReply -> {
                    runtimeHostHolder.current?.deliverCapabilityReply(
                        requestId = effect.requestId,
                        jsonResult = effect.jsonResult,
                    )
                }

                is HostEffect.ShowToast -> {
                    Toast.makeText(context, effect.message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    if (showBlockedEventsDialog) {
        BlockedEventsDialog(
            events = uiState.blockedEvents,
            onBringToFront = { eventId ->
                viewModel.onIntent(HostIntent.BringBlockedEventToFront(eventId))
            },
            onDismissEvent = { eventId ->
                viewModel.onIntent(HostIntent.DismissBlockedEvent(eventId))
            },
            onClearAll = {
                viewModel.onIntent(HostIntent.ClearBlockedEvents)
            },
            onDismissDialog = {
                showBlockedEventsDialog = false
            },
        )
    }

    val horizontalSystemInsets = WindowInsets.displayCutout
        .union(WindowInsets.navigationBars)
        .only(WindowInsetsSides.Horizontal)
    val bottomRuntimeInsets = WindowInsets.navigationBars
        .union(WindowInsets.ime)
        .only(WindowInsetsSides.Bottom)

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(horizontalSystemInsets),
        ) {
            // Dedicated RenderNode + higher zIndex prevents Android 16 Vulkan WebViewFunctor
            // draws from clearing/blanking the top bar during WebView mount and switch.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(2f)
                    .graphicsLayer {},
            ) {
                HostTopControlBar(
                    uiState = uiState,
                    onSelectApp = { appId -> viewModel.onIntent(HostIntent.LaunchApp(appId)) },
                    onReturnHome = { viewModel.onIntent(HostIntent.CloseMiniApp) },
                    onOpenBlockedInspector = { showBlockedEventsDialog = true },
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .windowInsetsPadding(bottomRuntimeInsets)
                    .clipToBounds(),
            ) {
                when (val phase = uiState.phase) {
                    MiniAppPhase.Idle -> {
                        IdleLauncherView(
                            availableApps = uiState.availableApps,
                            onLaunchApp = { appId ->
                                viewModel.onIntent(HostIntent.LaunchApp(appId))
                            },
                        )
                    }

                    is MiniAppPhase.UnsupportedRuntime -> {
                        UnsupportedRuntimeView(
                            manifest = phase.manifest,
                            onSwitchToQaLab = {
                                viewModel.onIntent(HostIntent.LaunchApp(fallbackWebAppId))
                            },
                        )
                    }

                    is MiniAppPhase.Crashed -> {
                        CrashRecoveryOverlay(
                            manifest = phase.manifest,
                            reason = phase.reason,
                            onRecover = {
                                viewModel.onIntent(HostIntent.RecoverRuntime)
                            },
                        )
                    }

                    is MiniAppPhase.Loading,
                    is MiniAppPhase.Running,
                    -> {
                        val manifest = phase.manifestOrNull!!
                        val isLoading = phase is MiniAppPhase.Loading

                        RuntimeCartridgeHost(
                            manifest = manifest,
                            isLoading = isLoading,
                            mountGeneration = uiState.runtimeGeneration,
                            onRuntimeHostAttached = runtimeHostHolder::attach,
                            onRuntimeHostDetached = runtimeHostHolder::detach,
                            onRuntimeReady = { appId ->
                                viewModel.onIntent(HostIntent.RuntimeReady(appId))
                            },
                            onSecurityEventBlocked = { target, category ->
                                viewModel.onIntent(
                                    HostIntent.SecurityEventBlocked(
                                        target = target,
                                        category = category,
                                    ),
                                )
                            },
                            onCapabilityRequested = { requestId, action, payload ->
                                viewModel.onIntent(
                                    HostIntent.CapabilityRequested(
                                        requestId = requestId,
                                        action = action,
                                        payload = payload,
                                    ),
                                )
                            },
                            onRuntimeTerminated = { reason ->
                                viewModel.onIntent(HostIntent.RuntimeTerminated(reason))
                            },
                            onSwitchToQaLab = {
                                viewModel.onIntent(HostIntent.LaunchApp(fallbackWebAppId))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HostTopControlBar(
    uiState: HostUiState,
    onSelectApp: (String) -> Unit,
    onReturnHome: () -> Unit,
    onOpenBlockedInspector: () -> Unit,
) {
    val selectedAppId = uiState.phase.manifestOrNull?.appId
    val canReturnHome = uiState.phase != MiniAppPhase.Idle

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (canReturnHome) "‹ SandboxHost" else "SandboxHost",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .testTag(HostScreenTestTags.TOP_HOME_TITLE)
                            .then(
                                if (canReturnHome) {
                                    Modifier.clickable(onClick = onReturnHome)
                                } else {
                                    Modifier
                                },
                            ),
                    )
                    PhaseStatusBadge(phase = uiState.phase)
                    if (uiState.isCapabilityBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                }

                BlockedCounterBadge(
                    count = uiState.blockedRequestCount,
                    onClick = onOpenBlockedInspector,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                uiState.availableApps.forEach { app ->
                    val runtimeTag = when (app.runtimeType) {
                        RuntimeType.WEB_HTML -> "WEB"
                        RuntimeType.REACT_NATIVE -> "RN"
                    }
                    FilterChip(
                        selected = selectedAppId == app.appId,
                        onClick = { onSelectApp(app.appId) },
                        modifier = Modifier.testTag(HostScreenTestTags.topAppChip(app.appId)),
                        label = {
                            Text(
                                text = "${app.title} [$runtimeTag]",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PhaseStatusBadge(phase: MiniAppPhase) {
    val (label, containerColor, contentColor) = when (phase) {
        MiniAppPhase.Idle -> Triple(
            "대기",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )

        is MiniAppPhase.Loading -> Triple(
            "로딩 중",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )

        is MiniAppPhase.Running -> Triple(
            "실행 중",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
        )

        is MiniAppPhase.Crashed -> Triple(
            "크래시 격리",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )

        is MiniAppPhase.UnsupportedRuntime -> Triple(
            "미지원 런타임",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
        )
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
    ) {
        Text(
            text = label,
            color = contentColor,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .testTag(HostScreenTestTags.TOP_PHASE_BADGE)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun BlockedCounterBadge(
    count: Int,
    onClick: () -> Unit,
) {
    val hasBlocks = count > 0
    val containerColor = if (hasBlocks) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = if (hasBlocks) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        modifier = Modifier.testTag(HostScreenTestTags.TOP_BLOCKED_BADGE),
    ) {
        Text(
            text = "차단 $count ▾",
            color = contentColor,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun RuntimeCartridgeHost(
    manifest: MiniAppManifest,
    isLoading: Boolean,
    mountGeneration: Int,
    onRuntimeHostAttached: (MiniAppRuntimeHost) -> Unit,
    onRuntimeHostDetached: (MiniAppRuntimeHost) -> Unit,
    onRuntimeReady: (appId: String) -> Unit,
    onSecurityEventBlocked: (target: String, category: SecurityBlockCategory) -> Unit,
    onCapabilityRequested: (requestId: String, action: String, payload: String) -> Unit,
    onRuntimeTerminated: (reason: RuntimeTerminationReason) -> Unit,
    onSwitchToQaLab: () -> Unit,
) {
    when (manifest.runtimeType) {
        RuntimeType.WEB_HTML -> {
            val isDarkTheme = LocalSandboxDarkTheme.current
            val colorScheme = MaterialTheme.colorScheme
            val hostThemePalette = remember(isDarkTheme, colorScheme) {
                colorScheme.toHostWebThemePalette(isDark = isDarkTheme)
            }
            val hostBackgroundColor = Color(hostThemePalette.opaqueBackgroundArgb)
            // Tracks per-composition WebView visual commit so rotation reloads keep the opaque cover.
            var allowWebViewMount by remember(manifest.appId, mountGeneration) { mutableStateOf(false) }
            var isViewLoaded by remember(manifest.appId, mountGeneration) { mutableStateOf(false) }

            // Present the opaque loading cover for a frame BEFORE WebView(context) runs so
            // first-time Chromium initialization (~350ms on Main Thread) never freezes the previous screen.
            LaunchedEffect(manifest.appId, mountGeneration) {
                withFrameNanos {}
                withFrameNanos {}
                allowWebViewMount = true
            }

            val shouldShowCover = isLoading || !isViewLoaded

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(hostBackgroundColor),
            ) {
                if (allowWebViewMount) {
                    WebRuntimeContainer(
                        manifest = manifest,
                        remountGeneration = mountGeneration,
                        themePalette = hostThemePalette,
                        onRuntimeHostAttached = onRuntimeHostAttached,
                        onRuntimeHostDetached = onRuntimeHostDetached,
                        onRuntimeReady = { appId ->
                            if (appId == manifest.appId) {
                                isViewLoaded = true
                            }
                            onRuntimeReady(appId)
                        },
                        onSecurityEventBlocked = onSecurityEventBlocked,
                        onCapabilityRequested = onCapabilityRequested,
                        onRuntimeTerminated = onRuntimeTerminated,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Instant opaque cover matches WebView & HTML background pixel-for-pixel.
                // Appears immediately before WebView creation and fades out over 220ms once the
                // first visual frame is committed by Chromium.
                val coverTouchBlocker = if (shouldShowCover) {
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                } else {
                    Modifier
                }

                AnimatedVisibility(
                    visible = shouldShowCover,
                    enter = EnterTransition.None,
                    exit = fadeOut(animationSpec = tween(durationMillis = RUNTIME_COVER_FADE_OUT_MS)),
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(hostBackgroundColor)
                            .then(coverTouchBlocker)
                            .testTag(HostScreenTestTags.RUNTIME_LOADING_COVER),
                    ) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter),
                        )
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.5.dp,
                            )
                            Text(
                                text = "${manifest.title} 준비 중...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        RuntimeType.REACT_NATIVE -> {
            UnsupportedRuntimeView(
                manifest = manifest,
                onSwitchToQaLab = onSwitchToQaLab,
            )
        }
    }
}

private fun ColorScheme.toHostWebThemePalette(isDark: Boolean): HostWebThemePalette {
    val cardSurface = if (isDark) surfaceContainer else surfaceContainerLowest
    val wellSurface = if (isDark) surfaceContainerLowest else surfaceContainer
    return HostWebThemePalette(
        isDark = isDark,
        backgroundArgb = background.toArgb(),
        surfaceArgb = cardSurface.toArgb(),
        wellSurfaceArgb = wellSurface.toArgb(),
        borderArgb = outlineVariant.toArgb(),
        textArgb = onBackground.toArgb(),
        textMutedArgb = onSurfaceVariant.toArgb(),
        primaryArgb = primary.toArgb(),
        onPrimaryArgb = onPrimary.toArgb(),
        primaryContainerArgb = primaryContainer.toArgb(),
        onPrimaryContainerArgb = onPrimaryContainer.toArgb(),
    )
}

@Composable
private fun IdleLauncherView(
    availableApps: List<MiniAppManifest>,
    onLaunchApp: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "미니앱 샌드박스 런처",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "실행할 미니앱을 선택하세요. 각 웹 미니앱은 독립된 가상 Origin(https://{appId}.sandboxhost.local)과 격리 저장소에서 실행됩니다.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(4.dp))

        val cardContainerColor = if (LocalSandboxDarkTheme.current) {
            MaterialTheme.colorScheme.surfaceContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        }

        availableApps.forEach { app ->
            Card(
                onClick = { onLaunchApp(app.appId) },
                colors = CardDefaults.cardColors(
                    containerColor = cardContainerColor,
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(HostScreenTestTags.launcherCard(app.appId)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = app.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = app.runtimeType.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = "appId: ${app.appId} · entry: ${app.entryPoint}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CrashRecoveryOverlay(
    manifest: MiniAppManifest,
    reason: RuntimeTerminationReason,
    onRecover: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "미니앱 렌더러가 비정상 종료되었습니다",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = "호스트 앱은 안전하게 격리·생존했습니다. 종료된 WebView 인스턴스는 정리되었으며, 새 렌더러로 즉시 복구할 수 있습니다.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "미니앱: ${manifest.title} (${manifest.appId})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "didCrash=${reason.didCrash} · ${reason.detail}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Button(
                    onClick = onRecover,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(HostScreenTestTags.CRASH_RECOVER_BUTTON),
                ) {
                    Text(text = "런타임 복구 (새 WebView로 재마운트)")
                }
            }
        }
    }
}

@Composable
private fun UnsupportedRuntimeView(
    manifest: MiniAppManifest,
    onSwitchToQaLab: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Phase 2 예정 런타임 (${manifest.runtimeType.name})",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${manifest.title} (${manifest.entryPoint})은 React Native 런타임 카트리지(Phase 2)가 필요한 미니앱입니다. 현재 Phase 1 호스트에서는 WEB_HTML 런타임만 마운트되며, 공용 MVI 상태 머신과 Capability 계약은 Phase 2 확장을 위해 이미 준비되어 있습니다.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    OutlinedButton(
                        onClick = onSwitchToQaLab,
                        modifier = Modifier.testTag(HostScreenTestTags.UNSUPPORTED_SWITCH_WEB_BUTTON),
                    ) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "QA Lab (WEB_HTML) 열기")
                    }
                }
            }
        }
    }
}
