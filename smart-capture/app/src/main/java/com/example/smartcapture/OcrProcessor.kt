package com.example.smartcapture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.exifinterface.media.ExifInterface
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Offline OCR after the selected accurate (best) LSTM language model has been downloaded once.
 * Models are kept in the app-private files directory; no broad storage access is used.
 */
object OcrProcessor {
    private const val TESSERACT_DIR = "tesseract_best"
    private const val TESSDATA_DIR = "tessdata"
    private const val MODEL_BASE_URL =
        "https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/main/"

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * language may be a single Tesseract code (kan, tam, eng) or a combination
     * (for example kan+tam+eng). The default supports the app's current Indic tests.
     */
    fun readText(
        context: Context,
        imagePath: String,
        language: String = "kan+tam+eng",
        onResult: (String) -> Unit
    ) {
        val appContext = context.applicationContext
        Thread {
            val result = try {
                val bitmap = loadBitmap(appContext, imagePath)
                    ?: throw IllegalArgumentException("The selected image could not be opened.")

                val codes = language.split('+').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                if (codes.isEmpty()) throw IllegalArgumentException("No OCR language was selected.")
                val dataPath = File(appContext.filesDir, TESSERACT_DIR)
                val tessdata = File(dataPath, TESSDATA_DIR)
                if (!tessdata.exists() && !tessdata.mkdirs()) {
                    throw IllegalStateException("Could not create the OCR language-data folder.")
                }
                codes.forEach { ensureModel(tessdata, it) }

                val prepared = preprocessForOcr(bitmap)
                val tess = TessBaseAPI()
                try {
                    if (!tess.init(dataPath.absolutePath, codes.joinToString("+"), TessBaseAPI.OEM_LSTM_ONLY)) {
                        throw IllegalStateException("Tesseract could not load ${codes.joinToString("+")} language data.")
                    }
                    tess.setImage(prepared)
                    val text = tess.getUTF8Text()?.trim().orEmpty()
                    if (text.isBlank()) "No text detected." else text
                } finally {
                    tess.recycle()
                    prepared.recycle()
                    bitmap.recycle()
                }
            } catch (e: Exception) {
                "OCR failed: ${e.message ?: e.javaClass.simpleName}"
            }
            mainHandler.post { onResult(result) }
        }.start()
    }

    /** Map ML Kit language IDs already used by the translation screen to Tesseract IDs. */
    fun tesseractLanguage(mlKitCode: String): String = when (mlKitCode.lowercase()) {
        "ta" -> "tam"
        "kn" -> "kan"
        "hi" -> "hin"
        "te" -> "tel"
        "en" -> "eng"
        else -> "eng"
    }

    /**
     * Language set for reading text before translating it to English.
     * Travel signs and posters mix the local script with English words
     * (for example "SALE" or brand names), so English is always included
     * next to the local script. Using only the local model misreads Latin text.
     */
    fun translationOcrLanguage(mlKitCode: String): String {
        val local = tesseractLanguage(mlKitCode)
        return if (local == "eng") "eng" else "$local+eng"
    }

    /**
     * Cleans up a photo before reading: enlarges small images, converts to
     * greyscale and stretches the contrast so faded or uneven print is easier to read.
     */
    private fun preprocessForOcr(source: Bitmap): Bitmap {
        val scale = if (source.width < 1600) 1600f / source.width else 1f
        val working = if (scale > 1f) {
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt(),
                (source.height * scale).toInt(),
                true
            )
        } else {
            source
        }

        val w = working.width
        val h = working.height
        val pixels = IntArray(w * h)
        working.getPixels(pixels, 0, w, 0, 0, w, h)

        val gray = IntArray(pixels.size)
        val histogram = IntArray(256)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val y = (0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255)
            gray[i] = y
            histogram[y]++
        }

        // Ignore the darkest and brightest 1% of pixels when stretching contrast.
        val tail = pixels.size / 100
        var low = 0
        var count = 0
        while (low < 255 && count + histogram[low] <= tail) {
            count += histogram[low]
            low++
        }
        var high = 255
        count = 0
        while (high > 0 && count + histogram[high] <= tail) {
            count += histogram[high]
            high--
        }
        val range = (high - low).coerceAtLeast(1)

        for (i in gray.indices) {
            val v = ((gray[i] - low) * 255 / range).coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }

        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        output.setPixels(pixels, 0, w, 0, 0, w, h)
        if (working !== source) working.recycle()
        return output
    }

    private fun ensureModel(tessdata: File, code: String) {
        val target = File(tessdata, "$code.traineddata")
        if (target.exists() && target.length() > 1024) return

        val connection = (URL(MODEL_BASE_URL + "$code.traineddata").openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 60000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "SmartCapture-Android")
        }
        val temporary = File(tessdata, "$code.traineddata.part")
        try {
            connection.connect()
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("Could not download the $code OCR model (HTTP ${connection.responseCode}).")
            }
            connection.inputStream.use { input -> temporary.outputStream().use { output -> input.copyTo(output) } }
            if (!temporary.exists() || temporary.length() < 1024) {
                throw IllegalStateException("The downloaded $code OCR model is incomplete.")
            }
            if (target.exists()) target.delete()
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
        } finally {
            connection.disconnect()
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun loadBitmap(context: Context, imagePath: String): Bitmap? {
        val uri = when {
            imagePath.startsWith("content://") || imagePath.startsWith("file://") -> Uri.parse(imagePath)
            else -> Uri.fromFile(File(imagePath))
        }
        val bytes = if (uri.scheme == "content") {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } else {
            val file = if (uri.scheme == "file") File(uri.path ?: return null) else File(imagePath)
            file.inputStream().use { it.readBytes() }
        } ?: return null

        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val orientation = try {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }

        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }
}
