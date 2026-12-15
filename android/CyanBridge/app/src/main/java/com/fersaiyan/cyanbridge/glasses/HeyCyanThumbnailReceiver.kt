package com.fersaiyan.cyanbridge.glasses

import android.os.SystemClock
import android.util.Log
import com.oudmon.ble.base.communication.ILargeDataResponse
import com.oudmon.ble.base.communication.LargeDataHandler
import com.oudmon.ble.base.communication.bigData.resp.PictureThumbnailsResponse
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class HeyCyanThumbnailTransferException(message: String, cause: Throwable? = null) : GlassesPhotoTransferException(message, cause)

/** Caller must hold the Android background permit through receive AND cleanup. */
internal class HeyCyanThumbnailReceiver(
    private val transport: Transport = SdkTransport(),
    private val decode: (ByteArray) -> Boolean = GlassesPhotoValidation::isCompleteJpeg,
    private val timeoutMs: Long = 10_000,
    private val quietMs: Long = 750,
    private val drainLimitMs: Long = 2_000,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val valid: () -> Boolean = { true },
    /** Retry from the last packet received instead of packet 0; give up on stalls, not a flat timeout. */
    private val resume: Boolean = false,
    /** Packets requested ahead of the one being waited for (1 = one request per packet). */
    private val ahead: Int = 1,
    /** Called as soon as a complete image is in, before the quiet drain. */
    private val onImage: (() -> Unit)? = null,
    /** After each accepted packet: packets received, total, and the average milliseconds per packet so far. */
    private val onProgress: ((received: Int, total: Int, msPerPacket: Long) -> Unit)? = null,
) {
    interface Transport {
        fun attach(callback: (ByteArray) -> Unit)
        fun request(index: Int)
        fun detach()
    }

    suspend fun receive(settleMs: Long = 250): ByteArray {
        val lock = Any()
        var attempt: Attempt? = null
        var lastPacketAt = clock()
        try {
            check(valid()) { "Photo command ownership expired" }
            transport.attach { frame ->
                synchronized(lock) {
                    lastPacketAt = clock()
                    if (valid()) attempt?.accept(frame)
                    else attempt?.result?.completeExceptionally(IllegalStateException("Photo command ownership expired"))
                }
            }
            delay(settleMs)
            if (resume) {
                var current: Attempt? = null
                var lastStalled: Attempt? = null
                var emptyAttempts = 0
                repeat(RESUME_ATTEMPTS) { number ->
                    val restart = current == null || current!!.aborted
                    val attemptNow = if (restart) newAttempt() else current!!.also { it.rearm() }
                    current = attemptNow
                    val startedAt = clock()
                    synchronized(lock) {
                        check(valid()) { "Photo command ownership expired" }
                        attempt = attemptNow
                        lastPacketAt = startedAt
                        attemptNow.start()
                    }
                    Log.i(TAG, "attempt=${number + 1} ${if (restart) "from packet 0" else "resuming at packet ${attemptNow.nextIndex}"} ahead=$ahead")
                    // P25: an attempt that already came back with nothing gets one short second chance
                    // instead of another full stall window.
                    val stallMs = if (emptyAttempts > 0) STALL_MS_AFTER_EMPTY else STALL_MS
                    val bytes = try {
                        awaitProgress(attemptNow, startedAt, stallMs) { synchronized(lock) { lastPacketAt } }
                    } finally {
                        synchronized(lock) { attempt = null }
                    }
                    check(valid()) { "Photo command ownership expired" }
                    if (bytes != null && decode(bytes)) {
                        onImage?.invoke()
                        return bytes
                    }
                    Log.w(TAG, "attempt=${number + 1} stalled ${attemptNow.summary()}")
                    lastStalled = attemptNow
                    if (bytes != null) current = null // Complete but undecodable: start over.
                    if (attemptNow.sawNothing) {
                        emptyAttempts++
                        // P25: AQC firmware never opens the 0xFD stream, so four full stall windows
                        // cost the Live turn ~14 s for a photo that then comes over the hotspot anyway.
                        // Two empty attempts (about 5 s) are enough to call it.
                        check(emptyAttempts < EMPTY_ATTEMPTS) {
                            "Glasses thumbnail transfer stalled (${attemptNow.summary()})"
                        }
                    }
                }
                // P23: the last state goes out with the exception, so the Live screen can show whether the
                // W630 never sent a packet (0/40) or died half way — the two need different fixes.
                error("Glasses thumbnail transfer stalled (${lastStalled?.summary() ?: "packets=0/-1, bytes=0, aborted=false"})")
            }
            var lastClassic: Attempt? = null
            repeat(2) { number ->
                val current = newAttempt()
                lastClassic = current
                synchronized(lock) {
                    check(valid()) { "Photo command ownership expired" }
                    attempt = current
                    current.start()
                }
                val bytes = try {
                    withTimeoutOrNull(timeoutMs) { current.result.await() }
                } finally {
                    synchronized(lock) { attempt = null }
                }
                check(valid()) { "Photo command ownership expired" }
                if (bytes != null && decode(bytes)) {
                    onImage?.invoke()
                    return bytes
                }
                Log.w(TAG, "attempt=${number + 1} failed ${current.summary()}")
                // Keep the SAME raw handler while draining; it never chains discarded packets.
                // A tail arriving during retry cannot start an attempt: only index zero can.
                if (number == 0) check(drain { synchronized(lock) { lastPacketAt } }) {
                    "Glasses thumbnail transfer did not become idle"
                }
            }
            error("Glasses thumbnail transfer timed out or returned an invalid image (${lastClassic?.summary() ?: "packets=0/-1, bytes=0, aborted=false"})")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw HeyCyanThumbnailTransferException(error.message ?: "Glasses thumbnail transfer failed", error)
        } finally {
            synchronized(lock) { attempt = null }
            withContext(NonCancellable) {
                try { drain { synchronized(lock) { lastPacketAt } } }
                finally { synchronized(lock) { transport.detach() } }
            }
        }
    }

    private fun newAttempt() = Attempt(ahead.coerceIn(1, 8), resume, clock, onProgress) { index ->
        check(valid()) { "Photo command ownership expired" }
        transport.request(index)
    }

    /** Waits for the image while packets keep coming; null after [stallMs] without one, or the cap. */
    private suspend fun awaitProgress(
        current: Attempt,
        startedAt: Long,
        stallMs: Long = STALL_MS,
        lastPacket: () -> Long,
    ): ByteArray? {
        while (true) {
            withTimeoutOrNull(100) { current.result.await() }
            if (current.result.isCompleted) return current.result.await()
            val now = clock()
            if (now - maxOf(startedAt, lastPacket()) >= stallMs) return null
            val cap = HARD_CAP_BASE_MS + PER_PACKET_CAP_MS * maxOf(current.totalCount, 40)
            if (now - startedAt >= cap) return null
        }
    }

    private suspend fun drain(lastPacket: () -> Long): Boolean {
        val started = clock()
        // Require a full quiet window after closing, even if the last packet was old.
        while (clock() - maxOf(started, lastPacket()) < quietMs) {
            if (clock() - started >= drainLimitMs) return false
            delay(minOf(quietMs, 50))
        }
        return true
    }

    private class Attempt(
        private val ahead: Int,
        private val tolerant: Boolean,
        private val clock: () -> Long,
        private val onProgress: ((Int, Int, Long) -> Unit)?,
        val request: (Int) -> Unit,
    ) {
        var result = CompletableDeferred<ByteArray?>()
            private set
        val bytes = ByteArrayOutputStream()
        var nextIndex = 0
        var totalCount = -1
            private set
        /** The glasses answered "count = 0": their transfer session ended, so restart from 0. */
        var aborted = false
            private set
        private var requested = -1
        private var startedAt = 0L

        fun start() {
            startedAt = clock()
            requested = nextIndex
            request(nextIndex)
        }

        fun rearm() {
            result = CompletableDeferred()
        }

        /** This attempt's last state, for the failure message the Live screen parses (`packets=…`). */
        fun summary(): String = "packets=$nextIndex/$totalCount, bytes=${bytes.size()}, aborted=$aborted"

        /** Nothing at all came back: no packet, no count, no bytes — the signature of AQC firmware. */
        val sawNothing: Boolean
            get() = nextIndex == 0 && totalCount == -1 && bytes.size() == 0 && !aborted

        fun accept(frame: ByteArray) {
            if (result.isCompleted) return
            if (frame.size < 11) { result.complete(null); return }
            val count = u16(frame, 7)
            val index = u16(frame, 9)
            Log.i(TAG, "packet index=$index total=$count expected=$nextIndex payloadBytes=${frame.size - 11} t=+${clock() - startedAt}ms")
            // Discard late tails from a previous attempt, without issuing another request.
            if (nextIndex == 0 && index != 0) return
            if (count == 0) { aborted = true; result.complete(null); return }
            if (index < nextIndex) return // Duplicate already accepted packet.
            if (index != nextIndex || index >= count || (totalCount != -1 && totalCount != count) ||
                frame.size == 11 || bytes.size() + frame.size - 11 > MAX_BYTES
            ) {
                // Resuming transfers wait for the missing packet instead of failing the attempt.
                if (tolerant && index > nextIndex && index < count && totalCount == count) return
                result.complete(null); return
            }
            totalCount = count
            bytes.write(frame, 11, frame.size - 11)
            nextIndex++
            onProgress?.let { report -> runCatching { report(nextIndex, totalCount, (clock() - startedAt) / nextIndex) } }
            if (nextIndex == totalCount) { result.complete(bytes.toByteArray()); return }
            try {
                val last = minOf(nextIndex + ahead - 1, totalCount - 1)
                while (requested < last) request(++requested)
            } catch (error: Exception) { result.completeExceptionally(error) }
        }

        private fun u16(data: ByteArray, offset: Int) =
            (data[offset].toInt() and 255) or ((data[offset + 1].toInt() and 255) shl 8)
    }

    /** Replace only FD's handler; leave control, audio and notification slots alone. */
    internal class SdkTransport : Transport {
        private val sdk = LargeDataHandler.getInstance()
        // The AAR exposes the response map but keeps its packet-request helper private.
        // Reuse its exact framing/queue/MTU logic rather than inventing a parallel BLE writer.
        private val requestPacket = LargeDataHandler::class.java
            .getDeclaredMethod("syncPictureThumbnails", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
        private var handler: ILargeDataResponse<PictureThumbnailsResponse>? = null

        override fun attach(callback: (ByteArray) -> Unit) {
            val owned = ILargeDataResponse<PictureThumbnailsResponse> { opcode, response ->
                if (opcode and 255 == 0xFD) callback(response.subData)
            }
            check(sdk.respMap.putIfAbsent(-3, owned) == null) { "Thumbnail response slot is already owned" }
            handler = owned
        }

        override fun request(index: Int) { requestPacket.invoke(sdk, index) }

        override fun detach() {
            handler?.let { sdk.respMap.remove(-3, it) }
            handler = null
        }
    }

    private companion object {
        const val TAG = "HeyCyanThumbnail"
        const val MAX_BYTES = 4 * 1024 * 1024
        const val RESUME_ATTEMPTS = 4
        /**
         * P23: a little over the glasses' own 3 s transfer timeout. The earlier 2 s stall window gave
         * up on a single slow packet gap on a crowded 2.4 GHz band, discarding a still the glasses had
         * already taken and making the next utterance fire the shutter again.
         */
        const val STALL_MS = 3_500L
        /** P25: after an attempt came back with no packet at all, the next one gets this long only. */
        const val STALL_MS_AFTER_EMPTY = 1_500L
        /** P25: this many empty attempts is AQC firmware, not a slow link (was RESUME_ATTEMPTS = 4). */
        const val EMPTY_ATTEMPTS = 2
        const val HARD_CAP_BASE_MS = 3_000L
        /** P23: one packet is 20–200 bytes of BLE payload; 600 ms cut off slow-but-alive transfers. */
        const val PER_PACKET_CAP_MS = 1_000L
    }
}
