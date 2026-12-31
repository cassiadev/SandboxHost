package com.cassiadev.sandboxhost.capability

import java.util.Base64

/**
 * Represents a MediaStore row created with IS_PENDING = 1.
 * Callers must write image bytes and invoke [markPublished] (IS_PENDING = 0),
 * or [delete] the row if any error occurs.
 */
interface PendingImageEntry {
    val uri: String
    fun writeBytes(bytes: ByteArray)
    fun markPublished()
    fun delete()
}

interface PendingImageStore {
    fun createPendingPng(displayName: String, relativePath: String): PendingImageEntry
}

data class SavedImageResult(
    val uri: String,
    val displayName: String,
    val byteSize: Int,
)

/**
 * Decodes and validates a Base64 PNG payload from a mini-app and persists it through
 * an atomic IS_PENDING transaction (1 -> write -> 0, delete row on failure).
 */
class MediaStoreSaver(
    private val pendingImageStore: PendingImageStore,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {
    fun saveBase64Png(
        appId: String,
        base64Input: String,
        requestedFileName: String? = null,
    ): SavedImageResult {
        val pngBytes = decodeAndValidatePng(base64Input)
        val displayName = resolveDisplayName(appId, requestedFileName)
        val entry = pendingImageStore.createPendingPng(
            displayName = displayName,
            relativePath = RELATIVE_PATH,
        )

        try {
            entry.writeBytes(pngBytes)
            entry.markPublished()
        } catch (t: Throwable) {
            try {
                entry.delete()
            } catch (_: Throwable) {
                // Best-effort cleanup of pending row; preserve original failure.
            }
            throw t
        }

        return SavedImageResult(
            uri = entry.uri,
            displayName = displayName,
            byteSize = pngBytes.size,
        )
    }

    private fun decodeAndValidatePng(rawInput: String): ByteArray {
        require(rawInput.length <= MAX_RAW_INPUT_LENGTH) {
            "PNG payload exceeds maximum allowed size ($MAX_PNG_BYTES bytes)"
        }

        val stripped = rawInput.trim()
            .replaceFirst(DATA_URL_PREFIX_REGEX, "")
            .replace(WHITESPACE_REGEX, "")

        require(stripped.isNotEmpty()) { "Base64 PNG payload must not be empty" }
        require(stripped.length <= MAX_BASE64_LENGTH) {
            "PNG payload exceeds maximum allowed size ($MAX_PNG_BYTES bytes)"
        }

        val decoded = try {
            Base64.getDecoder().decode(stripped)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid Base64 image encoding", e)
        }

        require(decoded.size in PNG_SIGNATURE.size..MAX_PNG_BYTES) {
            "Decoded PNG size (${decoded.size} bytes) is out of allowed bounds"
        }
        require(hasPngSignature(decoded)) {
            "Decoded bytes do not match PNG file signature"
        }
        return decoded
    }

    private fun hasPngSignature(bytes: ByteArray): Boolean {
        if (bytes.size < PNG_SIGNATURE.size) return false
        for (index in PNG_SIGNATURE.indices) {
            if (bytes[index] != PNG_SIGNATURE[index]) return false
        }
        return true
    }

    private fun resolveDisplayName(appId: String, requestedFileName: String?): String {
        val candidate = requestedFileName?.trim().orEmpty()
        if (
            candidate.isNotEmpty() &&
            !candidate.contains("..") &&
            SAFE_FILENAME_REGEX.matches(candidate)
        ) {
            return if (candidate.lowercase().endsWith(".png")) candidate else "$candidate.png"
        }

        val sanitizedAppId = appId
            .replace(NON_FILENAME_CHAR_REGEX, "_")
            .ifBlank { "miniapp" }
        return "${sanitizedAppId}_${clockMillis()}.png"
    }

    companion object {
        const val RELATIVE_PATH = "Pictures/SandboxHost"
        const val MAX_PNG_BYTES = 10 * 1024 * 1024
        private const val MAX_BASE64_LENGTH = ((MAX_PNG_BYTES + 2) / 3) * 4 + 4
        internal const val MAX_RAW_INPUT_LENGTH = MAX_BASE64_LENGTH + (MAX_BASE64_LENGTH / 16) + 256

        private val PNG_SIGNATURE = byteArrayOf(
            0x89.toByte(),
            0x50,
            0x4E,
            0x47,
            0x0D,
            0x0A,
            0x1A,
            0x0A,
        )
        private val DATA_URL_PREFIX_REGEX = Regex("^data:image/png;base64,", RegexOption.IGNORE_CASE)
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val SAFE_FILENAME_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,79}$")
        private val NON_FILENAME_CHAR_REGEX = Regex("[^a-zA-Z0-9._-]")
    }
}
