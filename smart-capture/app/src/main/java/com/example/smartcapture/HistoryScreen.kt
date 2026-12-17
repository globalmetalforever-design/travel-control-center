package com.example.smartcapture

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

data class HistoryItem(
    val id: Long,
    val name: String,
    val uri: Uri,
    val documentType: String
)

@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var historyItems by remember { mutableStateOf<List<HistoryItem>>(emptyList()) }
    var selectedFolder by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = selectedFolder != null) { selectedFolder = null }

    fun refreshHistory() {
        historyItems = loadHistoryItems(context)
    }

    LaunchedEffect(Unit) {
        refreshHistory()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshHistory()
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val folders = historyItems
        .groupBy { it.documentType }
        .toSortedMap()

    val visibleItems = if (selectedFolder == null) {
        emptyList()
    } else {
        historyItems.filter { it.documentType == selectedFolder }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Button(
                onClick = {
                    if (selectedFolder != null) {
                        selectedFolder = null
                    } else {
                        onBack()
                    }
                }
            ) {
                Text(if (selectedFolder != null) "← Folders" else "← Back")
            }

            Text(
                text = selectedFolder ?: "History",
                style = MaterialTheme.typography.headlineSmall
            )

            Button(onClick = { refreshHistory() }) {
                Text("Refresh")
            }
        }

        if (selectedFolder == null) {
            if (folders.isEmpty()) {
                Text(
                    text = "No captured images found.",
                    modifier = Modifier.padding(top = 24.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                ) {
                    items(folders.entries.toList()) { entry ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedFolder = entry.key
                                }
                                .padding(vertical = 18.dp)
                        ) {
                            Text(
                                text = "📁 ${entry.key}",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "${entry.value.size} file(s)",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        } else {
            if (visibleItems.isEmpty()) {
                Text(
                    text = "No files in this folder.",
                    modifier = Modifier.padding(top = 24.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                ) {
                    items(visibleItems) { item ->
                        Text(
                            text = item.name,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(item.uri, "image/*")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(intent)
                                }
                                .padding(vertical = 14.dp)
                        )
                    }
                }
            }
        }

        Text(
            text = if (selectedFolder == null) {
                "Note: Use the ← Back button to return to the previous screen."
            } else {
                "Note: Use the ← Folders button to return to the folder list."
            },
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 12.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

private fun loadHistoryItems(context: Context): List<HistoryItem> {
    val result = mutableListOf<HistoryItem>()
    val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
        MediaStore.Images.Media.RELATIVE_PATH,
        MediaStore.Images.Media.DATE_ADDED
    )

    // Phones store the folder path in slightly different forms (with or without
    // a trailing slash, or with a different top-level folder), so match on the name.
    val selection =
        "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND " +
                "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"

    val selectionArgs = arrayOf(
        "%SmartCapture%",
        "%-image.jpg"
    )

    val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

    context.contentResolver.query(
        collection,
        projection,
        selection,
        selectionArgs,
        sortOrder
    )?.use { cursor ->
        val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        val nameColumn =
            cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)

        while (cursor.moveToNext()) {
            val id = cursor.getLong(idColumn)
            val name = cursor.getString(nameColumn)

            if (name != "_SmartCapture_FolderKeeper.jpg") {
                val documentType = name
                    .substringBefore("-image.jpg")
                    .replace(Regex("^\\d+-"), "")
                    .replace("_", " ")
                    .replace("-", " / ")

                val uri = ContentUris.withAppendedId(collection, id)

                result.add(
                    HistoryItem(
                        id = id,
                        name = name,
                        uri = uri,
                        documentType = documentType
                    )
                )
            }
        }
    }

    return result
}
