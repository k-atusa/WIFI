package com.d3vle0.wifi.util

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class DocumentMetadata(
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long
)

@Singleton
class FileStorageHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val receivedDir: File
        get() = File(context.filesDir, "received_files").apply { mkdirs() }

    private val stagingDir: File
        get() = File(context.filesDir, "shared_staging").apply { mkdirs() }

    private val relayDir: File
        get() = File(context.cacheDir, "relay_files").apply { mkdirs() }

    fun inspectDocumentUri(uri: Uri): Result<DocumentMetadata> = runCatching {
        val resolver = context.contentResolver
        var displayName = "shared_file"
        var sizeBytes = -1L

        resolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    displayName = cursor.getString(nameIdx)
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    sizeBytes = cursor.getLong(sizeIdx)
                }
            }
        }

        if (sizeBytes < 0L) {
            resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length >= 0L) {
                    sizeBytes = afd.length
                }
            }
        }

        val sanitizedName = sanitizeFileName(displayName)
        val detectedMime = resolver.getType(uri)
            ?: guessMimeTypeFromName(sanitizedName)
            ?: "application/octet-stream"

        DocumentMetadata(
            displayName = sanitizedName,
            mimeType = detectedMime,
            sizeBytes = sizeBytes.coerceAtLeast(0L)
        )
    }

    fun hasEnoughStorage(requiredBytes: Long): Boolean {
        return runCatching {
            val statFs = StatFs(context.filesDir.absolutePath)
            val safetyReserveBytes = 10L * 1024L * 1024L // 10 MB reserve
            statFs.availableBytes >= (requiredBytes.coerceAtLeast(0L) + safetyReserveBytes)
        }.getOrDefault(true)
    }

    suspend fun stageOutgoingFile(
        transferId: String,
        sourceUri: Uri,
        fileName: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = sanitizeFileName(fileName)
            val target = File(stagingDir, "${transferId}_$safeName")
            val input = context.contentResolver.openInputStream(sourceUri)
                ?: throw IOException("Unable to open selected file stream.")
            input.use { inStream ->
                FileOutputStream(target).use { outStream ->
                    inStream.copyTo(outStream, bufferSize = 64 * 1024)
                    outStream.fd.sync()
                }
            }
            if (!target.exists() || target.length() == 0L && inspectDocumentUri(sourceUri).getOrNull()?.sizeBytes ?: 0L > 0L) {
                throw IOException("Failed to stage file for nearby transfer.")
            }
            target
        }
    }

    suspend fun persistReceivedPayload(
        pfd: ParcelFileDescriptor?,
        fallbackJavaFile: File?,
        desiredFileName: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val destFile = resolveUniqueFile(receivedDir, desiredFileName)
            copyPayloadStreamToFile(pfd, fallbackJavaFile, destFile)
            destFile
        }
    }

    suspend fun persistRelayPayload(
        transferId: String,
        pfd: ParcelFileDescriptor?,
        fallbackJavaFile: File?,
        desiredFileName: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = sanitizeFileName(desiredFileName)
            val destFile = File(relayDir, "${transferId}_$safeName")
            copyPayloadStreamToFile(pfd, fallbackJavaFile, destFile)
            destFile
        }
    }

    suspend fun exportReceivedFileToUri(localPath: String, destinationUri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val source = File(localPath)
                if (!source.exists()) throw IOException("Local file no longer exists.")
                val output = context.contentResolver.openOutputStream(destinationUri)
                    ?: throw IOException("Unable to open destination output stream.")
                FileInputStream(source).use { inStream ->
                    output.use { outStream ->
                        inStream.copyTo(outStream, bufferSize = 64 * 1024)
                    }
                }
                Unit
            }
        }

    fun getShareableUri(file: File): Uri {
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    }

    private fun copyPayloadStreamToFile(
        pfd: ParcelFileDescriptor?,
        fallbackJavaFile: File?,
        destFile: File
    ) {
        when {
            pfd != null -> {
                ParcelFileDescriptor.AutoCloseInputStream(pfd).use { inStream ->
                    FileOutputStream(destFile).use { outStream ->
                        inStream.copyTo(outStream, bufferSize = 64 * 1024)
                        outStream.fd.sync()
                    }
                }
            }
            fallbackJavaFile != null && fallbackJavaFile.exists() -> {
                FileInputStream(fallbackJavaFile).use { inStream ->
                    FileOutputStream(destFile).use { outStream ->
                        inStream.copyTo(outStream, bufferSize = 64 * 1024)
                        outStream.fd.sync()
                    }
                }
            }
            else -> throw IOException("Received payload file stream is unavailable.")
        }
        runCatching { fallbackJavaFile?.delete() }
    }

    companion object {
        fun sanitizeFileName(rawName: String): String {
            val trimmed = rawName
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .replace(Regex("[\\x00-\\x1F<>:\"/\\\\|?*]"), "_")
                .trim()
                .trimStart('.')
            return if (trimmed.isBlank()) "shared_file" else trimmed.take(120)
        }

        fun resolveUniqueFile(directory: File, desiredName: String): File {
            directory.mkdirs()
            val safeName = sanitizeFileName(desiredName)
            var candidate = File(directory, safeName)
            if (!candidate.exists()) return candidate

            val dotIndex = safeName.lastIndexOf('.')
            val baseName = if (dotIndex > 0) safeName.substring(0, dotIndex) else safeName
            val extension = if (dotIndex > 0) safeName.substring(dotIndex) else ""

            var counter = 1
            while (candidate.exists()) {
                candidate = File(directory, "$baseName ($counter)$extension")
                counter++
            }
            return candidate
        }

        fun guessMimeTypeFromName(fileName: String): String? {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext.isBlank()) return null
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }
    }
}
