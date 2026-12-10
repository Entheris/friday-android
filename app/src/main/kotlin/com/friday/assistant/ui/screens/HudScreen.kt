package com.friday.assistant.ui.screens

import android.graphics.BitmapFactory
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.StopScreenShare
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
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
import com.friday.assistant.core.common.MessageRole
import com.friday.assistant.feature.vision.ProjectionLifecycleState
import com.friday.assistant.ui.components.FridayVisualizer
import com.friday.assistant.ui.theme.FridayColors

@Composable
fun HudScreen(
    uiState: FridayUiState,
    onVisualizerTap: () -> Unit,
    onSubmitText: (String) -> Unit,
    onRequestScreenShare: () -> Unit,
    onStopScreenShare: () -> Unit,
    onRequestCamera: () -> Unit,
    onClearVisualFrame: () -> Unit,
    onToggleTelemetry: () -> Unit,
    onOpenTab: (FridayTab) -> Unit,
    onConfirmDecision: (Boolean) -> Unit,
    onDismissBanner: () -> Unit,
) {
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(uiState.messages.size) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.lastIndex)
        }
    }

    val isScreenSharing = uiState.projectionStatus.state == ProjectionLifecycleState.ACTIVE ||
        uiState.projectionStatus.state == ProjectionLifecycleState.STARTING_FOREGROUND

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FridayColors.VoidBlack)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        // Top HUD Status Strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when (uiState.assistantState) {
                                    AssistantState.ERROR -> FridayColors.Crimson
                                    AssistantState.AWAITING_CONFIRMATION -> FridayColors.Amber
                                    else -> FridayColors.CyanGlow
                                },
                            ),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "F.R.I.D.A.Y",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 2.sp,
                        ),
                        color = FridayColors.TextPrimary,
                    )
                    if (uiState.settings.ownerVoiceLockEnabled) {
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            color = FridayColors.Emerald.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, FridayColors.Emerald.copy(alpha = 0.55f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(Icons.Default.Lock, contentDescription = null, tint = FridayColors.Emerald, modifier = Modifier.size(10.dp))
                                Text("VOICE LOCK", style = MaterialTheme.typography.labelSmall, color = FridayColors.Emerald)
                            }
                        }
                    }
                }
                Text(
                    text = uiState.statusSubtext,
                    style = MaterialTheme.typography.labelSmall,
                    color = FridayColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(onClick = onToggleTelemetry) {
                Icon(
                    imageVector = Icons.Default.Terminal,
                    contentDescription = "Toggle Telemetry Panel",
                    tint = if (uiState.telemetryDrawerOpen) FridayColors.CyanGlow else FridayColors.TextSecondary,
                )
            }
        }

        // Optional status / warning banner
        uiState.bannerMessage?.let { msg ->
            Spacer(Modifier.height(6.dp))
            Surface(
                color = FridayColors.HudElevated,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, FridayColors.CyanGlow.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = FridayColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismissBanner, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = FridayColors.TextMuted)
                    }
                }
            }
        }

        // Active Screen-Share or Attached Visual Context Pill
        if (isScreenSharing || uiState.latestVisualFrame != null) {
            Spacer(Modifier.height(8.dp))
            VisualAttachmentBar(
                isScreenSharing = isScreenSharing,
                projectionMessage = uiState.projectionStatus.statusMessage,
                frameLabel = uiState.latestVisualFrame?.let { "${it.label} (${it.width}x${it.height})" },
                frameBytes = uiState.latestVisualFrame?.jpegBytes,
                onStopScreenShare = onStopScreenShare,
                onClearFrame = onClearVisualFrame,
            )
        }

        // Collapsible Live Telemetry Panel (inspired by the video's side HUD)
        if (uiState.telemetryDrawerOpen) {
            Spacer(Modifier.height(8.dp))
            TelemetryPanel(uiState = uiState)
        }

        // Center Glowing Visualizer + Dynamic Live Caption
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FridayVisualizer(
                state = uiState.assistantState,
                amplitude = uiState.amplitude,
                onTap = onVisualizerTap,
            )
            Text(
                text = uiState.liveCaption,
                style = MaterialTheme.typography.bodyMedium,
                color = FridayColors.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = when (uiState.assistantState) {
                    AssistantState.LISTENING -> "LISTENING • TAP TO STOP"
                    AssistantState.THINKING -> "PROCESSING REQUEST..."
                    AssistantState.SPEAKING -> "SPEAKING • TAP TO INTERRUPT"
                    AssistantState.AWAITING_CONFIRMATION -> "CONFIRMATION REQUIRED"
                    AssistantState.ERROR -> "CHECK DIAGNOSTICS OR RETRY"
                    AssistantState.IDLE -> if (uiState.capabilities.hasSpeechRecognizer) {
                        "TAP ORB TO SPEAK • OR TYPE BELOW"
                    } else {
                        "TYPE BELOW (NO SYSTEM SPEECH ENGINE)"
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = FridayColors.CyanGlow.copy(alpha = 0.8f),
            )
        }

        // Quick Action HUD Rail
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HudActionChip(
                label = "World Monitor",
                icon = Icons.Default.Public,
                highlighted = false,
                onClick = { onOpenTab(FridayTab.WORLD_MONITOR) },
            )
            HudActionChip(
                label = if (isScreenSharing) "Stop Share" else "Screen Vision",
                icon = if (isScreenSharing) Icons.AutoMirrored.Filled.StopScreenShare else Icons.AutoMirrored.Filled.ScreenShare,
                highlighted = isScreenSharing,
                onClick = { if (isScreenSharing) onStopScreenShare() else onRequestScreenShare() },
            )
            HudActionChip(
                label = "Camera",
                icon = Icons.Default.CameraAlt,
                highlighted = false,
                onClick = onRequestCamera,
            )
            HudActionChip(
                label = "Device Status",
                icon = Icons.Default.Terminal,
                highlighted = false,
                onClick = { onSubmitText("what time is it") },
            )
        }

        // Scrollable Conversation Feed with Transparent Tool Traces
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (uiState.messages.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                        border = BorderStroke(1.dp, FridayColors.HudBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "TRY SAYING OR TYPING",
                                style = MaterialTheme.typography.labelMedium,
                                color = FridayColors.CyanGlow,
                            )
                            Spacer(Modifier.height(6.dp))
                            val suggestions = listOf(
                                "What's happening around the world?",
                                "Set a timer for 5 minutes",
                                "Remember that my gym locker is B14",
                                "Calculate (48 * 12) + 95",
                            )
                            suggestions.forEach { sample ->
                                Text(
                                    text = "• $sample",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = FridayColors.TextSecondary,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSubmitText(sample) }
                                        .padding(vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
            items(uiState.messages, key = { it.id }) { msg ->
                MessageBubble(message = msg)
            }
        }

        Spacer(Modifier.height(6.dp))

        // Bottom Command Input Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = if (uiState.assistantState == AssistantState.LISTENING) FridayColors.CyanGlow else FridayColors.HudCard,
                border = BorderStroke(1.dp, FridayColors.CyanGlow.copy(alpha = 0.5f)),
            ) {
                IconButton(onClick = onVisualizerTap) {
                    Icon(
                        imageVector = if (uiState.capabilities.hasSpeechRecognizer) Icons.Default.Mic else Icons.Default.MicOff,
                        contentDescription = "Voice Input",
                        tint = if (uiState.assistantState == AssistantState.LISTENING) FridayColors.VoidBlack else FridayColors.CyanGlow,
                    )
                }
            }

            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = { Text("Ask FRIDAY anything...", color = FridayColors.TextMuted) },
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
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = FridayColors.CyanGlow,
                    unfocusedBorderColor = FridayColors.HudBorder,
                    focusedContainerColor = FridayColors.HudCard,
                    unfocusedContainerColor = FridayColors.HudCard,
                    focusedTextColor = FridayColors.TextPrimary,
                    unfocusedTextColor = FridayColors.TextPrimary,
                ),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.weight(1f),
            )

            Surface(
                shape = CircleShape,
                color = FridayColors.CyanGlow,
            ) {
                IconButton(
                    onClick = {
                        if (inputText.isNotBlank()) {
                            onSubmitText(inputText)
                            inputText = ""
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = FridayColors.VoidBlack,
                    )
                }
            }
        }
    }

    // SecurityPolicy Consequential Action Confirmation Dialog
    uiState.pendingConfirmation?.let { req ->
        AlertDialog(
            onDismissRequest = { onConfirmDecision(false) },
            containerColor = FridayColors.HudCard,
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = FridayColors.Amber) },
            title = { Text(req.title, color = FridayColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(req.humanSummary, color = FridayColors.TextPrimary)
                    Text(
                        text = "Tool: ${req.toolName} • Risk: ${req.riskLevel.name}",
                        style = MaterialTheme.typography.labelSmall,
                        color = FridayColors.Amber,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { onConfirmDecision(true) },
                    colors = ButtonDefaults.buttonColors(containerColor = FridayColors.CyanGlow, contentColor = FridayColors.VoidBlack),
                ) {
                    Text("Approve & Run")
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
private fun HudActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (highlighted) FridayColors.CyanDim else FridayColors.HudCard,
        border = BorderStroke(
            1.dp,
            if (highlighted) FridayColors.CyanGlow else FridayColors.HudBorder,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = FridayColors.CyanGlow, modifier = Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = FridayColors.TextPrimary)
        }
    }
}

@Composable
private fun VisualAttachmentBar(
    isScreenSharing: Boolean,
    projectionMessage: String,
    frameLabel: String?,
    frameBytes: ByteArray?,
    onStopScreenShare: () -> Unit,
    onClearFrame: () -> Unit,
) {
    val thumb = remember(frameBytes) {
        frameBytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
    }
    Surface(
        color = FridayColors.HudElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (isScreenSharing) FridayColors.Emerald else FridayColors.CyanGlow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb,
                    contentDescription = "Visual context preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isScreenSharing) "LIVE SCREEN VISION (RAM ONLY)" else "VISUAL CONTEXT ATTACHED",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isScreenSharing) FridayColors.Emerald else FridayColors.CyanGlow,
                )
                Text(
                    text = frameLabel ?: projectionMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = FridayColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isScreenSharing) {
                OutlinedButton(
                    onClick = onStopScreenShare,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("Stop", color = FridayColors.Crimson)
                }
            } else {
                IconButton(onClick = onClearFrame) {
                    Icon(Icons.Default.Close, contentDescription = "Clear image", tint = FridayColors.TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun TelemetryPanel(uiState: FridayUiState) {
    Card(
        colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
        border = BorderStroke(1.dp, FridayColors.CyanGlow.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("LIVE HUD TELEMETRY", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
            Text(
                "Android ${uiState.capabilities.androidRelease} (API ${uiState.capabilities.sdkInt}) • ${uiState.capabilities.manufacturer} ${uiState.capabilities.model}",
                style = MaterialTheme.typography.labelSmall,
                color = FridayColors.TextSecondary,
            )
            Text(
                "Memory facts: ${uiState.memoryFacts.size} • Notes: ${uiState.notes.size} • Notifications: ${uiState.recentNotifications.size} • Projection: ${uiState.projectionStatus.state.name}",
                style = MaterialTheme.typography.labelSmall,
                color = FridayColors.TextMuted,
            )
            val recentDiag = uiState.diagnosticEvents.takeLast(3)
            recentDiag.forEach { ev ->
                Text(
                    text = "[${ev.level.name}] ${ev.tag}: ${ev.message}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ev.level.name == "ERROR") FridayColors.Crimson else FridayColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    val isUser = message.role == MessageRole.USER
    var expandTrace by remember(message.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        Surface(
            color = when {
                isUser -> FridayColors.CyanDim.copy(alpha = 0.55f)
                message.isError -> FridayColors.Crimson.copy(alpha = 0.16f)
                else -> FridayColors.HudCard
            },
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(
                1.dp,
                when {
                    isUser -> FridayColors.CyanGlow.copy(alpha = 0.45f)
                    message.isError -> FridayColors.Crimson.copy(alpha = 0.6f)
                    else -> FridayColors.HudBorder
                },
            ),
            modifier = Modifier.fillMaxWidth(0.92f),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isUser) "YOU" else "FRIDAY",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isUser) FridayColors.CyanSoft else FridayColors.CyanGlow,
                    )
                    message.modelUsed?.let { model ->
                        Text(
                            text = model,
                            style = MaterialTheme.typography.labelSmall,
                            color = FridayColors.TextMuted,
                        )
                    }
                }
                message.attachmentSummary?.let { att ->
                    Text(
                        text = "Attached: $att",
                        style = MaterialTheme.typography.labelSmall,
                        color = FridayColors.Emerald,
                    )
                }
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = FridayColors.TextPrimary,
                )
                if (message.toolTrace.isNotEmpty()) {
                    Text(
                        text = if (expandTrace) {
                            "Hide tool trace (${message.toolTrace.size})"
                        } else {
                            "Tools used: ${message.toolTrace.joinToString { "${it.toolName} [${it.status}]" }} ▸"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = FridayColors.CyanSoft,
                        modifier = Modifier.clickable { expandTrace = !expandTrace },
                    )
                    if (expandTrace) {
                        message.toolTrace.forEach { trace ->
                            Surface(
                                color = FridayColors.VoidBlack.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    Text(
                                        text = "${trace.toolName} • ${trace.status} (${trace.durationMs}ms)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = FridayColors.CyanGlow,
                                    )
                                    if (trace.outputPreview.isNotBlank()) {
                                        Text(
                                            text = trace.outputPreview,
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
