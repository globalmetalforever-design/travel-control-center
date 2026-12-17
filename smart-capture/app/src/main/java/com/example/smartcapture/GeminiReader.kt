package com.example.smartcapture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Result of reading and translating a photo. [error] is set when something failed. */
data class GeminiResult(
    val original: String,
    val english: String,
    val error: String?
)

/**
 * Sends the photo itself to Gemini, which reads the local-language text and
 * translates it to English in one request. The API key is stored only on this phone.
 */
object GeminiReader {
    private const val PREFS = "smartcapture_prefs"
    private const val KEY_NAME = "gemini_api_key"
    private const val MODEL = "gemini-3.6-flash"
    private const val ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent"

    private val mainHandler = Handler(Looper.getMainLooper())

    fun getKey(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_NAME, "")
            .orEmpty()

    fun saveKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NAME, key)
            .apply()
    }

    /** Runs in the background and returns the result on the main thread. */
    fun readAndTranslate(
        context: Context,
        imagePath: String,
        languageName: String,
        onResult: (GeminiResult) -> Unit
    ) {
        val appContext = context.applicationContext
        val key = getKey(appContext)
        Thread {
            val result = try {
                if (key.isBlank()) throw IllegalStateException("No Gemini key saved.")
                val jpeg = encodeImageForRequest(imagePath)
                    ?: throw IllegalStateException("The photo could not be opened.")
                val reply = callGemini(key, jpeg, languageName)
                parseReply(reply)
            } catch (e: Exception) {
                GeminiResult("", "", e.message ?: e.javaClass.simpleName)
            }
            mainHandler.post { onResult(result) }
        }.start()
    }

    /** Shrinks the photo so the request stays small, then encodes it as JPEG. */
    private fun encodeImageForRequest(path: String): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) {
            sample *= 2
        }
        val bitmap = BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null

        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun callGemini(key: String, jpeg: ByteArray, languageName: String): String {
        val prompt =
            "This photo contains $languageName text, which may be on a poster, sign or notice. " +
                "1. Copy the $languageName text exactly as printed, line by line. " +
                "2. Translate the full meaning into clear, natural English. " +
                "Reply in exactly this format:\n" +
                "KANNADA:\n<the original text>\n" +
                "ENGLISH:\n<the English translation>"

        val imagePart = JSONObject().put(
            "inline_data",
            JSONObject()
                .put("mime_type", "image/jpeg")
                .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
        )
        val textPart = JSONObject().put("text", prompt)
        val body = JSONObject().put(
            "contents",
            JSONArray().put(
                JSONObject().put("parts", JSONArray().put(imagePart).put(textPart))
            )
        )

        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 120000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", key)
        }

        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("Gemini error $code: ${extractError(text)}")
            }
            return JSONObject(text)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        } finally {
            connection.disconnect()
        }
    }

    private fun extractError(text: String): String =
        try {
            JSONObject(text).getJSONObject("error").getString("message")
        } catch (_: Exception) {
            text.take(200)
        }

    private fun parseReply(reply: String): GeminiResult {
        val kannadaIndex = reply.indexOf("KANNADA:")
        val englishIndex = reply.indexOf("ENGLISH:")
        return if (kannadaIndex >= 0 && englishIndex > kannadaIndex) {
            GeminiResult(
                original = reply.substring(kannadaIndex + "KANNADA:".length, englishIndex).trim(),
                english = reply.substring(englishIndex + "ENGLISH:".length).trim(),
                error = null
            )
        } else {
            GeminiResult("", reply.trim(), null)
        }
    }
}
