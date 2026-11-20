package com.soniscanningsolutions.instantx

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.math.BigDecimal

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun DiscountPresets(prefs: Preferences, save: (Preferences) -> Unit, select: (String) -> Unit) {
    var editor by remember { mutableStateOf<String?>(null) }
    var newSet by remember { mutableStateOf(false) }
    var bulk by remember { mutableStateOf(false) }
    var selectedForDeletion by remember { mutableStateOf(emptySet<String>()) }
    var clearConfirmation by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    val active = prefs.selectedDiscountSet.takeIf { it in prefs.discountSets } ?: prefs.discountSets.keys.firstOrNull()
    val values = prefs.discountSets[active].orEmpty()
    fun update(items: List<String>) {
        if (active != null) save(prefs.copy(discountSets = prefs.discountSets + (active to items)))
    }
    if (active != null) Choice("Discount Set", active, prefs.discountSets.keys.toList()) {
        bulk = false
        selectedForDeletion = emptySet()
        save(prefs.copy(selectedDiscountSet = it))
    }
    FlowActions {
        values.forEach { value ->
            Surface(
                modifier = Modifier.combinedClickable(onClick = {
                    if (bulk) selectedForDeletion = if (value in selectedForDeletion) selectedForDeletion - value
                    else selectedForDeletion + value else select(value)
                }, onLongClick = { input = value; editor = value }),
                color = if (value in selectedForDeletion) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.small
            ) { Text("$value%", Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) }
        }
        if (active != null) TextButton({ input = ""; editor = "" }, enabled = values.size < 40) { Text("Add Preset") }
        TextButton({ input = ""; newSet = true }, enabled = prefs.discountSets.size < 40) { Text("New Seasonal Set") }
        if (values.isNotEmpty()) TextButton({
            bulk = !bulk
            selectedForDeletion = emptySet()
        }) { Text(if (bulk) "Cancel Selection" else "Select Presets") }
        if (bulk && selectedForDeletion.isNotEmpty()) TextButton({ clearConfirmation = true }) { Text("Delete Selected") }
     }
    editor?.let { existing ->
        val valid = input.toBigDecimalOrNull()?.let { it in BigDecimal.ZERO..BigDecimal(100) && it.scale() in 0..6 } == true
        AlertDialog(onDismissRequest = { editor = null }, title = { Text(if (existing.isEmpty()) "Add Discount Preset" else "Edit Discount Preset") },
            text = {
                DecimalField(input, { input = it }, "Discount %")
            }, confirmButton = {
                Action("Save", enabled = valid) {
                    val next = input.toBigDecimal().stripTrailingZeros().toPlainString()
                    update((values.filterNot { it == existing } + next).distinct())
                    editor = null
                }
            }, dismissButton = {
                if (existing.isNotEmpty()) FlowActions {
                    TextButton({ select(existing); editor = null }) { Text("Use") }
                    TextButton({ update(values - existing); editor = null }) { Text("Delete") }
                } else TextButton({ editor = null }) { Text("Cancel") }
            })
    }
    if (newSet) AlertDialog(onDismissRequest = { newSet = false }, title = { Text("New Seasonal Set") },
        text = { OutlinedTextField(input, { if (it.length <= 40) input = it }, label = { Text("Set Name") }) },
        confirmButton = { Action("Create", enabled = input.trim().isNotEmpty() && input.trim() !in prefs.discountSets) {
            val name = input.trim()
            save(prefs.copy(discountSets = prefs.discountSets + (name to emptyList()), selectedDiscountSet = name))
            newSet = false
        } }, dismissButton = { TextButton({ newSet = false }) { Text("Cancel") } })
    if (clearConfirmation) AlertDialog(onDismissRequest = { clearConfirmation = false }, title = { Text("Delete Selected Discounts?") },
        confirmButton = { Action("Delete") {
            update(values.filterNot { it in selectedForDeletion })
            selectedForDeletion = emptySet()
            clearConfirmation = false
            bulk = false
        } }, dismissButton = { TextButton({ clearConfirmation = false }) { Text("Cancel") } })
}
