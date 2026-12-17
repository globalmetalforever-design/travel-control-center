package com.example.smartcapture

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import java.io.File

object SmartStorage {

    private const val SMART_CAPTURE_PATH = "Pictures/SmartCapture/"
    private const val FOLDER_KEEPER_NAME = "_SmartCapture_FolderKeeper.jpg"

    // Reason for the most recent failed save, shown to the user.
    var lastError: String = ""

    // Safe startup method.
    // FolderKeeper is created only when the first image is saved.
    // This avoids using MediaStore.Files with an unsupported Pictures path.
    fun initializeFolders(context: Context) {
        // Intentionally empty.
        // MediaStore creates Pictures/SmartCapture automatically during image save.
    }

    fun saveImage(
        context: Context,
        imagePath: String,
        documentType: String
    ): Boolean {
        lastError = ""
        val sourceFile = File(imagePath)

        if (!sourceFile.exists()) {
            lastError = "the captured photo is missing"
            return false
        }

        return try {
            if (!hasRealSmartCaptureImage(context)) {
                saveImageToSmartCapture(
                    context,
                    sourceFile,
                    FOLDER_KEEPER_NAME
                )
            }

            val safeType = documentType
                .replace("/", "-")
                .replace(" ", "_")

            val number = getNextNumber(context, safeType)

            val fileName = String.format(
                "%03d-%s-image.jpg",
                number,
                safeType
            )

            val saved = saveImageToSmartCapture(
                context,
                sourceFile,
                fileName
            )

            if (saved) sourceFile.delete()

            saved
        } catch (exception: Exception) {
            lastError = exception.toString()
            false
        }
    }

    private fun saveImageToSmartCapture(
        context: Context,
        sourceFile: File,
        fileName: String
    ): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, SMART_CAPTURE_PATH)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val uri = context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values
        ) ?: run {
            lastError = "the phone would not create the file"
            return false
        }

        return try {
            context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                sourceFile.inputStream().use { inputStream ->
                    inputStream.copyTo(outputStream)
                }
            } ?: throw Exception("Unable to open output stream")

            val completed = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }

            context.contentResolver.update(uri, completed, null, null)
            true
        } catch (exception: Exception) {
            context.contentResolver.delete(uri, null, null)
            lastError = exception.toString()
            false
        }
    }

    private fun hasRealSmartCaptureImage(context: Context): Boolean {
        val projection = arrayOf(MediaStore.Images.Media.DISPLAY_NAME)

        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} = ? AND " +
                "${MediaStore.Images.Media.DISPLAY_NAME} != ?"

        val selectionArgs = arrayOf(
            SMART_CAPTURE_PATH,
            FOLDER_KEEPER_NAME
        )

        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            return cursor.moveToFirst()
        }

        return false
    }

    private fun getNextNumber(
        context: Context,
        documentType: String
    ): Int {
        var highestNumber = 0

        val projection = arrayOf(MediaStore.Images.Media.DISPLAY_NAME)
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} = ?"
        val selectionArgs = arrayOf(SMART_CAPTURE_PATH)

        val pattern = Regex(
            """^(\d+)-${Regex.escape(documentType)}-image\.jpg$""",
            RegexOption.IGNORE_CASE
        )

        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(
                MediaStore.Images.Media.DISPLAY_NAME
            )

            while (cursor.moveToNext()) {
                if (nameIndex >= 0) {
                    val name = cursor.getString(nameIndex) ?: continue
                    val number = pattern.matchEntire(name)
                        ?.groupValues
                        ?.getOrNull(1)
                        ?.toIntOrNull()

                    if (number != null && number > highestNumber) {
                        highestNumber = number
                    }
                }
            }
        }

        return highestNumber + 1
    }
}
