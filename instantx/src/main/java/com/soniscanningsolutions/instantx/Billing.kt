package com.soniscanningsolutions.instantx

import java.math.BigDecimal
import java.math.RoundingMode

internal enum class Measure(val symbol: String, val centimeters: String) {
    M("m", "100"), CM("cm", "1"), IN("in", "2.54"), FT("ft", "30.48")
}

internal data class ItemTag(
    val name: String, val rate: BigDecimal?, val unit: Measure? = null,
    val discount: BigDecimal = BigDecimal.ZERO, val measured: Boolean = false
)

internal data class BillLine(
    val name: String, val rate: BigDecimal, val quantity: BigDecimal,
    val rateUnit: Measure?, val quantityUnit: Measure?, val discount: BigDecimal
) {
    init {
        require(name.isNotBlank() && rate >= BigDecimal.ZERO && quantity > BigDecimal.ZERO)
        require(discount in BigDecimal.ZERO..BigDecimal(100))
        require((rateUnit == null) == (quantityUnit == null))
    }

    fun amount(withDiscount: Boolean = true): BigDecimal {
        val numerator = rate * quantity * BigDecimal(quantityUnit?.centimeters ?: "1") *
            (if (withDiscount) BigDecimal(100) - discount else BigDecimal(100))
        val denominator = BigDecimal(rateUnit?.centimeters ?: "1") * BigDecimal(100)
        return numerator.divide(denominator, 2, RoundingMode.HALF_UP)
    }
}

private const val NUMBER = "[0-9]+(?:[.][0-9]+)?"
private val measuredRate = Regex("($NUMBER)\\s*(?:/|per\\s*)?\\s*(cm|ft|in|m)(?:\\s*[.]\\s*($NUMBER)\\s*%)?", RegexOption.IGNORE_CASE)
private val percentField = Regex("($NUMBER)\\s*%")

internal fun parseTag(raw: String): ItemTag {
    val input = raw.trim()
    require(input.isNotBlank()) { "Enter an item name." }
    if ('@' in input) {
        val name = input.substringBefore('@').trim()
        require(name.isNotBlank()) { "Enter an item name before @." }
        val tail = input.substringAfter('@').trim()
        if (tail.isEmpty()) return ItemTag(name, null, measured = true)
        val match = measuredRate.matchEntire(tail)
            ?: throw IllegalArgumentException("Use Name@150/m or Name@150/m.15%.")
        return ItemTag(name, match.groupValues[1].toBigDecimal(),
            Measure.entries.first { it.symbol.equals(match.groupValues[2], true) },
            validateDiscount(match.groupValues[3].ifEmpty { "0" }.toBigDecimal()), true)
    }
    if ('*' in input) {
        val name = input.substringBefore('*').trim()
        require(name.isNotBlank()) { "Enter an item name before *." }
        return ItemTag(name, null)
    }
    val pieces = input.split('.').map(String::trim)
    if (pieces.size == 1) return ItemTag(input, null)
    // A decimal consumes two adjacent fields. Multiple valid interpretations require correction.
    val candidates = mutableSetOf<ItemTag>()
    for (start in pieces.indices) {
        for (length in 1..2) {
            if (start + length > pieces.size) continue
            val rateText = pieces.subList(start, start + length).joinToString(".")
            if (!Regex(NUMBER).matches(rateText)) continue
            val remaining = pieces.take(start) + pieces.drop(start + length)
            fun add(name: String?, discount: BigDecimal) {
                if (name != null && name.isNotBlank() && !name.endsWith('%') && name.toBigDecimalOrNull() == null &&
                    discount in BigDecimal.ZERO..BigDecimal(100)) {
                    candidates += ItemTag(name, rateText.toBigDecimal(), discount = discount)
                }
            }
            add(remaining.singleOrNull(), BigDecimal.ZERO)
            for (index in remaining.indices) for (size in 1..2) {
                if (index + size > remaining.size) continue
                val token = remaining.subList(index, index + size).joinToString(".")
                val discount = percentField.matchEntire(token)?.groupValues?.get(1)?.toBigDecimal() ?: continue
                add((remaining.take(index) + remaining.drop(index + size)).singleOrNull(), discount)
            }
        }
    }
    return candidates.singleOrNull()
        ?: throw IllegalArgumentException("Price or discount is unclear. Use Name.1500.15% or enter it manually.")
}

private fun validateDiscount(value: BigDecimal): BigDecimal {
    require(value in BigDecimal.ZERO..BigDecimal(100)) { "Discount must be between 0 and 100%." }
    return value
}
