@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.soniscanningsolutions.instantx

import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.math.BigDecimal
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val ledger by viewModels<Ledger>()
    private val audio by viewModels<AudioLibrary>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { InstantX(ledger, audio) }
    }
}

private val corners = RoundedCornerShape(4.dp)

@Composable
internal fun Action(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, modifier, enabled = enabled, shape = corners) { Text(label) }
}

@Composable
private fun InstantX(ledger: Ledger, audio: AudioLibrary) {
    BindAudioLifecycle(audio)
    val context = LocalContext.current
    val view = LocalView.current
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val prefs = ledger.preferences
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var item by remember { mutableStateOf<Pair<Int?, ItemTag>?>(null) }
    var scanHelp by remember { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    var missingArchive by remember { mutableStateOf(false) }
    var tone by remember { mutableStateOf<ToneGenerator?>(null) }
    DisposableEffect(prefs.sound) {
        tone = if (prefs.sound) runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 60) }.getOrNull() else null
        onDispose { tone?.release(); tone = null }
    }
    fun feedback(scan: Boolean = false) {
        tone?.startTone(if (scan) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_PROP_ACK, if (scan) 120 else 35)
        if (prefs.vibration) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }
    fun perform(operation: () -> Unit) {
        runCatching(operation).onFailure { ledger.error = it.localizedMessage ?: "The operation failed." }
    }
    fun checkArchive() {
        missingArchive = ledger.preferences.archive != null &&
            runCatching { ledger.archiveRoot()?.findFile("BILL ARCHIVES")?.canWrite() != true }.getOrDefault(true)
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) checkArchive() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) perform {
            context.contentResolver.takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val root = requireNotNull(androidx.documentfile.provider.DocumentFile.fromTreeUri(context, uri))
            val archive = root.findFile("BILL ARCHIVES") ?: root.createDirectory("BILL ARCHIVES")
            check(archive?.isDirectory == true && archive.canWrite()) { "Cannot create BILL ARCHIVES in that location." }
            ledger.configure(ledger.preferences.copy(archive = uri.toString()))
            missingArchive = false
        }
    }
    val scope = rememberCoroutineScope()
    var transferBusy by remember { mutableStateOf(false) }
    var includeHistory by rememberSaveable { mutableStateOf(false) }
    val settingsExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            transferBusy = true
            val data = TransferData(ledger.preferences, if (includeHistory) ledger.bills else emptyList(),
                audio.exportMetadata(), calculatorBackup(context), audio.exportFiles())
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { exportSettings(context, uri, data) } }
                    .onFailure { ledger.error = it.localizedMessage ?: "Settings export failed." }
                transferBusy = false
            }
        }
    }
    val settingsImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            transferBusy = true
            scope.launch {
                val temp = kotlin.io.path.createTempDirectory(context.cacheDir.toPath(), "settings-").toFile()
                runCatching {
                    val data = withContext(Dispatchers.IO) { readSettings(context, uri, temp) }
                    val staged = audio.stage(data.files)
                    try {
                        ledger.restoreSettings(data.preferences, data.bills)
                    } catch (failure: Exception) {
                        audio.discardStage(staged)
                        throw failure
                    }
                    audio.restore(data.audio, staged)
                    restoreCalculator(context, data.calculator)
                }.onFailure { ledger.error = it.localizedMessage ?: "Settings import failed." }
                withContext(Dispatchers.IO) { temp.deleteRecursively() }
                transferBusy = false
            }
        }
    }
    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val bill = ledger.bills.firstOrNull { it.id == exportId }
        if (uri != null && bill != null) perform {
            requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                writeReceiptPdf(bill, ledger.preferences, it)
            }
        }
        exportId = null
    }
    val textPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) perform {
            val bytes = requireNotNull(context.contentResolver.openInputStream(uri)).use { source ->
                val result = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    check(result.size() + count <= 2_000_000) { "The selected file is too large." }
                    result.write(buffer, 0, count)
                }
                result.toByteArray()
            }
            val data = bytes.decodeToString().lineSequence().lastOrNull { it.startsWith("INSTANTX16:") }
                ?: error("Choose a machine-readable InstantX V16 bill.")
            val bill = Bill.from(org.json.JSONObject(data.removePrefix("INSTANTX16:")))
            ledger.archiveBill(bill, imported = true)
            ledger.importBill(bill)
        }
    }
    fun scan(raw: String) {
        if (item != null || scanHelp != null) return
        runCatching { parseTag(raw) }.onSuccess { tag ->
            feedback(true)
            val rate = tag.rate
            if (rate != null && !tag.measured && prefs.instant) {
                perform { ledger.item(null, BillLine(tag.name, rate, BigDecimal.ONE, null, null, tag.discount)) }
            } else item = null to tag
        }.onFailure { scanHelp = raw }
    }
    val dark = when (prefs.theme) { "Dark" -> true; "Light" -> false; else -> isSystemInDarkTheme() }
    val colors = if (dark) darkColorScheme(
        primary = Color(0xffe6edf7), onPrimary = Color(0xff172645), background = Color.Black,
        surface = Color(0xff161b23), onSurface = Color(0xfff1f5fc)
    ) else lightColorScheme(
        primary = Color(0xff172e55), onPrimary = Color.White, background = Color.White,
        surface = Color(0xffedf5ff), onSurface = Color(0xff152842)
    )
    val tabs = when (prefs.language) {
        "Hindi" -> listOf("SCAN", "वर्तमान बिल", "कैलकुलेटर", "बिल", "सेटिंग्स")
        "Marathi" -> listOf("SCAN", "सध्याचे बिल", "गणकयंत्र", "बिले", "सेटिंग्ज")
        else -> listOf("SCAN", "Current Bill", "Calculator", "Bills", "Settings")
    }
    MaterialTheme(colorScheme = colors, shapes = Shapes(extraSmall = corners, small = corners, medium = corners)) {
        Scaffold(containerColor = colors.background, topBar = {
            TopAppBar(title = { Text("Soni Scanning Solutions InstantX", style = MaterialTheme.typography.titleMedium) })
        }, bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, label ->
                    NavigationBarItem(tab == index, { if (tab != index) { feedback(); tab = index } },
                        icon = { Text(listOf("▣", "▤", "▦", "▥", "⚙")[index]) },
                        label = { Text(label, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) })
                }
            }
        }) { insets ->
            AnimatedContent(tab, Modifier.fillMaxSize().padding(insets), transitionSpec = {
                if (!prefs.animations) EnterTransition.None togetherWith ExitTransition.None
                else {
                    val direction = if (targetState > initialState) 1 else -1
                    val duration = 130 + abs(targetState - initialState) * 35
                    slideInHorizontally(tween(duration)) { it * direction } togetherWith
                        slideOutHorizontally(tween(duration)) { -it * direction }
                }
            }, label = "Bottom navigation") { destination ->
                when (destination) {
                    0 -> ScanScreen(item != null || scanHelp != null, prefs.animations, ::scan,
                        onManual = { item = null to ItemTag("", null) })
                    1 -> BillScreen(ledger, edit = { index, line ->
                        item = index to ItemTag(line.name, line.rate, line.rateUnit, line.discount, line.rateUnit != null)
                    }, manual = { item = null to ItemTag("", null) }, remove = { perform { ledger.remove(it) } },
                        save = { archive, print ->
                            perform {
                                val bill = ledger.save()
                                selectedId = bill.id
                                if (archive) ledger.archiveBill(bill)
                                if (print) printReceipt(context, bill, prefs, "Bill-${bill.number}")
                            }
                        })
                    2 -> CalculatorScreen(::feedback)
                    3 -> HistoryScreen(ledger.bills, prefs) { selectedId = it.id }
                    4 -> SettingsScreen(ledger, audio, onChange = { perform { ledger.configure(it) } },
                        folder = { folderPicker.launch(null) }, importBill = { textPicker.launch(arrayOf("text/plain")) },
                        exportSettings = { includeHistory = it; settingsExport.launch("SSS-InstantX-V16-Export.zip") },
                        importSettings = { settingsImport.launch(arrayOf("application/zip", "application/octet-stream")) },
                        transferBusy = transferBusy)
                }
            }
        }
        item?.let { (index, draft) ->
            ItemEditor(draft, index?.let(ledger.draft::get), prefs, { perform { ledger.configure(it) } }, { item = null }) { line ->
                perform { ledger.item(index, line); feedback(); item = null }
            }
        }
        scanHelp?.let { raw ->
            AlertDialog(onDismissRequest = { scanHelp = null }, title = { Text("Review Scanned Tag") },
                text = { Text("The price or discount could not be read unambiguously.\n\n$raw") },
                confirmButton = { Action("Enter Manually") { scanHelp = null; item = null to ItemTag("", null) } },
                dismissButton = { TextButton({ scanHelp = null }) { Text("Cancel") } })
        }
        ledger.bills.firstOrNull { it.id == selectedId }?.let { bill ->
            ReceiptDialog(bill, prefs, close = { selectedId = null },
                pdf = { exportId = bill.id; pdfPicker.launch("SSS-InstantX-V16-Bill-${bill.number}.pdf") },
                print = { perform { printReceipt(context, bill, prefs, "Bill-${bill.number}") } },
                archive = { perform { ledger.archiveBill(bill) } },
                refund = { perform { ledger.refund(bill.id, it) } },
                void = { perform { ledger.void(bill.id) } })
        }
        if (missingArchive) AlertDialog(onDismissRequest = { missingArchive = false },
            title = { Text("Billing Folder Unavailable") },
            text = { Text("Select the billing location again to restore access to BILL ARCHIVES. Saved financial records remain on this device.") },
            confirmButton = { Action("Choose Location") { missingArchive = false; folderPicker.launch(null) } },
            dismissButton = { TextButton({ missingArchive = false }) { Text("Later") } })
        ledger.error?.let { error ->
            AlertDialog(onDismissRequest = { ledger.error = null }, title = { Text("InstantX") }, text = { Text(error) },
                confirmButton = { Action("OK") { ledger.error = null } })
        }
    }
}

@Composable
private fun ItemEditor(tag: ItemTag, existing: BillLine?, prefs: Preferences, configure: (Preferences) -> Unit,
    close: () -> Unit, save: (BillLine) -> Unit) {
    var name by remember { mutableStateOf(tag.name) }
    var rate by remember { mutableStateOf(tag.rate?.toPlainString().orEmpty()) }
    var quantity by remember { mutableStateOf(existing?.quantity?.toPlainString() ?: if (tag.measured) "" else "1") }
    var discount by remember { mutableStateOf(tag.discount.toPlainString()) }
    var rateUnit by remember { mutableStateOf(tag.unit ?: Measure.M) }
    var quantityUnit by remember { mutableStateOf(existing?.quantityUnit ?: tag.unit ?: Measure.M) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = close, title = { Text(if (existing == null) "Add Item" else "Edit Item") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Product") }, singleLine = true)
                DecimalField(rate, { rate = it }, "Rate")
                if (tag.measured) Choice("Rate Unit", rateUnit.symbol, Measure.entries.map { it.symbol }) { symbol ->
                    rateUnit = Measure.entries.first { it.symbol == symbol }
                }
                DecimalField(quantity, { quantity = it }, if (tag.measured) "Length" else "Quantity")
                if (tag.measured) Choice("Quantity Unit", quantityUnit.symbol, Measure.entries.map { it.symbol }) { symbol ->
                    quantityUnit = Measure.entries.first { it.symbol == symbol }
                }
                DecimalField(discount, { discount = it }, "Discount %")
                DiscountPresets(prefs, configure) { discount = it }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            Action("Save Item") {
                runCatching {
                    val r = rate.toBigDecimal()
                    val q = quantity.toBigDecimal()
                    val d = discount.ifBlank { "0" }.toBigDecimal()
                    require(r.scale() in 0..10 && q.scale() in 0..10 && d.scale() in 0..10)
                    BillLine(name.trim(), r, q, rateUnit.takeIf { tag.measured }, quantityUnit.takeIf { tag.measured }, d)
                }.onSuccess(save).onFailure { error = "Enter a product, non-negative rate, positive quantity and discount between 0 and 100." }
            }
        }, dismissButton = { TextButton(close) { Text("Cancel") } })
}

@Composable
internal fun DecimalField(value: String, change: (String) -> Unit, label: String) =
    OutlinedTextField(value, change, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))

@Composable
internal fun Choice(label: String, current: String, options: List<String>, change: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }, shape = corners) { Text("$label · $current") }
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(option) }, onClick = { expanded = false; change(option) })
            }
        }
    }
}

@Composable
private fun BillScreen(ledger: Ledger, edit: (Int, BillLine) -> Unit, manual: () -> Unit,
    remove: (Int) -> Unit, save: (Boolean, Boolean) -> Unit) {
    val prefs = ledger.preferences
    var removeIndex by remember { mutableStateOf<Int?>(null) }
    var preview by remember { mutableStateOf(false) }
    ScreenColumn {
        Text("Current Bill", style = MaterialTheme.typography.headlineSmall)
        if (ledger.draft.isEmpty()) Text("Scan a tag or add an item manually.")
        ledger.draft.forEachIndexed { index, line ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(line.name, fontWeight = FontWeight.SemiBold)
                    Text("${line.quantity.toPlainString()} ${line.quantityUnit?.symbol.orEmpty()} · ${prefs.money(line.amount())}")
                    Row {
                        TextButton({ edit(index, line) }) { Text("Edit") }
                        TextButton({ removeIndex = index }) { Text("Remove") }
                    }
                }
            }
        }
        if (ledger.draft.isNotEmpty()) {
            val bill = Bill(UUID.randomUUID().toString(), 0, System.currentTimeMillis(), ledger.draft,
                increment = prefs.rounding.toBigDecimal())
            Text("Grand Total  ${prefs.money(bill.total)}", style = MaterialTheme.typography.titleLarge)
            TextButton({ preview = true }) { Text("Preview") }
            if (preview) AlertDialog(onDismissRequest = { preview = false }, title = { Text("Draft Preview") },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) { ReceiptPreview(bill, prefs) } },
                confirmButton = { Action("Close") { preview = false } })
            FlowActions {
                Action("Save") { save(false, false) }
                Action("Save TXT") { save(true, false) }
                Action("Print & Save") { save(false, true) }
            }
        }
        OutlinedButton(manual, shape = corners) { Text("Add Item") }
    }
    removeIndex?.let { index ->
        AlertDialog(onDismissRequest = { removeIndex = null }, title = { Text("Remove Item?") },
            confirmButton = { Action("Remove") { remove(index); removeIndex = null } },
            dismissButton = { TextButton({ removeIndex = null }) { Text("Cancel") } })
    }
}

@Composable
private fun HistoryScreen(bills: List<Bill>, prefs: Preferences, open: (Bill) -> Unit) {
    ScreenColumn {
        Text("Bills", style = MaterialTheme.typography.headlineSmall)
        var period by rememberSaveable { mutableStateOf("All Time") }
        var from by rememberSaveable { mutableStateOf("") }
        var through by rememberSaveable { mutableStateOf("") }
        Choice("Sales Period", period, listOf("All Time", "Today", "This Week", "This Month", "This Quarter", "This Year", "Custom")) { period = it }
        val zone = java.time.ZoneId.systemDefault()
        val today = java.time.LocalDate.now(zone)
        val start = when (period) {
            "Today" -> today
            "This Week" -> today.minusDays((today.dayOfWeek.value - 1).toLong())
            "This Month" -> today.withDayOfMonth(1)
            "This Quarter" -> today.withMonth((today.monthValue - 1) / 3 * 3 + 1).withDayOfMonth(1)
            "This Year" -> today.withDayOfYear(1)
            "Custom" -> runCatching { java.time.LocalDate.parse(from) }.getOrNull()
            else -> null
        }
        val end = if (period == "Custom") runCatching { java.time.LocalDate.parse(through) }.getOrNull() else today
        if (period == "Custom") {
            OutlinedTextField(from, { from = it }, label = { Text("From (YYYY-MM-DD)") }, singleLine = true)
            OutlinedTextField(through, { through = it }, label = { Text("Through (YYYY-MM-DD)") }, singleLine = true)
        }
        val valid = period != "Custom" || (start != null && end != null && !end.isBefore(start))
        val visible = if (!valid) emptyList() else bills.filter {
            val day = java.time.Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate()
            (start == null || !day.isBefore(start)) && (period == "All Time" || end == null || !day.isAfter(end))
        }
        Text(if (valid) "Net Sales  ${prefs.money(visible.sumOf(Bill::net))}" else "Enter a valid date range.")
        if (bills.isEmpty()) Text("Saved bills will appear here.")
        visible.forEach { bill ->
            OutlinedButton({ open(bill) }, Modifier.fillMaxWidth(), shape = corners) {
                Text("Bill ${bill.number} · ${prefs.money(bill.net)}${if (bill.voided) " · Voided" else ""}")
            }
        }
    }
}

@Composable
private fun ReceiptDialog(bill: Bill, prefs: Preferences, close: () -> Unit, pdf: () -> Unit,
    print: () -> Unit, archive: () -> Unit, refund: (BigDecimal) -> Unit, void: () -> Unit) {
    var adjustment by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, title = { Text("Bill ${bill.number}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ReceiptPreview(bill, prefs)
                FlowActions {
                    OutlinedButton(pdf, shape = corners) { Text("Save PDF") }
                    OutlinedButton(print, shape = corners) { Text("Print") }
                    OutlinedButton(archive, shape = corners) { Text("Save TXT") }
                }
                if (!bill.voided) {
                    Row {
                        TextButton({ adjustment = "refund"; amount = bill.net.toPlainString() }, enabled = bill.net.signum() > 0) { Text("Refund") }
                        TextButton({ adjustment = "void" }) { Text("Void") }
                    }
                }
                if (adjustment == "refund") {
                    DecimalField(amount, { amount = it }, "Refund Amount")
                    Action("Confirm Refund", enabled = amount.toBigDecimalOrNull() != null) {
                        refund(amount.toBigDecimal()); adjustment = ""
                    }
                }
                if (adjustment == "void") {
                    Text("Void this bill permanently? Other bill numbers are kept.")
                    Action("Confirm Void") { void(); adjustment = "" }
                }
            }
        }, confirmButton = { Action("Close", onClick = close) })
}

@Composable
internal fun ScreenColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlowActions(content: @Composable FlowRowScope.() -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)

@Composable
private fun ReceiptPreview(bill: Bill, prefs: Preferences) {
    var page by remember(bill.id) { mutableIntStateOf(0) }
    val (bitmap, pages) = remember(bill, prefs, page) { previewReceipt(bill, prefs, page) }
    Image(bitmap.asImageBitmap(), contentDescription = "Receipt page ${page + 1}", modifier = Modifier.fillMaxWidth())
    if (pages > 1) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton({ page-- }, enabled = page > 0) { Text("Previous") }
        Text("Page ${page + 1} of $pages")
        TextButton({ page++ }, enabled = page + 1 < pages) { Text("Next") }
    }
}
