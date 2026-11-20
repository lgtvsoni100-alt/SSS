package com.soniscanningsolutions.instantx

import kotlin.math.max
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

internal enum class BlockType(val title: String, val field: ReceiptLabel? = null) {
    BUSINESS("Association Name"), NUMBER("Bill No.", ReceiptLabel.BILL), DATE("Date", ReceiptLabel.DATE),
    PRODUCT("Product", ReceiptLabel.PRODUCT), PRICE("Price", ReceiptLabel.PRICE),
    QUANTITY("Quantity", ReceiptLabel.QUANTITY), DISCOUNT("Discount", ReceiptLabel.DISCOUNT),
    LINE_TOTAL("Line Total", ReceiptLabel.LINE_TOTAL), TOTAL_LABEL("Grand Total", ReceiptLabel.TOTAL),
    TOTAL_AMOUNT("Grand Total Amount"), SAVINGS_LABEL("Price Reduced", ReceiptLabel.SAVINGS),
    SAVINGS_AMOUNT("Price Reduced Amount"), FOOTER("Footer");
    val productColumn get() = this in setOf(PRODUCT, PRICE, QUANTITY, DISCOUNT, LINE_TOTAL)
    fun title(prefs: Preferences): String {
        val label = field?.let(prefs.labels::get)
        return if (label == null) title else "$title ($label)"
    }
}

internal data class GridBlock(
    val type: BlockType, val x: Int, val y: Int, val w: Int, val h: Int = 3, val font: Int = 11,
    val bold: Boolean = false, val italic: Boolean = false, val underline: Boolean = false, val auto: Boolean = true
) {
    fun json() = JSONArray(listOf(type.name, x, y, w, h, font, bold, italic, underline, auto))

    companion object {
        fun from(data: JSONArray, columns: Int) = GridBlock(BlockType.valueOf(data.getString(0)),
            data.getInt(1), data.getInt(2), data.getInt(3), data.getInt(4), data.getInt(5),
            data.getBoolean(6), data.getBoolean(7), data.getBoolean(8), data.getBoolean(9)).also {
            require(it.x in 0 until columns && it.w in 1..(columns - it.x) && it.y in 0..500 &&
                it.h in 1..100 && it.font in 6..36)
        }
    }
}

internal data class ReceiptGrid(val columns: Int = 32, val blocks: List<GridBlock> = listOf(
    GridBlock(BlockType.BUSINESS, 0, 0, 32, 3, 16, bold = true),
    GridBlock(BlockType.NUMBER, 0, 4, 16), GridBlock(BlockType.DATE, 16, 4, 16),
    GridBlock(BlockType.PRODUCT, 0, 8, 11), GridBlock(BlockType.PRICE, 11, 8, 6),
    GridBlock(BlockType.QUANTITY, 17, 8, 5), GridBlock(BlockType.DISCOUNT, 22, 8, 5),
    GridBlock(BlockType.LINE_TOTAL, 27, 8, 5),
    GridBlock(BlockType.TOTAL_LABEL, 0, 12, 16, bold = true), GridBlock(BlockType.TOTAL_AMOUNT, 16, 12, 16, bold = true),
    GridBlock(BlockType.SAVINGS_LABEL, 0, 15, 16), GridBlock(BlockType.SAVINGS_AMOUNT, 16, 15, 16),
    GridBlock(BlockType.FOOTER, 0, 19, 32)
)) {
    fun resizeColumns(value: Int) = copy(columns = value, blocks = blocks.map { block ->
        val left = (block.x * value.toFloat() / columns).roundToInt().coerceIn(0, value - 1)
        val right = ((block.x + block.w) * value.toFloat() / columns).roundToInt().coerceIn(left + 1, value)
        block.copy(x = left, w = right - left)
    })
    fun json() = JSONObject().put("columns", columns).put("blocks", JSONArray(blocks.map(GridBlock::json)))

    companion object {
        fun from(data: JSONObject): ReceiptGrid {
            val columns = data.getInt("columns")
            require(columns in 8..64)
            val array = data.getJSONArray("blocks")
            require(array.length() <= 100)
            return ReceiptGrid(columns, List(array.length()) { GridBlock.from(array.getJSONArray(it), columns) })
        }
    }
}

internal enum class GridHandle(val horizontal: Int, val vertical: Int) {
    NW(-1, -1), N(0, -1), NE(1, -1), W(-1, 0), E(1, 0), SW(-1, 1), S(0, 1), SE(1, 1), MOVE(0, 0)
}

internal fun adjustBlock(block: GridBlock, handle: GridHandle, dx: Int, dy: Int, columns: Int): GridBlock {
    if (handle == GridHandle.MOVE) return block.copy(
        x = (block.x + dx).coerceIn(0, columns - block.w), y = (block.y + dy).coerceIn(0, 500)
    )
    val right = block.x + block.w
    val bottom = block.y + block.h
    val left = if (handle.horizontal < 0) (block.x + dx).coerceIn(0, right - 1) else block.x
    val top = if (handle.vertical < 0) (block.y + dy).coerceIn(max(0, bottom - 100), minOf(500, bottom - 1)) else block.y
    val width = if (handle.horizontal > 0) (block.w + dx).coerceIn(1, columns - left) else right - left
    val height = if (handle.vertical > 0) (block.h + dy).coerceIn(1, 100) else bottom - top
    return block.copy(x = left, y = top, w = width, h = height, auto = if (dy != 0 && handle.vertical != 0) false else block.auto)
}
