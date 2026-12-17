package com.example.smartcapture

import android.Manifest
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.io.File

private enum class CaptureMode {
    DOCUMENT_TYPE,
    TRANSLATE
}

private enum class TranslationDirection {
    ENGLISH_TO_OTHER,
    OTHER_TO_ENGLISH
}

private data class LanguageOption(
    val label: String,
    val mlKitCode: String
)

private fun isGarbledToken(token: String): Boolean {
    val cleaned = token.trim { !it.isLetterOrDigit() }
    if (cleaned.length < 5) return false

    val hasWeirdDiacritic = cleaned.any { ch ->
        ch.code in 0x00C0..0x024F && ch !in setOf(
            'é', 'è', 'ê', 'ë', 'á', 'à', 'â', 'ä', 'í', 'ì', 'î', 'ï',
            'ó', 'ò', 'ô', 'ö', 'ú', 'ù', 'û', 'ü', 'ñ', 'ç',
            'É', 'È', 'Ê', 'Ë', 'Á', 'À', 'Â', 'Ä', 'Í', 'Ì', 'Î', 'Ï',
            'Ó', 'Ò', 'Ô', 'Ö', 'Ú', 'Ù', 'Û', 'Ü', 'Ñ', 'Ç'
        )
    }
    if (hasWeirdDiacritic) return true

    // Flag long camel/random-cased mashups like "WatchtVGtcmwtgbLDO" or "56tlldriiBlus"
    var midWordUpperCount = 0
    for (i in 1 until cleaned.length) {
        if (cleaned[i].isUpperCase()) {
            midWordUpperCount++
        }
    }
    if (midWordUpperCount >= 2 && cleaned.length >= 8) return true

    val digitCount = cleaned.count { it.isDigit() }
    val letterCount = cleaned.count { it.isLetter() }
    if (digitCount >= 2 && letterCount >= 4) return true

    return false
}

private fun cleanOcrTextForTranslation(rawText: String): String {
    val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return ""

    val keptLines = lines.mapNotNull { line ->
        val tokens = line.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return@mapNotNull null

        val cleanTokens = tokens.filterNot { isGarbledToken(it) }
        if (cleanTokens.isEmpty()) return@mapNotNull null

        val joined = cleanTokens.joinToString(" ").trim()
        val letterCount = joined.count { it.isLetter() }
        if (letterCount < 2) return@mapNotNull null

        joined
    }

    return keptLines.joinToString("\n").trim()
}

class MainActivity : ComponentActivity() {

    private var showCamera by mutableStateOf(false)
    private var showHistory by mutableStateOf(false)
    private var showOcrTest by mutableStateOf(false)
    private var showSearch by mutableStateOf(false)
    private var hasMediaPermission by mutableStateOf(false)
    private var pendingCapturePath by mutableStateOf<String?>(null)
    private var capturedImagePath by mutableStateOf<String?>(null)
    private var captureMode by mutableStateOf(CaptureMode.DOCUMENT_TYPE)

    private val mediaPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            hasMediaPermission = granted

            if (granted) {
                showSearch = true
            } else {
                Toast.makeText(
                    this,
                    "Image permission is required for Universal Search",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        hasMediaPermission =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.READ_MEDIA_IMAGES
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            }

        enableEdgeToEdge()

        setContent {
            BackHandler(
                enabled = showCamera || showHistory || showOcrTest || showSearch ||
                    pendingCapturePath != null || capturedImagePath != null
            ) {
                showCamera = false
                showHistory = false
                showOcrTest = false
                showSearch = false
                pendingCapturePath = null
                capturedImagePath = null
            }
            MaterialTheme {
                when {
                    capturedImagePath != null -> {
                        when (captureMode) {
                            CaptureMode.DOCUMENT_TYPE -> {
                                DocumentTypeScreen(
                                    imagePath = capturedImagePath!!,
                                    onRetake = {
                                        capturedImagePath = null
                                        showCamera = true
                                    }
                                )
                            }

                            CaptureMode.TRANSLATE -> {
                                TranslateCaptureScreen(
                                    imagePath = capturedImagePath!!,
                                    onRetake = {
                                        capturedImagePath = null
                                        showCamera = true
                                    },
                                    onDiscard = {
                                        File(capturedImagePath!!).delete()
                                        capturedImagePath = null
                                    },
                                    onDone = {
                                        capturedImagePath = null
                                    }
                                )
                            }
                        }
                    }

                    pendingCapturePath != null -> {
                        CaptureReviewScreen(
                            imagePath = pendingCapturePath!!,
                            onRetake = {
                                File(pendingCapturePath!!).delete()
                                pendingCapturePath = null
                                showCamera = true
                            },
                            onContinue = {
                                capturedImagePath = pendingCapturePath
                                pendingCapturePath = null
                            },
                            onDiscard = {
                                File(pendingCapturePath!!).delete()
                                pendingCapturePath = null
                            }
                        )
                    }

                    showCamera -> {
                        CameraScreen(
                            onUseImage = { path ->
                                pendingCapturePath = path
                                showCamera = false
                            }
                        )
                    }

                    showSearch -> {
                        SearchScreen(
                            onBack = {
                                showSearch = false
                            }
                        )
                    }

                    showOcrTest -> {
                        OcrTestScreen(
                            onBack = {
                                showOcrTest = false
                            }
                        )
                    }

                    showHistory -> {
                        HistoryScreen(
                            onBack = {
                                showHistory = false
                            }
                        )
                    }

                    else -> {
                        HomeScreen(
                            onScanClick = {
                                captureMode = CaptureMode.DOCUMENT_TYPE
                                showCamera = true
                            },
                            onTranslateClick = {
                                captureMode = CaptureMode.TRANSLATE
                                showCamera = true
                            },
                            onHistoryClick = {
                                showHistory = true
                            },
                            onOcrTestClick = {
                                showOcrTest = true
                            },
                            onSearchClick = {
                                if (hasMediaPermission) {
                                    showSearch = true
                                } else {
                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                        mediaPermissionLauncher.launch(
                                            Manifest.permission.READ_MEDIA_IMAGES
                                        )
                                    } else {
                                        mediaPermissionLauncher.launch(
                                            Manifest.permission.READ_EXTERNAL_STORAGE
                                        )
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun HomeScreen(
    onScanClick: () -> Unit,
    onTranslateClick: () -> Unit,
    onHistoryClick: () -> Unit,
    onOcrTestClick: () -> Unit,
    onSearchClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Smart Capture",
            style = MaterialTheme.typography.headlineMedium
        )

        Text(
            text = "Capture information from the real world",
            modifier = Modifier.padding(top = 12.dp)
        )

        Button(
            onClick = onScanClick,
            modifier = Modifier.padding(top = 32.dp)
        ) {
            Text("CAPTURE")
        }

        Button(
            onClick = onTranslateClick,
            modifier = Modifier.padding(top = 16.dp)
        ) {
            Text("TRANSLATE")
        }

        Button(
            onClick = onHistoryClick,
            modifier = Modifier.padding(top = 16.dp)
        ) {
            Text("HISTORY")
        }

        Button(
            onClick = onOcrTestClick,
            modifier = Modifier.padding(top = 16.dp)
        ) {
            Text("OCR TEST")
        }

        Button(
            onClick = onSearchClick,
            modifier = Modifier.padding(top = 16.dp)
        ) {
            Text("UNIVERSAL SEARCH")
        }
    }
}

@Composable
private fun TranslateCaptureScreen(
    imagePath: String,
    onRetake: () -> Unit,
    onDiscard: () -> Unit,
    onDone: () -> Unit
) {
    val context = LocalContext.current
    val languageOptions = remember {
        listOf(
            LanguageOption("Kannada", TranslateLanguage.KANNADA),
            LanguageOption("Tamil", TranslateLanguage.TAMIL),
            LanguageOption("Hindi", TranslateLanguage.HINDI),
            LanguageOption("Telugu", TranslateLanguage.TELUGU)
        )
    }

    var selectedLanguage by remember { mutableStateOf(languageOptions.first()) }
    var dropdownExpanded by remember { mutableStateOf(false) }
    var cleanedText by remember { mutableStateOf("") }
    var translatedText by remember { mutableStateOf("") }
    var isProcessing by remember { mutableStateOf(false) }
    var hasRun by remember { mutableStateOf(false) }
    var isReadyForDecision by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var activeTranslator by remember { mutableStateOf<Translator?>(null) }
    var apiKey by remember { mutableStateOf(GeminiReader.getKey(context)) }
    var keyInput by remember { mutableStateOf("") }
    var completedBy by remember { mutableStateOf("") }
    var claudeKey by remember { mutableStateOf(GeminiReader.getClaudeKey(context)) }
    var claudeInput by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose { activeTranslator?.close() }
    }

    fun runTranslation(textToTranslate: String, lang: LanguageOption) {
        activeTranslator?.close()
        activeTranslator = null
        if (textToTranslate.isBlank()) {
            translatedText = "No readable text found."
            isProcessing = false
            isReadyForDecision = true
            return
        }
        translatedText = "Translating to English..."
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(lang.mlKitCode)
            .setTargetLanguage(TranslateLanguage.ENGLISH)
            .build()
        val translator = Translation.getClient(options)
        activeTranslator = translator
        translator.downloadModelIfNeeded()
            .addOnSuccessListener {
                translator.translate(textToTranslate)
                    .addOnSuccessListener { result ->
                        translatedText = result
                        isProcessing = false
                        isReadyForDecision = true
                    }
                    .addOnFailureListener { e ->
                        translatedText = "Translation failed: ${e.message}"
                        isProcessing = false
                        isReadyForDecision = true
                    }
            }
            .addOnFailureListener { e ->
                translatedText = "Translation model download failed: ${e.message}"
                isProcessing = false
                isReadyForDecision = true
            }
    }

    fun startOcrAndTranslation() {
        if (isProcessing) return
        if (apiKey.isBlank()) {
            translatedText = "Save your Gemini API key first."
            return
        }
        isProcessing = true
        hasRun = true
        isReadyForDecision = false
        cleanedText = ""
        translatedText = "Reading and translating..."
        completedBy = ""
        GeminiReader.readAndTranslate(context, imagePath, selectedLanguage.label) { result ->
            cleanedText = result.original
            completedBy = result.completedBy
            translatedText = result.error?.let { "Could not read the photo: $it" } ?: result.english
            isProcessing = false
            isReadyForDecision = true
        }
    }

    val directionLabel = "${selectedLanguage.label} → English"
    val storageLabel = "Translation-${selectedLanguage.label}-to-EN"

    if (saved) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Saved", style = MaterialTheme.typography.headlineMedium)
            Text("Stored as $storageLabel", modifier = Modifier.padding(top = 12.dp))
            Button(onClick = { saved = false; onRetake() }, modifier = Modifier.padding(top = 24.dp)) {
                Text("SCAN ANOTHER")
            }
            OutlinedButton(onClick = { saved = false; onDone() }, modifier = Modifier.padding(top = 12.dp)) {
                Text("DONE")
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
    ) {
        Text("Select Language", style = MaterialTheme.typography.headlineSmall)
        Spacer(modifier = Modifier.height(16.dp))
        OutlinedButton(
            onClick = { dropdownExpanded = true },
            modifier = Modifier.fillMaxWidth(),
            enabled = !isProcessing
        ) { Text(selectedLanguage.label) }
        DropdownMenu(expanded = dropdownExpanded, onDismissRequest = { dropdownExpanded = false }) {
            languageOptions.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    onClick = {
                        selectedLanguage = option
                        dropdownExpanded = false
                        hasRun = false
                        isReadyForDecision = false
                        cleanedText = ""
                        translatedText = ""
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text("Translation: $directionLabel", style = MaterialTheme.typography.titleMedium)
        if (apiKey.isBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = keyInput,
                onValueChange = { keyInput = it },
                label = { Text("Gemini API key") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Button(
                onClick = {
                    GeminiReader.saveKey(context, keyInput.trim())
                    apiKey = GeminiReader.getKey(context)
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                enabled = keyInput.isNotBlank()
            ) { Text("SAVE KEY") }
        }
        if (claudeKey.isBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = claudeInput,
                onValueChange = { claudeInput = it },
                label = { Text("Claude API key (backup)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Button(
                onClick = {
                    GeminiReader.saveClaudeKey(context, claudeInput.trim())
                    claudeKey = GeminiReader.getClaudeKey(context)
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                enabled = claudeInput.isNotBlank()
            ) { Text("SAVE CLAUDE KEY") }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = { startOcrAndTranslation() },
            modifier = Modifier.fillMaxWidth(),
            enabled = !isProcessing
        ) { Text(if (isProcessing) "PROCESSING..." else "OCR & TRANSLATE") }

        if (hasRun) {
            Spacer(modifier = Modifier.height(24.dp))
            Text("Extracted text", style = MaterialTheme.typography.titleMedium)
            Text(if (cleanedText.isBlank()) "Waiting for OCR..." else cleanedText)
            Spacer(modifier = Modifier.height(16.dp))
            Text("English translation", style = MaterialTheme.typography.titleMedium)
            Text(translatedText)
            if (completedBy.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "✓ Completed by $completedBy",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        if (isReadyForDecision) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Button(
                    onClick = {
                        val success = SmartStorage.saveImage(context, imagePath, storageLabel)
                        if (success) saved = true else Toast.makeText(context, "Could not save image: ${SmartStorage.lastError}", Toast.LENGTH_LONG).show()
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("SAVE") }
                OutlinedButton(onClick = onDiscard, modifier = Modifier.weight(1f)) { Text("DISCARD") }
            }
        }
    }
}

@Composable
fun DocumentTypeScreen(
    imagePath: String,
    onRetake: () -> Unit
) {
    val context = LocalContext.current

    var documentType by remember {
        mutableStateOf("Reading...")
    }

    var isCertain by remember {
        mutableStateOf(false)
    }

    var showChoices by remember {
        mutableStateOf(false)
    }

    var saved by remember {
        mutableStateOf(false)
    }

    LaunchedEffect(imagePath) {
        OcrProcessor.readText(
            context = context,
            imagePath = imagePath
        ) { result ->
            if (
                result.startsWith("OCR failed") ||
                result.startsWith("Unable to read") ||
                result == "No text detected."
            ) {
                documentType = "Not sure"
                isCertain = false
            } else {
                val classification =
                    CaptureClassifier.classify(result)

                documentType = classification.type
                isCertain = classification.isCertain
            }
        }
    }

    if (saved) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Saved",
                style = MaterialTheme.typography.headlineMedium
            )

            Text(
                text = "Stored as $documentType",
                modifier = Modifier.padding(top = 12.dp)
            )

            Button(
                onClick = {
                    saved = false
                    onRetake()
                },
                modifier = Modifier.padding(top = 24.dp)
            ) {
                Text("SCAN ANOTHER")
            }
        }

        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        Text(
            text = "Document Type",
            style = MaterialTheme.typography.headlineSmall
        )

        Spacer(
            modifier = Modifier.height(32.dp)
        )

        Text(
            text = documentType,
            style = MaterialTheme.typography.headlineMedium
        )

        if (documentType == "Reading...") {
            Text(
                text = "Please wait...",
                modifier = Modifier.padding(top = 12.dp)
            )
        } else if (isCertain && !showChoices) {
            Text(
                text = "Is this correct?",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 24.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Button(
                    onClick = {
                        val success =
                            SmartStorage.saveImage(
                                context = context,
                                imagePath = imagePath,
                                documentType = documentType
                            )

                        if (success) {
                            saved = true
                        } else {
                            Toast.makeText(
                                context,
                                "Could not save image: ${SmartStorage.lastError}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("YES")
                }

                Button(
                    onClick = {
                        showChoices = true
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("NO")
                }
            }
        } else {
            Text(
                text = "What type is this?",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 24.dp)
            )

            Spacer(
                modifier = Modifier.height(16.dp)
            )

            DocumentTypeChoices(
                onSelected = { selectedType ->
                    val success =
                        SmartStorage.saveImage(
                            context = context,
                            imagePath = imagePath,
                            documentType = selectedType
                        )

                    if (success) {
                        documentType = selectedType
                        saved = true
                    } else {
                        Toast.makeText(
                            context,
                            "Could not save image: ${SmartStorage.lastError}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            )
        }

        if (!saved) {
            Button(
                onClick = onRetake,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp)
            ) {
                Text("RETAKE")
            }
        }
    }
}

@Composable
fun DocumentTypeChoices(
    onSelected: (String) -> Unit
) {
    val choices = listOf(
        "Receipt",
        "Invoice",
        "Flyer / Advertisement",
        "Notice",
        "Business Card",
        "Document",
        "Photo",
        "Other"
    )

    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        columns =
            androidx.compose.foundation.lazy.grid.GridCells.Fixed(2),
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(choices.size) { index ->
            val choice = choices[index]

            Button(
                onClick = {
                    onSelected(choice)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(choice)
            }
        }
    }
}