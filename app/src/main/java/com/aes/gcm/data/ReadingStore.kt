package com.aes.gcm.data

/** A stored reading that is not shown, and what the phone's clock said when it was taken off the screen. */
data class SetAside(val reading: Reading, val clockMs: Long)

/** What the repository needs from the phone's storage. [ReadingDb] is the real one; the tests use one in memory. */
internal interface ReadingStore {
    fun since(fromMs: Long): List<Reading>
    fun insert(readings: List<Reading>)
    fun delete(timesMs: List<Long>)

    /** Dates the readings of [source] from [fromMs] on earlier by [byMs]. None is lost: one that would meet another moves on by a millisecond. Not those marked doubtful. */
    fun moveBack(source: String, fromMs: Long, byMs: Long)
    fun deleteOlderThan(cutoffMs: Long)

    /** The newest stored time that is not later than [limitMs]. */
    fun newestUpTo(limitMs: Long): Long?

    /**
     * The start of the [n]th newest day (UTC) that holds a reading not later than [limitMs], or null when fewer
     * than [n] days hold one.
     */
    fun startOfNthNewestDay(n: Int, limitMs: Long): Long?

    /** The newest reading from the directly connected sensor that is not later than [limitMs], however old. With [sureOnly], not one marked doubtful. */
    fun newestSensor(limitMs: Long, sureOnly: Boolean): Long?

    /** Times of the readings from the directly connected sensor that are later than [limitMs]. They stay stored. */
    fun sensorLaterThan(limitMs: Long): List<Long>

    /** From now on [since] gives these readings with [Reading.doubtfulTime]. */
    fun markDoubtful(timesMs: List<Long>)

    /**
     * Moves readings later than [limitMs] out of the readings, into a list that is kept apart. [clockMs] is now.
     * Never those from the directly connected sensor.
     */
    fun setAsideLaterThan(limitMs: Long, clockMs: Long)
    fun setAside(): List<SetAside>

    /** What the phone's clock and the time since the phone was started said at the last look, or null. It outlives the app. */
    fun lastLook(): Pair<Long, Long>?
    fun noteLook(clockMs: Long, elapsedMs: Long)

    /** Moves readings that were set aside and are not later than [limitMs] back. A reading already there wins. */
    fun putBack(limitMs: Long)
}
