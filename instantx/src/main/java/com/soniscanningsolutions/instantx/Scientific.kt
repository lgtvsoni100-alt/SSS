package com.soniscanningsolutions.instantx

import java.math.BigDecimal
import kotlin.math.*

internal enum class ScientificTool(val title: String, val format: String) {
    STATISTICS("Statistics", "Values separated by commas"),
    REGRESSION("Linear Regression", "x,y pairs separated by semicolons"),
    QUADRATIC("Quadratic", "a,b,c for ax² + bx + c = 0"),
    SIMULTANEOUS("Simultaneous Equations", "2 or 3 rows separated by semicolons. Each row contains its coefficients, then the right side."),
    MATRIX("Matrix Determinant and Inverse", "Square 2×2 or 3×3 matrix. Separate columns with commas and rows with semicolons."),
    COMPLEX("Complex Numbers", "real1,imaginary1,real2,imaginary2"),
    DERIVATIVE("Numerical Derivative", "Expression in x, then a semicolon and x. Example sin(x); 1"),
    INTEGRAL("Numerical Integral", "Expression in x, then a semicolon and lower,upper bounds. Example x^2; 0,1")
}

internal fun scientific(tool: ScientificTool, input: String, degrees: Boolean): String {
    require(input.length <= 1400) { "Input is too long." }
    fun numbers(text: String) = text.split(',').map {
        it.trim().toDouble().also { number -> require(number.isFinite()) { "Use finite numbers." } }
    }
    fun rows() = input.trim().split(';').map(::numbers)
    fun display(value: Double): String {
        require(value.isFinite()) { "Result is out of range." }
        return BigDecimal.valueOf(value).round(java.math.MathContext(10)).stripTrailingZeros().toEngineeringString()
    }
    fun signed(real: Double, imaginary: Double) = "${display(real)} ${if (imaginary < 0) "−" else "+"} ${display(abs(imaginary))}i"
    return when (tool) {
        ScientificTool.STATISTICS -> {
            val values = numbers(input)
            val mean = values.average()
            val sumSquared = values.sumOf { (it - mean).pow(2) }
            "n = ${values.size}\nMean = ${display(mean)}\nPopulation SD = ${display(sqrt(sumSquared / values.size))}" +
                if (values.size > 1) "\nSample SD = ${display(sqrt(sumSquared / (values.size - 1)))}" else ""
        }
        ScientificTool.REGRESSION -> {
            val points = rows()
            require(points.size >= 2 && points.all { it.size == 2 }) { "Enter at least two x,y pairs." }
            val x = points.map { it[0] }.average()
            val y = points.map { it[1] }.average()
            val xx = points.sumOf { (it[0] - x).pow(2) }
            require(xx > 0) { "x values must vary." }
            val slope = points.sumOf { (it[0] - x) * (it[1] - y) } / xx
            "Slope = ${display(slope)}\nIntercept = ${display(y - slope * x)}"
        }
        ScientificTool.QUADRATIC -> {
            val coefficients = numbers(input)
            require(coefficients.size == 3 && coefficients[0] != 0.0) { "Enter a,b,c with nonzero a." }
            val (a, b, c) = coefficients
            val discriminant = b * b - 4 * a * c
            if (discriminant < 0) {
                val real = -b / (2 * a)
                val imaginary = sqrt(-discriminant) / (2 * abs(a))
                "${signed(real, imaginary)}\n${signed(real, -imaginary)}"
            } else {
                val q = -0.5 * (b + Math.copySign(sqrt(discriminant), b))
                val roots = if (q == 0.0) listOf(0.0, 0.0) else listOf(q / a, c / q)
                roots.joinToString("\n") { display(it) }
            }
        }
        ScientificTool.SIMULTANEOUS, ScientificTool.MATRIX -> {
            val values = rows()
            val n = values.size
            val inverse = tool == ScientificTool.MATRIX
            require(n in 2..3 && values.all { it.size == n + if (inverse) 0 else 1 }) { "Check the matrix dimensions." }
            val matrix = Array(n) { i ->
                if (!inverse) values[i].toDoubleArray()
                else DoubleArray(2 * n) { j -> if (j < n) values[i][j] else if (i == j - n) 1.0 else 0.0 }
            }
            var determinant = 1.0
            for (column in 0 until n) {
                val pivot = (column until n).maxBy { abs(matrix[it][column]) }
                val scale = matrix[pivot][column]
                require(scale != 0.0) { "Matrix is singular." }
                if (pivot != column) {
                    val row = matrix[column]
                    matrix[column] = matrix[pivot]
                    matrix[pivot] = row
                    determinant = -determinant
                }
                determinant *= scale
                for (j in column until matrix[column].size) matrix[column][j] /= scale
                for (i in 0 until n) if (i != column) {
                    val factor = matrix[i][column]
                    for (j in column until matrix[i].size) matrix[i][j] -= factor * matrix[column][j]
                }
            }
            if (inverse) "Determinant = ${display(determinant)}\nInverse\n" +
                matrix.joinToString("\n") { row -> row.drop(n).joinToString(", ", transform = ::display) }
            else matrix.indices.joinToString("\n") { i -> "${"xyz"[i]} = ${display(matrix[i][n])}" }
        }
        ScientificTool.COMPLEX -> {
            val values = numbers(input)
            require(values.size == 4) { "Enter four components." }
            val (a, b, c, d) = values
            val denominator = c * c + d * d
            buildString {
                appendLine("Sum = ${signed(a + c, b + d)}")
                appendLine("Difference = ${signed(a - c, b - d)}")
                appendLine("Product = ${signed(a * c - b * d, a * d + b * c)}")
                append("Quotient = " + if (denominator == 0.0) "Undefined" else
                    signed((a * c + b * d) / denominator, (b * c - a * d) / denominator))
            }
        }
        ScientificTool.DERIVATIVE, ScientificTool.INTEGRAL -> {
            val parts = input.split(';')
            val derivative = tool == ScientificTool.DERIVATIVE
            require(parts.size == 2 && parts[0].length <= 256) { "Enter an expression and bounds separated by a semicolon." }
            val bounds = numbers(parts[1])
            require(bounds.size == if (derivative) 1 else 2) { "Check the number of bounds." }
            val expression = parts[0].replace(Regex("(?<![A-Za-z])x(?![A-Za-z])", RegexOption.IGNORE_CASE), "Ans")
            fun function(x: Double): Double = calculate(expression, degrees, BigDecimal.valueOf(x)).toDouble()
            val a = bounds.first()
            if (derivative) {
                val h = 1e-5 * max(1.0, abs(a))
                "≈ ${display((function(a + h) - function(a - h)) / (2 * h))}"
            } else {
                val b = bounds.last()
                val count = 256
                val h = (b - a) / count
                val sum = (1 until count).sumOf { i -> (if (i % 2 == 0) 2 else 4) * function(a + i * h) }
                "≈ ${display((function(a) + function(b) + sum) * h / 3)}"
            }
        }
    }
}
