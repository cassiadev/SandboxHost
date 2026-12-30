package com.cassiadev.sandboxhost.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import com.cassiadev.sandboxhost.contract.BlockedSecurityEvent
import com.cassiadev.sandboxhost.contract.SecurityBlockCategory
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

private const val MAX_VISIBLE_STACK_CARDS = 5
private val CARD_PEEK_STEP = 48.dp
private val FRONT_CARD_HEIGHT = 296.dp
private val DISMISS_DRAG_THRESHOLD = 110.dp

private val DIALOG_SHAPE = RoundedCornerShape(24.dp)
private val CARD_SHAPE = RoundedCornerShape(18.dp)
private val TARGET_BOX_SHAPE = RoundedCornerShape(10.dp)
private val BADGE_SHAPE = RoundedCornerShape(6.dp)
private val PILL_SHAPE = RoundedCornerShape(999.dp)
private val TIMESTAMP_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

internal object BlockedEventsTestTags {
    const val FRONT_TITLE = "blocked_front_title"
    fun card(eventId: Long): String = "blocked_card_$eventId"
    fun titleBar(eventId: Long): String = "blocked_title_bar_$eventId"
    fun dismiss(eventId: Long): String = "blocked_dismiss_$eventId"
    fun chip(eventId: Long): String = "blocked_chip_$eventId"
}

@Composable
fun BlockedEventsDialog(
    events: List<BlockedSecurityEvent>,
    onBringToFront: (Long) -> Unit,
    onDismissEvent: (Long) -> Unit,
    onClearAll: () -> Unit,
    onDismissDialog: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissDialog,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .padding(vertical = 24.dp),
            shape = DIALOG_SHAPE,
            tonalElevation = 8.dp,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "차단된 보안 이벤트",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Surface(
                                shape = PILL_SHAPE,
                                color = if (events.isNotEmpty()) {
                                    MaterialTheme.colorScheme.errorContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                            ) {
                                Text(
                                    text = "${events.size}건",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (events.isNotEmpty()) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                        if (events.isNotEmpty()) {
                            Text(
                                text = "뒤 창을 탭해 앞으로 꺼내거나, 맨 앞 창을 좌우로 밀어 삭제하세요.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    TextButton(onClick = onDismissDialog) {
                        Text("닫기")
                    }
                }

                HorizontalDivider()

                if (events.isEmpty()) {
                    EmptyBlockedEventsView()
                } else {
                    TaskManagerBlockedDeck(
                        events = events,
                        onBringToFront = onBringToFront,
                        onDismissEvent = onDismissEvent,
                    )

                    val orderedEvents = remember(events) {
                        events.sortedByDescending { it.id }
                    }

                    if (events.size > 1) {
                        BlockedWindowSelectorStrip(
                            orderedEvents = orderedEvents,
                            frontEventId = events.first().id,
                            onSelectEvent = onBringToFront,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onClearAll,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Text("모두 비우기")
                        }

                        val nextEventId = remember(events, orderedEvents) {
                            nextBlockedEventIdToFocus(events = events, orderedEvents = orderedEvents)
                        }
                        if (nextEventId != null) {
                            OutlinedButton(
                                onClick = { onBringToFront(nextEventId) },
                            ) {
                                Text("다음 창 앞으로")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskManagerBlockedDeck(
    events: List<BlockedSecurityEvent>,
    onBringToFront: (Long) -> Unit,
    onDismissEvent: (Long) -> Unit,
) {
    val visibleEvents = remember(events) { events.take(MAX_VISIBLE_STACK_CARDS) }
    val maxDepth = visibleEvents.lastIndex
    val depthById = remember(visibleEvents) {
        buildMap(visibleEvents.size) {
            visibleEvents.forEachIndexed { index, event -> put(event.id, index) }
        }
    }
    // Keep slot order stable by event.id so reordering never moves/reattaches LayoutNodes;
    // visual stacking and motion are handled exclusively via zIndex + GPU graphicsLayer.
    val stableVisibleEvents = remember(visibleEvents) {
        visibleEvents.sortedBy { it.id }
    }
    val deckHeight by animateDpAsState(
        targetValue = FRONT_CARD_HEIGHT + (CARD_PEEK_STEP * maxDepth),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "deckHeight",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(deckHeight),
    ) {
        stableVisibleEvents.forEach { event ->
            val depth = depthById[event.id] ?: maxDepth
            key(event.id) {
                StackedSecurityWindowCard(
                    event = event,
                    depth = depth,
                    maxDepth = maxDepth,
                    onBringToFront = { onBringToFront(event.id) },
                    onDismiss = { onDismissEvent(event.id) },
                )
            }
        }
    }
}

@Composable
private fun StackedSecurityWindowCard(
    event: BlockedSecurityEvent,
    depth: Int,
    maxDepth: Int,
    onBringToFront: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isFront = depth == 0
    val density = LocalDensity.current
    val peekStepPx = remember(density) { with(density) { CARD_PEEK_STEP.toPx() } }
    val dismissThresholdPx = remember(density) { with(density) { DISMISS_DRAG_THRESHOLD.toPx() } }
    val coroutineScope = rememberCoroutineScope()
    val dragOffsetX = remember(event.id) { Animatable(0f) }
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(isFront) {
        if (!isFront && dragOffsetX.value != 0f) {
            dragOffsetX.snapTo(0f)
        }
    }

    // Read animated States ONLY inside graphicsLayer (Draw phase) to avoid per-frame
    // recomposition and layout of all 5 cards during reorder spring animations.
    val topOffsetPxState = animateFloatAsState(
        targetValue = peekStepPx * (maxDepth - depth),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "cardTopOffsetPx",
    )
    val cardScaleState = animateFloatAsState(
        targetValue = (1f - depth * 0.045f).coerceAtLeast(0.82f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "cardScale",
    )
    val formattedTimestamp = remember(event.timestampMillis) {
        Instant.ofEpochMilli(event.timestampMillis)
            .atZone(ZoneId.systemDefault())
            .format(TIMESTAMP_FORMATTER)
    }
    val accentColor = categoryAccentColor(event.category)
    val cardContainerColor = if (isFront) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }

    val gestureModifier = if (isFront) {
        Modifier.pointerInput(event.id, dismissThresholdPx) {
            detectHorizontalDragGestures(
                onDragEnd = {
                    val current = dragOffsetX.value
                    if (abs(current) >= dismissThresholdPx) {
                        val exitTarget = if (current >= 0f) dismissThresholdPx * 3.5f else -dismissThresholdPx * 3.5f
                        coroutineScope.launch {
                            dragOffsetX.animateTo(
                                targetValue = exitTarget,
                                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                            )
                            latestOnDismiss()
                        }
                    } else {
                        coroutineScope.launch {
                            dragOffsetX.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                            )
                        }
                    }
                },
                onDragCancel = {
                    coroutineScope.launch {
                        dragOffsetX.animateTo(0f, spring())
                    }
                },
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        dragOffsetX.snapTo(dragOffsetX.value + dragAmount)
                    }
                },
            )
        }
    } else {
        Modifier.clickable(onClick = onBringToFront)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(FRONT_CARD_HEIGHT)
            .zIndex((maxDepth - depth).toFloat())
            .graphicsLayer {
                val dragX = dragOffsetX.value
                translationX = dragX
                translationY = topOffsetPxState.value
                val scale = cardScaleState.value
                scaleX = scale
                scaleY = scale
                if (isFront) {
                    rotationZ = (dragX / 36f).coerceIn(-12f, 12f)
                    alpha = (1f - abs(dragX) / (dismissThresholdPx * 4f)).coerceIn(0.45f, 1f)
                }
            }
            .testTag(BlockedEventsTestTags.card(event.id))
            .then(gestureModifier),
        shape = CARD_SHAPE,
        border = BorderStroke(
            width = if (isFront) 1.5.dp else 1.dp,
            color = if (isFront) accentColor else accentColor.copy(alpha = 0.45f),
        ),
        colors = CardDefaults.cardColors(containerColor = cardContainerColor),
        elevation = CardDefaults.cardElevation(
            defaultElevation = if (isFront) 6.dp else 2.dp,
        ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Task-Manager Window Title Bar (always visible even when stacked behind!)
            Surface(
                color = accentColor.copy(alpha = if (isFront) 0.2f else 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(BlockedEventsTestTags.titleBar(event.id)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = BADGE_SHAPE,
                        color = accentColor,
                    ) {
                        Text(
                            text = event.category.displayLabel,
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }

                    Text(
                        text = if (isFront) {
                            "#${event.id} · ${event.appId} · $formattedTimestamp"
                        } else {
                            "#${event.id} · ${event.target}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .then(if (isFront) Modifier.testTag(BlockedEventsTestTags.FRONT_TITLE) else Modifier),
                    )

                    Surface(
                        onClick = onDismiss,
                        shape = PILL_SHAPE,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                        modifier = Modifier.testTag(BlockedEventsTestTags.dismiss(event.id)),
                    ) {
                        Text(
                            text = "✕",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            // Full forensic detail inside front window (lighter non-scrolling text when stacked behind)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "차단 대상 (Target)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                )
                Surface(
                    shape = TARGET_BOX_SHAPE,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(82.dp),
                ) {
                    if (isFront) {
                        Text(
                            text = event.target,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp),
                        )
                    } else {
                        Text(
                            text = event.target,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp),
                        )
                    }
                }

                Text(
                    text = "차단 메커니즘",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = event.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.weight(1f))

                Text(
                    text = "← 좌우로 스와이프하거나 ✕ 버튼으로 이 창을 닫을 수 있습니다 →",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BlockedWindowSelectorStrip(
    orderedEvents: List<BlockedSecurityEvent>,
    frontEventId: Long,
    onSelectEvent: (Long) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        orderedEvents.forEach { event ->
            key(event.id) {
                FilterChip(
                    selected = event.id == frontEventId,
                    onClick = { onSelectEvent(event.id) },
                    modifier = Modifier.testTag(BlockedEventsTestTags.chip(event.id)),
                    label = {
                        Text(
                            text = "#${event.id} ${event.category.displayLabel}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                )
            }
        }
    }
}

/**
 * Selects the next blocked event in stable descending-ID order so repeated taps on
 * "다음 창 앞으로" cycle cleanly across every event rather than ping-ponging between 2 items.
 */
internal fun nextBlockedEventIdToFocus(
    events: List<BlockedSecurityEvent>,
    orderedEvents: List<BlockedSecurityEvent> = events.sortedByDescending { it.id },
): Long? {
    if (orderedEvents.size < 2 || events.isEmpty()) return null
    val currentFrontId = events.first().id
    val currentIndex = orderedEvents.indexOfFirst { it.id == currentFrontId }
    val nextIndex = if (currentIndex == -1) 0 else (currentIndex + 1) % orderedEvents.size
    return orderedEvents[nextIndex].id
}

@Composable
private fun EmptyBlockedEventsView() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "아직 차단된 보안 위협이 없습니다",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "QA Lab에서 외부 유출(fetch / sendBeacon / img), 스킴 탈옥, Path Traversal 버튼을 누르면 차단된 내역이 이곳에 창으로 쌓입니다.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun categoryAccentColor(category: SecurityBlockCategory): Color {
    return when (category) {
        SecurityBlockCategory.CSP_POLICY -> Color(0xFFD97706)
        SecurityBlockCategory.EXTERNAL_REQUEST -> Color(0xFFDC2626)
        SecurityBlockCategory.SCHEME_OR_NAVIGATION -> Color(0xFF7C3AED)
        SecurityBlockCategory.PATH_TRAVERSAL -> Color(0xFFEA580C)
        SecurityBlockCategory.LOCAL_RESOURCE -> Color(0xFFBE123C)
        SecurityBlockCategory.BRIDGE_SECURITY -> Color(0xFF2563EB)
    }
}
