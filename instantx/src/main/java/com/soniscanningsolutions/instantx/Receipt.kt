package com.soniscanningsolutions.instantx

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun receiptText(bill: Bill, settings: Preferences): String = buildString {
    appendLine(settings.business)
    appendLine("${settings.label(ReceiptLabel.BILL)} ${bill.number}")
    val time = Instant.ofEpochMilli(bill.time).atZone(ZoneId.systemDefault())
    appendLine("${settings.label(ReceiptLabel.DATE)} ${time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}")
    appendLine()
    for (line in bill.lines) {
        appendLine("${settings.label(ReceiptLabel.PRODUCT)}  ${line.name}")
        appendLine("${settings.label(ReceiptLabel.PRICE)}  ${settings.money(line.rate)}${line.rateUnit?.let { "/${it.symbol}" }.orEmpty()}")
        appendLine("${settings.label(ReceiptLabel.QUANTITY)}  ${line.quantity.toPlainString()} ${line.quantityUnit?.symbol.orEmpty()}")
        if (line.discount.signum() != 0) appendLine("${settings.label(ReceiptLabel.DISCOUNT)}  ${line.discount.toPlainString()}%")
        appendLine("${settings.label(ReceiptLabel.LINE_TOTAL)}  ${settings.money(line.amount())}")
        appendLine()
    }
    appendLine("${settings.label(ReceiptLabel.SUBTOTAL)}  ${settings.money(bill.subtotal)}")
    appendLine("${settings.label(ReceiptLabel.SAVINGS)}  ${settings.money(bill.savings)}")
    if (bill.increment.signum() != 0) appendLine("${settings.label(ReceiptLabel.ROUND)}  ${settings.money(bill.total - bill.subtotal)}")
    appendLine("${settings.label(ReceiptLabel.TOTAL)}  ${settings.money(bill.total)}")
    if (bill.refund.signum() != 0) appendLine("${settings.label(ReceiptLabel.REFUND)}  ${settings.money(bill.refund)}")
    if (bill.voided) appendLine(settings.label(ReceiptLabel.VOID))
    if (bill.voided || bill.refund.signum() != 0) appendLine("${settings.label(ReceiptLabel.NET)}  ${settings.money(bill.net)}")
    if (settings.footer.isNotBlank()) appendLine(settings.footer)
}

private const val PAGE_WIDTH = 595
private const val PAGE_HEIGHT = 842
private const val INSET = 32
private const val CELL_HEIGHT = 10

private data class PrintedBlock(val left: Int, val top: Int, val layout: StaticLayout)

private class ReceiptPages(bill: Bill, private val prefs: Preferences) {
    private val pages = mutableListOf<MutableList<PrintedBlock>>()
    private val grid = prefs.grid
    private val cellWidth = (PAGE_WIDTH - 2 * INSET).toFloat() / grid.columns
    private val pageHeight = PAGE_HEIGHT - 2 * INSET
    private val all = mutableListOf<PrintedBlock>()
    private val starts = mutableListOf(0)

    init {
        val time = Instant.ofEpochMilli(bill.time).atZone(ZoneId.systemDefault())
        val table = grid.blocks.filter { it.type.productColumn }
        val tableStart = table.minOfOrNull { it.y } ?: Int.MAX_VALUE
        var tableBottom = 0
        if (table.isNotEmpty()) {
            val tableY = tableStart * CELL_HEIGHT
            var rowTop = tableY
            fun row(values: (GridBlock) -> String) {
                var bottom = rowTop
                for (block in table) {
                    val top = rowTop + (block.y - tableStart) * CELL_HEIGHT
                    val print = block(block, values(block), top)
                    all += print
                    bottom = maxOf(bottom, top + height(block, print.layout))
                }
                rowTop = bottom + 5
            }
            row { prefs.label(requireNotNull(it.type.field)) }
            for (line in bill.lines) row {
                when (it.type) {
                    BlockType.PRODUCT -> line.name
                    BlockType.PRICE -> prefs.money(line.rate) + (line.rateUnit?.let { unit -> "/${unit.symbol}" } ?: "")
                    BlockType.QUANTITY -> line.quantity.toPlainString() + (line.quantityUnit?.let { unit -> " ${unit.symbol}" } ?: "")
                    BlockType.DISCOUNT -> "${line.discount.toPlainString()}%"
                    BlockType.LINE_TOTAL -> prefs.money(line.amount())
                    else -> error("Invalid column")
                }
            }
            tableBottom = rowTop
        }
        val originalTableBottom = table.maxOfOrNull { it.y + it.h } ?: 0
        val extend = (tableBottom - originalTableBottom * CELL_HEIGHT).coerceAtLeast(0)
        var bottom = 0
        for (item in grid.blocks.filterNot { it.type.productColumn }) {
            val value = when (item.type) {
                BlockType.BUSINESS -> prefs.business
                BlockType.NUMBER -> "${prefs.label(ReceiptLabel.BILL)} ${bill.number}"
                BlockType.DATE -> "${prefs.label(ReceiptLabel.DATE)} ${time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}"
                BlockType.TOTAL_LABEL -> prefs.label(ReceiptLabel.TOTAL)
                BlockType.TOTAL_AMOUNT -> prefs.money(bill.total)
                BlockType.SAVINGS_LABEL -> prefs.label(ReceiptLabel.SAVINGS)
                BlockType.SAVINGS_AMOUNT -> prefs.money(bill.savings)
                BlockType.FOOTER -> prefs.footer
                else -> error("Invalid block")
            }
            if (value.isBlank()) continue
            val top = item.y * CELL_HEIGHT + if (item.y > tableStart) extend else 0
            val print = block(item, value, top)
            all += print
            bottom = maxOf(bottom, top + print.layout.height)
        }
        val extras = buildList {
            add("${prefs.label(ReceiptLabel.SUBTOTAL)}  ${prefs.money(bill.subtotal)}")
            if (bill.increment.signum() != 0) add("${prefs.label(ReceiptLabel.ROUND)}  ${prefs.money(bill.total - bill.subtotal)}")
            if (bill.refund.signum() != 0) add("${prefs.label(ReceiptLabel.REFUND)}  ${prefs.money(bill.refund)}")
            if (bill.voided) add(prefs.label(ReceiptLabel.VOID))
            if (bill.voided || bill.refund.signum() != 0) add("${prefs.label(ReceiptLabel.NET)}  ${prefs.money(bill.net)}")
        }
        all += block(GridBlock(BlockType.FOOTER, 0, 0, grid.columns), extras.joinToString("\n"), maxOf(bottom, tableBottom) + 12)
        paginate()
    }

    private fun height(model: GridBlock, layout: StaticLayout) =
        if (model.auto) layout.height else maxOf(model.h * CELL_HEIGHT, layout.height)

    private fun block(model: GridBlock, value: String, top: Int): PrintedBlock {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = model.font.toFloat()
            color = Color.BLACK
            typeface = Typeface.create(Typeface.SANS_SERIF,
                (if (model.bold) Typeface.BOLD else 0) or (if (model.italic) Typeface.ITALIC else 0))
            isUnderlineText = model.underline
        }
        val width = (model.w * cellWidth).toInt().minus(3).coerceAtLeast(1)
        val layout = StaticLayout.Builder.obtain(value, 0, value.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        return PrintedBlock((model.x * cellWidth).toInt(), top, layout)
    }

    private fun paginate() {
        val bottom = all.maxOfOrNull { it.top + it.layout.height } ?: 1
        var y = 0
        val boundaries = all.flatMap { block -> (0 until block.layout.lineCount).map { line ->
            (block.top + block.layout.getLineTop(line)) to (block.top + block.layout.getLineBottom(line))
        } }
        do {
            var end = y + pageHeight
            // Prefer splitting at a line boundary to avoid splitting a glyph across two pages.
            while (true) {
                val move = boundaries.filter { (top, last) -> top in (y + 1) until end && last > end }
                    .minOfOrNull { it.first } ?: break
                end = move
            }
            pages += all.filter { it.top < end && it.top + it.layout.height > y }.toMutableList()
            y = end
            starts += y
        } while (y < bottom)
    }

    val count get() = pages.size

    fun draw(canvas: Canvas, page: Int) {
        val start = starts[page]
        val end = starts[page + 1]
        canvas.drawColor(Color.WHITE)
        canvas.save()
        canvas.clipRect(INSET, INSET, PAGE_WIDTH - INSET, INSET + end - start)
        for (block in pages[page]) {
            canvas.save()
            canvas.translate((INSET + block.left).toFloat(), (INSET + block.top - start).toFloat())
            block.layout.draw(canvas)
            canvas.restore()
        }
        canvas.restore()
    }
}

internal fun previewReceipt(bill: Bill, prefs: Preferences, page: Int): Pair<Bitmap, Int> {
    val pages = ReceiptPages(bill, prefs)
    val image = Bitmap.createBitmap(PAGE_WIDTH, PAGE_HEIGHT, Bitmap.Config.ARGB_8888)
    pages.draw(Canvas(image), page.coerceIn(0, pages.count - 1))
    return image to pages.count
}

internal fun writeReceiptPdf(bill: Bill, prefs: Preferences, output: OutputStream,
    ranges: Array<out PageRange> = arrayOf(PageRange.ALL_PAGES)): Array<PageRange> {
    val pages = ReceiptPages(bill, prefs)
    val written = mutableListOf<PageRange>()
    val document = PdfDocument()
    try {
        repeat(pages.count) { index ->
            if (ranges.none { index in it.start..it.end }) return@repeat
            val page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, index + 1).create())
            pages.draw(page.canvas, index)
            document.finishPage(page)
            written += PageRange(index, index)
        }
        require(written.isNotEmpty()) { "No receipt pages were selected." }
        document.writeTo(output)
    } finally { document.close() }
    return written.toTypedArray()
}

internal fun printReceipt(context: Context, bill: Bill, prefs: Preferences, name: String) {
    val manager = context.getSystemService(PrintManager::class.java)
    manager.print(name, object : PrintDocumentAdapter() {
        override fun onLayout(old: PrintAttributes?, new: PrintAttributes?, signal: CancellationSignal,
            callback: LayoutResultCallback, extras: Bundle?) {
            if (signal.isCanceled) callback.onLayoutCancelled()
            else callback.onLayoutFinished(PrintDocumentInfo.Builder("$name.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(ReceiptPages(bill, prefs).count).build(), old != new)
        }
        override fun onWrite(pages: Array<out PageRange>, target: ParcelFileDescriptor,
            signal: CancellationSignal, callback: WriteResultCallback) {
            if (signal.isCanceled) { callback.onWriteCancelled(); return }
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(target).use { writeReceiptPdf(bill, prefs, it, pages) }
            }.onSuccess { written ->
                if (signal.isCanceled) callback.onWriteCancelled()
                else callback.onWriteFinished(written)
            }.onFailure { callback.onWriteFailed(it.localizedMessage) }
        }
    }, PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build())
}
