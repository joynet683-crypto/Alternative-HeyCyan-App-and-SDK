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
