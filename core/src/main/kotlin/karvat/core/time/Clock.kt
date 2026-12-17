package karvat.core.time

/** Monotonic or wall-clock time source in milliseconds, injectable for deterministic tests. */
interface Clock {
    fun now(): Long
}

/** Production clock backed by the device system time. */
class SystemTimeClock : Clock {
    override fun now(): Long = System.currentTimeMillis()
}

/** Controllable clock for deterministic unit tests of turning schedules and timers. */
class FakeClock(start: Long = 0L) : Clock {
    private var currentMs: Long = start

    override fun now(): Long = currentMs

    /** Moves the fake clock forward by [ms] milliseconds. */
    fun advance(ms: Long) {
        require(ms >= 0L) { "Cannot advance clock by negative duration: $ms" }
        currentMs += ms
    }
}
