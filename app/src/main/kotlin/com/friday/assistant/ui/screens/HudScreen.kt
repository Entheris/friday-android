package com.friday.assistant.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.friday.assistant.FridayTab
import com.friday.assistant.FridayUiState
import com.friday.assistant.core.common.AssistantState
import com.friday.assistant.core.common.ChatMessage
import com.friday.assistant.core.common.MessageRole
import com.friday.assistant.feature.vision.ProjectionLifecycleState
import com.friday.assistant.ui.components.FridayVisualizer
import com.friday.assistant.ui.theme.FridayColors

/**
 * Living Neural Core HUD.
 * Deep space radial ambient glow, holographic neural core centerpiece, live quick-glance glass pills
 * (Bacolod weather, Valorant, Gaming Hub, News), frosted-glass conversation cards, and floating glass dock.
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
    onOpenTab: (FridayTab) -> Unit,
    onConfirmDecision: (Boolean) -> Unit,
    onDismissBanner: () -> Unit,
) {
    var inputText by remember { mutableStateOf("") }
    var attachMenuOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(uiState.messages.size) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.lastIndex)
        }
    }

    val isScreenSharing = uiState.projectionStatus.state == ProjectionLifecycleState.ACTIVE ||
        uiState.projectionStatus.state == ProjectionLifecycleState.STARTING_FOREGROUND
    val hasMessages = uiState.messages.isNotEmpty()
    val ambientColor = FridayColors.AmbientGlow
    val secondaryColor = FridayColors.AccentSecondary
    val voidBlack = FridayColors.VoidBlack

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(voidBlack)
            .drawBehind {
                // Atmospheric radial cyber-nebula backdrop anchored behind the Neural Core
                val centerY = if (hasMessages) size.height * 0.16f else size.height * 0.36f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            ambientColor.copy(alpha = if (uiState.assistantState == AssistantState.IDLE) 0.20f else 0.30f),
                            secondaryColor.copy(alpha = 0.08f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width * 0.5f, centerY),
                        radius = size.width * 0.92f,
                    ),
                    radius = size.width * 0.92f,
                    center = Offset(size.width * 0.5f, centerY),
                )
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
        ) {
            // Sleek Floating Glass Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = FridayColors.GlassFill,
                    border = BorderStroke(0.75.dp, FridayColors.HudBorder),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    when (uiState.assistantState) {
                                        AssistantState.ERROR -> FridayColors.Crimson
                                        AssistantState.AWAITING_CONFIRMATION -> FridayColors.Amber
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
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (hasMessages) {
                        GlassCircleButton(
                            icon = Icons.Default.Edit,
                            contentDescription = "New Chat",
                            onClick = onNewChat,
                        )
                    }
                    GlassCircleButton(
                        icon = Icons.Default.Public,
                        contentDescription = "Briefing",
                        onClick = { onOpenTab(FridayTab.WORLD_MONITOR) },
                    )
                    GlassCircleButton(
                        icon = Icons.Default.Tune,
                        contentDescription = "Settings",
                        onClick = { onOpenTab(FridayTab.SETTINGS) },
                    )
                }
            }

            // Dismissible frosted notice pill when actionable
            AnimatedVisibility(visible = uiState.bannerMessage != null, enter = fadeIn(), exit = fadeOut()) {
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

            // Main Canvas: Living Holographic Core Hero OR Compact Core + Frosted Glass Feed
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
                            sizeDp = 208.dp,
                        )
                        Text(
                            text = uiState.liveCaption,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = FridayColors.TextPrimary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )

                        // Sleek state whisper badge
                        val stateLabel = when (uiState.assistantState) {
                            AssistantState.LISTENING -> "Listening…"
                            AssistantState.THINKING -> "Processing…"
                            AssistantState.SPEAKING -> "Speaking · tap orb to interrupt"
                            AssistantState.AWAITING_CONFIRMATION -> "Awaiting confirmation"
                            AssistantState.ERROR -> "Tap core to retry"
                            AssistantState.IDLE -> "Tap core to speak"
                        }
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = FridayColors.AccentDim.copy(alpha = 0.65f),
                            border = BorderStroke(0.75.dp, FridayColors.GlassBorder),
                        ) {
                            Text(
                                text = stateLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = FridayColors.AccentSoft,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                // Live Quick-Glance Glass Pills (Weather, Valorant, Gaming Community, News)
                QuickGlanceRow(
                    uiState = uiState,
                    onSubmitText = onSubmitText,
                    onOpenBriefing = { onOpenTab(FridayTab.WORLD_MONITOR) },
                )
                Spacer(Modifier.height(10.dp))
            } else {
                // Compact live Neural Core + slim status ribbon above translucent conversation
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    FridayVisualizer(
                        state = uiState.assistantState,
                        amplitude = uiState.amplitude,
                        onTap = onVisualizerTap,
                        sizeDp = 88.dp,
                    )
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
                        FrostedMessageCard(message = msg)
                    }
                }
            }

            // Visual Context Pill when Screen Vision / Camera is active
            if (isScreenSharing || uiState.latestVisualFrame != null) {
                VisualContextPill(
                    isScreenSharing = isScreenSharing,
                    frameLabel = uiState.latestVisualFrame?.label ?: "Screen Vision active",
                    frameBytes = uiState.latestVisualFrame?.jpegBytes,
                    onStopScreenShare = onStopScreenShare,
                    onClearFrame = onClearVisualFrame,
                )
                Spacer(Modifier.height(8.dp))
            }

            // Frosted Vision & Hub Drawer toggled by '+'
            AnimatedVisibility(visible = attachMenuOpen, enter = fadeIn(), exit = fadeOut()) {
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

            // Floating Frosted-Glass Composer Dock with Luminous Gradient Border
            Surface(
                color = FridayColors.GlassFill,
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(
                    width = 1.dp,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            FridayColors.HudBorder,
                            FridayColors.GlassBorder,
                            FridayColors.AccentSecondary.copy(alpha = 0.55f),
                        ),
                    ),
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
                    IconButton(
                        onClick = { attachMenuOpen = !attachMenuOpen },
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
                                text = "Ask FRIDAY anything…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = FridayColors.TextMuted,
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
                                        onSubmitText(inputText)
                                        inputText = ""
                                    }
                                },
                            ),
                            modifier = Modifier.fillMaxWidth(),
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
private fun QuickGlanceRow(
    uiState: FridayUiState,
    onSubmitText: (String) -> Unit,
    onOpenBriefing: () -> Unit,
) {
    val w = uiState.latestWeather
    val weatherLabel = if (w != null) {
        "${uiState.settings.defaultCity.substringBefore(",")} · ${String.format("%.0f", w.temperatureC)}°"
    } else {
        "${uiState.settings.defaultCity} weather"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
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
            label = "Valorant Updates",
            accent = FridayColors.Accent,
            onClick = { onSubmitText("give me latest valorant updates and esports matches") },
        )
        GlancePill(
            icon = Icons.Default.SportsEsports,
            label = "Gaming & Free Drops",
            accent = FridayColors.Emerald,
            onClick = { onSubmitText("what is new in the gaming community and free games right now") },
        )
        GlancePill(
            icon = Icons.Default.Public,
            label = "Bacolod News",
            accent = FridayColors.AccentSoft,
            onClick = { onSubmitText("give me the latest news in bacolod city right now") },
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
        Surface(
            color = FridayColors.GlassFill,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(
                width = 0.75.dp,
                color = if (message.isError) FridayColors.Crimson.copy(alpha = 0.45f) else FridayColors.HudBorder,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .width(3.dp)
                            .height(18.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(
                                brush = Brush.verticalGradient(
                                    colors = if (message.isError) {
                                        listOf(FridayColors.Crimson, FridayColors.Crimson.copy(alpha = 0.4f))
                                    } else {
                                        listOf(FridayColors.AccentSoft, FridayColors.Accent, FridayColors.AccentSecondary)
                                    },
                                ),
                            ),
                    )
                    val formatted = remember(message.content) { formatAssistantRichText(message.content) }
                    Text(
                        text = formatted,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (message.isError) FridayColors.Crimson else FridayColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                }

                if (message.toolTrace.isNotEmpty()) {
                    Text(
                        text = if (expandTrace) {
                            "Hide actions"
                        } else {
                            "${message.toolTrace.size} action${if (message.toolTrace.size > 1) "s" else ""} ▾"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = FridayColors.Accent.copy(alpha = 0.85f),
                        modifier = Modifier
                            .padding(start = 13.dp)
                            .clickable { expandTrace = !expandTrace },
                    )
                    if (expandTrace) {
                        Surface(
                            color = FridayColors.HudSurface.copy(alpha = 0.85f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.75.dp, FridayColors.HudBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 13.dp),
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
}

private val RICH_TOKEN_REGEX = Regex("""\*\*(.+?)\*\*|\*([^*\n]+?)\*""")
private val BULLET_LINE_REGEX = Regex("""(?m)^[\t ]*\*\s+""")

private fun formatAssistantRichText(raw: String) = buildAnnotatedString {
    val cleaned = BULLET_LINE_REGEX.replace(raw, "• ")
    var cursor = 0
    for (match in RICH_TOKEN_REGEX.findAll(cleaned)) {
        if (match.range.first > cursor) {
            append(cleaned.substring(cursor, match.range.first))
        }
        val bold = match.groups[1]?.value
        val italic = match.groups[2]?.value
        when {
            bold != null -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = FridayColors.AccentSoft)) { append(bold) }
            italic != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = FridayColors.Accent)) { append(italic) }
        }
        cursor = match.range.last + 1
    }
    if (cursor < cleaned.length) {
        append(cleaned.substring(cursor))
    }
}
