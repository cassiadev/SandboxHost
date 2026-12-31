package com.cassiadev.sandboxhost.platform

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import com.cassiadev.sandboxhost.capability.PendingImageEntry
import com.cassiadev.sandboxhost.capability.PendingImageStore
import java.io.IOException

/**
 * Android 10+ (API 29+) permissionless MediaStore adapter implementing the atomic
 * `IS_PENDING = 1 -> write -> IS_PENDING = 0` transaction (with row deletion on failure).
 */
class AndroidMediaStoreImageStore(
    private val contentResolver: ContentResolver,
) : PendingImageStore {

    override fun createPendingPng(displayName: String, relativePath: String): PendingImageEntry {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collectionUri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val insertedUri = contentResolver.insert(collectionUri, values)
            ?: throw IOException("Failed to insert pending MediaStore image row")

        return AndroidPendingImageEntry(
            contentResolver = contentResolver,
            contentUri = insertedUri,
        )
    }

    private class AndroidPendingImageEntry(
        private val contentResolver: ContentResolver,
        private val contentUri: Uri,
    ) : PendingImageEntry {

        override val uri: String = contentUri.toString()

        override fun writeBytes(bytes: ByteArray) {
            val stream = contentResolver.openOutputStream(contentUri)
                ?: throw IOException("Failed to open OutputStream for $contentUri")
            stream.use { output ->
                output.write(bytes)
                output.flush()
            }
        }

        override fun markPublished() {
            val publishValues = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            val updatedRows = contentResolver.update(contentUri, publishValues, null, null)
            if (updatedRows <= 0) {
                throw IOException("Failed to publish MediaStore entry (IS_PENDING -> 0): $contentUri")
            }
        }

        override fun delete() {
            contentResolver.delete(contentUri, null, null)
        }
    }
}
