package com.friday.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.friday.assistant.FridayUiState
import com.friday.assistant.core.common.FreshnessTimeFormatter
import com.friday.assistant.core.common.RelativeDateResolver
import com.friday.assistant.ui.theme.FridayColors

@Composable
fun MemoryVaultScreen(
    uiState: FridayUiState,
    onAddFact: (String, String, String) -> Unit,
    onDeleteFact: (String) -> Unit,
    onAddNote: (String, String) -> Unit,
    onToggleNote: (String) -> Unit,
    onDeleteNote: (String) -> Unit,
    onExportJson: () -> Unit,
    onWipeAll: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var newKey by remember { mutableStateOf("") }
    var newVal by remember { mutableStateOf("") }
    var newNote by remember { mutableStateOf("") }
    var confirmWipe by remember { mutableStateOf(false) }

    val filteredFacts = remember(uiState.memoryFacts, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) uiState.memoryFacts else uiState.memoryFacts.filter {
            it.key.lowercase().contains(q) || it.value.lowercase().contains(q)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(FridayColors.VoidBlack)
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Privacy Transparency Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                border = BorderStroke(0.75.dp, FridayColors.HudBorder),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = FridayColors.Emerald)
                        Text("Encrypted local memory", style = MaterialTheme.typography.titleMedium, color = FridayColors.TextPrimary)
                    }
                    Text(
                        "• Memory facts, notes, and chat history are encrypted locally with AES-256-GCM via Android Keystore.\n" +
                            "• Nothing leaves your phone unless you configure an AI provider or opt into a network integration.\n" +
                            "• Screen snapshots live in RAM only and vanish when you stop sharing or close the app.\n" +
                            "• You can inspect, export, delete individual items, or wipe everything anytime.",
                        style = MaterialTheme.typography.bodySmall,
                        color = FridayColors.TextSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onExportJson) {
                            Text("Export JSON", color = FridayColors.Accent, maxLines = 1)
                        }
                        OutlinedButton(onClick = { confirmWipe = true }) {
                            Text("Wipe All", color = FridayColors.Crimson, maxLines = 1)
                        }
                    }
                }
            }
        }

        // Add Memory Fact
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.HudBorder),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Add memory fact", style = MaterialTheme.typography.titleMedium, color = FridayColors.Accent)
                    OutlinedTextField(
                        value = newKey,
                        onValueChange = { newKey = it },
                        label = { Text("Topic / Key (e.g. Favorite Team)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newVal,
                        onValueChange = { newVal = it },
                        label = { Text("Detail to remember") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            if (newKey.isNotBlank() && newVal.isNotBlank()) {
                                onAddFact(newKey, newVal, "general")
                                newKey = ""
                                newVal = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = FridayColors.OnAccent),
                    ) {
                        Text("Save Fact")
                    }
                }
            }
        }

        // Search Memory Facts
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Search ${uiState.memoryFacts.size} stored facts...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (filteredFacts.isEmpty()) {
            item {
                Text(
                    text = "No stored memory facts match your filter.",
                    style = MaterialTheme.typography.bodySmall,
                    color = FridayColors.TextMuted,
                )
            }
        } else {
            items(filteredFacts, key = { it.id }) { fact ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(0.75.dp, FridayColors.HudBorder),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(fact.key, style = MaterialTheme.typography.titleMedium, color = FridayColors.AccentSoft)
                                Text(fact.value, style = MaterialTheme.typography.bodyMedium, color = FridayColors.TextPrimary)
                            }
                            IconButton(onClick = { onDeleteFact(fact.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete Fact", tint = FridayColors.Crimson)
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = FridayColors.HudBorder.copy(alpha = 0.4f))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                Icons.Default.Schedule,
                                contentDescription = null,
                                tint = FridayColors.Accent.copy(alpha = 0.58f),
                                modifier = Modifier.size(11.dp),
                            )
                            Text(
                                text = "Saved ${FreshnessTimeFormatter.formatShortDateAndTime(fact.updatedAtMs)} · Encrypted",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                color = FridayColors.TextSecondary.copy(alpha = 0.58f),
                            )
                        }
                    }
                }
            }
        }

        // Local Notes & Tasks Section
        item {
            Spacer(Modifier.height(6.dp))
            Text("Notes & tasks (${uiState.notes.size})", style = MaterialTheme.typography.titleMedium, color = FridayColors.Accent)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newNote,
                    onValueChange = { newNote = it },
                    label = { Text("Quick note or task...") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        if (newNote.isNotBlank()) {
                            onAddNote(newNote, "")
                            newNote = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = FridayColors.OnAccent),
                ) {
                    Text("Add")
                }
            }
        }

        items(uiState.notes, key = { it.id }) { note ->
            val resolvedFallback = remember(note.id, note.title, note.body, note.dueDateLabel) {
                if (note.dueDateLabel.isNotBlank()) {
                    note.dueDateIso to note.dueDateLabel
                } else {
                    RelativeDateResolver.resolve("${note.title} ${note.body}")?.let { it.isoDate to it.fullLabel() }
                }
            }
            val countdown = resolvedFallback?.first?.let { RelativeDateResolver.formatCountdown(it) }.orEmpty()
            val addedStamp = FreshnessTimeFormatter.formatShortDateAndTime(note.createdAtMs)

            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(0.75.dp, FridayColors.HudBorder),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = note.isDone, onCheckedChange = { onToggleNote(note.id) })
                        Column(modifier = Modifier.weight(1f)) {
                            Text(note.title, color = if (note.isDone) FridayColors.TextMuted else FridayColors.TextPrimary)
                            if (note.body.isNotBlank()) {
                                Text(note.body, style = MaterialTheme.typography.bodySmall, color = FridayColors.TextSecondary)
                            }
                        }
                        IconButton(onClick = { onDeleteNote(note.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete Note", tint = FridayColors.TextMuted)
                        }
                    }

                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = FridayColors.HudBorder.copy(alpha = 0.42f),
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (resolvedFallback != null) {
                            Surface(
                                color = FridayColors.Accent.copy(alpha = 0.13f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(1f, fill = false),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        Icons.Default.CalendarToday,
                                        contentDescription = null,
                                        tint = FridayColors.AccentSoft,
                                        modifier = Modifier.size(11.dp),
                                    )
                                    Text(
                                        text = if (countdown.isNotBlank()) "${resolvedFallback.second} · $countdown" else resolvedFallback.second,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Medium,
                                        ),
                                        color = FridayColors.AccentSoft,
                                        maxLines = 1,
                                    )
                                }
                            }
                            Spacer(Modifier.weight(0.01f))
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = FridayColors.TextMuted.copy(alpha = 0.65f),
                                    modifier = Modifier.size(11.dp),
                                )
                                Text(
                                    text = "Encrypted note",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    color = FridayColors.TextSecondary.copy(alpha = 0.58f),
                                    maxLines = 1,
                                )
                            }
                        }
                        Text(
                            text = if (resolvedFallback != null && resolvedFallback.second.contains("·")) {
                                "Added ${addedStamp.substringBefore(" ·")}"
                            } else {
                                "Added $addedStamp"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = FridayColors.TextSecondary.copy(alpha = 0.55f),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            containerColor = FridayColors.HudCard,
            title = { Text("Wipe All Local Data?", color = FridayColors.Crimson) },
            text = {
                Text(
                    "This permanently deletes all saved memory facts, notes, chat messages, and custom webhooks on this device. API keys in Settings are kept unless cleared separately.",
                    color = FridayColors.TextPrimary,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmWipe = false
                        onWipeAll()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Crimson),
                ) {
                    Text("Erase Everything")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { confirmWipe = false }) { Text("Cancel") }
            },
        )
    }
}
