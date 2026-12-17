package com.example.smartcapture

import android.app.Activity
import android.app.Activity.RESULT_CANCELED
import android.app.Activity.RESULT_OK
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import java.io.FileOutputStream

/**
 * Opens Google's document scanner. It detects the document boundary,
 * lets the user adjust the crop, and returns a corrected page image.
 */
@Composable
fun CameraScreen(
    onUseImage: (String) -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    var isLaunching by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Scan a document or a poster. The scanner will find its edges and crop the background.") }

    val scannerOptions = remember {
        GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(false)
            .setPageLimit(1)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
    }
    val scanner = remember { GmsDocumentScanning.getClient(scannerOptions) }

    val scannerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        isLaunching = false
        when (result.resultCode) {
            RESULT_OK -> {
                val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
                val pageUri = scanResult?.pages?.firstOrNull()?.imageUri
                if (pageUri == null) {
                    status = "No scanned page was returned. Please try again."
                } else {
                    try {
                        val savedFile = copyScannedPageToCache(context, pageUri)
                        onUseImage(savedFile.absolutePath)
                    } catch (e: Exception) {
                        status = "Could not prepare the scanned page: ${e.localizedMessage ?: "Unknown error"}"
                    }
                }
            }
            RESULT_CANCELED -> status = "Scan cancelled. You can start another scan when ready."
            else -> status = "The scanner could not complete. Please try again."
        }
    }

    fun startDocumentScan() {
        if (activity == null) {
            status = "Unable to open the document scanner from this screen."
            return
        }
        isLaunching = true
        status = "Opening document scanner..."
        scanner.getStartScanIntent(activity)
            .addOnSuccessListener { intentSender ->
                scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }
            .addOnFailureListener { error ->
                isLaunching = false
                status = "Scanner unavailable: ${error.localizedMessage ?: "Check Google Play services and try again."}"
                Toast.makeText(context, status, Toast.LENGTH_LONG).show()
            }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Document Capture", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Keep the full page visible. The scanner will detect its four edges, remove the surrounding area, and straighten the page before OCR.",
            modifier = Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.bodyLarge
        )
        if (isLaunching) {
            CircularProgressIndicator(modifier = Modifier.padding(top = 28.dp))
        } else {
            Button(
                onClick = { startDocumentScan() },
                modifier = Modifier.padding(top = 28.dp)
            ) {
                Text("START DOCUMENT SCAN")
            }
        }
        Text(
            status,
            modifier = Modifier.padding(top = 20.dp),
            style = MaterialTheme.typography.bodyMedium
        )
        if (!isLaunching && status.startsWith("Scan cancelled")) {
            OutlinedButton(
                onClick = { startDocumentScan() },
                modifier = Modifier.padding(top = 12.dp)
            ) {
                Text("TRY AGAIN")
            }
        }
    }
}

private fun copyScannedPageToCache(context: Context, sourceUri: android.net.Uri): File {
    val outputFile = File(context.cacheDir, "SmartCapture_Scanned_${System.currentTimeMillis()}.jpg")
    val input = context.contentResolver.openInputStream(sourceUri)
        ?: throw IllegalStateException("The scanned image could not be opened")
    input.use { inputStream ->
        FileOutputStream(outputFile).use { outputStream ->
            inputStream.copyTo(outputStream)
        }
    }
    if (!outputFile.exists() || outputFile.length() == 0L) {
        throw IllegalStateException("The scanned image is empty")
    }
    return outputFile
}
