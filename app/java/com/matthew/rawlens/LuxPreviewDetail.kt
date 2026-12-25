// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

/** Keep preview detail independent of metering, exposure and stored images. */
internal object LuxPreviewDetail {
    // Limit temporary 16-bit RGGB attachments on larger or unusual streams.
    private const val MAX_LINEAR = 2304
    fun linearEdge(w: Int, h: Int, output: Int, photo: Boolean): Int {
        if (!photo || output != VfResolution.MAX) return output
        val size = maxOf(w, h)
        val bin = if (size > 6000) 4 else 2
        val edge = (size + bin - 1) / bin
        return if (edge in (output + 1)..MAX_LINEAR) edge else output
    }

    // Keep metering stable and raise only the RAW photo surface limit.
    const val PRESENT_MAX = 1920
    fun presentEdge(edge: Int, limited: Boolean, appSaver: Boolean = false) =
        if (edge == VfResolution.MAX && !limited && !appSaver) PRESENT_MAX else edge

    // The camera request and exposure meter use the original geometry. A
    // step of four produces a 1024 x 768 preview from the 4K RAW10 input.
    fun appSaverCells(geo: VfQuadGeometry, enabled: Boolean, stride: Int, es3: Boolean) =
        enabled && es3 && stride == 2 && geo.step == 4 && geo.width in 1..VfResolution.MAX &&
            geo.height in 1..VfResolution.MAX

    // A user-selected low preset stays saved. The app saver and the diagnostic
    // comparison override only the render target, never the exposure grid.
    fun renderEdge(edge: Int, overridePreview: Boolean, restricted: Boolean) =
        if (overridePreview && !restricted) VfResolution.MAX else edge

    fun label(edge: Int) = when (edge) {
        VfResolution.MIN -> "Low"
        VfResolution.MID -> "Standard"
        VfResolution.HIGH -> "Balanced"
        else -> "High"
    }

    fun nativeCells(geo: VfQuadGeometry, enabled: Boolean, stride: Int, es3: Boolean) =
        enabled && es3 && stride == 2 && geo.step == 2 &&
            maxOf(geo.width,geo.height) in 1..MAX_LINEAR && geo.width.toLong()*geo.height <= 3_600_000L

    /** Centre crop in sensor UVs, after rotation/mirroring, before resampling. */
    fun sample(u: Float, zoom: Float) = .5f + (u - .5f) / zoom

    // Doubling a 27 ms conversion denies even a 20 fps stream. Leave a
    // quarter of each period for callbacks, retaining the slow-device backoff.
    fun interval(floor: Long, cost: Long, densePhoto: Boolean) = maxOf(floor,
        if (densePhoto && cost < 34L) (cost * 4L + 2L) / 3L else cost * 2L)

    /** Arrival cadence from RAW sensor timestamps. No allocation per frame.
     * Session reset and updates hold the existing VF lock. */
    class Cadence {
        private var start = 0L
        private var previous = 0L
        private var intervals = 0
        @Volatile var fps = 0f
            private set
        fun reset() {
            start = 0L
            previous = 0L
            intervals = 0
            fps = 0f
        }
        fun frame(nanos: Long) {
            if (nanos <= 0L || nanos <= previous || nanos - previous > 1_000_000_000L) reset()
            if (nanos <= 0L) return
            previous = nanos
            if (start == 0L) { start = nanos; return }
            intervals++
            val elapsed = nanos - start
            if (elapsed < 500_000_000L) return
            fps = intervals * 1_000_000_000f / elapsed
            start = nanos
            intervals = 0
        }
    }

    fun maskEdge(zoom: Float, busy: Boolean) = when {
        busy -> 640
        zoom > 1f -> 1280
        else -> 1200
    }

    /** Main thread. Drop one tier at a time after repeated missed deadlines. */
    class MaskBudget {
        private var late = 0
        private var mediumUntil = 0L
        private var lowUntil = 0L
        fun edge(zoom: Float, powerSaving: Boolean, now: Long) = when {
            powerSaving || now < lowUntil -> 640
            now < mediumUntil -> 960
            else -> maskEdge(zoom, false)
        }
        fun complete(edge: Int, elapsed: Long, limit: Long, now: Long) {
            late = if (edge > 640 && elapsed > limit) late + 1 else 0
            if (late < 3) return
            late = 0
            if (edge > 960) mediumUntil = now + 5_000L
            else {
                lowUntil = now + 5_000L
                mediumUntil = lowUntil + 5_000L
            }
        }
    }

    /** GL worker owns the counter. Never react to one cold start or delayed swap. */
    class Load {
        private var delayed = 0
        @Volatile private var retryAt = 0L
        fun available(now: Long) = now >= retryAt
        fun drawn(now: Long, cost: Long, high: Boolean) {
            delayed = if (high && cost >= 34L) delayed + 1 else 0
            if (delayed >= 5) {
                retryAt = now + 10_000L
                delayed = 0
            }
        }
    }
}
