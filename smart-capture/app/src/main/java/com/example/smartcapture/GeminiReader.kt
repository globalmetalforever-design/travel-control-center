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
    val error: String?,
    val completedBy: String = ""
)

/**
 * Sends the photo itself to Gemini, which reads the local-language text and
 * translates it to English in one request. The API key is stored only on this phone.
 */
object GeminiReader {
    private const val PREFS = "smartcapture_prefs"
    private const val KEY_NAME = "gemini_api_key"
    // Tried in order. If one is busy, the next one is used.
    private val MODELS = listOf("gemini-3.6-flash", "gemini-3.8-flash", "gemini-3.5-flash")
    private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/"
    private const val CLAUDE_URL = "https://api.anthropic.com/v1/messages"
    private const val CLAUDE_MODEL = "claude-sonnet-5-5"
    private const val CLAUDE_KEY_NAME = "claude_api_key"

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

    fun getClaudeKey(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(CLAUDE_KEY_NAME, "")
            .orEmpty()

    fun saveClaudeKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(CLAUDE_KEY_NAME, key)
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
                val (reply, completedBy) = try {
                    callGemini(key, jpeg, languageName)
                } catch (e: AllBusyException) {
                    val claudeKey = getClaudeKey(appContext)
                    if (claudeKey.isBlank()) throw e
                    Pair(callClaude(claudeKey, jpeg, languageName), "Claude ($CLAUDE_MODEL)")
                }
                parseReply(reply).copy(completedBy = completedBy)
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

    /** Thrown when every Gemini model is busy. */
    private class AllBusyException(message: String) : Exception(message)

    /** Thrown when a model is busy, so the next model can be tried. */
    private class BusyException(message: String) : Exception(message)

    private fun callGemini(key: String, jpeg: ByteArray, languageName: String): Pair<String, String> {
        var lastError: String = "no model answered"
        for (model in MODELS) {
            for (attempt in 1..2) {
                try {
                    return Pair(callModel(key, model, jpeg, languageName), "Gemini ($model)")
                } catch (e: BusyException) {
                    lastError = e.message ?: "busy"
                    Thread.sleep(3000)
                }
            }
        }
        throw AllBusyException("All Gemini models are busy right now. ($lastError)")
    }

    private fun callModel(key: String, model: String, jpeg: ByteArray, languageName: String): String {
        val prompt = buildPrompt(languageName)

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

        val connection = (URL(BASE_URL + model + ":generateContent").openConnection() as HttpURLConnection).apply {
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
            if (code == 429 || code == 503) {
                throw BusyException("$model: ${extractError(text)}")
            }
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

    private fun buildPrompt(languageName: String): String =
        "This photo contains $languageName text, which may be on a poster, sign or notice. " +
            "1. Copy the $languageName text exactly as printed, line by line. " +
            "2. Translate the full meaning into clear, natural English. " +
            "Reply in exactly this format:\n" +
            "KANNADA:\n<the original text>\n" +
            "ENGLISH:\n<the English translation>"

    /** Backup reader: the same photo and instruction, sent to Claude. */
    private fun callClaude(key: String, jpeg: ByteArray, languageName: String): String {
        val imageBlock = JSONObject()
            .put("type", "image")
            .put(
                "source",
                JSONObject()
                    .put("type", "base64")
                    .put("media_type", "image/jpeg")
                    .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
            )
        val textBlock = JSONObject().put("type", "text").put("text", buildPrompt(languageName))
        val body = JSONObject()
            .put("model", CLAUDE_MODEL)
            .put("max_tokens", 1024)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", JSONArray().put(imageBlock).put(textBlock))
                )
            )

        val connection = (URL(CLAUDE_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 120000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-api-key", key)
            setRequestProperty("anthropic-version", "2023-06-01")
        }

        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("Claude error $code: ${extractError(text)}")
            }
            val content = JSONObject(text).getJSONArray("content")
            val reply = StringBuilder()
            for (i in 0 until content.length()) {
                val block = content.getJSONObject(i)
                if (block.optString("type") == "text") reply.append(block.getString("text"))
            }
            return reply.toString()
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
