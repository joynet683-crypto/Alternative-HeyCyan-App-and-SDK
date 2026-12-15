package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import com.fersaiyan.cyanbridge.devices.DeviceProfileStore
import com.fersaiyan.cyanbridge.shared.prefs.AssistantPrefs
import com.fersaiyan.cyanbridge.shared.prefs.get
import com.fersaiyan.cyanbridge.shared.prefs.set

/**
 * P25: which glasses serve their photos only over their own hotspot.
 *
 * AQC W630 firmware answers the shutter and its `0x02` confirmation but never starts the `0xFD` BLE
 * thumbnail stream (`packets=0/-1, bytes=0`), so every Live still quietly burned the receiver's whole
 * retry budget before falling back. The verdict is remembered per glasses (Bluetooth address) in
 * [AssistantPrefs.GlassesPhoto], so a new app run or a new Live session goes straight to the hotspot
 * from its first still instead of rediscovering the same thing.
 */
internal object GlassesThumbnailRoute {
    /** The glasses this verdict belongs to: its Bluetooth address, else its name, else `default`. */
    fun glassesKey(context: Context): String {
        val profile = DeviceProfileStore.loadLastSelected(context)
        val mac = profile?.macAddress?.takeIf { it.isNotBlank() }
            ?: runCatching { com.oudmon.ble.base.bluetooth.DeviceManager.getInstance().deviceAddress }
                .getOrNull()?.takeIf { it.isNotBlank() }
        val name = profile?.advertisedName?.takeIf { it.isNotBlank() }
            ?: runCatching { com.oudmon.ble.base.bluetooth.DeviceManager.getInstance().deviceName }
                .getOrNull()?.takeIf { it.isNotBlank() }
        // SharedPreferences keys tolerate almost anything, but one stable key per glasses is enough.
        return (mac ?: name ?: "default").replace(Regex("[^A-Za-z0-9]"), "_")
    }

    /** True when this glasses' BLE `0xFD` thumbnail already came back empty in an earlier session. */
    fun bleThumbnailUnsupportedFor(context: Context, macOrKey: String = glassesKey(context)): Boolean =
        AssistantPrefs.GlassesPhoto.bleThumbnailUnsupported[macOrKey][context.applicationContext]

    /** Records (or clears) that verdict for this glasses. */
    fun setBleThumbnailUnsupported(
        context: Context,
        macOrKey: String = glassesKey(context),
        unsupported: Boolean = true,
    ) {
        AssistantPrefs.GlassesPhoto.bleThumbnailUnsupported[macOrKey][context.applicationContext] = unsupported
    }
}

/**
 * P26: the newest photo this app already imported from these glasses over their own hotspot.
 *
 * An AQC W630 answers the shutter with `0x02` even when it stores nothing (a full card, a lens
 * covered shot the firmware drops), and its media list then still ends in the same file. Importing
 * that file again is what put an old photo — one taken in another room minutes or days earlier — back
 * on the Live screen as "방금 안경으로 찍은 사진". The name is kept per glasses (Bluetooth address) in
 * [AssistantPrefs.GlassesPhoto], so an app restart does not bring the same old picture back either.
 */
internal object GlassesPhotoBook {
    /** The photo name imported last from this glasses, or empty when none was imported yet. */
    fun lastImported(context: Context, key: String = GlassesThumbnailRoute.glassesKey(context)): String =
        AssistantPrefs.GlassesPhoto.lastHotspotPhoto[key][context.applicationContext]

    /** Remembers [fileName] as the newest photo this app has already imported from this glasses. */
    fun remember(context: Context, fileName: String, key: String = GlassesThumbnailRoute.glassesKey(context)) {
        if (fileName.isBlank()) return
        AssistantPrefs.GlassesPhoto.lastHotspotPhoto[key][context.applicationContext] = fileName
    }
}
