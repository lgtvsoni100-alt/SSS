package com.soniscanningsolutions.instantx

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import org.json.JSONArray

@Composable
internal fun CalculatorScreen(feedback: (Boolean) -> Unit) {
    val preferences = LocalContext.current.getSharedPreferences("calculator", Context.MODE_PRIVATE)
    var scientificMode by rememberSaveable { mutableStateOf(preferences.getBoolean("scientific", false)) }
    var degrees by rememberSaveable { mutableStateOf(preferences.getBoolean("degrees", true)) }
    var input by rememberSaveable { mutableStateOf("") }
    var result by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var memory by rememberSaveable { mutableStateOf(preferences.getString("memory", "0") ?: "0") }
    var answer by rememberSaveable { mutableStateOf(preferences.getString("answer", "0") ?: "0") }
    var history by remember {
        val saved = runCatching { JSONArray(preferences.getString("history", "[]")) }.getOrElse { JSONArray() }
        mutableStateOf((0 until saved.length()).map(saved::getString))
    }

    fun execute(key: String) {
        feedback(false)
        error = null
        when (key) {
            "AC" -> { input = ""; result = "" }
            "CE" -> input = input.replace(Regex("(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?%?$"), "")
            "⌫" -> input = input.dropLast(1)
            "±" -> input = if (input.isEmpty()) "-" else "-($input)"
            "MC" -> {
                memory = "0"
                preferences.edit().putString("memory", memory).apply()
            }
            "MR" -> input += "($memory)"
            "M+", "M−" -> runCatching {
                val value = calculate(input.ifBlank { answer }, degrees, answer.toBigDecimal())
                memory = (memory.toBigDecimal() + if (key == "M+") value else -value).toEngineeringString()
                preferences.edit().putString("memory", memory).apply()
            }.onFailure { error = it.localizedMessage ?: "Invalid calculation." }
            "=" -> runCatching { calculate(input, degrees, answer.toBigDecimal()).toEngineeringString() }
                .onSuccess {
                    result = it
                    answer = it
                    history = (listOf("$input = $it") + history).take(30)
                    preferences.edit().putString("history", JSONArray(history).toString()).putString("answer", answer).apply()
                }.onFailure { error = it.localizedMessage ?: "Invalid calculation." }
            else -> if (input.length < 512) input += key
        }
    }

    var tool by remember { mutableStateOf<ScientificTool?>(null) }
    ScreenColumn {
        Text("Calculator", style = MaterialTheme.typography.headlineSmall)
        Choice("Mode", if (scientificMode) "Scientific" else "Simple", listOf("Simple", "Scientific")) {
            scientificMode = it == "Scientific"
            preferences.edit().putBoolean("scientific", scientificMode).apply()
        }
        if (scientificMode) {
            Choice("Angle", if (degrees) "DEG" else "RAD", listOf("DEG", "RAD")) {
                degrees = it == "DEG"
                preferences.edit().putBoolean("degrees", degrees).apply()
            }
            Text("Transcendental functions use numerical approximations.", style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(input, { if (it.length <= 512) input = it }, Modifier.fillMaxWidth(), label = { Text("Expression") })
        if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.headlineSmall)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val keys = listOf(
            listOf("AC", "CE", "⌫", "÷"), listOf("7", "8", "9", "×"), listOf("4", "5", "6", "−"),
            listOf("1", "2", "3", "+"), listOf("±", "0", ".", "="), listOf("(", ")", "%", "Ans")
        )
        for (row in keys) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            row.forEach { key ->
                val colors = when (key) {
                    "AC" -> ButtonDefaults.buttonColors(containerColor = Color(0xffb51e34), contentColor = Color.White)
                    "CE" -> ButtonDefaults.buttonColors(containerColor = Color(0xff34736d), contentColor = Color.White)
                    "=" -> ButtonDefaults.buttonColors()
                    else -> ButtonDefaults.filledTonalButtonColors()
                }
                Button(onClick = { execute(key) }, modifier = Modifier.weight(1f), colors = colors,
                    contentPadding = PaddingValues(0.dp), shape = RoundedCornerShape(4.dp)) {
                    Text(key, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (scientificMode) FlowActions {
            listOf("sin(", "cos(", "tan(", "asin(", "acos(", "atan(", "sinh(", "cosh(", "tanh(",
                "sqrt(", "cbrt(", "root(", "log(", "ln(", "exp(", "^", "!", "π", "e", "E", ",",
                "abs(", "gcd(", "lcm(", "nPr(", "nCr(", "MC", "MR", "M+", "M−").forEach { key ->
                OutlinedButton({ execute(key) }, shape = RoundedCornerShape(4.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp)) { Text(key) }
            }
        }
        if (scientificMode) Choice("Scientific Tools", "Select", ScientificTool.entries.map { it.title }) { title ->
            tool = ScientificTool.entries.first { it.title == title }
        }
        Text("A percent divides the operand by 100. 200 × 15% = 30.", style = MaterialTheme.typography.bodySmall)
        if (history.isNotEmpty()) {
            Text("History", style = MaterialTheme.typography.titleMedium)
            history.forEach { entry -> TextButton({ input = entry.substringBefore(" = ") }) { Text(entry) } }
        }
    }
    tool?.let { selected ->
        var values by remember(selected) { mutableStateOf("") }
        var output by remember(selected) { mutableStateOf("") }
        AlertDialog(onDismissRequest = { tool = null }, title = { Text(selected.title) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(selected.format)
                OutlinedTextField(values, { if (it.length <= 1400) values = it }, label = { Text("Input") })
                if (output.isNotEmpty()) Text(output)
            }
        }, confirmButton = {
            Action("Calculate") {
                output = runCatching { scientific(selected, values, degrees) }.getOrElse { it.localizedMessage ?: "Invalid input." }
            }
        }, dismissButton = { TextButton({ tool = null }) { Text("Close") } })
    }
}
