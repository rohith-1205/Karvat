package karvat.app.camera

import java.util.concurrent.atomic.AtomicLong

/** Pure timing decision for whether a frame at [nowMs] should be processed. */
fun shouldProcessFrame(lastProcessedMs: Long?, nowMs: Long, intervalMs: Long): Boolean {
    if (lastProcessedMs == null) return true
    return nowMs - lastProcessedMs >= intervalMs
}

/** Stateful frame gate that allows at most one frame per [intervalMs]. */
class FrameThrottler(initialIntervalMs: Long) {
    private val intervalMs = AtomicLong(initialIntervalMs)
    private var lastProcessedMs: Long? = null

    fun setIntervalMs(newIntervalMs: Long) {
        intervalMs.set(newIntervalMs)
    }

    fun getIntervalMs(): Long = intervalMs.get()

    /** Returns true and advances the gate if [nowMs] satisfies the sample interval. */
    @Synchronized
    fun shouldProcess(nowMs: Long): Boolean {
        val allowed = shouldProcessFrame(lastProcessedMs, nowMs, intervalMs.get())
        if (allowed) {
            lastProcessedMs = nowMs
        }
        return allowed
    }
}
