package com.fersaiyan.cyanbridge.glasses

import android.util.Log
import com.oudmon.ble.base.bluetooth.BleOperateManager
import com.oudmon.ble.base.communication.LargeDataHandler
import com.oudmon.ble.base.communication.bigData.resp.GlassesDeviceNotifyListener
import com.oudmon.ble.base.communication.bigData.resp.GlassesDeviceNotifyRsp
import com.fersaiyan.cyanbridge.shared.devices.DeviceClass
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

class HeyCyanPhotoReadyTimeoutException(
    message: String = "Glasses did not confirm a fresh photo",
) : IllegalStateException(message)

/**
 * The last few `7_104` notifications seen while a still was requested, newest last.
 *
 * The glasses confirm a fresh photo with `loadData[6] == 0x02`. When that never arrives, the other
 * notifications are the only evidence of what the glasses did send, so the newest three go into the
 * timeout message ("Glasses did not confirm 0x02 (seen: …)") and into logcat, which makes a field
 * report ("shutter sounds, no photo") diagnosable without a debug build.
 */
object HeyCyanPhotoNotifyTrace {
    private const val TAG = "HeyCyanPhoto"
    private const val KEEP = 3
    private val recent = ArrayDeque<String>()

    fun record(loadData: ByteArray) {
        val head = loadData.take(10).joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
        val line = "len=${loadData.size} [$head]"
        synchronized(this) {
            recent.addLast(line)
            while (recent.size > KEEP) recent.removeFirst()
        }
        Log.i(TAG, "7_104 notify $line")
    }

    fun clear() = synchronized(this) { recent.clear() }

    /** `none` before any notification arrived, else the kept notifications joined by `|`. */
    fun describe(): String = synchronized(this) {
        if (recent.isEmpty()) "none" else recent.joinToString(" | ")
    }
}

/** One capture owner, fresh-photo waiter and thumbnail receiver for background consumers. */
object HeyCyanPhotoCapture {
    private val owner = HeyCyanCaptureOwner()
    fun isActive(): Boolean = owner.isActive()

    data class Photo(val jpeg: ByteArray, val commandAtMs: Long, val photoReadyAtMs: Long)

    /**
     * Configure → shutter → wait for `0x02` → download the thumbnail.
     *
     * [skipLinkTuning] leaves the link alone (no 2M PHY, no MTU 517): on some W630 units those
     * requests unsettle an already working connection, so the Live path retries a failed capture once
     * without them. [onProgress] reports (packets received, packets total) while the thumbnail comes in.
     */
    suspend fun capture(
        quality: Int,
        settleMs: Long = 250,
        shutter: Boolean = true,
        skipLinkTuning: Boolean = false,
        onProgress: ((received: Int, total: Int) -> Unit)? = null,
    ): Photo = owner.capture(quality, settleMs, shutter, skipLinkTuning, onProgress)

    /** Only call in response to an unowned, fresh physical-photo notification. */
    suspend fun receiveHardwarePhoto(): ByteArray = owner.receiveHardwarePhoto()

    /**
     * The glasses already confirmed the still (`0x02`): ask again for its packets only — no quality
     * command, no second shutter sound — for a transfer that failed half way.
     */
    suspend fun retryThumbnail(
        settleMs: Long = 250,
        onProgress: ((received: Int, total: Int) -> Unit)? = null,
    ): ByteArray = owner.retryThumbnail(settleMs, onProgress)

    /**
     * P24: press the shutter and stop there — no BLE thumbnail download. AQC firmware (`W630 …AQC…`)
     * answers the shutter and confirms `0x02` but never starts the `0xFD` thumbnail stream
     * (v56 실기: `packets=0/-1, bytes=0`), so the Live path takes the photo here and imports it over
     * the glasses' own hotspot instead (`HeyCyanHotspotSync`).
     *
     * Returns true when the glasses confirmed the fresh photo within [readyWaitMs]; the photo is
     * stored either way once the shutter went out, so a late confirmation is not worth waiting for.
     *
     * P25: [settleMs] (the gap between the quality command and the shutter) is 100 ms — the shortest
     * gap that still sent the quality command ahead of the shutter on the 실기 W630.
     */
    suspend fun shutterOnly(
        quality: Int,
        readyWaitMs: Long = 4_000,
        settleMs: Long = 100,
    ): Boolean = owner.shutterOnly(quality, readyWaitMs, settleMs)
}

internal class HeyCyanCaptureOwner(
    private val connected: () -> Boolean = { BleOperateManager.getInstance().isConnected },
    private val configure: (Int) -> Unit = { quality ->
        val q = quality.toByte()
        LargeDataHandler.getInstance().glassesControl(byteArrayOf(2, 1, 6, q, q)) { _, _ -> }
    },
    private val trigger: () -> Unit = {
        LargeDataHandler.getInstance().glassesControl(byteArrayOf(2, 1, 1)) { _, _ -> }
    },
    private val listen: ((Long) -> Unit) -> Unit = { onReady ->
        val sdk = LargeDataHandler.getInstance()
        val listener = object : GlassesDeviceNotifyListener() {
            override fun parseData(cmdType: Int, response: GlassesDeviceNotifyRsp) {
                HeyCyanPhotoNotifyTrace.record(response.loadData)
                if (response.loadData.size > 6 && response.loadData[6].toInt() == 0x02) {
                    onReady(System.currentTimeMillis())
                }
            }
        }
        sdk.addOutDeviceListener(7_104, listener)
    },
    private val unlisten: () -> Unit = { LargeDataHandler.getInstance().removeOutDeviceListener(7_104) },
    private val receive: (suspend (Long) -> ByteArray)? = null,
    /**
     * The glasses answer a shutter within a second or two on a good link; 7.5 s covers a retried
     * command on a crowded 2.4 GHz band before the turn gives up on the still.
     */
    private val photoReadyTimeoutMs: Long = 7_500,
) {
    private val active = AtomicBoolean(false)
    fun isActive(): Boolean = active.get()

    suspend fun capture(
        quality: Int,
        settleMs: Long,
        shutter: Boolean,
        skipLinkTuning: Boolean = false,
        onProgress: ((received: Int, total: Int) -> Unit)? = null,
    ): HeyCyanPhotoCapture.Photo =
        withPermit { permit ->
            val ready = CompletableDeferred<Long>()
            val started = System.currentTimeMillis()
            try {
                require(quality in 0..5)
                HeyCyanPhotoNotifyTrace.clear()
                listen { ready.complete(it) }
                check(GlassesSessionCoordinator.isBackgroundCommandActive(permit))
                if (receive == null && !skipLinkTuning) {
                    com.fersaiyan.cyanbridge.devices.heycyan.HeyCyanLinkTuning.beforePhoto()
                } else if (skipLinkTuning) {
                    Log.i(TAG, "Link tuning skipped for this capture (2M PHY/MTU can unsettle some links)")
                }
                configure(quality)
                if (shutter) {
                    delay(250)
                    check(GlassesSessionCoordinator.isBackgroundCommandActive(permit))
                    trigger()
                }
                val readyAt = withTimeoutOrNull(photoReadyTimeoutMs) { ready.await() }
                    ?: throw HeyCyanPhotoReadyTimeoutException(
                        "Glasses did not confirm 0x02 (seen: ${HeyCyanPhotoNotifyTrace.describe()})",
                    )
                check(GlassesSessionCoordinator.isBackgroundCommandActive(permit))
                HeyCyanPhotoCapture.Photo(receiveThumbnail(settleMs, permit, onProgress), started, readyAt)
            } finally {
                unlisten()
            }
        }

    suspend fun receiveHardwarePhoto(): ByteArray = withPermit { permit ->
        receiveThumbnail(250, permit)
    }

    /** A failed thumbnail transfer of a still the glasses already confirmed: packets only, no shutter. */
    suspend fun retryThumbnail(
        settleMs: Long,
        onProgress: ((received: Int, total: Int) -> Unit)? = null,
    ): ByteArray = withPermit { permit -> receiveThumbnail(settleMs, permit, onProgress) }

    /** Shutter, then at most [readyWaitMs] for the `0x02` confirmation: no thumbnail is requested. */
    suspend fun shutterOnly(quality: Int, readyWaitMs: Long, settleMs: Long): Boolean =
        withPermit { permit ->
            require(quality in 0..5)
            HeyCyanPhotoNotifyTrace.clear()
            val ready = CompletableDeferred<Unit>()
            listen { ready.complete(Unit) }
            try {
                check(GlassesSessionCoordinator.isBackgroundCommandActive(permit))
                configure(quality)
                delay(settleMs)
                check(GlassesSessionCoordinator.isBackgroundCommandActive(permit))
                trigger()
                withTimeoutOrNull(readyWaitMs) { ready.await() } != null
            } finally {
                unlisten()
            }
        }

    private suspend fun receiveThumbnail(
        settleMs: Long,
        permit: BackgroundGlassesCommandPermit,
        onProgress: ((received: Int, total: Int) -> Unit)? = null,
    ): ByteArray {
        val report = onProgress
        // The receiver also reports milliseconds per packet; the Live screen only needs the counts.
        val receiverProgress: ((Int, Int, Long) -> Unit)? = if (report == null) {
            null
        } else {
            { received, total, _ -> report(received, total) }
        }
        return receive?.invoke(settleMs) ?: HeyCyanThumbnailReceiver(
            valid = { GlassesSessionCoordinator.isBackgroundCommandActive(permit) },
            // Packets are matched by index, so a short quiet window is enough before handing the photo on.
            quietMs = 200,
            resume = com.fersaiyan.cyanbridge.devices.heycyan.HeyCyanLinkTuning.resumeFetch(),
            onProgress = receiverProgress,
        ).receive(settleMs)
    }

    private suspend fun <T> withPermit(block: suspend (BackgroundGlassesCommandPermit) -> T): T {
        check(connected()) { "Glasses are not connected" }
        return GlassesPhotoCapture.withCapture(DeviceClass.HEY_CYAN) { lease ->
            val claimed = active.compareAndSet(false, true)
            try {
                check(claimed) { "Photo capture is already active" }
                block(lease.permit)
            } finally {
                if (claimed) active.set(false)
            }
        }
    }

    private companion object {
        const val TAG = "HeyCyanPhoto"
    }
}
