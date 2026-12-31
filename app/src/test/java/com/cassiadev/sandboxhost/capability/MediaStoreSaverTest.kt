package com.cassiadev.sandboxhost.capability

import java.io.IOException
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MediaStoreSaverTest {

    private val minimalPngBytes = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
    )
    private val minimalPngBase64: String = Base64.getEncoder().encodeToString(minimalPngBytes)

    @Test
    fun savesValidDataUrlPngAndPublishesPendingEntry() {
        val store = FakePendingImageStore()
        val saver = MediaStoreSaver(
            pendingImageStore = store,
            clockMillis = { 1_700_000_000_000L },
        )

        val result = saver.saveBase64Png(
            appId = "qa-lab",
            base64Input = "data:image/png;base64,$minimalPngBase64",
            requestedFileName = "canvas_shot",
        )

        assertEquals("content://media/external/images/media/1", result.uri)
        assertEquals("canvas_shot.png", result.displayName)
        assertEquals(minimalPngBytes.size, result.byteSize)

        val entry = store.entries.single()
        assertEquals("canvas_shot.png", entry.displayName)
        assertEquals(MediaStoreSaver.RELATIVE_PATH, entry.relativePath)
        assertArrayEquals(minimalPngBytes, entry.writtenBytes)
        assertTrue(entry.published)
        assertFalse(entry.deleted)
    }

    @Test
    fun deletesPendingRowWhenWritingFails() {
        val store = FakePendingImageStore(failOnWrite = true)
        val saver = MediaStoreSaver(pendingImageStore = store)

        try {
            saver.saveBase64Png(appId = "qa-lab", base64Input = minimalPngBase64)
            fail("Expected IOException when writeBytes fails")
        } catch (_: IOException) {
            // expected
        }

        val entry = store.entries.single()
        assertFalse(entry.published)
        assertTrue(entry.deleted)
    }

    @Test
    fun deletesPendingRowWhenPublishingFails() {
        val store = FakePendingImageStore(failOnPublish = true)
        val saver = MediaStoreSaver(pendingImageStore = store)

        try {
            saver.saveBase64Png(appId = "qa-lab", base64Input = minimalPngBase64)
            fail("Expected IllegalStateException when markPublished fails")
        } catch (_: IllegalStateException) {
            // expected
        }

        val entry = store.entries.single()
        assertFalse(entry.published)
        assertTrue(entry.deleted)
    }

    @Test
    fun sanitizesPathTraversalFilenameToSafeFallback() {
        val store = FakePendingImageStore()
        val saver = MediaStoreSaver(
            pendingImageStore = store,
            clockMillis = { 12345L },
        )

        val result = saver.saveBase64Png(
            appId = "qa-lab",
            base64Input = minimalPngBase64,
            requestedFileName = "../../escape.png",
        )

        assertEquals("qa-lab_12345.png", result.displayName)
    }

    @Test
    fun sanitizesDotfilesAndLeadingPunctuationFilenamesToSafeFallback() {
        val store = FakePendingImageStore()
        val saver = MediaStoreSaver(
            pendingImageStore = store,
            clockMillis = { 12345L },
        )

        val unsafeNames = listOf(".", ".png", ".hidden.png", "-leading-dash.png", "_leading_under.png")
        unsafeNames.forEach { unsafeName ->
            val result = saver.saveBase64Png(
                appId = "qa-lab",
                base64Input = minimalPngBase64,
                requestedFileName = unsafeName,
            )
            assertEquals("Expected fallback for '$unsafeName'", "qa-lab_12345.png", result.displayName)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedRawInputBeforeRegexProcessing() {
        val store = FakePendingImageStore()
        val saver = MediaStoreSaver(pendingImageStore = store)
        val oversized = " ".repeat(MediaStoreSaver.MAX_RAW_INPUT_LENGTH + 1)

        saver.saveBase64Png(appId = "qa-lab", base64Input = oversized)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonPngPayload() {
        val store = FakePendingImageStore()
        val saver = MediaStoreSaver(pendingImageStore = store)
        val notPngBase64 = Base64.getEncoder().encodeToString("hello world png?".toByteArray())

        saver.saveBase64Png(appId = "qa-lab", base64Input = notPngBase64)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMalformedBase64() {
        val store = FakePendingImageStore()
        val saver = MediaStoreSaver(pendingImageStore = store)

        saver.saveBase64Png(appId = "qa-lab", base64Input = "%%%not-base64%%%")
    }
}

internal class FakePendingImageEntry(
    override val uri: String,
    val displayName: String,
    val relativePath: String,
    private val failOnWrite: Boolean,
    private val failOnPublish: Boolean,
) : PendingImageEntry {
    var writtenBytes: ByteArray? = null
        private set
    var published: Boolean = false
        private set
    var deleted: Boolean = false
        private set

    override fun writeBytes(bytes: ByteArray) {
        if (failOnWrite) throw IOException("Simulated disk write failure")
        writtenBytes = bytes.copyOf()
    }

    override fun markPublished() {
        if (failOnPublish) throw IllegalStateException("Simulated IS_PENDING=0 update failure")
        published = true
    }

    override fun delete() {
        deleted = true
    }
}

internal class FakePendingImageStore(
    private val failOnWrite: Boolean = false,
    private val failOnPublish: Boolean = false,
) : PendingImageStore {
    val entries = mutableListOf<FakePendingImageEntry>()

    override fun createPendingPng(displayName: String, relativePath: String): PendingImageEntry {
        val entry = FakePendingImageEntry(
            uri = "content://media/external/images/media/${entries.size + 1}",
            displayName = displayName,
            relativePath = relativePath,
            failOnWrite = failOnWrite,
            failOnPublish = failOnPublish,
        )
        entries += entry
        return entry
    }
}
