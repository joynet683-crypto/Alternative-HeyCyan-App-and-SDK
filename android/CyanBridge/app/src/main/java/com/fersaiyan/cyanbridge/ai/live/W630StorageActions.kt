package com.fersaiyan.cyanbridge.ai.live

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File

/** What the in-app viewer should do with a stored file. */
enum class W630FileKind { TEXT, IMAGE, VIDEO, AUDIO, OTHER }

/**
 * Opening what the W630 app stored: a folder in Android's own file manager (DocumentsUI, which on
 * Galaxy phones is "내 파일") or Samsung My Files, and a file in whatever app shows its type.
 *
 * Android 11+ needs the `<queries>` ACTION_VIEW entries in AndroidManifest.xml for
 * `intent.resolveActivity()` to see those apps at all; without them every tap looked unsupported.
 * Even so the Live settings screen always offers its own file list (text reader, image viewer and
 * video player), so a device whose file manager refuses a folder URI never leaves the user stuck.
 */
object W630StorageActions {

    /** The external-storage provider's authority: the file manager's view of shared storage. */
    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    /** Galaxy "내 파일". Tried explicitly when the generic document intent finds nothing. */
    private const val MY_FILES_PACKAGE = "com.sec.android.app.myfiles"

    private const val TAG = "W630StorageActions"

    /** Opens [folder] in the system file manager; false when no app accepted the folder URI. */
    fun openFolder(context: Context, folder: W630Folder): Boolean {
        val primaryUri = folderUri(folder) ?: return false
        val intents = mutableListOf(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(primaryUri, DocumentsContract.Document.MIME_TYPE_DIR)
            },
            Intent(Intent.ACTION_VIEW).apply { setDataAndType(primaryUri, "*/*") },
            Intent(Intent.ACTION_VIEW).apply {
                setPackage(MY_FILES_PACKAGE)
                setDataAndType(primaryUri, DocumentsContract.Document.MIME_TYPE_DIR)
            },
        )
        // The shorts folder lives in two places; a file manager that refuses Movies still opens Documents.
        folder.pathLabels.drop(1).forEach { label ->
            val uri = runCatching {
                DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, "primary:$label")
            }.getOrNull() ?: return@forEach
            intents += Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            }
        }
        intents.forEach { intent ->
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            if (launch(context, intent)) return true
        }
        return false
    }

    /** The document URI of a folder in shared storage (`primary:Documents/W630_Memos`). */
    fun folderUri(folder: W630Folder): Uri? = runCatching {
        DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, "primary:${folder.pathLabel}")
    }.getOrNull()

    /**
     * Opens one stored file in its viewer app (Gallery, a Markdown editor, a player), trying the
     * exact type first and a plain-text / any-type fallback after it.
     */
    fun openFile(context: Context, store: W630DocumentStore, file: W630File): Boolean {
        val uri = store.openUri(file) ?: return false
        for (mime in mimeCandidates(store.mimeTypeFor(file.name))) {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launch(context, intent)) return true
        }
        return false
    }

    /** Shares one stored file through the system share sheet. */
    fun shareFile(context: Context, store: W630DocumentStore, file: W630File): Boolean {
        val uri = store.openUri(file) ?: return false
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = store.mimeTypeFor(file.name).ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, file.name).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(chooser) }.isSuccess
    }

    /** Which built-in viewer fits [name]: the reader, the image viewer, the video or audio player. */
    fun kindOf(name: String): W630FileKind {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") ||
                lower.endsWith(".webp") || lower.endsWith(".heic") -> W630FileKind.IMAGE
            lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".3gp") ||
                lower.endsWith(".webm") || lower.endsWith(".mov") -> W630FileKind.VIDEO
            lower.endsWith(".wav") || lower.endsWith(".m4a") || lower.endsWith(".mp3") ||
                lower.endsWith(".aac") || lower.endsWith(".ogg") || lower.endsWith(".opus") -> W630FileKind.AUDIO
            lower.endsWith(".md") || lower.endsWith(".srt") || lower.endsWith(".json") ||
                lower.endsWith(".txt") || lower.endsWith(".log") || lower.endsWith(".csv") ||
                lower.endsWith(".vtt") -> W630FileKind.TEXT
            else -> W630FileKind.OTHER
        }
    }

    /** The exact type, then the plain fallbacks that a phone with few viewers can still resolve. */
    fun mimeCandidates(mime: String): List<String> = when {
        mime.startsWith("text/markdown") -> listOf("text/markdown", "text/plain", "*/*")
        mime == "application/x-subrip" || mime == "application/json" -> listOf(mime, "text/plain", "*/*")
        mime.startsWith("text/") -> listOf(mime, "text/plain", "*/*")
        mime.startsWith("video/") -> listOf(mime, "video/*", "*/*")
        mime.startsWith("audio/") -> listOf(mime, "audio/*", "*/*")
        mime.startsWith("image/") -> listOf(mime, "image/*", "*/*")
        else -> listOf(mime.ifBlank { "*/*" }, "*/*")
    }

    /**
     * Tries the intent itself instead of asking `resolveActivity()` first: package visibility can make
     * that check return null on Android 11+ even when an app *can* open the file, which is exactly how
     * every tap used to look unsupported. Starting an activity is not filtered by `<queries>`.
     */
    private fun launch(context: Context, intent: Intent): Boolean = runCatching {
        context.startActivity(intent)
    }.onFailure { error ->
        if (error is ActivityNotFoundException) {
            Log.i(TAG, "No app handles ${intent.type} for ${intent.data}")
        } else {
            Log.w(TAG, "Open failed: ${error.javaClass.simpleName}")
        }
    }.isSuccess

    /** A FileProvider URI for a file the store wrote outside MediaStore (the app-folder fallback). */
    fun providerUri(context: Context, file: File): Uri? = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()
}
