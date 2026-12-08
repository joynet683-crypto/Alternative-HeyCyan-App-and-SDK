package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File

/**
 * Opening what the W630 app stored: the folder in Android's own file manager (DocumentsUI, which on
 * Galaxy phones is "내 파일"), and one file in whatever app shows its type. Both are best-effort —
 * the Live settings screen always offers its own file list as well, so a device whose file manager
 * refuses a folder URI never leaves the user stuck.
 */
object W630StorageActions {

    /** The external-storage provider's authority: the file manager's view of shared storage. */
    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    /** Opens [folder] in the system file manager; false when no app accepted the folder URI. */
    fun openFolder(context: Context, folder: W630Folder): Boolean {
        val uri = runCatching {
            DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, "primary:${folder.pathLabel}")
        }.getOrNull() ?: return false
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launch(context, intent)
    }

    /** Opens one stored file in its viewer app (Gallery, a Markdown editor, a player). */
    fun openFile(context: Context, store: W630DocumentStore, file: W630File): Boolean {
        val uri = store.openUri(file) ?: return false
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, file.mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launch(context, intent)
    }

    /** Shares one stored file through the system share sheet. */
    fun shareFile(context: Context, store: W630DocumentStore, file: W630File): Boolean {
        val uri = store.openUri(file) ?: return false
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = file.mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, file.name).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(chooser) }.isSuccess
    }

    private fun launch(context: Context, intent: Intent): Boolean {
        val resolved = runCatching { intent.resolveActivity(context.packageManager) != null }.getOrDefault(false)
        if (!resolved) {
            Log.i("W630StorageActions", "No app handles ${intent.type} for ${intent.data}")
            return false
        }
        return runCatching { context.startActivity(intent) }
            .onFailure { Log.w("W630StorageActions", "Open failed: ${it.javaClass.simpleName}") }
            .isSuccess
    }

    /** A FileProvider URI for a file the store wrote outside MediaStore (the app-folder fallback). */
    fun providerUri(context: Context, file: File): Uri? = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()
}
