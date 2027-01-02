package com.d3vle0.wifi.util

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class FileCategory {
    IMAGE,
    VIDEO,
    AUDIO,
    DOCUMENT,
    ARCHIVE,
    OTHER
}

object FormatUtils {
    private val timeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
    private val dateTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.getDefault())

    fun formatMessageTime(epochMillis: Long): String {
        val zoned = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
        return timeFormatter.format(zoned)
    }

    fun formatDateTime(epochMillis: Long): String {
        val zoned = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
        return dateTimeFormatter.format(zoned)
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes < 0L) return "Unknown size"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun categorizeFile(mimeType: String, fileName: String): FileCategory {
        val lowerMime = mimeType.lowercase(Locale.US)
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return when {
            lowerMime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") ->
                FileCategory.IMAGE
            lowerMime.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "webm", "avi") ->
                FileCategory.VIDEO
            lowerMime.startsWith("audio/") || ext in setOf("mp3", "wav", "m4a", "flac", "ogg", "aac") ->
                FileCategory.AUDIO
            lowerMime.contains("zip") || lowerMime.contains("tar") || lowerMime.contains("rar") ||
                lowerMime.contains("7z") || ext in setOf("zip", "rar", "7z", "tar", "gz") ->
                FileCategory.ARCHIVE
            lowerMime.startsWith("text/") || lowerMime.contains("pdf") ||
                lowerMime.contains("document") || lowerMime.contains("sheet") ||
                lowerMime.contains("presentation") ||
                ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "json") ->
                FileCategory.DOCUMENT
            else -> FileCategory.OTHER
        }
    }
}
