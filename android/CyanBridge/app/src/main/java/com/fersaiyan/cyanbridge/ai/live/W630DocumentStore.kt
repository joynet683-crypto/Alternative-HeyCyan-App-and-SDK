package com.fersaiyan.cyanbridge.ai.live

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File

/**
 * Writes the AI 비서관's files where a file manager or Obsidian can open them.
 *
 * On Android 10+ (this app starts at API 29) each file is a MediaStore Documents row under
 * `Documents/<folder>` — no storage permission needed, and `Documents/W630_Memos` can be added to an
 * Obsidian vault directly. If MediaStore refuses the insert, the same relative folder is written under
 * the app's external files directory, so a memo is never lost; [folderLabel] tells the user which of
 * the two is in use.
 */
class W630DocumentStore(context: Context) {
    private val appContext = context.applicationContext

    /** What the user sees for the memo folder. */
    fun memoFolderLabel(): String = folderLabel(MEMO_FOLDER)

    fun shortsFolderLabel(): String = folderLabel(SHORTS_FOLDER)

    fun folderLabel(folder: String): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${Environment.DIRECTORY_DOCUMENTS}/$folder"
        } else {
            appFolder(folder).absolutePath
        }

    /**
     * Writes [bytes] as [displayName] inside [folder] (which may hold a sub-folder). Returns the
     * written path to show the user; throws only when neither location accepted the file.
     */
    fun write(folder: String, displayName: String, mimeType: String, bytes: ByteArray): String {
        writeToMediaStore(folder, displayName, mimeType, bytes)?.let { return it }
        return writeToAppFolder(folder, displayName, bytes)
    }

    private fun writeToMediaStore(folder: String, displayName: String, mimeType: String, bytes: ByteArray): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val resolver = appContext.contentResolver
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val pending = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$folder")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, pending) ?: return null
            val opened = resolver.openOutputStream(uri)
            if (opened == null) {
                resolver.delete(uri, null, null)
                return null
            }
            opened.use { it.write(bytes) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            "${Environment.DIRECTORY_DOCUMENTS}/$folder/$displayName"
        }.getOrElse { error ->
            Log.w(TAG, "MediaStore write failed for $displayName: ${error.javaClass.simpleName}")
            null
        }
    }

    private fun writeToAppFolder(folder: String, displayName: String, bytes: ByteArray): String {
        val dir = appFolder(folder)
        if (!dir.exists() && !dir.mkdirs()) error("Cannot create ${dir.absolutePath}")
        val file = File(dir, displayName)
        file.writeBytes(bytes)
        Log.i(TAG, "Wrote ${bytes.size} bytes to ${file.absolutePath}")
        return file.absolutePath
    }

    private fun appFolder(folder: String): File =
        File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, folder)

    companion object {
        private const val TAG = "W630DocumentStore"
        const val MEMO_FOLDER = "W630_Memos"
        const val SHORTS_FOLDER = "W630_ShortsQueue"
    }
}
