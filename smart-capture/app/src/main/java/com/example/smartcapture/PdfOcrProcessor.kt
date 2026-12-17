package com.example.smartcapture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

object PdfOcrProcessor {

    private const val TAG = "PdfOcrProcessor"
    private const val SCALE = 1.5f

    suspend fun readText(context: Context, uri: Uri): String =
        withContext(Dispatchers.IO) {
            val embeddedText = readEmbeddedText(context, uri)
            if (embeddedText.isNotBlank()) embeddedText
            else readPdfUsingOcr(context, uri)
        }

    private fun readEmbeddedText(context: Context, uri: Uri): String {
        return try {
            PDFBoxResourceLoader.init(context.applicationContext)
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                PDDocument.load(inputStream).use { document ->
                    PDFTextStripper().getText(document)
                }
            } ?: ""
        } catch (exception: Exception) {
            Log.e(TAG, "Embedded PDF text extraction failed: $uri", exception)
            ""
        }
    }

    private suspend fun readPdfUsingOcr(context: Context, uri: Uri): String {
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        val output = StringBuilder()

        try {
            descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return ""
            renderer = PdfRenderer(descriptor)

            for (pageIndex in 0 until renderer.pageCount) {
                var bitmap: Bitmap? = null
                val page = renderer.openPage(pageIndex)
                try {
                    val width = (page.width * SCALE).toInt().coerceAtLeast(1)
                    val height = (page.height * SCALE).toInt().coerceAtLeast(1)
                    bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(android.graphics.Color.WHITE)

                    val matrix = Matrix().apply { setScale(SCALE, SCALE) }
                    page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    output.append(readBitmapText(bitmap)).append('\n')
                } catch (exception: Exception) {
                    Log.e(TAG, "Could not OCR PDF page $pageIndex", exception)
                } finally {
                    bitmap?.recycle()
                    page.close()
                }
            }
            return output.toString()
        } catch (exception: Exception) {
            Log.e(TAG, "Could not open PDF for OCR: $uri", exception)
            return ""
        } finally {
            renderer?.close()
            descriptor?.close()
        }
    }

    private suspend fun readBitmapText(bitmap: Bitmap): String =
        suspendCancellableCoroutine { continuation ->
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    if (continuation.isActive) continuation.resume(result.text)
                }
                .addOnFailureListener { exception ->
                    Log.e(TAG, "OCR failed for PDF page", exception)
                    if (continuation.isActive) continuation.resume("")
                }
                .addOnCompleteListener { recognizer.close() }

            continuation.invokeOnCancellation { recognizer.close() }
        }
}
