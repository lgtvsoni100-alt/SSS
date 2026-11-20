package com.soniscanningsolutions.instantx

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private const val INNER = "SSS-InstantX-Settings.zip"
private const val META = "settings.json"
private const val MAX_META = 8L * 1024 * 1024
private const val MAX_MEDIA = 96L * 1024 * 1024
private const val MAX_TOTAL = 192L * 1024 * 1024

internal data class TransferData(val preferences: Preferences, val bills: List<Bill>,
    val audio: JSONObject, val calculator: JSONObject, val files: Map<String, File>)

private fun copyBounded(input: InputStream, output: OutputStream, limit: Long): Long {
    val buffer = ByteArray(32768)
    var total = 0L
    while (true) {
        val count = input.read(buffer)
        if (count < 0) return total
        total += count
        check(total <= limit) { "The settings archive exceeds its size limit." }
        output.write(buffer, 0, count)
    }
}

internal fun exportSettings(context: Context, uri: Uri, data: TransferData) {
    val resolver = context.contentResolver
    val inner = File.createTempFile("settings-", ".zip", context.cacheDir)
    try {
        ZipOutputStream(inner.outputStream().buffered()).use { zip ->
            val state = JSONObject().put("format", 16)
                .put("preferences", data.preferences.copy(archive = null).json())
                .put("bills", JSONArray(data.bills.map(Bill::json)))
                .put("audio", data.audio).put("calculator", data.calculator)
            fun entry(name: String, write: () -> Unit) {
                zip.putNextEntry(ZipEntry(name))
                write()
                zip.closeEntry()
            }
            val metadata = state.toString().encodeToByteArray()
            require(metadata.size <= MAX_META) { "There are too many bills for a single settings export." }
            require(data.files.values.sumOf(File::length) + metadata.size <= MAX_TOTAL) { "The selected media exceeds the transfer limit." }
            entry(META) { zip.write(metadata) }
            data.files.forEach { (id, file) -> entry("music/$id") { file.inputStream().use { copyBounded(it, zip, MAX_MEDIA) } } }
        }
        requireNotNull(resolver.openOutputStream(uri, "wt")).buffered().use { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry(INNER))
                inner.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    } finally { inner.delete() }
}

internal fun readSettings(context: Context, uri: Uri, temp: File): TransferData {
    val source = requireNotNull(context.contentResolver.openInputStream(uri))
    val input = File(temp, "source.zip")
    source.use { data -> input.outputStream().use { copyBounded(data, it, MAX_TOTAL + MAX_META) } }
    val nested = File(temp, "inner.zip")
    java.util.zip.ZipFile(input).use { zip ->
        val entry = zip.getEntry(INNER)
        if (entry != null) {
            check(zip.size() == 1) { "The outer settings ZIP has unexpected entries." }
            zip.getInputStream(entry).use { data -> nested.outputStream().use { copyBounded(data, it, MAX_TOTAL + MAX_META) } }
        }
    }
    var metadata: JSONObject? = null
    var total = 0L
    val media = mutableMapOf<String, File>()
    ZipInputStream((if (nested.exists()) nested else input).inputStream().buffered()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            check(!entry.isDirectory) { "The settings ZIP contains an unexpected directory." }
            if (entry.name == META) {
                check(metadata == null) { "The settings ZIP contains duplicate metadata." }
                val output = java.io.ByteArrayOutputStream()
                total += copyBounded(zip, output, minOf(MAX_META, MAX_TOTAL - total))
                metadata = JSONObject(output.toByteArray().decodeToString())
            } else {
                val id = entry.name.removePrefix("music/")
                check(entry.name == "music/$id" && UUID.fromString(id).toString() == id && id !in media && media.size < 100) {
                    "The settings ZIP contains an invalid media entry."
                }
                val file = File(temp, id)
                total += file.outputStream().use { copyBounded(zip, it, minOf(MAX_MEDIA, MAX_TOTAL - total)) }
                media[id] = file
            }
            zip.closeEntry()
        }
    }
    val state = requireNotNull(metadata) { "The settings ZIP has no settings file." }
    require(state.getInt("format") == 16) { "These settings are from an unsupported version." }
    val bills = state.getJSONArray("bills")
    val audio = state.getJSONObject("audio")
    val tracks = audio.getJSONObject("tracks")
    require(tracks.keys().asSequence().toSet() == media.keys) { "The settings ZIP has missing or unexpected media." }
    require(tracks.keys().asSequence().all { tracks.getString(it).length in 1..100 }) { "A track name is invalid." }
    require(audio.getDouble("volume") in 0.0..1.0) { "Music volume is out of range." }
    val calculator = state.getJSONObject("calculator")
    calculator.optString("memory", "0").toBigDecimal()
    calculator.optString("answer", "0").toBigDecimal()
    calculator.optString("history", "[]").let(::JSONArray)
    return TransferData(Preferences.from(state.getJSONObject("preferences")),
        List(bills.length()) { Bill.from(bills.getJSONObject(it)) }.distinctBy(Bill::id),
        audio, calculator, media)
}

internal fun calculatorBackup(context: Context): JSONObject {
    val store = context.getSharedPreferences("calculator", Context.MODE_PRIVATE)
    return JSONObject().put("scientific", store.getBoolean("scientific", false)).put("degrees", store.getBoolean("degrees", true))
        .put("memory", store.getString("memory", "0")).put("answer", store.getString("answer", "0"))
        .put("history", store.getString("history", "[]"))
}

internal fun restoreCalculator(context: Context, data: JSONObject) {
    context.getSharedPreferences("calculator", Context.MODE_PRIVATE).edit()
        .putBoolean("scientific", data.optBoolean("scientific")).putBoolean("degrees", data.optBoolean("degrees", true))
        .putString("memory", data.optString("memory", "0")).putString("answer", data.optString("answer", "0"))
        .putString("history", data.optString("history", "[]")).apply()
}
