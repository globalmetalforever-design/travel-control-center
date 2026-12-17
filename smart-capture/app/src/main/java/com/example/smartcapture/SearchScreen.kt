package com.example.smartcapture

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

private data class UniversalSearchMatch(val name: String, val uri: Uri)

@Composable
fun SearchScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<UniversalSearchMatch>>(emptyList()) }
    var status by remember { mutableStateOf("Search text in SmartCapture images.") }
    var searching by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(onClick = onBack) { Text("← Back") }
        Text("Universal Search", style = MaterialTheme.typography.headlineMedium)

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search text") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        Button(
            onClick = {
                if (query.trim().isEmpty()) {
                    status = "Enter a word or phrase."
                    return@Button
                }
                searching = true
                results = emptyList()
                status = "Searching SmartCapture images..."
                scope.launch {
                    val found = searchImages(context, query.trim())
                    results = found
                    status = if (found.isEmpty()) "No matching images found." else "${found.size} matching image(s) found."
                    searching = false
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !searching
        ) {
            Text(if (searching) "SEARCHING..." else "SEARCH")
        }

        Text(status)

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(results) { match ->
                Button(
                    onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(match.uri, "image/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        })
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(match.name)
                }
            }
        }

        Text(
            "Search covers images stored on the phone. OCR is used to read image text.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

private suspend fun searchImages(context: Context, query: String): List<UniversalSearchMatch> =
    withContext(Dispatchers.IO) {
        val matches = mutableListOf<UniversalSearchMatch>()
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME
        )

        context.contentResolver.query(
            collection,
            projection,
            "${MediaStore.Images.Media.MIME_TYPE} LIKE ?",
            arrayOf("image/%"),
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                val name = cursor.getString(nameColumn) ?: continue
                if (isFolderKeeper(name)) continue

                val uri = ContentUris.withAppendedId(collection, id)
                val text = readOcrText(context, uri)
                if (text.contains(query, ignoreCase = true)) {
                    matches.add(UniversalSearchMatch(name, uri))
                }
            }
        }
        matches
    }

private fun isFolderKeeper(name: String): Boolean {
    val value = name.trim().lowercase()
    return value == "_smartcapture_folderkeeper.jpg" || value.contains("folderkeeper")
}

private suspend fun readOcrText(context: Context, uri: Uri): String =
    suspendCancellableCoroutine { continuation ->
        OcrProcessor.readText(context, uri.toString()) { result ->
            if (continuation.isActive) continuation.resume(result)
        }
    }
