package com.friday.assistant.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.automirrored.filled.StopScreenShare
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.friday.assistant.FridayTab
import com.friday.assistant.FridayUiState
import com.friday.assistant.core.common.AssistantState
import com.friday.assistant.core.common.ChatMessage
import com.friday.assistant.core.common.FreshnessTimeFormatter
import com.friday.assistant.core.common.MessageRole
import com.friday.assistant.core.tools.ToolNames
import com.friday.assistant.feature.vision.ProjectionLifecycleState
import com.friday.assistant.ui.components.FridayTelemetryRibbon
import com.friday.assistant.ui.components.FridayVisualizer
import com.friday.assistant.ui.components.StructuredReplyStack
import com.friday.assistant.ui.theme.FridayColors

import kotlin.math.sin

/**
 * Living Neural Core HUD.
 * Animated drifting cyber-nebula backdrop, holographic neural core centerpiece, frosted smoked-glass cards,
 * live shimmer thinking telemetry, memory-aware quick-glance pills, and context-tailored follow-up actions.
 */
@Composable
fun HudScreen(
    uiState: FridayUiState,
    onVisualizerTap: () -> Unit,
    onSubmitText: (String) -> Unit,
    onRequestScreenShare: () -> Unit,
    onStopScreenShare: () -> Unit,
    onRequestCamera: () -> Unit,
    onClearVisualFrame: () -> Unit,
    onNewChat: () -> Unit,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onOpenTab: (FridayTab) -> Unit,
    onToggleTelemetry: () -> Unit,
    onRefreshTelemetry: () -> Unit,
    onConfirmDecision: (Boolean) -> Unit,
    onDismissBanner: () -> Unit,
) {
    var inputText by remember { mutableStateOf("") }
    var attachMenuOpen by remember { mutableStateOf(false) }
    var historyMenuOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current

    val isThinking = uiState.assistantState == AssistantState.THINKING
    val isListening = uiState.assistantState == AssistantState.LISTENING
    val isWakeArmed = uiState.isWakeWordListening && !isListening && uiState.assistantState == AssistantState.IDLE

    LaunchedEffect(uiState.messages.size, isThinking) {
        val targetIndex = (uiState.messages.size + if (isThinking) 1 else 0) - 1
        if (targetIndex >= 0) {
            listState.animateScrollToItem(targetIndex)
        }
    }

    val isScreenSharing = uiState.projectionStatus.state == ProjectionLifecycleState.ACTIVE ||
        uiState.projectionStatus.state == ProjectionLifecycleState.STARTING_FOREGROUND
    val hasMessages = uiState.messages.isNotEmpty()
    val isActiveState = uiState.assistantState != AssistantState.IDLE

    // Battery-efficient cached nebula glow: zero continuous per-frame full-screen redraws in IDLE
    val glowAlpha by animateFloatAsState(
        targetValue = if (isActiveState) 0.32f else 0.22f,
        animationSpec = tween(500),
        label = "hud_glow_alpha",
    )
    val ambientColor by animateColorAsState(FridayColors.AmbientGlow, tween(450), label = "hud_amb")
    val secondaryColor by animateColorAsState(FridayColors.AccentSecondary, tween(450), label = "hud_sec")
    val voidBlack by animateColorAsState(FridayColors.VoidBlack, tween(450), label = "hud_bg")

    val followUpChips = remember(uiState.messages.lastOrNull()?.id, uiState.memoryFacts, uiState.settings.defaultCity) {
        buildTailoredFollowUps(uiState)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(voidBlack)
            .drawWithCache {
                val baseCenterY = if (hasMessages) size.height * 0.16f else size.height * 0.35f
                val primaryCenter = Offset(size.width * 0.5f, baseCenterY)
                val primaryRadius = size.width * 0.95f
                val primaryBrush = Brush.radialGradient(
                    colors = listOf(
                        ambientColor.copy(alpha = glowAlpha),
                        secondaryColor.copy(alpha = 0.09f),
                        Color.Transparent,
                    ),
                    center = primaryCenter,
                    radius = primaryRadius,
                )
                val secondaryCenter = Offset(size.width * 0.25f, size.height * 0.78f)
                val secondaryRadius = size.width * 0.65f
                val secondaryBrush = Brush.radialGradient(
                    colors = listOf(
                        secondaryColor.copy(alpha = 0.10f),
                        Color.Transparent,
                    ),
                    center = secondaryCenter,
                    radius = secondaryRadius,
                )
                onDrawBehind {
                    drawCircle(brush = primaryBrush, radius = primaryRadius, center = primaryCenter)
                    drawCircle(brush = secondaryBrush, radius = secondaryRadius, center = secondaryCenter)
                }
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
        ) {
            // Sleek Floating Glass Top Bar (tap 'FRIDAY' pill to reveal minimalist Chat History dropdown)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box {
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            historyMenuOpen = !historyMenuOpen
                        },
                        shape = RoundedCornerShape(20.dp),
                        color = FridayColors.GlassFill,
                        border = BorderStroke(
                            width = 0.75.dp,
                            color = if (historyMenuOpen) FridayColors.Accent.copy(alpha = 0.55f) else FridayColors.HudBorder,
                        ),
                        modifier = Modifier.semantics { contentDescription = "Chat history menu" },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            uiState.assistantState == AssistantState.ERROR -> FridayColors.Crimson
                                            uiState.assistantState == AssistantState.AWAITING_CONFIRMATION -> FridayColors.Amber
                                            isListening || isWakeArmed -> FridayColors.Emerald
                                            else -> FridayColors.Accent
                                        },
                                    ),
                            )
                            Text(
                                text = "FRIDAY",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 3.2.sp,
                                    fontSize = 13.sp,
                                ),
                                color = FridayColors.TextPrimary,
                            )
                            if (uiState.settings.ownerVoiceLockEnabled) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = "Owner Voice Lock Active",
                                    tint = FridayColors.Emerald,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                            if (uiState.chatSessions.isNotEmpty()) {
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = FridayColors.TextMuted.copy(alpha = 0.65f),
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }

                    // Discreet Frosted Mini Chat History Dropdown
                    DropdownMenu(
                        expanded = historyMenuOpen,
                        onDismissRequest = { historyMenuOpen = false },
                        containerColor = FridayColors.HudCard,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(0.75.dp, FridayColors.GlassBorder),
                        modifier = Modifier
                            .widthIn(min = 252.dp, max = 288.dp)
                            .heightIn(max = 360.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "CONVERSATIONS",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 1.1.sp,
                                    fontSize = 10.sp,
                                ),
                                color = FridayColors.TextMuted,
                            )
                            if (hasMessages) {
                                Surface(
                                    onClick = {
                                        historyMenuOpen = false
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onNewChat()
                                    },
                                    color = FridayColors.AccentDim,
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text(
                                        text = "+ New",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = FridayColors.AccentSoft,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = FridayColors.HudBorder.copy(alpha = 0.55f),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                        )

                        if (uiState.chatSessions.isEmpty()) {
                            Text(
                                text = "Your recent chats will appear here automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = FridayColors.TextMuted,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            )
                        } else {
                            uiState.chatSessions.take(12).forEach { session ->
                                val isCurrent = session.id == uiState.activeSessionId && hasMessages
                                val stamp = FreshnessTimeFormatter.formatShortDateAndTime(session.updatedAtMs)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isCurrent) FridayColors.AccentDim.copy(alpha = 0.55f) else Color.Transparent)
                                        .clickable {
                                            historyMenuOpen = false
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSelectSession(session.id)
                                        }
                                        .padding(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isCurrent) FridayColors.Accent else FridayColors.TextMuted.copy(alpha = 0.35f),
                                            ),
                                    )
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = session.title,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                                fontSize = 13.sp,
                                            ),
                                            color = if (isCurrent) FridayColors.TextPrimary else FridayColors.TextPrimary.copy(alpha = 0.88f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "$stamp · ${session.messageCount} ${if (session.messageCount == 1) "msg" else "msgs"}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                            color = FridayColors.TextSecondary.copy(alpha = 0.56f),
                                            maxLines = 1,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onDeleteSession(session.id)
                                        },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteOutline,
                                            contentDescription = "Delete conversation",
                                            tint = FridayColors.TextMuted.copy(alpha = 0.65f),
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (hasMessages) {
                        GlassCircleButton(
                            icon = Icons.Default.Edit,
                            contentDescription = "New Chat",
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onNewChat()
                            },
                        )
                    }
                    GlassCircleButton(
                        icon = Icons.Default.Public,
                        contentDescription = "Briefing",
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenTab(FridayTab.WORLD_MONITOR)
                        },
                    )
                    GlassCircleButton(
                        icon = Icons.Default.Tune,
                        contentDescription = "Settings",
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenTab(FridayTab.SETTINGS)
                        },
                    )
                }
            }

            // Dismissible frosted notice pill
            FridayTelemetryRibbon(
                uiState = uiState,
                expanded = uiState.telemetryDrawerOpen,
                onToggleExpanded = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleTelemetry()
                },
                onRefresh = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onRefreshTelemetry()
                },
                modifier = Modifier.padding(bottom = 4.dp),
            )

            AnimatedVisibility(
                visible = uiState.bannerMessage != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                uiState.bannerMessage?.let { msg ->
                    Surface(
                        color = FridayColors.GlassFill,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(0.75.dp, FridayColors.GlassBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = FridayColors.AccentSoft,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = onDismissBanner, modifier = Modifier.size(22.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = FridayColors.TextMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            // Main Canvas: Hero Living Core OR Compact Core + Frosted Conversation Feed
            if (!hasMessages) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        FridayVisualizer(
                            state = uiState.assistantState,
                            amplitude = uiState.amplitude,
                            onTap = onVisualizerTap,
                            sizeDp = 212.dp,
                        )
                        Text(
                            text = uiState.liveCaption,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 20.sp,
                                lineHeight = 27.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = FridayColors.TextPrimary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )

                        val activeListeningText = if (uiState.listeningTriggeredByWakeWord) {
                            "Heard \"Hey FRIDAY\" · Speak now"
                        } else {
                            "Listening · Speak now"
                        }
                        val stateLabel = when (uiState.assistantState) {
                            AssistantState.LISTENING -> activeListeningText
                            AssistantState.THINKING -> "Processing…"
                            AssistantState.SPEAKING -> "Speaking · tap core to interrupt"
                            AssistantState.AWAITING_CONFIRMATION -> "Awaiting confirmation"
                            AssistantState.ERROR -> "Tap core to retry"
                            AssistantState.IDLE -> if (isWakeArmed) {
                                "Listening for \"Hey FRIDAY\" · Tap to speak"
                            } else {
                                "Tap core to speak"
                            }
                        }
                        val pillHighlightGreen = isListening || isWakeArmed
                        Surface(
                            onClick = {
                                if (uiState.assistantState == AssistantState.IDLE || isListening || uiState.assistantState == AssistantState.ERROR) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onVisualizerTap()
                                }
                            },
                            shape = RoundedCornerShape(20.dp),
                            color = when {
                                isListening -> FridayColors.Emerald.copy(alpha = 0.20f)
                                isWakeArmed -> FridayColors.Emerald.copy(alpha = 0.11f)
                                else -> FridayColors.AccentDim.copy(alpha = 0.65f)
                            },
                            border = BorderStroke(
                                width = if (isListening) 1.1.dp else 0.75.dp,
                                color = when {
                                    isListening -> FridayColors.Emerald.copy(alpha = 0.80f)
                                    isWakeArmed -> FridayColors.Emerald.copy(alpha = 0.42f)
                                    else -> FridayColors.GlassBorder
                                },
                            ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                if (isListening) {
                                    PulsingLiveDot(color = FridayColors.Emerald)
                                } else if (isWakeArmed) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(FridayColors.Emerald),
                                    )
                                }
                                Text(
                                    text = stateLabel,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (isListening) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (pillHighlightGreen) FridayColors.Emerald else FridayColors.AccentSoft,
                                )
                            }
                        }
                    }
                }

                // Dynamic Tailored Quick-Glance Glass Pills
                QuickGlanceRow(
                    uiState = uiState,
                    onSubmitText = { q ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSubmitText(q)
                    },
                    onOpenBriefing = { onOpenTab(FridayTab.WORLD_MONITOR) },
                )
                Spacer(Modifier.height(10.dp))
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FridayVisualizer(
                        state = uiState.assistantState,
                        amplitude = uiState.amplitude,
                        onTap = onVisualizerTap,
                        sizeDp = if (isListening) 104.dp else 90.dp,
                    )
                    AnimatedVisibility(
                        visible = isListening || isWakeArmed,
                        enter = fadeIn(tween(160)) + expandVertically(tween(180)),
                        exit = fadeOut(tween(140)) + shrinkVertically(tween(160)),
                    ) {
                        val compactBadgeLabel = when {
                            isListening && uiState.listeningTriggeredByWakeWord -> "HEARD \"HEY FRIDAY\" · Speak now"
                            isListening -> "LISTENING · Speak now"
                            else -> "Hey FRIDAY · Ready"
                        }
                        Surface(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onVisualizerTap()
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = if (isListening) {
                                FridayColors.Emerald.copy(alpha = 0.18f)
                            } else {
                                FridayColors.Emerald.copy(alpha = 0.09f)
                            },
                            border = BorderStroke(
                                width = if (isListening) 1.dp else 0.7.dp,
                                color = if (isListening) {
                                    FridayColors.Emerald.copy(alpha = 0.78f)
                                } else {
                                    FridayColors.Emerald.copy(alpha = 0.34f)
                                },
                            ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                if (isListening) {
                                    PulsingLiveDot(color = FridayColors.Emerald)
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(FridayColors.Emerald),
                                    )
                                }
                                Text(
                                    text = compactBadgeLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (isListening) FontWeight.SemiBold else FontWeight.Medium,
                                        letterSpacing = if (isListening) 0.7.sp else 0.3.sp,
                                    ),
                                    color = if (isListening) FridayColors.Emerald else FridayColors.Emerald.copy(alpha = 0.88f),
                                )
                            }
                        }
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(uiState.messages, key = { it.id }) { msg ->
                        Box(modifier = Modifier.animateItem()) {
                            FrostedMessageCard(message = msg)
                        }
                    }

                    // Live Shimmer Thinking Card while FRIDAY runs tools / reasons
                    if (isThinking) {
                        item(key = "thinking_shimmer") {
                            Box(modifier = Modifier.animateItem()) {
                                ThinkingShimmerCard(statusText = uiState.liveCaption)
                            }
                        }
                    }

                    // Context-Tailored One-Tap Follow-Up Chips right under latest assistant reply
                    if (!isThinking && uiState.messages.lastOrNull()?.role == MessageRole.ASSISTANT && followUpChips.isNotEmpty()) {
                        item(key = "follow_ups_${uiState.messages.last().id}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(top = 2.dp)
                                    .animateItem(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                followUpChips.forEach { (label, prompt) ->
                                    Surface(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSubmitText(prompt)
                                        },
                                        shape = RoundedCornerShape(16.dp),
                                        color = FridayColors.AccentDim.copy(alpha = 0.55f),
                                        border = BorderStroke(0.75.dp, FridayColors.GlassBorder),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AutoAwesome,
                                                contentDescription = null,
                                                tint = FridayColors.Accent,
                                                modifier = Modifier.size(13.dp),
                                            )
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = FridayColors.AccentSoft,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Visual Context Pill when Screen Vision / Camera is active
            AnimatedVisibility(
                visible = isScreenSharing || uiState.latestVisualFrame != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Column {
                    VisualContextPill(
                        isScreenSharing = isScreenSharing,
                        frameLabel = uiState.latestVisualFrame?.label ?: "Screen Vision active",
                        frameBytes = uiState.latestVisualFrame?.jpegBytes,
                        onStopScreenShare = onStopScreenShare,
                        onClearFrame = onClearVisualFrame,
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }

            // Frosted Vision & Hub Drawer toggled by '+'
            AnimatedVisibility(
                visible = attachMenuOpen,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Surface(
                    color = FridayColors.GlassFill,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(0.75.dp, FridayColors.GlassBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        AttachOption(
                            icon = if (isScreenSharing) Icons.AutoMirrored.Filled.StopScreenShare else Icons.AutoMirrored.Filled.ScreenShare,
                            label = if (isScreenSharing) "Stop Share" else "Screen Vision",
                            tint = if (isScreenSharing) FridayColors.Crimson else FridayColors.Accent,
                            onClick = {
                                attachMenuOpen = false
                                if (isScreenSharing) onStopScreenShare() else onRequestScreenShare()
                            },
                        )
                        AttachOption(
                            icon = Icons.Default.CameraAlt,
                            label = "Camera",
                            tint = FridayColors.AccentSoft,
                            onClick = {
                                attachMenuOpen = false
                                onRequestCamera()
                            },
                        )
                        AttachOption(
                            icon = Icons.Default.SportsEsports,
                            label = "Gaming",
                            tint = FridayColors.Accent,
                            onClick = {
                                attachMenuOpen = false
                                onSubmitText("give me gaming community and valorant updates")
                            },
                        )
                        AttachOption(
                            icon = Icons.Default.Public,
                            label = "Briefing",
                            tint = FridayColors.TextPrimary,
                            onClick = {
                                attachMenuOpen = false
                                onOpenTab(FridayTab.WORLD_MONITOR)
                            },
                        )
                    }
                }
            }

            // Floating Frosted-Glass Composer Dock with Live Listening Waveform & Pulsing Stop Button
            val dockBorderBrush = if (isListening) {
                Brush.horizontalGradient(
                    colors = listOf(
                        FridayColors.Emerald.copy(alpha = 0.90f),
                        Color(0xFF38BDF8).copy(alpha = 0.88f),
                        FridayColors.Emerald.copy(alpha = 0.90f),
                    ),
                )
            } else {
                Brush.horizontalGradient(
                    colors = listOf(
                        FridayColors.HudBorder,
                        FridayColors.GlassBorder,
                        FridayColors.AccentSecondary.copy(alpha = 0.6f),
                    ),
                )
            }
            Surface(
                color = if (isListening) FridayColors.HudCard else FridayColors.GlassFill,
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(
                    width = if (isListening) 1.5.dp else 1.dp,
                    brush = dockBorderBrush,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isListening) {
                        Box(
                            modifier = Modifier.size(38.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            PulsingLiveDot(color = FridayColors.Emerald, sizeDp = 10)
                        }

                        // Unmistakable real-time animated voice waveform right inside the dock
                        LiveListeningDockWave(
                            amplitude = uiState.amplitude,
                            partialText = uiState.liveCaption,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                        )

                        // Pulsing emerald/cyan Stop button with expanding halo
                        PulsingMicStopButton(
                            amplitude = uiState.amplitude,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onVisualizerTap()
                            },
                        )
                    } else {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                attachMenuOpen = !attachMenuOpen
                            },
                            modifier = Modifier.size(38.dp),
                        ) {
                            Icon(
                                imageVector = if (attachMenuOpen) Icons.Default.Close else Icons.Default.Add,
                                contentDescription = "Vision and Tools",
                                tint = if (attachMenuOpen) FridayColors.Accent else FridayColors.TextSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (inputText.isEmpty()) {
                                Text(
                                    text = if (isWakeArmed) "Ask or say \"Hey FRIDAY\"…" else "Ask FRIDAY anything…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = FridayColors.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = FridayColors.TextPrimary),
                                cursorBrush = SolidColor(FridayColors.Accent),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(
                                    onSend = {
                                        if (inputText.isNotBlank()) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSubmitText(inputText)
                                            inputText = ""
                                        }
                                    },
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics { contentDescription = "Ask FRIDAY input" },
                            )
                        }

                        val hasInput = inputText.isNotBlank()
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(
                                    brush = Brush.linearGradient(
                                        colors = if (hasInput) {
                                            listOf(FridayColors.Accent, FridayColors.AccentSecondary)
                                        } else {
                                            listOf(FridayColors.AccentDim, FridayColors.HudElevated)
                                        },
                                    ),
                                )
                                .clickable {
                                    haptic.performHapticFeedback(
                                        if (hasInput) HapticFeedbackType.TextHandleMove else HapticFeedbackType.LongPress,
                                    )
                                    if (hasInput) {
                                        onSubmitText(inputText)
                                        inputText = ""
                                    } else {
                                        onVisualizerTap()
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (hasInput) Icons.Default.ArrowUpward else Icons.Default.Mic,
                                contentDescription = if (hasInput) "Send" else "Speak",
                                tint = if (hasInput) FridayColors.OnAccent else FridayColors.AccentSoft,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    // SecurityPolicy Confirmation Sheet
    uiState.pendingConfirmation?.let { req ->
        AlertDialog(
            onDismissRequest = { onConfirmDecision(false) },
            containerColor = FridayColors.HudCard,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = FridayColors.Amber)
                    Text("Confirm Action", color = FridayColors.TextPrimary)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(req.humanSummary, style = MaterialTheme.typography.bodyMedium, color = FridayColors.TextPrimary)
                    Text(
                        "Tool: ${req.toolName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = FridayColors.TextMuted,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { onConfirmDecision(true) },
                    colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = FridayColors.OnAccent),
                ) {
                    Text("Approve")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { onConfirmDecision(false) }) {
                    Text("Cancel", color = FridayColors.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun ThinkingShimmerCard(statusText: String) {
    val shimmerTransition = rememberInfiniteTransition(label = "thinking_shimmer")
    val shift by shimmerTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmer_shift",
    )

    val shimmerBrush = Brush.linearGradient(
        colors = listOf(
            FridayColors.GlassFill,
            FridayColors.AccentDim.copy(alpha = 0.85f),
            FridayColors.Accent.copy(alpha = 0.24f),
            FridayColors.GlassFill,
        ),
        start = Offset(shift * 900f - 450f, 0f),
        end = Offset(shift * 900f + 150f, 160f),
    )

    Surface(
        color = Color.Transparent,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(0.85.dp, FridayColors.GlassBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(shimmerBrush),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = FridayColors.Accent,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = statusText.ifBlank { "Thinking…" },
                style = MaterialTheme.typography.bodySmall,
                color = FridayColors.AccentSoft,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun buildTailoredFollowUps(uiState: FridayUiState): List<Pair<String, String>> {
    val last = uiState.messages.lastOrNull() ?: return emptyList()
    if (last.role != MessageRole.ASSISTANT || last.isError) return emptyList()

    val city = uiState.settings.defaultCity.substringBefore(",").ifBlank { "Bacolod" }
    val tools = last.toolTrace.map { it.toolName }.toSet()
    val lower = last.content.lowercase()
    val favTeam = uiState.memoryFacts.firstOrNull { fact ->
        val k = fact.key.lowercase()
        (k.contains("team") || k.contains("esports") || k.contains("org") || k.contains("club")) &&
            !k.contains("agent") && !k.contains("weapon") && !k.contains("map") && !k.contains("rank")
    }?.value?.take(24)

    return when {
        ToolNames.GET_WEATHER in tools -> listOf(
            "$city local news" to "Give me the latest news in $city right now",
            "Valorant updates" to "Give me latest Valorant updates and matches",
            "My open notes" to "List my notes",
        )

        ToolNames.VALORANT_ESPORTS in tools || lower.contains("valorant") || lower.contains("vct") -> buildList {
            if (!favTeam.isNullOrBlank()) {
                add("$favTeam updates" to "Check the latest Valorant matches and news for $favTeam")
            }
            add("Gaming & free drops" to "What free PC games and Steam PH deals are live right now?")
            add("Top Valorant Twitch" to "Check top live Valorant streams on Twitch")
            add("Set 15m match timer" to "Set a timer for 15 minutes for match start")
        }.take(3)

        ToolNames.GAMING_COMMUNITY in tools || lower.contains("steam") || lower.contains("giveaway") -> listOf(
            "Valorant Patch & VCT" to "Give me the latest Valorant patch version, roster news, and upcoming matches",
            "Only free PC games" to "List all active free PC game giveaways right now",
            "$city news" to "Give me the latest news in $city right now",
        )

        ToolNames.WEB_RESEARCH in tools || ToolNames.WORLD_MONITOR in tools || lower.contains(city.lowercase()) -> listOf(
            "$city weather" to "What is the weather in ${uiState.settings.defaultCity}?",
            "Valorant & Gaming" to "Catch me up on Valorant esports and Steam PH deals",
            "PH national headlines" to "Give me today's top Philippines national news headlines",
        )

        ToolNames.SAVE_MEMORY in tools || ToolNames.ADD_NOTE in tools -> listOf(
            "What do you remember?" to "What do you remember about me?",
            "My open notes" to "List my notes",
            "Full briefing" to "Catch me up on $city weather, local news, Valorant, and free games",
        )

        else -> listOf(
            "Catch me up" to "Catch me up on $city weather, local news, Valorant updates, and Steam PH deals",
            "Valorant & VCT" to "Give me the latest Valorant updates and esports matches",
            "Free PC drops" to "What free PC games and Steam deals are available right now?",
        )
    }
}

@Composable
private fun QuickGlanceRow(
    uiState: FridayUiState,
    onSubmitText: (String) -> Unit,
    onOpenBriefing: () -> Unit,
) {
    val w = uiState.latestWeather
    val defaultCityShort = uiState.settings.defaultCity.substringBefore(",").ifBlank { "Bacolod" }
    val cityShort = w?.locationLabel?.substringBefore(",")?.trim()?.takeIf { it.isNotEmpty() } ?: defaultCityShort
    val weatherLabel = if (w != null) {
        "$cityShort · ${String.format("%.0f", w.temperatureC)}°"
    } else {
        "$cityShort weather"
    }
    val favTeam = uiState.memoryFacts.firstOrNull { fact ->
        val k = fact.key.lowercase()
        (k.contains("team") || k.contains("esports") || k.contains("org") || k.contains("club")) &&
            !k.contains("agent") && !k.contains("weapon") && !k.contains("map") && !k.contains("rank")
    }?.value?.take(20)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlancePill(
            icon = Icons.Default.AutoAwesome,
            label = "Catch me up",
            accent = FridayColors.Accent,
            onClick = {
                onSubmitText("Catch me up on $cityShort weather, local news, Valorant updates, and gaming deals")
            },
        )
        GlancePill(
            icon = Icons.Default.WbSunny,
            label = weatherLabel,
            accent = FridayColors.AccentSoft,
            onClick = {
                if (w != null) onOpenBriefing() else onSubmitText("weather in ${uiState.settings.defaultCity}")
            },
        )
        GlancePill(
            icon = Icons.Default.SportsEsports,
            label = if (!favTeam.isNullOrBlank()) "$favTeam & VCT" else "Valorant Updates",
            accent = FridayColors.Accent,
            onClick = {
                if (!favTeam.isNullOrBlank()) {
                    onSubmitText("Give me latest Valorant updates, $favTeam news, and upcoming VCT matches")
                } else {
                    onSubmitText("give me latest valorant updates and esports matches")
                }
            },
        )
        GlancePill(
            icon = Icons.Default.SportsEsports,
            label = "Steam PH & Free Drops",
            accent = FridayColors.Emerald,
            onClick = { onSubmitText("what is new in the gaming community, Steam PH deals, and free games right now") },
        )
        GlancePill(
            icon = Icons.Default.Public,
            label = "$cityShort News",
            accent = FridayColors.AccentSoft,
            onClick = { onSubmitText("give me the latest news in ${uiState.settings.defaultCity} right now") },
        )
    }
}

@Composable
private fun GlancePill(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = FridayColors.GlassFill,
        border = BorderStroke(0.75.dp, FridayColors.HudBorder),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = FridayColors.TextPrimary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun GlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = FridayColors.GlassFill,
        border = BorderStroke(0.75.dp, FridayColors.HudBorder),
        modifier = Modifier.size(38.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = FridayColors.AccentSoft,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun AttachOption(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = FridayColors.TextSecondary)
    }
}

@Composable
private fun VisualContextPill(
    isScreenSharing: Boolean,
    frameLabel: String,
    frameBytes: ByteArray?,
    onStopScreenShare: () -> Unit,
    onClearFrame: () -> Unit,
) {
    val thumb = remember(frameBytes) {
        frameBytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
    }
    Surface(
        color = FridayColors.GlassFill,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(0.85.dp, if (isScreenSharing) FridayColors.Emerald.copy(alpha = 0.7f) else FridayColors.GlassBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb,
                    contentDescription = "Visual preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
            }
            Text(
                text = if (isScreenSharing) "Screen Vision live" else frameLabel,
                style = MaterialTheme.typography.bodySmall,
                color = FridayColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Surface(
                onClick = { if (isScreenSharing) onStopScreenShare() else onClearFrame() },
                shape = RoundedCornerShape(12.dp),
                color = FridayColors.HudElevated,
            ) {
                Text(
                    text = if (isScreenSharing) "Stop" else "Clear",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isScreenSharing) FridayColors.Crimson else FridayColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun FrostedMessageCard(message: ChatMessage) {
    val isUser = message.role == MessageRole.USER
    var expandTrace by remember(message.id) { mutableStateOf(false) }

    if (isUser) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.82f)
                    .clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                    .background(
                        brush = Brush.linearGradient(
                            colors = listOf(FridayColors.AccentDim, FridayColors.HudElevated),
                        ),
                    )
                    .padding(horizontal = 16.dp, vertical = 11.dp),
            ) {
                Column {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = FridayColors.AccentSoft,
                    )
                    message.attachmentSummary?.let { att ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = att,
                            style = MaterialTheme.typography.labelSmall,
                            color = FridayColors.Accent.copy(alpha = 0.85f),
                        )
                    }
                }
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StructuredReplyStack(
                messageId = message.id,
                rawContent = message.content,
                isError = message.isError,
                messageTimestampMs = message.timestampMs,
                toolTrace = message.toolTrace,
            )

            if (message.toolTrace.isNotEmpty()) {
                val allOk = message.toolTrace.all { it.status == "OK" || it.status == "CONFIRMED_OK" }
                val badgeText = if (expandTrace) {
                    "Hide verification"
                } else if (allOk) {
                    "✓ Verified · ${message.toolTrace.size} live ${if (message.toolTrace.size == 1) "check" else "checks"} ▾"
                } else {
                    "${message.toolTrace.size} action${if (message.toolTrace.size > 1) "s" else ""} ▾"
                }
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (allOk) FridayColors.Emerald.copy(alpha = 0.90f) else FridayColors.Accent.copy(alpha = 0.85f),
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .clickable { expandTrace = !expandTrace },
                )
                AnimatedVisibility(
                    visible = expandTrace,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Surface(
                        color = FridayColors.HudSurface.copy(alpha = 0.90f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.75.dp, FridayColors.HudBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            message.toolTrace.forEach { t ->
                                Text(
                                    text = "${t.toolName} · ${t.status} (${t.durationMs}ms)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = FridayColors.AccentSoft,
                                )
                                if (t.outputPreview.isNotBlank()) {
                                    Text(
                                        text = t.outputPreview,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = FridayColors.TextSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PulsingLiveDot(
    color: Color,
    sizeDp: Int = 8,
) {
    val transition = rememberInfiniteTransition(label = "live_dot")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse),
        label = "live_dot_alpha",
    )
    val scale by transition.animateFloat(
        initialValue = 0.82f,
        targetValue = 1.22f,
        animationSpec = infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse),
        label = "live_dot_scale",
    )
    Box(
        modifier = Modifier.size((sizeDp + 6).dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size((sizeDp + 6).dp)
                .scale(scale)
                .clip(CircleShape)
                .background(color.copy(alpha = pulse * 0.28f)),
        )
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.65f + pulse * 0.35f)),
        )
    }
}

private val DOCK_WAVE_WEIGHTS = floatArrayOf(0.45f, 0.72f, 0.95f, 0.68f, 1.0f, 0.80f, 0.92f, 0.58f, 0.84f, 0.62f, 0.42f)

@Composable
private fun LiveListeningDockWave(
    amplitude: Float,
    partialText: String,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "dock_wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283185f,
        animationSpec = infiniteRepeatable(tween(820, easing = LinearEasing), RepeatMode.Restart),
        label = "dock_wave_phase",
    )
    val smoothAmp by animateFloatAsState(
        targetValue = amplitude.coerceIn(0.10f, 1f),
        animationSpec = tween(90),
        label = "dock_amp",
    )

    val displayHint = when {
        partialText.startsWith("Heard", ignoreCase = true) -> "Hey FRIDAY heard · Speak"
        partialText.isNotBlank() &&
            !partialText.startsWith("Listening", ignoreCase = true) &&
            !partialText.startsWith("Owner Voice", ignoreCase = true) -> partialText
        else -> "Listening…"
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.8.dp),
            modifier = Modifier.height(26.dp),
        ) {
            DOCK_WAVE_WEIGHTS.forEachIndexed { idx, w ->
                val ripple = ((sin(phase + idx * 0.65f) + 1f) * 0.5f)
                val barFrac = (0.20f + (smoothAmp * 0.65f + ripple * 0.35f) * w).coerceIn(0.18f, 1f)
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height((6f + barFrac * 18f).dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            brush = Brush.verticalGradient(
                                colors = listOf(Color(0xFF38BDF8), FridayColors.Emerald),
                            ),
                        ),
                )
            }
        }
        Text(
            text = displayHint,
            style = MaterialTheme.typography.bodySmall.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp,
            ),
            color = FridayColors.Emerald,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PulsingMicStopButton(
    amplitude: Float,
    onClick: () -> Unit,
) {
    val transition = rememberInfiniteTransition(label = "stop_halo")
    val haloScale by transition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.28f,
        animationSpec = infiniteRepeatable(tween(720, easing = LinearEasing), RepeatMode.Reverse),
        label = "stop_halo_scale",
    )
    val haloAlpha by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.10f,
        animationSpec = infiniteRepeatable(tween(720, easing = LinearEasing), RepeatMode.Reverse),
        label = "stop_halo_alpha",
    )
    Box(
        modifier = Modifier
            .size(44.dp)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Stop listening and send" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .scale(haloScale + amplitude.coerceIn(0f, 1f) * 0.10f)
                .clip(CircleShape)
                .background(FridayColors.Emerald.copy(alpha = haloAlpha)),
        )
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(
                    brush = Brush.linearGradient(
                        colors = listOf(FridayColors.Emerald, Color(0xFF38BDF8)),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Stop,
                contentDescription = "Stop listening",
                tint = Color(0xFF041418),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
