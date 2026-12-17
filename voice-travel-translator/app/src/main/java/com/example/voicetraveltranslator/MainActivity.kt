package com.example.voicetraveltranslator

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.voicetraveltranslator.ui.theme.VoiceTravelTranslatorTheme
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.Locale

/**
 * A language the user speaks. Speech is recognised in this language,
 * then translated from it into English.
 */
private data class SourceLanguage(
    val label: String,
    val mlKitCode: String,
    val speechTag: String
)

private val sourceLanguages = listOf(
    SourceLanguage("Kannada", TranslateLanguage.KANNADA, "kn-IN"),
    SourceLanguage("Tamil", TranslateLanguage.TAMIL, "ta-IN")
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            VoiceTravelTranslatorTheme {
                VoiceTranslatorScreen()
            }
        }
    }
}

@Composable
fun VoiceTranslatorScreen() {
    val context = LocalContext.current

    var selectedLanguage by remember { mutableStateOf(sourceLanguages.first()) }
    val currentLanguage by rememberUpdatedState(selectedLanguage)
    var dropdownExpanded by remember { mutableStateOf(false) }

    var transcript by remember { mutableStateOf("") }
    var translation by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var translating by remember { mutableStateOf(false) }

    var ttsReady by remember { mutableStateOf(false) }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    // Translates the spoken text (in the source language) into English on-device.
    fun translateToEnglish(spoken: String, language: SourceLanguage) {
        translating = true
        translation = ""
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(language.mlKitCode)
            .setTargetLanguage(TranslateLanguage.ENGLISH)
            .build()
        val translator = Translation.getClient(options)
        translator.downloadModelIfNeeded()
            .addOnSuccessListener {
                translator.translate(spoken)
                    .addOnSuccessListener { result ->
                        translator.close()
                        translation = result
                        translating = false
                    }
                    .addOnFailureListener { e ->
                        translator.close()
                        translation = "Translation failed: ${e.message}"
                        translating = false
                    }
            }
            .addOnFailureListener { e ->
                translator.close()
                translation = "Language pack download failed. Connect to the internet once and try again. (${e.message})"
                translating = false
            }
    }

    val recognizer = remember {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context)
        } else {
            null
        }
    }

    fun buildSpeechIntent(language: SourceLanguage): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.speechTag)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak in ${language.label}")
        }

    fun startListening() {
        if (recognizer == null) {
            transcript = "Speech recognition is not available on this phone."
            return
        }
        transcript = ""
        translation = ""
        recognizer.startListening(buildSpeechIntent(selectedLanguage))
    }

    DisposableEffect(recognizer) {
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                listening = true
            }

            override fun onResults(results: Bundle?) {
                listening = false
                val spoken = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()

                if (spoken.isNullOrBlank()) {
                    transcript = "No speech recognised. Please try again."
                    translation = ""
                } else {
                    transcript = spoken
                    translateToEnglish(spoken, currentLanguage)
                }
            }

            override fun onError(error: Int) {
                listening = false
                transcript = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        "Speech not recognised. Please try again."
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "Speech recognition needs an internet connection."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        "Microphone permission is missing."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                        "Speech recognizer is busy. Wait a moment and try again."
                    else -> "Speech recognition failed for ${currentLanguage.label} (code $error). Please try again."
                }
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        onDispose {
            recognizer?.destroy()
        }
    }

    DisposableEffect(Unit) {
        val engine = TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
        }
        tts = engine
        onDispose {
            engine.stop()
            engine.shutdown()
            tts = null
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        if (granted) {
            startListening()
        } else {
            transcript = "Microphone permission is required."
        }
    }

    fun speakTranslation() {
        val engine = tts
        if (translation.isBlank() || engine == null || !ttsReady) return

        val result = engine.setLanguage(Locale.US)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            Toast.makeText(
                context,
                "English voice is not available on this phone.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        engine.speak(translation, TextToSpeech.QUEUE_FLUSH, null, "translation")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 1. Source language dropdown (the language being spoken)
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { dropdownExpanded = true },
                modifier = Modifier.fillMaxWidth(),
                enabled = !listening && !translating
            ) {
                Text(selectedLanguage.label)
            }
            DropdownMenu(
                expanded = dropdownExpanded,
                onDismissRequest = { dropdownExpanded = false }
            ) {
                sourceLanguages.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        onClick = {
                            dropdownExpanded = false
                            if (option != selectedLanguage) {
                                selectedLanguage = option
                                transcript = ""
                                translation = ""
                            }
                        }
                    )
                }
            }
        }

        // 2. Record button
        Button(
            onClick = {
                if (!hasPermission) {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    startListening()
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !listening && !translating
        ) {
            Text(if (listening) "Listening…" else "🎙 Speak ${selectedLanguage.label}")
        }

        // 3. Transcript box (spoken text in the source language)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                .padding(16.dp)
        ) {
            Text(transcript, style = MaterialTheme.typography.bodyLarge)
        }

        // 4. Translation box (English)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                .padding(16.dp)
        ) {
            Text(
                if (translating) "Translating…" else translation,
                style = MaterialTheme.typography.bodyLarge
            )
        }

        // 5. Play translation button (reads the English aloud)
        OutlinedButton(
            onClick = { speakTranslation() },
            modifier = Modifier.fillMaxWidth(),
            enabled = translation.isNotBlank() && !translating && ttsReady
        ) {
            Text("🔊 Play English")
        }
    }
}
