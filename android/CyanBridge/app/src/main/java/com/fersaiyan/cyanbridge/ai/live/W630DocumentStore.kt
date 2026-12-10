package com.fersaiyan.cyanbridge.ai.live

import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * The four storage folders the W630 app writes to, each in the public collection Android's own apps
 * read: memos where Obsidian can open them, photos in the Gallery, videos in the Gallery/player, and
 * the shorts in Documents (script, subtitles, thumbnail) plus Movies (the MP4 itself, so it opens in
 * Samsung Gallery). [baseDirs] is what the folder tile lists, so one tap shows every file of a clip.
 */
enum class W630Folder(
    val folder: String,
    val baseDirs: List<String>,
    val title: String,
    val hint: String,
) {
    MEMOS("W630_Memos", listOf(Environment.DIRECTORY_DOCUMENTS), "메모", "옵시디언"),
    PHOTOS("W630_Photos", listOf(Environment.DIRECTORY_PICTURES), "사진", "갤러리"),
    VIDEOS("W630_Videos", listOf(Environment.DIRECTORY_MOVIES), "일반 영상", "갤러리·플레이어"),
    SHORTS(
        "W630_Shorts",
        listOf(Environment.DIRECTORY_DOCUMENTS, Environment.DIRECTORY_MOVIES),
        "쇼츠",
        "영상·자막",
    ),
    ;

    /** The folder the app writes a new file into by default. */
    val baseDir: String get() = baseDirs.first()

    /** "Documents/W630_Memos", the path a file manager and Obsidian show. */
    val pathLabel: String get() = "$baseDir/$folder"

    /** Every place this folder lives (the shorts folder is in both Documents and Movies). */
    val pathLabels: List<String> get() = baseDirs.map { "$it/$folder" }
}

/** One stored file, either a MediaStore row or a file in the app's own fallback folder. */
data class W630File(
    val name: String,
    val pathLabel: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val mimeType: String,
    val contentUri: Uri?,
    val filePath: String?,
)

/**
 * What one 🗑 delete actually did: how many files are gone now, how many Android would not remove, and
 * — when the phone wants the owner's one-time permission for a file the app did not write — the
 * confirmation the screen launches next.
 */
data class W630DeleteResult(
    val deleted: Int = 0,
    val failed: Int = 0,
    /** Launch this for the user's one confirmation; MediaStore then deletes those rows itself. */
    val confirmation: IntentSender? = null,
)

/**
 * Writes the AI 비서관's files where a file manager or Obsidian can open them.
 *
 * On Android 10+ (this app starts at API 29) each file is a MediaStore row under
 * `Documents/W630_Memos`, `Pictures/W630_Photos`, `Movies/W630_Videos` or `Documents/W630_Shorts` —
 * no storage permission needed, and `Documents/W630_Memos` can be added to an Obsidian vault
 * directly. If MediaStore refuses the insert, the same relative folder is written under the app's
 * external files directory, so a memo or photo is never lost; [files] lists both, and [pathLabel]
 * tells the user which of the two is in use.
 */
class W630DocumentStore(context: Context) {
    private val appContext = context.applicationContext

    /** What the user sees for the memo folder. */
    fun memoFolderLabel(): String = pathLabel(W630Folder.MEMOS)

    fun shortsFolderLabel(): String = pathLabel(W630Folder.SHORTS)

    fun pathLabel(folder: W630Folder): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            folder.pathLabels.joinToString(" · ")
        } else {
            appFolder(folder.folder).absolutePath
        }

    /** Legacy label lookup by folder name, for callers holding a stored string. */
    fun folderLabel(folder: String): String {
        val known = W630Folder.entries.firstOrNull { it.folder == folder }
        return if (known != null) pathLabel(known) else "${Environment.DIRECTORY_DOCUMENTS}/$folder"
    }

    fun write(folder: W630Folder, displayName: String, mimeType: String, bytes: ByteArray): String =
        write(folder.folder, displayName, mimeType, bytes, folder.baseDir)

    /** Writes [bytes] as [displayName] inside [folder] (which may hold a sub-folder). Returns the
     * path shown to the user; throws only when neither location accepted the file.
     */
    fun write(
        folder: String,
        displayName: String,
        mimeType: String,
        bytes: ByteArray,
        baseDir: String = Environment.DIRECTORY_DOCUMENTS,
    ): String {
        writeToMediaStore(folder, displayName, mimeType, bytes, baseDir)?.let { return it }
        return writeToAppFolder(folder, displayName, bytes)
    }

    /**
     * Writes [bytes] over a file of the same name inside [folder], which may be a sub-folder such as
     * `W630_Memos/StudyNotes/수학`. Used by notes that accumulate sections (📚 문제 풀이): the file is
     * rewritten instead of MediaStore adding "… (1).md" each time.
     */
    fun replaceIn(
        folder: String,
        displayName: String,
        mimeType: String,
        bytes: ByteArray,
        baseDir: String = Environment.DIRECTORY_DOCUMENTS,
    ): String {
        val existing = findRowAt(baseDir, folder, displayName)
        if (existing != null) {
            val written = runCatching {
                appContext.contentResolver.openOutputStream(existing, "wt")?.use { it.write(bytes) } != null
            }.getOrDefault(false)
            if (written) return "$baseDir/$folder/$displayName"
        }
        val fallback = File(appFolder(folder), displayName)
        if (fallback.isFile) {
            val written = runCatching { fallback.writeBytes(bytes) }.isSuccess
            if (written) return fallback.absolutePath
        }
        return write(folder, displayName, mimeType, bytes, baseDir)
    }

    /** The text of [displayName] inside [folder] (a sub-folder is allowed), or null when it is absent. */
    fun readTextIn(
        folder: String,
        displayName: String,
        baseDir: String = Environment.DIRECTORY_DOCUMENTS,
    ): String? {
        findRowAt(baseDir, folder, displayName)?.let { uri ->
            val text = runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { it.readCapped(MAX_TEXT_BYTES) }
                    ?.toString(Charsets.UTF_8)
            }.getOrNull()
            if (text != null) return text.removePrefix("\uFEFF")
        }
        val file = File(appFolder(folder), displayName)
        if (!file.isFile) return null
        return runCatching { file.readText(Charsets.UTF_8).removePrefix("\uFEFF") }.getOrNull()
    }

    /**
     * 🎓 과외 노트 (P18): the structured record file beside the tutor day notes
     * (`W630_Memos/TutorNotes/tutor_records.json`). The Markdown day notes stay the readable
     * original; this file is what the notebook filters, schedules and hides answers from.
     */
    fun readTutorRecords(): String? = readTextIn(TutorNoteDocument.NOTES_FOLDER, TutorNotebook.RECORDS_FILE)

    /** Writes the record index over the previous one (no "… (1).json" copy). */
    fun writeTutorRecords(json: String): String = replaceIn(
        folder = TutorNoteDocument.NOTES_FOLDER,
        displayName = TutorNotebook.RECORDS_FILE,
        mimeType = "application/json",
        bytes = json.toByteArray(Charsets.UTF_8),
    )

    /** The MediaStore row of [displayName] in the exact [baseDir]/[folder] path, if it exists. */
    private fun findRowAt(baseDir: String, folder: String, displayName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND " +
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
        return runCatching {
            appContext.contentResolver.query(
                files,
                arrayOf(MediaStore.MediaColumns._ID),
                selection,
                arrayOf("$baseDir/$folder/", displayName),
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) ContentUris.withAppendedId(files, cursor.getLong(0)) else null
            }
        }.onFailure { error ->
            Log.w(TAG, "MediaStore lookup failed for $folder/$displayName: ${error.javaClass.simpleName}")
        }.getOrNull()
    }

    /**
     * Writes [bytes] over a file of the same name instead of adding a second copy: MediaStore would
     * otherwise store "… (1).md". Used by the interpreter record, which is first written with the raw
     * transcript and then again once Gemini's summary is ready (and again on 📝 요약 저장).
     */
    fun replace(folder: W630Folder, displayName: String, mimeType: String, bytes: ByteArray): String {
        val existing = findRow(folder, displayName)
        if (existing != null) {
            val written = runCatching {
                appContext.contentResolver.openOutputStream(existing, "wt")?.use { it.write(bytes) } != null
            }.getOrDefault(false)
            if (written) return "${folder.baseDir}/${folder.folder}/$displayName"
        }
        return write(folder, displayName, mimeType, bytes)
    }

    /**
     * Copies [source] (any size) into [folder] as [displayName], replacing a file of that name. An
     * interpreter recording can be tens of megabytes, so it is streamed instead of held in memory.
     */
    fun publishFile(folder: W630Folder, displayName: String, mimeType: String, source: File): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val published = runCatching {
                val resolver = appContext.contentResolver
                val existing = findRow(folder, displayName)
                if (existing != null) {
                    resolver.openOutputStream(existing, "wt")?.use { out ->
                        source.inputStream().use { input -> input.copyTo(out) }
                    } != null
                } else {
                    val pending = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "${folder.baseDir}/${folder.folder}")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(collectionFor(folder.baseDir, mimeType), pending)
                    when {
                        uri == null -> false
                        else -> {
                            val out = resolver.openOutputStream(uri)
                            if (out == null) {
                                resolver.delete(uri, null, null)
                                false
                            } else {
                                source.inputStream().use { input -> out.use { sink -> input.copyTo(sink) } }
                                resolver.update(
                                    uri,
                                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                                    null,
                                    null,
                                )
                                true
                            }
                        }
                    }
                }
            }.getOrDefault(false)
            if (published) return "${folder.baseDir}/${folder.folder}/$displayName"
        }
        val dir = appFolder(folder.folder)
        if (!dir.exists() && !dir.mkdirs()) error("Cannot create ${dir.absolutePath}")
        val target = File(dir, displayName)
        source.copyTo(target, overwrite = true)
        Log.i(TAG, "Copied ${source.length()} bytes to ${target.absolutePath}")
        return target.absolutePath
    }

    /** The MediaStore row of [displayName] in [folder], if it is already there. */
    private fun findRow(folder: W630Folder, displayName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND " +
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
        folder.baseDirs.forEach { baseDir ->
            runCatching {
                appContext.contentResolver.query(
                    files,
                    arrayOf(MediaStore.MediaColumns._ID),
                    selection,
                    arrayOf("$baseDir/${folder.folder}/", displayName),
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) return ContentUris.withAppendedId(files, cursor.getLong(0))
                }
            }.onFailure { error ->
                Log.w(TAG, "MediaStore lookup failed for $displayName: ${error.javaClass.simpleName}")
            }
        }
        return null
    }

    private fun writeToMediaStore(
        folder: String,
        displayName: String,
        mimeType: String,
        bytes: ByteArray,
        baseDir: String,
    ): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        insertRow(collectionFor(baseDir, mimeType), folder, displayName, mimeType, bytes, baseDir)
            ?.let { return it }
        // Pictures/Movies collections reject a mismatched MIME type (and some OEMs reject more than
        // that); MediaStore.Files accepts every type, and an image row still appears in the Gallery.
        if (collectionFor(baseDir, mimeType) != MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)) {
            insertRow(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                folder,
                displayName,
                mimeType,
                bytes,
                baseDir,
            )?.let { return it }
        }
        return null
    }

    private fun collectionFor(baseDir: String, mimeType: String): Uri {
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        return when {
            baseDir == Environment.DIRECTORY_PICTURES && mimeType.startsWith("image/") ->
                MediaStore.Images.Media.getContentUri(volume)
            baseDir == Environment.DIRECTORY_MOVIES && mimeType.startsWith("video/") ->
                MediaStore.Video.Media.getContentUri(volume)
            else -> MediaStore.Files.getContentUri(volume)
        }
    }

    private fun insertRow(
        collection: Uri,
        folder: String,
        displayName: String,
        mimeType: String,
        bytes: ByteArray,
        baseDir: String,
    ): String? = runCatching {
        val resolver = appContext.contentResolver
        val pending = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$baseDir/$folder")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, pending) ?: return@runCatching null
        val opened = resolver.openOutputStream(uri)
        if (opened == null) {
            resolver.delete(uri, null, null)
            return@runCatching null
        }
        opened.use { it.write(bytes) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        "$baseDir/$folder/$displayName"
    }.getOrElse { error ->
        Log.w(TAG, "MediaStore write failed for $displayName in $collection: ${error.javaClass.simpleName}")
        null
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

    /** Everything stored in [folder] (including shorts sub-folders), newest first. */
    fun files(folder: W630Folder): List<W630File> {
        val collected = LinkedHashMap<String, W630File>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { queryMediaStore(folder) }
                .onSuccess { rows -> rows.forEach { collected[it.pathLabel] = it } }
                .onFailure { error ->
                    Log.w(TAG, "MediaStore listing failed for ${folder.folder}: ${error.javaClass.simpleName}")
                }
        }
        runCatching { queryAppFolder(folder) }
            .onSuccess { rows -> rows.forEach { collected.putIfAbsent(it.pathLabel, it) } }
        return collected.values.sortedByDescending { it.modifiedMs }
    }

    fun count(folder: W630Folder): Int = files(folder).size

    /**
     * Deletes one stored file (🗑 in the in-app folder list); true once it is really gone.
     *
     * A MediaStore row is removed through the resolver — the app wrote these files, so on Android 10
     * to 15 it may delete them without any storage permission. A file in the app's fallback folder is
     * deleted from disk. A file another app put inside the folder (a memo Obsidian saved there) can
     * only be removed with the owner's confirmation, which [deleteFiles] hands back instead.
     */
    fun deleteFile(file: W630File): Boolean = deleteFiles(listOf(file)).deleted == 1

    /**
     * Deletes every file in [files] this app may remove, and reports what happened.
     *
     * Files Android refuses (not app-owned rows) come back as `failed` together with one
     * [W630DeleteResult.confirmation]: on Android 11+ that is `MediaStore.createDeleteRequest`, which
     * deletes the rows itself once the user taps 허용, and on Android 10 it is the
     * `RecoverableSecurityException` action, after which the caller retries the same delete.
     */
    fun deleteFiles(files: Collection<W630File>): W630DeleteResult {
        var deleted = 0
        val blocked = mutableListOf<W630File>()
        val recoveries = mutableListOf<IntentSender>()
        files.forEach { file ->
            when (deleteOne(file, recoveries)) {
                DeleteOutcome.DELETED -> deleted++
                DeleteOutcome.RETRY_LATER -> blocked += file
            }
        }
        if (blocked.isEmpty()) return W630DeleteResult(deleted = deleted)
        val confirmation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val uris = blocked.mapNotNull { it.contentUri }
            if (uris.isEmpty()) {
                null
            } else {
                runCatching {
                    MediaStore.createDeleteRequest(appContext.contentResolver, uris).intentSender
                }.onFailure { error ->
                    Log.w(TAG, "Delete request failed: ${error.javaClass.simpleName}")
                }.getOrNull()
            }
        } else {
            recoveries.firstOrNull()
        }
        return W630DeleteResult(
            deleted = deleted,
            failed = blocked.size,
            confirmation = confirmation,
        )
    }

    /** How a single delete ended: gone now, or waiting for the user's confirmation / a refusal. */
    private enum class DeleteOutcome { DELETED, RETRY_LATER }

    private fun deleteOne(file: W630File, recoveries: MutableList<IntentSender>): DeleteOutcome {
        val uri = file.contentUri
        if (uri != null) {
            val removed = runCatching { appContext.contentResolver.delete(uri, null, null) > 0 }
                .onSuccess { gone -> if (!gone) Log.w(TAG, "MediaStore delete removed no row: $uri") }
                .onFailure { error ->
                    // Android 10 hands back a one-tap permission for a row the app does not own;
                    // Android 11+ answers the same case with createDeleteRequest() in [deleteFiles].
                    (error as? RecoverableSecurityException)?.userAction?.actionIntent?.intentSender
                        ?.let { recoveries += it }
                    Log.i(TAG, "MediaStore delete needs confirmation: $uri (${error.javaClass.simpleName})")
                }
                .getOrDefault(false)
            if (removed) pruneEmptyParent(file.pathLabel)
            return if (removed) DeleteOutcome.DELETED else DeleteOutcome.RETRY_LATER
        }
        val path = file.filePath ?: return DeleteOutcome.RETRY_LATER
        val stored = File(path)
        val removed = runCatching { !stored.exists() || stored.delete() }
            .onFailure { error -> Log.w(TAG, "File delete refused: $path (${error.javaClass.simpleName})") }
            .getOrDefault(false)
        if (removed) pruneEmptyParent(path)
        return if (removed) DeleteOutcome.DELETED else DeleteOutcome.RETRY_LATER
    }

    /**
     * Tidies up the folder a deleted file leaves behind: `W630_Memos/StudyNotes/수학` disappears with
     * its last note, while `W630_Memos` itself always stays. Best effort — an empty folder Android
     * will not let the app remove simply stays empty, which costs nothing.
     */
    @Suppress("DEPRECATION")
    private fun pruneEmptyParent(pathLabel: String) {
        val parentPath = pathLabel.replace('\\', '/').trimEnd('/').substringBeforeLast('/', "")
        if (parentPath.isEmpty()) return
        val parent = if (parentPath.startsWith("/")) {
            File(parentPath)
        } else {
            File(Environment.getExternalStorageDirectory(), parentPath)
        }
        val roots = W630Folder.entries.flatMap { folder ->
            folder.pathLabels.map { label -> File(Environment.getExternalStorageDirectory(), label) } +
                appFolder(folder.folder)
        }
        val root = roots.firstOrNull { parent.path.startsWith(it.path + "/") } ?: return
        var dir = parent
        while (dir.path.length > root.path.length && dir.isDirectory) {
            if (dir.list()?.isNotEmpty() == true) return
            if (!dir.delete()) return
            dir = dir.parentFile ?: return
        }
    }

    private fun queryMediaStore(folder: W630Folder): List<W630File> {
        val rows = mutableListOf<W630File>()
        folder.baseDirs.forEach { baseDir ->
            runCatching { queryMediaStoreBase(folder, baseDir) }
                .onSuccess { rows += it }
                .onFailure { error ->
                    Log.w(TAG, "MediaStore listing failed for $baseDir/${folder.folder}: ${error.javaClass.simpleName}")
                }
        }
        return rows
    }

    private fun queryMediaStoreBase(folder: W630Folder, baseDir: String): List<W630File> {
        val prefix = "$baseDir/${folder.folder}"
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.RELATIVE_PATH,
        )
        val selection = "(${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR " +
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?)"
        val args = arrayOf("$prefix/", "$prefix/%")
        val rows = mutableListOf<W630File>()
        appContext.contentResolver.query(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            projection,
            selection,
            args,
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mimeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val modifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val pathColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                val name = cursor.getString(nameColumn).orEmpty()
                if (name.isBlank()) continue
                val relative = cursor.getString(pathColumn).orEmpty()
                rows += W630File(
                    name = name,
                    pathLabel = "$relative$name".removeSuffix("/"),
                    sizeBytes = cursor.getLong(sizeColumn),
                    modifiedMs = cursor.getLong(modifiedColumn) * 1_000L,
                    mimeType = cursor.getString(mimeColumn).orEmpty(),
                    contentUri = ContentUris.withAppendedId(
                        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        id,
                    ),
                    filePath = null,
                )
            }
        }
        return rows
    }

    private fun queryAppFolder(folder: W630Folder): List<W630File> {
        val root = appFolder(folder.folder)
        if (!root.exists()) return emptyList()
        val rows = mutableListOf<W630File>()
        runCatching {
            root.walkTopDown()
                .onEnter { !it.name.startsWith(".") }
                .filter { it.isFile }
                .take(MAX_FALLBACK_FILES)
                .forEach { file ->
                    rows += W630File(
                        name = file.name,
                        pathLabel = file.absolutePath,
                        sizeBytes = file.length(),
                        modifiedMs = file.lastModified(),
                        mimeType = guessMimeType(file.name),
                        contentUri = null,
                        filePath = file.absolutePath,
                    )
                }
        }.onFailure { Log.w(TAG, "Fallback listing failed for ${folder.folder}: ${it.javaClass.simpleName}") }
        return rows
    }

    /** A URI a viewer app can open for [file]: its MediaStore row, or a FileProvider URI. */
    fun openUri(file: W630File): Uri? {
        file.contentUri?.let { return it }
        val path = file.filePath ?: return null
        return runCatching {
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", File(path))
        }.getOrNull()
    }

    private fun guessMimeType(name: String): String = when {
        name.endsWith(".md", ignoreCase = true) -> "text/markdown"
        name.endsWith(".json", ignoreCase = true) -> "application/json"
        name.endsWith(".jpg", ignoreCase = true) || name.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
        name.endsWith(".png", ignoreCase = true) -> "image/png"
        name.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
        name.endsWith(".wav", ignoreCase = true) -> "audio/wav"
        name.endsWith(".m4a", ignoreCase = true) -> "audio/mp4"
        name.endsWith(".mp3", ignoreCase = true) -> "audio/mpeg"
        name.endsWith(".aac", ignoreCase = true) -> "audio/aac"
        name.endsWith(".ogg", ignoreCase = true) || name.endsWith(".opus", ignoreCase = true) -> "audio/ogg"
        name.endsWith(".srt", ignoreCase = true) -> "application/x-subrip"
        name.endsWith(".txt", ignoreCase = true) -> "text/plain"
        else -> "application/octet-stream"
    }

    /** The type a file manager/player should use for [name]; the in-app viewer reads it too. */
    fun mimeTypeFor(name: String): String = guessMimeType(name)

    /** Reads a stored file back (MediaStore row or app-folder file), or null when it is gone. */
    fun readBytes(file: W630File, maxBytes: Int = MAX_READ_BYTES): ByteArray? = runCatching {
        val uri = file.contentUri
        if (uri != null) {
            appContext.contentResolver.openInputStream(uri)?.use { it.readCapped(maxBytes) }
        } else {
            val path = file.filePath ?: return@runCatching null
            val stored = File(path)
            if (!stored.isFile) return@runCatching null
            stored.inputStream().use { it.readCapped(maxBytes) }
        }
    }.onFailure { Log.w(TAG, "Read failed for ${file.name}: ${it.javaClass.simpleName}") }.getOrNull()

    /** The text of a memo, subtitle, script or JSON file, for the in-app reader. */
    fun readText(file: W630File, maxBytes: Int = MAX_TEXT_BYTES): String? =
        readBytes(file, maxBytes)?.toString(Charsets.UTF_8)?.removePrefix("\uFEFF")

    private fun InputStream.readCapped(maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (total < maxBytes) {
            val read = read(buffer)
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    companion object {
        private const val TAG = "W630DocumentStore"
        const val MEMO_FOLDER = "W630_Memos"
        const val PHOTO_FOLDER = "W630_Photos"
        const val VIDEO_FOLDER = "W630_Videos"
        const val SHORTS_FOLDER = "W630_Shorts"
        private const val MAX_FALLBACK_FILES = 500
        private const val MAX_READ_BYTES = 48 * 1024 * 1024
        private const val MAX_TEXT_BYTES = 512 * 1024
    }
}
