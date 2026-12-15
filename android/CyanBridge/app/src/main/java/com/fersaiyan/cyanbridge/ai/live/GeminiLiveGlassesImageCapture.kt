package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.fersaiyan.cyanbridge.ai.image.ImageThumbnailQuality
import com.fersaiyan.cyanbridge.devices.DeviceProfileStore
import com.fersaiyan.cyanbridge.media.sync.HeyCyanHotspotSync
import com.fersaiyan.cyanbridge.shared.devices.DeviceClass
import com.fersaiyan.cyanbridge.glasses.HeyCyanPhotoCapture
import com.fersaiyan.cyanbridge.glasses.HeyCyanThumbnailTransferException
import com.fersaiyan.cyanbridge.glasses.GlassesAiPhotoCapture
import com.fersaiyan.cyanbridge.glasses.GlassesPhotoValidation
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Reuses each selected glasses family's low-latency AI-image path. */
class GeminiLiveGlassesImageCapture(context: Context) {
    private val appContext = context.applicationContext

    /**
     * [heyCyanSkipLinkTuning] and [onProgress] reach the W630 (HeyCyan) transport only: the Live path
     * retries a failed still once without the 2M PHY/MTU tuning, and shows the download progress
     * ("received/total") while the thumbnail arrives.
     *
     * The JPEG is also kept in `Pictures/W630_Photos` as soon as it is in (P22), so a still the
     * glasses really took is never lost even when Gemini's send fails.
     */
    suspend fun capture(
        quality: ImageThumbnailQuality,
        heyCyanSkipLinkTuning: Boolean = false,
        onProgress: ((received: Int, total: Int) -> Unit)? = null,
    ): ByteArray = keep(
        when (DeviceProfileStore.selectedClass(appContext)) {
            DeviceClass.HEY_CYAN, DeviceClass.EYEVUE, DeviceClass.TUNEBUDS, DeviceClass.MENTRA_LIVE ->
                GlassesAiPhotoCapture(appContext).capture(
                    quality = quality.sdkValue,
                    heyCyanSkipLinkTuning = heyCyanSkipLinkTuning,
                    heyCyanProgress = onProgress,
                ).jpeg
            else -> error("Selected glasses do not support automatic Live images")
        },
    )

    /**
     * The glasses confirmed the still but the thumbnail transfer died: re-request its packets only,
     * so the retry costs no second shutter sound.
     */
    suspend fun retryThumbnail(
        onProgress: ((received: Int, total: Int) -> Unit)? = null,
    ): ByteArray {
        check(DeviceProfileStore.selectedClass(appContext) == DeviceClass.HEY_CYAN) {
            "Only the W630 keeps a confirmed still for a thumbnail retry"
        }
        return keep(HeyCyanPhotoCapture.retryThumbnail(onProgress = onProgress))
    }

    /**
     * P24: presses the W630 shutter and returns without waiting for the BLE thumbnail, which an AQC
     * W630 never sends. The photo is then imported with [latestViaHotspot]. True when the glasses
     * confirmed the shot with `0x02`; the shutter has already gone out either way.
     */
    suspend fun shutterOnly(quality: ImageThumbnailQuality = ImageThumbnailQuality.CLEARER): Boolean {
        check(DeviceProfileStore.selectedClass(appContext) == DeviceClass.HEY_CYAN) {
            "Only the W630 takes a BLE shutter without a thumbnail"
        }
        return HeyCyanPhotoCapture.shutterOnly(quality.sdkValue)
    }

    /** A photo brought in over the glasses hotspot: [jpeg] for a Live turn, [original] for the gallery. */
    class HotspotStill(val jpeg: ByteArray, val original: ByteArray, val fileName: String)

    /**
     * P26: the glasses' media list still ends in the photo this app already imported, so the shutter
     * stored nothing new. Nothing was downloaded, saved or sent; the caller says so instead of handing
     * an old picture to Gemini as "방금 안경으로 찍은 사진".
     */
    class HotspotPhotoUnchangedException(val fileName: String) : IOException(
        "새 사진이 촬영되지 않았습니다 — 안경에 새로 저장된 사진이 없습니다 (최신: $fileName)",
    )

    /**
     * P24 (v57): the newest photo from the glasses' own hotspot — the "AP import" of the vendor app
     * (`HeyCyanHotspotSync`), and the only route AQC firmware (`W630 …AQC…`) takes for photos. v56
     * 실기: the shutter and its `0x02` confirmation arrive but no BLE `0xFD` thumbnail packet ever
     * does (`packets=0/-1, bytes=0`), while the same photo is served over the glasses' access point.
     *
     * Joins the hotspot, downloads the newest file and returns it twice: [HotspotStill.original] is
     * the file exactly as the glasses stored it (what `Pictures/W630_Photos` keeps), and
     * [HotspotStill.jpeg] is a copy shrunk to [MAX_HOTSPOT_EDGE_PX] / [HOTSPOT_JPEG_QUALITY] so the
     * full 8MP shot still fits one Live turn. Call it off the main thread.
     *
     * P26: the newest photo this app already imported ([GlassesPhotoBook]) is not downloaded again —
     * [HotspotPhotoUnchangedException] says the glasses stored nothing new, and a real import is
     * remembered for the next call (and the next app run).
     */
    suspend fun latestViaHotspot(
        temporaryDirectory: File = File(appContext.cacheDir, "live-hotspot-photo"),
    ): HotspotStill {
        check(DeviceProfileStore.selectedClass(appContext) == DeviceClass.HEY_CYAN) {
            "Only the W630 imports photos over the glasses hotspot"
        }
        val alreadyImported = GlassesPhotoBook.lastImported(appContext).takeIf { it.isNotBlank() }
        var listedName: String? = null
        var importedName: String? = null
        var downloaded: ByteArray? = null
        try {
            HeyCyanHotspotSync(appContext).run(
                temporaryDirectory = temporaryDirectory,
                latestPhotoOnly = true,
                // P25: this photo has to land inside the spoken turn that asked for it.
                fastHotspot = true,
                // P26: the same newest file means the shutter stored nothing new (see GlassesPhotoBook).
                unchangedFileName = alreadyImported,
                onDetail = { detail -> Log.i(TAG, "Hotspot still: $detail") },
                onListed = { files ->
                    listedName = files.singleOrNull()?.fileName
                    Log.i(TAG, "Hotspot still listed: ${files.joinToString { it.fileName }}")
                },
                onBytes = { _, _, _ -> },
                onFile = { file, local ->
                    // The sync deletes the download as soon as this returns, so read it here.
                    val bytes = local.readBytes()
                    Log.i(TAG, "Hotspot still downloaded: ${file.fileName} (${bytes.size} B)")
                    importedName = file.fileName
                    downloaded = bytes
                    bytes.isNotEmpty()
                },
            )
        } finally {
            temporaryDirectory.deleteRecursively()
        }
        val original = downloaded?.takeIf { it.isNotEmpty() }
        if (original == null) {
            val newest = listedName ?: importedName
            if (alreadyImported != null && newest != null && newest.equals(alreadyImported, ignoreCase = true)) {
                val previous = alreadyImported
                Log.i(TAG, "Hotspot still: the newest photo is still $previous; nothing was stored")
                throw HotspotPhotoUnchangedException(previous)
            }
            throw IOException("The glasses hotspot sent no photo")
        }
        importedName?.let { GlassesPhotoBook.remember(appContext, it) }
        return HotspotStill(jpeg = shrinkForLive(original), original = original, fileName = importedName.orEmpty())
    }

    /**
     * Reads the thumbnail already taken by the glasses' physical AI-photo button. When an AQC W630
     * never sends the BLE thumbnail, the button's photo comes in over the hotspot instead (P24).
     */
    suspend fun captureFromHardwareButton(photo: ManualGlassesPhoto = ManualGlassesPhoto(DeviceClass.HEY_CYAN)): ByteArray {
        check(DeviceProfileStore.selectedClass(appContext) == photo.device) { "Glasses selection changed during photo delivery" }
        return when (photo.device) {
            DeviceClass.HEY_CYAN -> {
                val received = runCatching { HeyCyanPhotoCapture.receiveHardwarePhoto() }
                received.getOrNull()?.let { return keep(it) }
                val error = received.exceptionOrNull() ?: error("Glasses photo failed")
                if (!noBleThumbnailPackets(error)) throw error
                Log.i(TAG, "Photo button: no BLE thumbnail (${error.message}); importing the photo over the hotspot")
                val still = latestViaHotspot()
                W630GlassesPhotoSaver.saveAsync(appContext, still.original)
                still.jpeg
            }
            DeviceClass.EYEVUE, DeviceClass.TUNEBUDS -> keep(
                GlassesPhotoValidation.requireJpeg(
                    checkNotNull(photo.acquisition) { "Native manual photo has no fresh acquisition" }.await(),
                ),
            )
            else -> error("This glasses family has no manual Live photo transport")
        }
    }

    /** Every still this app receives is copied into the gallery, off the transfer thread. */
    private fun keep(jpeg: ByteArray): ByteArray {
        if (jpeg.isNotEmpty()) W630GlassesPhotoSaver.saveAsync(appContext, jpeg)
        return jpeg
    }

    /**
     * A Live-turn copy of a hotspot photo: [MAX_HOTSPOT_EDGE_PX] longest edge at
     * [HOTSPOT_JPEG_QUALITY], sampled down while decoding so an 8MP file never sits in memory whole.
     * The file itself is returned unchanged when it is already small; a file this phone cannot read
     * is passed through as it is rather than losing the photo.
     */
    private fun shrinkForLive(original: ByteArray): ByteArray {
        if (original.size < 2 || original[0] != 0xFF.toByte() || original[1] != 0xD8.toByte()) {
            throw IOException("The glasses hotspot file is not a JPEG")
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(original, 0, original.size, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) throw IOException("The glasses hotspot photo could not be read")
        if (longest <= MAX_HOTSPOT_EDGE_PX && original.size <= MAX_HOTSPOT_BYTES) return original
        var sample = 1
        while (longest / (sample * 2) >= MAX_HOTSPOT_EDGE_PX) sample *= 2
        val decoded = runCatching {
            BitmapFactory.decodeByteArray(original, 0, original.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull() ?: return original
        val edge = maxOf(decoded.width, decoded.height)
        val scaled = if (edge > MAX_HOTSPOT_EDGE_PX) {
            val ratio = MAX_HOTSPOT_EDGE_PX.toFloat() / edge.toFloat()
            runCatching {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * ratio).toInt().coerceAtLeast(1),
                    (decoded.height * ratio).toInt().coerceAtLeast(1),
                    true,
                )
            }.getOrNull()
        } else {
            null
        }
        return try {
            ByteArrayOutputStream().use { output ->
                (scaled ?: decoded).compress(Bitmap.CompressFormat.JPEG, HOTSPOT_JPEG_QUALITY, output)
                output.toByteArray().takeIf { it.isNotEmpty() } ?: original
            }
        } finally {
            scaled?.recycle()
            decoded.recycle()
        }
    }

    private companion object {
        const val TAG = "GeminiLiveStill"

        /** A photo bigger than this is shrunk for the Live turn (the gallery keeps the original). */
        const val MAX_HOTSPOT_EDGE_PX = 1024
        const val HOTSPOT_JPEG_QUALITY = 82
        const val MAX_HOTSPOT_BYTES = 450 * 1024
    }
}

/** `packets=0/-1, bytes=0` as [HeyCyanThumbnailReceiver] writes it into a failure message. */
internal val BLE_THUMBNAIL_PACKETS = Regex("packets=(\\d+)/(-?\\d+),\\s*bytes=(\\d+)")

/**
 * True when a HeyCyan thumbnail failure says the glasses sent no packet at all (`packets=0/-1,
 * bytes=0`): AQC firmware never starts the `0xFD` stream, so only the glasses' hotspot can bring the
 * photo in. A transfer that died half way is a different failure and keeps the BLE retries.
 */
internal fun noBleThumbnailPackets(error: Throwable): Boolean {
    if (error !is HeyCyanThumbnailTransferException) return false
    val match = BLE_THUMBNAIL_PACKETS.find(error.message.orEmpty()) ?: return false
    val received = match.groupValues[1].toIntOrNull() ?: return false
    val bytes = match.groupValues[3].toIntOrNull() ?: 0
    return received == 0 && bytes == 0
}
