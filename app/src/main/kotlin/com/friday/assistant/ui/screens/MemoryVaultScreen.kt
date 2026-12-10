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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.friday.assistant.FridayUiState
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
            .padding(horizontal = 14.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("MEMORY & PRIVACY VAULT", style = MaterialTheme.typography.headlineSmall, color = FridayColors.TextPrimary)
            Text("ENCRYPTED LOCAL SQLITE + ANDROID KEYSTORE AES-256-GCM", style = MaterialTheme.typography.labelSmall, color = FridayColors.CyanGlow)
        }

        // Privacy Transparency Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.Emerald.copy(alpha = 0.45f)),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = FridayColors.Emerald)
                        Text("How FRIDAY stores & protects your data", style = MaterialTheme.typography.titleMedium, color = FridayColors.TextPrimary)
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
                            Text("Share/Export JSON", color = FridayColors.CyanGlow)
                        }
                        OutlinedButton(onClick = { confirmWipe = true }) {
                            Text("Wipe All Data", color = FridayColors.Crimson)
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
                    Text("ADD MEMORY FACT", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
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
                        colors = ButtonDefaults.buttonColors(containerColor = FridayColors.CyanGlow, contentColor = FridayColors.VoidBlack),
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
                    border = BorderStroke(1.dp, FridayColors.HudBorder),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(fact.key, style = MaterialTheme.typography.titleMedium, color = FridayColors.CyanSoft)
                            Text(fact.value, style = MaterialTheme.typography.bodyMedium, color = FridayColors.TextPrimary)
                        }
                        IconButton(onClick = { onDeleteFact(fact.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete Fact", tint = FridayColors.Crimson)
                        }
                    }
                }
            }
        }

        // Local Notes & Tasks Section
        item {
            Spacer(Modifier.height(6.dp))
            Text("ENCRYPTED NOTES & TASKS (${uiState.notes.size})", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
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
                    colors = ButtonDefaults.buttonColors(containerColor = FridayColors.CyanGlow, contentColor = FridayColors.VoidBlack),
                ) {
                    Text("Add")
                }
            }
        }

        items(uiState.notes, key = { it.id }) { note ->
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.HudBorder),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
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
