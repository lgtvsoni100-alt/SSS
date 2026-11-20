package com.soniscanningsolutions.instantx

import android.app.Application
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

internal data class Bill(
    val id: String, val number: Long, val time: Long, val lines: List<BillLine>,
    val refund: BigDecimal = BigDecimal.ZERO, val voided: Boolean = false,
    val increment: BigDecimal = BigDecimal.ZERO
) {
    val subtotal get() = lines.sumOf { it.amount() }
    val total get() = if (increment.signum() == 0) subtotal else
        subtotal.divide(increment, 0, RoundingMode.HALF_UP).multiply(increment)
    val savings get() = lines.sumOf { it.amount(false) } - subtotal
    val net get() = if (voided) BigDecimal.ZERO else total - refund

    fun json() = JSONObject().put("id", id).put("number", number).put("time", time)
        .put("refund", refund.toPlainString()).put("void", voided).put("increment", increment.toPlainString())
        .put("lines", JSONArray(lines.map { it.json() }))

    companion object {
        fun from(json: JSONObject) = Bill(
            UUID.fromString(json.getString("id")).toString(), json.getLong("number"), json.getLong("time"),
            json.getJSONArray("lines").let { array -> (0 until array.length()).map { lineFrom(array.getJSONObject(it)) } },
            json.optString("refund", "0").toBigDecimal(), json.optBoolean("void"),
            json.optString("increment", "0").toBigDecimal()
        ).also { bill ->
            require(bill.number > 0 && bill.lines.isNotEmpty() && bill.increment >= BigDecimal.ZERO)
            require(bill.refund in BigDecimal.ZERO..bill.total)
        }
    }
}

private fun BillLine.json() = JSONObject().put("name", name).put("rate", rate.toPlainString())
    .put("quantity", quantity.toPlainString()).put("discount", discount.toPlainString())
    .put("rateUnit", rateUnit?.name ?: "").put("quantityUnit", quantityUnit?.name ?: "")

private fun lineFrom(value: JSONObject) = BillLine(
    value.getString("name"), value.getString("rate").toBigDecimal(), value.getString("quantity").toBigDecimal(),
    value.optString("rateUnit").takeIf(String::isNotBlank)?.let(Measure::valueOf),
    value.optString("quantityUnit").takeIf(String::isNotBlank)?.let(Measure::valueOf),
    value.getString("discount").toBigDecimal()
)

internal enum class ReceiptLabel(val display: String) {
    PRODUCT("Product"), PRICE("Price"), QUANTITY("Quantity"), DISCOUNT("Discount"), LINE_TOTAL("Line Total"),
    BILL("Bill No."), GST("GST No."), TOTAL("Grand Total"), SAVINGS("Price Reduced"), SUBTOTAL("Subtotal"),
    ROUND("Round Off"), REFUND("Refund"), NET("Net"), VOID("Voided"), DATE("Date")
}

internal data class Preferences(
    val business: String = "Soni Scanning Solutions InstantX",
    val footer: String = "", val currency: String = "₹", val theme: String = "System",
    val instant: Boolean = false, val animations: Boolean = true, val archive: String? = null,
    val labels: Map<ReceiptLabel, String> = emptyMap(), val rounding: String = "0",
    val language: String = "English", val sound: Boolean = true, val vibration: Boolean = true,
    val grid: ReceiptGrid = ReceiptGrid(), val profiles: Map<String, ReceiptGrid> = emptyMap(),
    val discountSets: Map<String, List<String>> = mapOf("Standard" to listOf("5", "10", "15", "20")),
    val selectedDiscountSet: String = "Standard"
) {
    fun label(field: ReceiptLabel) = labels[field] ?: field.display
    fun money(amount: BigDecimal) = currency + amount.setScale(2, RoundingMode.HALF_UP).toPlainString()

    fun json() = JSONObject().put("business", business).put("footer", footer).put("currency", currency)
        .put("theme", theme).put("instant", instant).put("animations", animations).put("archive", archive)
        .put("rounding", rounding).put("language", language).put("sound", sound).put("vibration", vibration)
        .put("labels", JSONObject(labels.mapKeys { it.key.name }))
        .put("grid", grid.json()).put("profiles", JSONObject(profiles.mapValues { it.value.json() }))
        .put("discountSets", JSONObject(discountSets.mapValues { JSONArray(it.value) }))
        .put("discountSet", selectedDiscountSet)

    companion object {
        fun from(value: JSONObject) = Preferences(
            value.optString("business", "Soni Scanning Solutions InstantX"), value.optString("footer"),
            value.optString("currency", "₹"), value.optString("theme", "System"), value.optBoolean("instant"),
            value.optBoolean("animations", true), value.optString("archive").takeIf { it.isNotBlank() && it != "null" },
            ReceiptLabel.entries.mapNotNull { field ->
                value.optJSONObject("labels")?.optString(field.name)?.takeIf(String::isNotBlank)?.let { field to it }
            }.toMap(), value.optString("rounding", "0"), value.optString("language", "English"),
            value.optBoolean("sound", true), value.optBoolean("vibration", true),
            value.optJSONObject("grid")?.let(ReceiptGrid::from) ?: ReceiptGrid(),
            value.optJSONObject("profiles")?.let { profiles ->
                profiles.keys().asSequence().associateWith { ReceiptGrid.from(profiles.getJSONObject(it)) }
            }.orEmpty(),
            value.optJSONObject("discountSets")?.let { sets ->
                require(sets.length() <= 40) { "Too many discount sets." }
                sets.keys().asSequence().associateWith { key ->
                    val values = sets.getJSONArray(key)
                    require(values.length() <= 40)
                    List(values.length()) { index ->
                        values.getString(index).also { require(it.toBigDecimal() in BigDecimal.ZERO..BigDecimal(100)) }
                    }
                }
            } ?: mapOf("Standard" to listOf("5", "10", "15", "20")),
            value.optString("discountSet", "Standard")
        ).also { require(it.rounding.toBigDecimal() >= BigDecimal.ZERO) }
    }
}

internal class Ledger(application: Application) : AndroidViewModel(application) {
    private val file = AtomicFile(File(application.filesDir, "instantx-v16.json"))
    private var next = 1L
    var error by mutableStateOf<String?>(null)
    private var readable = true
    var bills by mutableStateOf(emptyList<Bill>())
        private set
    var draft by mutableStateOf(emptyList<BillLine>())
        private set
    var preferences by mutableStateOf(Preferences())
        private set

    init {
        if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) {
            runCatching {
                val state = JSONObject(file.readFully().decodeToString())
                val started = state.getJSONArray("draft")
                val saved = state.getJSONArray("bills")
                val loadedDraft = (0 until started.length()).map { lineFrom(started.getJSONObject(it)) }
                val loadedBills = (0 until saved.length()).map { Bill.from(saved.getJSONObject(it)) }
                preferences = Preferences.from(state.getJSONObject("preferences"))
                next = maxOf(state.getLong("next"), (loadedBills.maxOfOrNull { it.number } ?: 0L) + 1)
                bills = loadedBills
                draft = loadedDraft
            }.onFailure {
                readable = false
                error = "The local ledger could not be read. It has been kept intact."
            }
        }
    }

    fun item(index: Int?, line: BillLine) = commit(draft = draft.toMutableList().apply {
        if (index == null) add(line) else set(index, line)
    })

    fun remove(index: Int) = commit(draft = draft.toMutableList().apply { removeAt(index) })
    fun configure(value: Preferences) = commit(preferences = value)

    fun save(): Bill {
        require(draft.isNotEmpty()) { "Add an item first." }
        val bill = Bill(UUID.randomUUID().toString(), next, System.currentTimeMillis(), draft,
            increment = preferences.rounding.toBigDecimal())
        commit(bills = listOf(bill) + bills, draft = emptyList(), next = Math.addExact(next, 1L))
        return bill
    }

    fun refund(id: String, amount: BigDecimal) {
        val bill = bills.first { it.id == id }
        require(!bill.voided && amount.signum() > 0 && amount <= bill.net) { "Refund must be positive and at most the remaining amount." }
        require(amount.stripTrailingZeros().scale() <= 2) { "Use at most two decimal places." }
        commit(bills = bills.map { if (it.id == id) bill.copy(refund = bill.refund + amount) else it })
    }

    fun void(id: String) = commit(bills = bills.map { if (it.id == id) it.copy(voided = true) else it })

    fun importBill(bill: Bill) {
        if (bills.any { it.id == bill.id }) return
        commit(bills = listOf(bill) + bills, next = maxOf(next, Math.addExact(bill.number, 1L)))
    }

    fun restoreSettings(settings: Preferences, history: List<Bill>) {
        val existing = bills.mapTo(mutableSetOf(), Bill::id)
        val additions = history.filter { existing.add(it.id) }
        val merged = (bills + additions).sortedByDescending(Bill::time)
        val staged = mutableListOf<DocumentFile>()
        try {
            additions.forEach { archiveBill(it, imported = true)?.let(staged::add) }
            val highest = merged.maxOfOrNull(Bill::number) ?: 0L
            commit(bills = merged, preferences = settings.copy(archive = preferences.archive),
                next = maxOf(next, Math.addExact(highest, 1L)))
        } catch (failure: Exception) {
            staged.forEach { runCatching { it.delete() } }
            throw failure
        }
    }

    private fun commit(
        bills: List<Bill> = this.bills, draft: List<BillLine> = this.draft,
        preferences: Preferences = this.preferences, next: Long = this.next
    ) {
        check(readable) { "The ledger is unreadable. Restart after restoring it." }
        val payload = JSONObject().put("next", next).put("bills", JSONArray(bills.map { it.json() }))
            .put("draft", JSONArray(draft.map { it.json() })).put("preferences", preferences.json())
        val stream = file.startWrite()
        try {
            stream.write(payload.toString().encodeToByteArray())
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
        this.bills = bills
        this.draft = draft
        this.preferences = preferences
        this.next = next
    }

    fun archiveRoot(): DocumentFile? = preferences.archive?.let {
        DocumentFile.fromTreeUri(getApplication<Application>(), Uri.parse(it))
    }

    fun archiveBill(bill: Bill, imported: Boolean = false): DocumentFile? {
        val root = requireNotNull(archiveRoot()) { "Choose a billing location in Settings first." }
        check(root.exists() && root.canWrite()) { "The billing folder is inaccessible." }
        fun DocumentFile.directory(name: String): DocumentFile {
            val child = findFile(name) ?: createDirectory(name)
            return requireNotNull(child?.takeIf { it.isDirectory && it.canWrite() }) { "Cannot open $name." }
        }
        val archive = root.directory("BILL ARCHIVES")
        val date = Instant.ofEpochMilli(bill.time).atZone(ZoneId.systemDefault())
        val destination = if (imported) archive.directory("Imported") else {
            listOf("yyyy", "MM", "'Week-'W", "dd").fold(archive) { directory, pattern ->
                directory.directory(date.format(DateTimeFormatter.ofPattern(pattern)))
            }
        }
        val name = "Bill-${bill.number}-${bill.id}.txt"
        val existing = destination.findFile(name)
        if (imported && existing != null) return null
        val document = existing ?: requireNotNull(destination.createFile("text/plain", name))
        try {
            val stream = requireNotNull(getApplication<Application>().contentResolver.openOutputStream(document.uri, "wt"))
            stream.bufferedWriter().use { it.write(receiptText(bill, preferences) + "\n\nINSTANTX16:" + bill.json()) }
        } catch (error: Exception) {
            if (existing == null) document.delete()
            throw error
        }
        return document.takeIf { existing == null }
    }
}
