package com.soniscanningsolutions.instantx

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.*

internal fun calculate(input: String, degrees: Boolean = true, ans: BigDecimal = BigDecimal.ZERO): BigDecimal =
    Expression(input.replace("×", "*").replace("÷", "/").replace("−", "-"), degrees, ans).evaluate()

private class Expression(private val text: String, private val degrees: Boolean, private val ans: BigDecimal) {
    private val context = MathContext.DECIMAL64
    private var index = 0

    fun evaluate(): BigDecimal {
        require(text.length <= 512) { "Expression is too long." }
        val value = sum()
        skipSpace()
        require(index == text.length) { "Unexpected input at position ${index + 1}." }
        return value.stripTrailingZeros()
    }

    private fun sum(): BigDecimal {
        var result = product()
        while (true) result = when {
            eat('+') -> result.add(product(), context)
            eat('-') -> result.subtract(product(), context)
            else -> return result
        }
    }

    private fun product(): BigDecimal {
        var result = unary()
        while (true) result = when {
            eat('*') -> result.multiply(unary(), context)
            eat('/') -> result.divide(unary(), context)
            else -> return result
        }
    }

    private fun unary(): BigDecimal = when {
        eat('+') -> unary()
        eat('-') -> unary().negate()
        else -> power()
    }

    private fun power(): BigDecimal {
        var left = atom()
        while (true) left = when {
            eat('%') -> left.movePointLeft(2)
            eat('!') -> factorial(left)
            else -> break
        }
        if (!eat('^')) return left
        val exponent = unary()
        val whole = runCatching { exponent.intValueExact() }.getOrNull()
        return if (whole != null && whole in -1000..1000) left.pow(whole, context)
        else approximate(left.toDouble().pow(exponent.toDouble()))
    }

    private fun atom(): BigDecimal {
        if (eat('(')) return sum().also { require(eat(')')) { "Close the bracket." } }
        skipSpace()
        val token = number.find(text, index)?.takeIf { it.range.first == index }
        if (token != null) {
            index = token.range.last + 1
            return token.value.toBigDecimal(context).also {
                require(it.scale() in -1000..1000) { "Exponent is too large." }
            }
        }
        val start = index
        while (text.getOrNull(index)?.isLetter() == true) index++
        val name = text.substring(start, index).lowercase()
        return when (name) {
            "ans" -> ans
            "pi", "π" -> BigDecimal.valueOf(PI)
            "e" -> BigDecimal.valueOf(E)
            "" -> throw IllegalArgumentException("Enter a number at position ${index + 1}.")
            else -> {
                require(eat('(')) { "Use $name(…)." }
                val value = sum()
                val other = if (eat(',')) sum() else null
                require(eat(')')) { "Close the bracket." }
                function(name, value, other)
            }
        }
    }

    private fun function(name: String, value: BigDecimal, other: BigDecimal?): BigDecimal {
        require((name in twoArguments) == (other != null)) { "Wrong number of arguments." }
        val x = value.toDouble()
        val angle = if (degrees) Math.toRadians(x) else x
        fun inverse(y: Double) = if (degrees) Math.toDegrees(y) else y
        return when (name) {
            "abs" -> value.abs()
            "sqrt" -> approximate(sqrt(x))
            "cbrt" -> approximate(Math.cbrt(x))
            "root" -> approximate(x.pow(1.0 / requireNotNull(other).toDouble()))
            "log" -> approximate(log10(x))
            "ln" -> approximate(ln(x))
            "exp" -> approximate(exp(x))
            "sin" -> approximate(sin(angle))
            "cos" -> approximate(cos(angle))
            "tan" -> {
                require(abs(cos(angle)) >= 1e-14) { "Tangent is undefined at this angle." }
                approximate(tan(angle))
            }
            "asin" -> approximate(inverse(asin(x)))
            "acos" -> approximate(inverse(acos(x)))
            "atan" -> approximate(inverse(atan(x)))
            "sinh" -> approximate(sinh(x))
            "cosh" -> approximate(cosh(x))
            "tanh" -> approximate(tanh(x))
            "gcd", "lcm" -> {
                val a = value.toBigIntegerExact().abs()
                val b = requireNotNull(other).toBigIntegerExact().abs()
                val gcd = a.gcd(b)
                (if (name == "gcd") gcd else if (gcd.signum() == 0) gcd else a / gcd * b).toBigDecimal()
            }
            "npr", "ncr" -> {
                require(other != null && other >= BigDecimal.ZERO && other <= value) { "Use 0 ≤ r ≤ n." }
                val permutations = factorial(value).divide(factorial(value - other))
                if (name == "ncr") permutations.divide(factorial(other)) else permutations
            }
            else -> throw IllegalArgumentException("Unknown function $name.")
        }
    }

    private fun factorial(value: BigDecimal): BigDecimal {
        val n = value.intValueExact()
        require(n in 0..170) { "Factorial requires an integer from 0 to 170." }
        return (2..n).fold(BigDecimal.ONE) { result, k -> result * BigDecimal(k) }
    }

    private fun approximate(value: Double): BigDecimal {
        require(value.isFinite()) { "Result is undefined or out of range." }
        return BigDecimal.valueOf(value).round(context)
    }

    private fun skipSpace() { while (text.getOrNull(index)?.isWhitespace() == true) index++ }
    private fun eat(character: Char): Boolean {
        skipSpace()
        if (text.getOrNull(index) != character) return false
        index++
        return true
    }

    companion object {
        private val number = Regex("(?:[0-9]+(?:[.][0-9]*)?|[.][0-9]+)(?:[eE][+-]?[0-9]+)?")
        private val twoArguments = setOf("root", "gcd", "lcm", "npr", "ncr")
    }
}
