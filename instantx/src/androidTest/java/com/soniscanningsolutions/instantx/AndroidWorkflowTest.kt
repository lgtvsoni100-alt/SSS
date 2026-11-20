package com.soniscanningsolutions.instantx

import android.app.Application
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.math.BigDecimal
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AndroidWorkflowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val application get() = instrumentation.targetContext.applicationContext as Application

    @Test fun multiPageReceiptUsesRealPdfApis() {
        val bill = Bill(UUID.randomUUID().toString(), 1, System.currentTimeMillis(), List(110) {
            BillLine("Long wrapped product description number $it with multiple words",
                BigDecimal("15.25"), BigDecimal.ONE, null, null, BigDecimal("5"))
        })
        val settings = Preferences(labels = mapOf(ReceiptLabel.TOTAL to "Amount Due"))
        val file = File.createTempFile("receipt-", ".pdf", application.cacheDir)
        try {
            val preview = previewReceipt(bill, settings, 0)
            preview.first.recycle()
            file.outputStream().use { writeReceiptPdf(bill, settings, it) }
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor.dup()).use { pdf ->
                    assertTrue(pdf.pageCount > 1)
                    assertEquals(preview.second, pdf.pageCount)
                    pdf.openPage(pdf.pageCount - 1).use { assertTrue(it.height > 0) }
                }
            }
            assertTrue(receiptText(bill, settings).contains("Amount Due"))
        } finally { file.delete() }
    }

    @Test fun ownedMusicSurvivesSourceRemovalAndSecondImport() {
        val audio = AudioLibrary(application)
        val first = File.createTempFile("track-a-", ".ogg", application.cacheDir)
        val second = File.createTempFile("track-b-", ".ogg", application.cacheDir)
        val invalid = File.createTempFile("invalid-", ".ogg", application.cacheDir).apply { writeText("not audio") }
        application.resources.openRawResource(R.raw.ambient_aurora).use { source -> first.outputStream().use { source.copyTo(it) } }
        application.resources.openRawResource(R.raw.ambient_cedar).use { source -> second.outputStream().use { source.copyTo(it) } }
        var initial = emptySet<String>()
        onMain { initial = audio.tracks.keys.toSet() }
        try {
            onMain { audio.import(Uri.fromFile(first)) }
            await { !audio.loading }
            assertTrue(first.delete())
            onMain {
                assertNull(audio.error)
                val added = (audio.tracks.keys - initial).single()
                assertTrue(audio.exportFiles().getValue(added).isFile)
                audio.choose(added)
            }
            onMain { audio.import(Uri.fromFile(second)) }
            await { !audio.loading }
            assertTrue(second.delete())
            onMain { assertEquals(2, (audio.tracks.keys - initial).size); assertNull(audio.error) }
            onMain { audio.import(Uri.fromFile(invalid)) }
            await { !audio.loading }
            onMain {
                assertNotNull(audio.error)
                assertEquals(2, (audio.tracks.keys - initial).size)
            }
        } finally {
            onMain { (audio.tracks.keys - initial).forEach(audio::delete); audio.stop() }
            first.delete(); second.delete(); invalid.delete()
        }
    }

    @Test fun settingsRoundTripAndRejectsPathTraversal() {
        val archive = File.createTempFile("settings-", ".zip", application.cacheDir)
        val temp = kotlin.io.path.createTempDirectory(application.cacheDir.toPath(), "transfer-").toFile()
        val bad = File.createTempFile("bad-", ".zip", application.cacheDir)
        try {
            val audio = org.json.JSONObject().put("tracks", org.json.JSONObject()).put("selected", "Cedar").put("volume", 0.2)
            val settings = Preferences(business = "Sample Shop", labels = mapOf(ReceiptLabel.PRICE to "Unit Price"))
            exportSettings(application, Uri.fromFile(archive), TransferData(settings, emptyList(), audio,
                org.json.JSONObject().put("degrees", false), emptyMap()))
            val result = readSettings(application, Uri.fromFile(archive), temp)
            assertEquals(settings, result.preferences)
            assertEquals("Cedar", result.audio.getString("selected"))
            assertFalse(result.calculator.getBoolean("degrees"))
            java.util.zip.ZipOutputStream(bad.outputStream()).use {
                it.putNextEntry(java.util.zip.ZipEntry("../escaped"))
                it.write(byteArrayOf(1))
            }
            // A fresh staging directory represents the import's isolation boundary.
            val isolated = File(temp, "second").apply { mkdir() }
            assertTrue(runCatching { readSettings(application, Uri.fromFile(bad), isolated) }.isFailure)
            assertFalse(File(temp, "escaped").exists())
        } finally { archive.delete(); bad.delete(); temp.deleteRecursively() }
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync { block() }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 40_000
        while (SystemClock.uptimeMillis() < deadline) {
            var done = false
            onMain { done = condition() }
            if (done) return
            SystemClock.sleep(150)
        }
        fail("Android operation timed out.")
    }
}
