package com.soniscanningsolutions.instantx

import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    @Test fun fixedAndUnorderedTags() {
        val tag = parseTag("15%.Shirt.1500")
        assertEquals("Shirt", tag.name)
        assertEquals("1500", tag.rate.toString())
        assertEquals("15", tag.discount.toString())
        assertNull(parseTag("Old Shirt*XL").rate)
        assertThrows(IllegalArgumentException::class.java) { parseTag("100.Shirt.75") }
    }

    @Test fun measuredConversionAndDiscount() {
        val tag = parseTag("Cloth@ 150 PER M.15%")
        assertEquals(Measure.M, tag.unit)
        assertEquals("15", tag.discount.toString())
        val line = BillLine(tag.name, tag.rate!!, "100".toBigDecimal(), tag.unit, Measure.CM, tag.discount)
        assertEquals("127.50", line.amount().toPlainString())
        val imperial = BillLine("Lace", "50".toBigDecimal(), "1".toBigDecimal(), Measure.IN, Measure.FT, "0".toBigDecimal())
        assertEquals("600.00", imperial.amount().toPlainString())
        val fractional = BillLine("Ribbon", "1".toBigDecimal(), "0.5".toBigDecimal(), Measure.CM, Measure.IN, "0".toBigDecimal())
        assertEquals("1.27", fractional.amount().toPlainString())
    }

    @Test fun resizeHandlesSnapAndKeepBlocksOnPaper() {
        val original = GridBlock(BlockType.TOTAL_AMOUNT, 5, 5, 6, 4)
        assertEquals(original.copy(x = 0, y = 0), adjustBlock(original, GridHandle.MOVE, -30, -10, 32))
        assertEquals(original.copy(w = 27), adjustBlock(original, GridHandle.E, 30, 22, 32))
        assertEquals(original.copy(x = 7, y = 6, w = 4, h = 3, auto = false),
            adjustBlock(original, GridHandle.NW, 2, 1, 32))
        assertEquals(original.copy(w = 7, h = 6, auto = false),
            adjustBlock(original, GridHandle.SE, 1, 2, 32))
        val wider = ReceiptGrid(32, listOf(original)).resizeColumns(48)
        assertEquals(48, wider.columns)
        assertEquals(9, wider.blocks.single().w)
        assertEquals(4, wider.blocks.single().h)
    }

    @Test fun calculatorArithmeticAndDomain() {
        assertEquals("30", calculate("200×15%").toPlainString())
        assertEquals("14", calculate("2+3*4").toPlainString())
        assertEquals("-4", calculate("-2^2").toPlainString())
        assertEquals("512", calculate("2^3^2").toPlainString())
        assertEquals("120", calculate("5!").toPlainString())
        assertEquals("10", calculate("nCr(5,2)").toPlainString())
        assertEquals(0.5, calculate("sin(30)").toDouble(), 1e-12)
        assertThrows(IllegalArgumentException::class.java) { calculate("log(-1)") }
    }

    @Test fun scientificTools() {
        assertEquals("x = 2\ny = 1", scientific(ScientificTool.SIMULTANEOUS, "1,1,3;1,-1,1", true))
        assertTrue(scientific(ScientificTool.MATRIX, "1,2;3,4", true).startsWith("Determinant = -2"))
        assertTrue(scientific(ScientificTool.INTEGRAL, "x^2;0,1", true).startsWith("≈ 0.333333"))
        assertTrue(scientific(ScientificTool.REGRESSION, "1,3;2,5;3,7", true).contains("Slope = 2"))
    }
}
