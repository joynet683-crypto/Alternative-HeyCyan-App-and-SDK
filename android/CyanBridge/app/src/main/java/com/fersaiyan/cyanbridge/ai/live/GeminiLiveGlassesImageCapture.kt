package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import com.fersaiyan.cyanbridge.ai.image.ImageThumbnailQuality
import com.fersaiyan.cyanbridge.devices.DeviceProfileStore
import com.fersaiyan.cyanbridge.shared.devices.DeviceClass
import com.fersaiyan.cyanbridge.glasses.HeyCyanPhotoCapture
import com.fersaiyan.cyanbridge.glasses.GlassesAiPhotoCapture
import com.fersaiyan.cyanbridge.glasses.GlassesPhotoValidation

/** Reuses each selected glasses family's low-latency AI-image path. */
class GeminiLiveGlassesImageCapture(context: Context) {
    private val appContext = context.applicationContext

    /**
     * [heyCyanSkipLinkTuning] and [onProgress] reach the W630 (HeyCyan) transport only: the Live path
     * retries a failed still once without the 2M PHY/MTU tuning, and shows the download progress
     * ("received/total") while the thumbnail arrives.
     */
    suspend fun capture(
        quality: ImageThumbnailQuality,
        heyCyanSkipLinkTuning: Boolean = false,
        onProgress: ((received: Int, total: Int) -> Unit)? = null,
    ): ByteArray = when (
        DeviceProfileStore.selectedClass(appContext)
    ) {
        DeviceClass.HEY_CYAN, DeviceClass.EYEVUE, DeviceClass.TUNEBUDS, DeviceClass.MENTRA_LIVE ->
            GlassesAiPhotoCapture(appContext).capture(
                quality = quality.sdkValue,
                heyCyanSkipLinkTuning = heyCyanSkipLinkTuning,
                heyCyanProgress = onProgress,
            ).jpeg
        else -> error("Selected glasses do not support automatic Live images")
    }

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
        return HeyCyanPhotoCapture.retryThumbnail(onProgress = onProgress)
    }

    /** Reads the thumbnail already taken by the glasses' physical AI-photo button. */
    suspend fun captureFromHardwareButton(photo: ManualGlassesPhoto = ManualGlassesPhoto(DeviceClass.HEY_CYAN)): ByteArray {
        check(DeviceProfileStore.selectedClass(appContext) == photo.device) { "Glasses selection changed during photo delivery" }
        return when (photo.device) {
            DeviceClass.HEY_CYAN -> HeyCyanPhotoCapture.receiveHardwarePhoto()
            DeviceClass.EYEVUE, DeviceClass.TUNEBUDS -> GlassesPhotoValidation.requireJpeg(
                checkNotNull(photo.acquisition) { "Native manual photo has no fresh acquisition" }.await(),
            )
            else -> error("This glasses family has no manual Live photo transport")
        }
    }
}
