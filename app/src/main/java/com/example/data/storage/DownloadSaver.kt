package com.example.data.storage

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

data class SavedPairPaths(
    val dffPath: String,
    val txdPath: String
)

object DownloadSaver {
    private const val SUBFOLDER = "DFFMaker"

    fun extractAndSaveZipBundle(
        context: Context,
        zipBytes: ByteArray,
        fallbackModelName: String
    ): SavedPairPaths {
        var dffName = "$fallbackModelName.dff"
        var txdName = "$fallbackModelName.txd"
        var dffBytes: ByteArray? = null
        var txdBytes: ByteArray? = null

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name.substringAfterLast('/')
                when {
                    name.endsWith(".dff", ignoreCase = true) -> {
                        dffName = name
                        dffBytes = zis.readBytes()
                    }
                    name.endsWith(".txd", ignoreCase = true) -> {
                        txdName = name
                        txdBytes = zis.readBytes()
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val dffPayload = dffBytes ?: error("Downloaded ZIP archive does not contain a .dff file.")
        val txdPayload = txdBytes ?: error("Downloaded ZIP archive does not contain a .txd file.")

        val savedDffPath = saveSingleFile(context, dffName, dffPayload)
        val savedTxdPath = saveSingleFile(context, txdName, txdPayload)

        return SavedPairPaths(dffPath = savedDffPath, txdPath = savedTxdPath)
    }

    fun saveRawDffAndTxdPair(
        context: Context,
        modelName: String,
        dffBytes: ByteArray,
        txdBytes: ByteArray
    ): SavedPairPaths {
        val savedDffPath = saveSingleFile(context, "$modelName.dff", dffBytes)
        val savedTxdPath = saveSingleFile(context, "$modelName.txd", txdBytes)
        return SavedPairPaths(dffPath = savedDffPath, txdPath = savedTxdPath)
    }

    fun prepareShareUris(
        context: Context,
        modelName: String,
        dffBytes: ByteArray,
        txdBytes: ByteArray
    ): ArrayList<android.net.Uri> {
        val exportsDir = File(context.filesDir, "exports").apply { mkdirs() }
        val dffFile = File(exportsDir, "$modelName.dff").apply { writeBytes(dffBytes) }
        val txdFile = File(exportsDir, "$modelName.txd").apply { writeBytes(txdBytes) }
        val authority = "${context.packageName}.fileprovider"
        return arrayListOf(
            androidx.core.content.FileProvider.getUriForFile(context, authority, dffFile),
            androidx.core.content.FileProvider.getUriForFile(context, authority, txdFile)
        )
    }

    private fun saveSingleFile(context: Context, filename: String, bytes: ByteArray): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to create MediaStore entry for $filename in /Download/$SUBFOLDER/")

            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: error("Unable to open output stream for $filename")

            val finalizeValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(uri, finalizeValues, null, null)

            val actualName = resolver.query(
                uri,
                arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: filename

            "/Download/$SUBFOLDER/$actualName"
        } else {
            runCatching {
                @Suppress("DEPRECATION")
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val targetDir = File(downloadsDir, SUBFOLDER)
                if (!targetDir.exists()) targetDir.mkdirs()
                val outFile = File(targetDir, filename)
                outFile.writeBytes(bytes)
                "/Download/$SUBFOLDER/$filename"
            }.getOrElse {
                val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), SUBFOLDER).apply {
                    mkdirs()
                }
                val file = File(fallbackDir, filename)
                file.writeBytes(bytes)
                file.absolutePath
            }
        }
    }
}
