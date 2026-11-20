package com.soniscanningsolutions.instantx

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun SettingsScreen(ledger: Ledger, audio: AudioLibrary, onChange: (Preferences) -> Unit,
    folder: () -> Unit, importBill: () -> Unit, exportSettings: (Boolean) -> Unit,
    importSettings: () -> Unit, transferBusy: Boolean) {
    val prefs = ledger.preferences
    var section by remember { mutableStateOf("") }
    var reset by remember { mutableIntStateOf(0) }
    var export by remember { mutableStateOf(false) }
    var confirmImport by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf(false) }
    ScreenColumn {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)
        Text("SSS InstantX V16")
        Choice("Category", section.ifBlank { "Select" }, listOf("Appearance", "Billing", "Receipt Format", "Audio")) { section = it }
        when (section) {
            "Appearance" -> {
                Choice("Theme", prefs.theme, listOf("System", "Light", "Dark")) { onChange(prefs.copy(theme = it)) }
                Choice("Navigation Language", prefs.language, listOf("English", "Hindi", "Marathi")) { onChange(prefs.copy(language = it)) }
                Toggle("Animations", prefs.animations) { onChange(prefs.copy(animations = it)) }
            }
            "Billing" -> {
                Toggle("Instant Scan", prefs.instant) { onChange(prefs.copy(instant = it)) }
                SettingText("Currency Symbol", prefs.currency) { if (it.isNotBlank() && it.length <= 8) onChange(prefs.copy(currency = it)) }
                SettingText("Rounding Increment (0 = Off)", prefs.rounding) {
                    val number = it.toBigDecimalOrNull()
                    if (number != null && number.signum() >= 0 && number.scale() in 0..2) onChange(prefs.copy(rounding = it))
                    else ledger.error = "Enter an increment with up to two decimals, or 0 to turn rounding off."
                }
                Action(if (prefs.archive == null) "Choose Billing Location" else "Change Billing Location", onClick = folder)
            }
            "Receipt Format" -> {
                Action("Edit Receipt Layout") { editor = true }
                SettingText("Association Name", prefs.business) { onChange(prefs.copy(business = it)) }
                SettingText("Footer", prefs.footer) { onChange(prefs.copy(footer = it)) }
                ReceiptLabel.entries.filter { it != ReceiptLabel.GST }.forEach { field ->
                    val custom = prefs.labels[field]
                    SettingText(if (custom == null) field.display else "${field.display} ($custom)", custom.orEmpty()) {
                        val labels = if (it.isBlank()) prefs.labels - field else prefs.labels + (field to it)
                        onChange(prefs.copy(labels = labels))
                    }
                }
                TextButton({ reset = 1 }) { Text("Reset Receipt Format", color = MaterialTheme.colorScheme.error) }
            }
            "Audio" -> {
                Toggle("Button and Scan Sounds", prefs.sound) { onChange(prefs.copy(sound = it)) }
                Toggle("Vibration", prefs.vibration) { onChange(prefs.copy(vibration = it)) }
                MusicSettings(audio)
            }
        }
        HorizontalDivider()
        Text("Import and Reset", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(importBill) { Text("Import V16 TXT Bill") }
        FlowActions {
            OutlinedButton({ export = true }, enabled = !transferBusy) { Text("Export Settings") }
            OutlinedButton({ confirmImport = true }, enabled = !transferBusy) { Text("Import Settings") }
        }
        if (transferBusy) LinearProgressIndicator()
        TextButton({ reset = 2 }) { Text("Restore Defaults", color = MaterialTheme.colorScheme.error) }
    }
    if (export) AlertDialog(onDismissRequest = { export = false }, title = { Text("Export Settings") },
        text = { Toggle("Include Bill History", history) { history = it } },
        confirmButton = { Action("Choose Destination") { export = false; exportSettings(history) } },
        dismissButton = { TextButton({ export = false }) { Text("Cancel") } })
    if (confirmImport) AlertDialog(onDismissRequest = { confirmImport = false }, title = { Text("Import Settings?") },
        text = { Text("The archive will replace app preferences and the music library. Existing bills will be kept.") },
        confirmButton = { Action("Choose ZIP") { confirmImport = false; importSettings() } },
        dismissButton = { TextButton({ confirmImport = false }) { Text("Cancel") } })
    if (editor) GridEditor(prefs, onChange) { editor = false }
    if (reset > 0) AlertDialog(onDismissRequest = { reset = 0 }, title = {
        Text(when (reset) { 1 -> "Reset Receipt Format?"; 2 -> "Restore Defaults?"; else -> "Confirm Restore Defaults" })
    }, text = {
        Text(if (reset == 1) "Reset custom labels and the footer. Bills, numbering and association name are kept."
        else "Restore app appearance and billing preferences. Bills, numbering, the billing location and association name are kept.")
    }, confirmButton = {
        Action(if (reset == 2) "Continue" else "Confirm") {
            when (reset) {
                1 -> { onChange(prefs.copy(labels = emptyMap(), footer = "", grid = ReceiptGrid())); reset = 0 }
                2 -> reset = 3
                3 -> { onChange(Preferences(business = prefs.business, archive = prefs.archive, profiles = prefs.profiles)); reset = 0 }
            }
        }
    }, dismissButton = { TextButton({ reset = 0 }) { Text("Cancel") } })
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Switch(checked, onChange)
    }
}

@Composable
private fun SettingText(label: String, current: String, save: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(current) }
    OutlinedButton({ value = current; open = true }) { Text(label, Modifier.padding(2.dp)) }
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text(label) },
        text = { OutlinedTextField(value, { if (it.length <= 300) value = it }, label = { Text("Value") }) },
        confirmButton = { Action("Save") { save(value.trim()); open = false } },
        dismissButton = { TextButton({ open = false }) { Text("Cancel") } })
}
