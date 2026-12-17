package com.example.smartcapture

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun OcrTestScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current

    var extractedText by remember {
        mutableStateOf("Select an image to test OCR.")
    }

    var isReading by remember {
        mutableStateOf(false)
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            extractedText = "Reading image..."
            isReading = true

            OcrProcessor.readText(
                context = context,
                imagePath = uri.toString()
            ) { result ->
                extractedText = result
                isReading = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Button(onClick = onBack) {
            Text("← Back")
        }

        Text(
            text = "OCR Test",
            style = MaterialTheme.typography.headlineMedium
        )

        Text(
            text = "Select an image and check the text detected by OCR."
        )

        Button(
            onClick = {
                imagePicker.launch("image/*")
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("SELECT IMAGE")
        }

        if (isReading) {
            Text("Please wait...")
        }

        Text(
            text = extractedText,
            style = MaterialTheme.typography.bodyLarge
        )

        Text(
            text = "Note: Use the ← Back button to return to the Home screen.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}
