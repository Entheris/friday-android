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
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
 * Lean, minimalist FRIDAY flagship screen.
 * Zero bottom tab bars, zero developer status clutter — just FRIDAY, conversation, and a floating glass composer.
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FridayColors.VoidBlack)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp),
    ) {
        // Ultra-clean Minimalist Top Bar (Wordmark + 2 quiet circular icons)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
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
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 3.2.sp,
                        fontSize = 14.sp,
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

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasMessages) {
                    MinimalIconCircle(
                        icon = Icons.Default.Edit,
                        contentDescription = "New Chat",
                        onClick = onNewChat,
                    )
                }
                MinimalIconCircle(
                    icon = Icons.Default.Public,
                    contentDescription = "Briefing",
                    onClick = { onOpenTab(FridayTab.WORLD_MONITOR) },
                )
                MinimalIconCircle(
                    icon = Icons.Default.Tune,
                    contentDescription = "Settings",
                    onClick = { onOpenTab(FridayTab.SETTINGS) },
                )
            }
        }

        // Subtle dismissible toast pill only when an actionable notice arises
        AnimatedVisibility(visible = uiState.bannerMessage != null, enter = fadeIn(), exit = fadeOut()) {
            uiState.bannerMessage?.let { msg ->
                Surface(
                    color = FridayColors.HudCard,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(0.75.dp, FridayColors.HudBorder),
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
                            color = FridayColors.TextSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onDismissBanner, modifier = Modifier.size(22.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = FridayColors.TextMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        // Main Spatial Canvas: Centered Stark Presence when empty, Compact Presence + Editorial Feed during conversation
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
                        sizeDp = 172.dp,
                    )
                    Text(
                        text = uiState.liveCaption,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Normal,
                        ),
                        color = FridayColors.TextPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    val activeWhisper = when (uiState.assistantState) {
                        AssistantState.LISTENING -> "Listening…"
                        AssistantState.THINKING -> "Thinking…"
                        AssistantState.SPEAKING -> "Speaking"
                        AssistantState.AWAITING_CONFIRMATION -> "Awaiting confirmation"
                        else -> null
                    }
                    if (activeWhisper != null) {
                        Text(
                            text = activeWhisper,
                            style = MaterialTheme.typography.labelMedium,
                            color = FridayColors.AccentSoft.copy(alpha = 0.8f),
                        )
                    }
                }
            }

            // Whisper-quiet suggestion pills (vanish once chat begins)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val quickPrompts = listOf(
                    "Weather in ${uiState.settings.defaultCity}",
                    "Philippines news",
                    "Set a 5 minute timer",
                )
                quickPrompts.forEach { prompt ->
                    Surface(
                        onClick = { onSubmitText(prompt) },
                        shape = RoundedCornerShape(18.dp),
                        color = FridayColors.HudSurface,
                        border = BorderStroke(0.75.dp, FridayColors.HudBorder),
                    ) {
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.bodySmall,
                            color = FridayColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        } else {
            // Compact live presence orb above clean editorial conversation
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                FridayVisualizer(
                    state = uiState.assistantState,
                    amplitude = uiState.amplitude,
                    onTap = onVisualizerTap,
                    sizeDp = 76.dp,
                )
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(uiState.messages, key = { it.id }) { msg ->
                    MinimalMessageItem(message = msg)
                }
            }
        }

        // Compact floating pill ONLY when Screen Vision or Camera image is active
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

        // Floating Attach / Vision Popover Menu (toggled by '+' button inside composer)
        AnimatedVisibility(visible = attachMenuOpen, enter = fadeIn(), exit = fadeOut()) {
            Surface(
                color = FridayColors.HudCard,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(0.75.dp, FridayColors.HudBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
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

        // Sleek Floating Pill Composer (auto-glides cleanly above keyboard via MainActivity imePadding)
        Surface(
            color = FridayColors.HudCard,
            shape = RoundedCornerShape(28.dp),
            border = BorderStroke(0.8.dp, FridayColors.HudBorder),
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
                            text = "Ask FRIDAY…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = FridayColors.TextMuted,
                        )
                    }
                    BasicTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = FridayColors.TextPrimary),
                        cursorBrush = SolidColor(FridayColors.Accent),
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

                val hasDraft = inputText.isNotBlank()
                val isListening = uiState.assistantState == AssistantState.LISTENING
                Surface(
                    shape = CircleShape,
                    color = when {
                        hasDraft -> FridayColors.Accent
                        isListening -> FridayColors.Accent
                        else -> FridayColors.HudElevated
                    },
                    modifier = Modifier.size(40.dp),
                ) {
                    IconButton(
                        onClick = {
                            if (hasDraft) {
                                onSubmitText(inputText)
                                inputText = ""
                            } else {
                                onVisualizerTap()
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (hasDraft) Icons.Default.ArrowUpward else Icons.Default.Mic,
                            contentDescription = if (hasDraft) "Send" else "Speak",
                            tint = if (hasDraft || isListening) Color(0xFF140D02) else FridayColors.TextPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }

    // SecurityPolicy Consequential Action Confirmation Sheet
    uiState.pendingConfirmation?.let { req ->
        AlertDialog(
            onDismissRequest = { onConfirmDecision(false) },
            containerColor = FridayColors.HudCard,
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = FridayColors.Amber) },
            title = { Text(req.title, color = FridayColors.TextPrimary) },
            text = {
                Text(req.humanSummary, style = MaterialTheme.typography.bodyMedium, color = FridayColors.TextSecondary)
            },
            confirmButton = {
                Button(
                    onClick = { onConfirmDecision(true) },
                    colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = Color(0xFF140D02)),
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
private fun MinimalIconCircle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = FridayColors.HudSurface,
        border = BorderStroke(0.75.dp, FridayColors.HudBorder),
        modifier = Modifier.size(38.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = FridayColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun AttachOption(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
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
            .padding(horizontal = 14.dp, vertical = 6.dp),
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
        color = FridayColors.HudCard,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(0.75.dp, if (isScreenSharing) FridayColors.Emerald.copy(alpha = 0.6f) else FridayColors.Accent.copy(alpha = 0.5f)),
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
private fun MinimalMessageItem(message: ChatMessage) {
    val isUser = message.role == MessageRole.USER
    var expandTrace by remember(message.id) { mutableStateOf(false) }

    if (isUser) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(
                color = FridayColors.HudElevated,
                shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
                modifier = Modifier.fillMaxWidth(0.84f),
            ) {
                Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp)) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = FridayColors.TextPrimary,
                    )
                    message.attachmentSummary?.let { att ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = att,
                            style = MaterialTheme.typography.labelSmall,
                            color = FridayColors.AccentSoft.copy(alpha = 0.8f),
                        )
                    }
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (message.isError) FridayColors.Crimson else FridayColors.Accent),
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
                        "Hide details"
                    } else {
                        "${message.toolTrace.size} action${if (message.toolTrace.size > 1) "s" else ""} ▾"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = FridayColors.TextMuted,
                    modifier = Modifier
                        .padding(start = 16.dp)
                        .clickable { expandTrace = !expandTrace },
                )
                if (expandTrace) {
                    Surface(
                        color = FridayColors.HudSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.75.dp, FridayColors.HudBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp),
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
            bold != null -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = FridayColors.TextPrimary)) { append(bold) }
            italic != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = FridayColors.AccentSoft)) { append(italic) }
        }
        cursor = match.range.last + 1
    }
    if (cursor < cleaned.length) {
        append(cleaned.substring(cursor))
    }
}
