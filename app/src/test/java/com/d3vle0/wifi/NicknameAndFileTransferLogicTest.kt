package com.d3vle0.wifi

import com.d3vle0.wifi.domain.model.SharedFileTransfer
import com.d3vle0.wifi.domain.model.TransferDirection
import com.d3vle0.wifi.domain.model.TransferStatus
import com.d3vle0.wifi.util.FileCategory
import com.d3vle0.wifi.util.FileStorageHelper
import com.d3vle0.wifi.util.FormatUtils
import com.d3vle0.wifi.util.NicknameValidationResult
import com.d3vle0.wifi.util.NicknameValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NicknameAndFileTransferLogicTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `nickname validator enforces bounds and blocks illegal characters`() {
        assertTrue(NicknameValidator.validate("") is NicknameValidationResult.Invalid)
        assertTrue(NicknameValidator.validate("   ") is NicknameValidationResult.Invalid)
        assertTrue(NicknameValidator.validate("A") is NicknameValidationResult.Invalid)
        assertTrue(NicknameValidator.validate("A".repeat(25)) is NicknameValidationResult.Invalid)
        assertTrue(NicknameValidator.validate("Alex|Host") is NicknameValidationResult.Invalid)
        assertTrue(NicknameValidator.validate("Alex\n14A") is NicknameValidationResult.Invalid)

        val valid = NicknameValidator.validate("  Alex 14A  ")
        assertTrue(valid is NicknameValidationResult.Valid)
        assertEquals("Alex 14A", (valid as NicknameValidationResult.Valid).sanitized)
    }

    @Test
    fun `file name sanitization strips path traversal and illegal characters`() {
        assertEquals("passwd", FileStorageHelper.sanitizeFileName("../../etc/passwd"))
        assertEquals("secret.pdf", FileStorageHelper.sanitizeFileName("C:\\Users\\test\\secret.pdf"))
        assertEquals("boarding_pass_.png", FileStorageHelper.sanitizeFileName("boarding:pass?.png"))
        assertEquals("shared_file", FileStorageHelper.sanitizeFileName("..."))
    }

    @Test
    fun `resolveUniqueFile prevents overwriting duplicate file names`() {
        val dir = tempFolder.newFolder("received_files")
        val first = FileStorageHelper.resolveUniqueFile(dir, "itinerary.pdf")
        assertEquals("itinerary.pdf", first.name)
        first.writeText("v1")

        val second = FileStorageHelper.resolveUniqueFile(dir, "itinerary.pdf")
        assertEquals("itinerary (1).pdf", second.name)
        second.writeText("v2")

        val third = FileStorageHelper.resolveUniqueFile(dir, "itinerary.pdf")
        assertEquals("itinerary (2).pdf", third.name)

        // Extensionless file
        File(dir, "README").writeText("hi")
        val fourth = FileStorageHelper.resolveUniqueFile(dir, "README")
        assertEquals("README (1)", fourth.name)
    }

    @Test
    fun `file transfer domain model computes progress and action flags accurately`() {
        val base = SharedFileTransfer(
            transferId = "tf_1",
            payloadId = 42L,
            sessionId = "s_1",
            fileName = "wing_view.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 1000L,
            senderEndpointId = "ep_1",
            senderNodeId = "node_1",
            senderNickname = "Sam",
            localFilePath = null,
            sourceUri = null,
            direction = TransferDirection.INCOMING,
            status = TransferStatus.AWAITING_ACCEPTANCE,
            bytesTransferred = 0L,
            timestamp = 1000L
        )

        assertTrue(base.isAwaitingUserReview)
        assertFalse(base.canCancel)
        assertFalse(base.canOpenOrShare)

        val inProgress = base.copy(status = TransferStatus.IN_PROGRESS, bytesTransferred = 450L)
        assertEquals(0.45f, inProgress.progressFraction, 0.001f)
        assertTrue(inProgress.canCancel)

        val failed = inProgress.copy(status = TransferStatus.FAILED)
        assertTrue(failed.canRetry)
        assertFalse(failed.canCancel)

        val completed = inProgress.copy(
            status = TransferStatus.COMPLETED,
            localFilePath = "/data/user/0/com.d3vle0.wifi/files/received_files/wing_view.jpg"
        )
        assertEquals(1.0f, completed.progressFraction, 0.001f)
        assertTrue(completed.canOpenOrShare)
    }

    @Test
    fun `format utils formats sizes and categorizes file types`() {
        assertEquals("512 B", FormatUtils.formatFileSize(512))
        assertEquals("2.0 KB", FormatUtils.formatFileSize(2048))
        assertEquals("5.0 MB", FormatUtils.formatFileSize(5L * 1024 * 1024))

        assertEquals(FileCategory.IMAGE, FormatUtils.categorizeFile("image/png", "shot.png"))
        assertEquals(FileCategory.VIDEO, FormatUtils.categorizeFile("application/octet-stream", "clip.mp4"))
        assertEquals(FileCategory.ARCHIVE, FormatUtils.categorizeFile("application/zip", "bundle.zip"))
        assertEquals(FileCategory.DOCUMENT, FormatUtils.categorizeFile("application/pdf", "guide.pdf"))
    }
}
