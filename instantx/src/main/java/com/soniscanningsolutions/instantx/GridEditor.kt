package com.soniscanningsolutions.instantx

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun GridEditor(prefs: Preferences, save: (Preferences) -> Unit, close: () -> Unit) {
    var grid by remember { mutableStateOf(prefs.grid) }
    var profiles by remember { mutableStateOf(prefs.profiles) }
    var current by remember { mutableStateOf<Int?>(null) }
    var profileName by remember { mutableStateOf("") }
    var activeProfile by remember { mutableStateOf<String?>(null) }
    var columns by remember { mutableStateOf(prefs.grid.columns.toString()) }
    var placement by remember { mutableStateOf<BlockType?>(null) }
    val block = current?.let(grid.blocks::getOrNull)
    fun replace(index: Int, value: GridBlock) {
        grid = grid.copy(blocks = grid.blocks.toMutableList().apply { set(index, value) })
    }
    AlertDialog(onDismissRequest = close, modifier = Modifier.fillMaxWidth(),
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        title = { Text("Receipt Layout") },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowActions {
                    Choice("Add Block", placement?.title ?: "Select", BlockType.entries.map { it.title }) { title ->
                        placement = BlockType.entries.first { it.title == title }
                    }
                    Choice("Profile", activeProfile ?: "Select", profiles.keys.toList()) { name ->
                        val profile = profiles.getValue(name)
                        grid = profile; columns = profile.columns.toString(); current = null; activeProfile = name
                    }
                }
                placement?.let { Text("Tap the paper to place ${it.title}.") }
                BoxWithConstraints(Modifier.fillMaxWidth().height(245.dp).border(1.dp, MaterialTheme.colorScheme.outline)) {
                    val cell = maxWidth / grid.columns
                    val pixels = with(LocalDensity.current) { cell.toPx() }
                    val fieldColor = MaterialTheme.colorScheme.primary
                    val background = MaterialTheme.colorScheme.surface
                    val rows = maxOf(32, (grid.blocks.maxOfOrNull { it.y + it.h } ?: 0) + 6)
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Box(Modifier.fillMaxWidth().height(cell * rows).background(background)
                            .pointerInput(placement, grid.columns) {
                                detectTapGestures { offset ->
                                    val type = placement ?: return@detectTapGestures
                                    if (grid.blocks.size >= 100) return@detectTapGestures
                                    val left = (offset.x / pixels).toInt().coerceIn(0, grid.columns - 1)
                                    val top = (offset.y / pixels).toInt().coerceIn(0, 500)
                                    grid = grid.copy(blocks = grid.blocks + GridBlock(type, left, top, minOf(8, grid.columns - left)))
                                    current = grid.blocks.lastIndex
                                    placement = null
                                }
                            }) {
                            Canvas(Modifier.matchParentSize()) {
                                for (x in 0..grid.columns) drawLine(fieldColor.copy(alpha = .15f),
                                    Offset(x * pixels, 0f), Offset(x * pixels, size.height))
                                for (y in 0..rows) drawLine(fieldColor.copy(alpha = .15f),
                                    Offset(0f, y * pixels), Offset(size.width, y * pixels))
                            }
                            grid.blocks.forEachIndexed { index, model ->
                                var tentative by key(index) { remember { mutableStateOf<GridBlock?>(null) } }
                                val value = tentative ?: model
                                val selected = current == index
                                Box(Modifier.offset(cell * value.x, cell * value.y)
                                    .size(cell * value.w, cell * value.h)
                                    .background(fieldColor.copy(alpha = if (selected) .24f else .09f))
                                    .border(1.dp, fieldColor.copy(alpha = if (selected) 1f else .38f))
                                    .pointerInput(index, model, placement) {
                                        if (placement == null) {
                                            var delta = Offset.Zero
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = { current = index; delta = Offset.Zero },
                                                onDragCancel = { tentative = null },
                                                onDragEnd = { tentative?.let { replace(index, it) }; tentative = null }
                                            ) { change, amount ->
                                                change.consume()
                                                delta += amount
                                                tentative = adjustBlock(model, GridHandle.MOVE,
                                                    (delta.x / pixels).roundToInt(), (delta.y / pixels).roundToInt(), grid.columns)
                                            }
                                        }
                                    }.pointerInput(index, placement) {
                                        if (placement == null) detectTapGestures(onTap = { current = index }, onLongPress = { current = index })
                                    }) {
                                    Text(value.type.title(prefs), Modifier.padding(2.dp).clipToBounds(),
                                        style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    if (selected && placement == null) GridHandle.entries.filter { it != GridHandle.MOVE }.forEach { handle ->
                                        val alignment = when (handle) {
                                            GridHandle.NW -> Alignment.TopStart; GridHandle.N -> Alignment.TopCenter
                                            GridHandle.NE -> Alignment.TopEnd; GridHandle.W -> Alignment.CenterStart
                                            GridHandle.E -> Alignment.CenterEnd; GridHandle.SW -> Alignment.BottomStart
                                            GridHandle.S -> Alignment.BottomCenter; else -> Alignment.BottomEnd
                                        }
                                        Box(Modifier.align(alignment).size(11.dp).background(fieldColor)
                                            .pointerInput(index, model, handle) {
                                                var delta = Offset.Zero
                                                detectDragGestures(
                                                    onDragStart = { delta = Offset.Zero },
                                                    onDragCancel = { tentative = null },
                                                    onDragEnd = { tentative?.let { replace(index, it) }; tentative = null }
                                                ) { change, amount ->
                                                    change.consume()
                                                    delta += amount
                                                    tentative = adjustBlock(model, handle, (delta.x / pixels).roundToInt(),
                                                        (delta.y / pixels).roundToInt(), grid.columns)
                                                }
                                            })
                                    }
                                }
                            }
                        }
                    }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val selection = current
                    if (block != null && selection != null) {
                        Text("Column ${block.x + 1} · Row ${block.y + 1} · ${block.w} × ${block.h}")
                        FlowActions {
                            Action("Width −") { replace(selection, adjustBlock(block, GridHandle.E, -1, 0, grid.columns)) }
                            Action("Width +") { replace(selection, adjustBlock(block, GridHandle.E, 1, 0, grid.columns)) }
                            Action("Height −") { replace(selection, adjustBlock(block, GridHandle.S, 0, -1, grid.columns)) }
                            Action("Height +") { replace(selection, adjustBlock(block, GridHandle.S, 0, 1, grid.columns)) }
                            Action(if (block.auto) "Auto Height On" else "Auto Height Off") { replace(selection, block.copy(auto = !block.auto)) }
                            Action("Font −") { replace(selection, block.copy(font = (block.font - 1).coerceAtLeast(6))) }
                            Action("Font +") { replace(selection, block.copy(font = (block.font + 1).coerceAtMost(36))) }
                            FilterChip(block.bold, { replace(selection, block.copy(bold = !block.bold)) }, { Text("Bold") })
                            FilterChip(block.italic, { replace(selection, block.copy(italic = !block.italic)) }, { Text("Italic") })
                            FilterChip(block.underline, { replace(selection, block.copy(underline = !block.underline)) }, { Text("Underline") })
                            TextButton({ grid = grid.copy(blocks = grid.blocks.filterIndexed { i, _ -> i != selection }); current = null }) { Text("Remove Block") }
                        }
                    }
                    DecimalField(columns, { columns = it }, "Columns (8–64)")
                    Action("Apply Columns", enabled = columns.toIntOrNull() in 8..64) {
                        grid = grid.resizeColumns(columns.toInt()); current = null
                    }
                    OutlinedTextField(profileName, { if (it.length <= 48) profileName = it }, label = { Text("Profile Name") })
                    FlowActions {
                        Action("Save Profile", enabled = profileName.isNotBlank()) {
                            activeProfile = profileName.trim(); profiles = profiles + (requireNotNull(activeProfile) to grid)
                        }
                        val name = activeProfile
                        if (name != null) {
                            TextButton({ profiles = profiles + (name to grid) }) { Text("Update Profile") }
                            TextButton({
                                val replacement = profileName.trim()
                                if (replacement !in profiles) {
                                    profiles = profiles - name + (replacement to profiles.getValue(name))
                                    activeProfile = replacement
                                }
                            }, enabled = profileName.isNotBlank()) { Text("Rename") }
                            TextButton({ profiles = profiles - name; activeProfile = null }) { Text("Delete Profile") }
                        }
                    }
                }
            }
        }, confirmButton = { Action("Apply Layout") { save(prefs.copy(grid = grid, profiles = profiles)); close() } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}
