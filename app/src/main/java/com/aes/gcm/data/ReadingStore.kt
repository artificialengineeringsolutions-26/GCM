package com.aes.gcm.data

/** A stored reading that is not shown, and what the phone's clock said when it was taken off the screen. */
data class SetAside(val reading: Reading, val clockMs: Long)

/** What the app knows about the phone's clock, and what follows from it for the stored readings. It outlives the app. */
internal data class Look(
    /** The clock, and the time since the phone was started, when the stored readings were last gone through. */
    val clockMs: Long,
    val elapsedMs: Long,
    /** How often the phone was started. With another number here, [elapsedMs] says nothing. */
    val boot: Int,
    /** Only a reading dated from here on can be the current one. 0: any. */
    val fromMs: Long = 0L,
    /** Up to here, a date from outside may still come from the clock as it was before. */
    val untilMs: Long = 0L,
    /** The clock is known to have been set back, not just possibly while the phone was off. */
    val changed: Boolean = false,
    /** The user said that no sensor is used on this phone any more. */
    val noSensor: Boolean = false,
)

/** What the repository needs from the phone's storage. [ReadingDb] is the real one; the tests use one in memory. */
internal interface ReadingStore {
    fun since(fromMs: Long): List<Reading>
    /** Whether a time is in doubt goes by the new reading, not by one that had the same time before. */
    fun insert(readings: List<Reading>)
    fun delete(timesMs: List<Long>)

    /** Dates the readings from [fromMs] on earlier by [byMs]. None is lost: one that would meet another moves on by a millisecond. Not those marked doubtful. */
    fun moveBack(fromMs: Long, byMs: Long)
    /** The same for the readings at [timesMs]. One that would meet another goes to the free millisecond before it. What is doubtful stays so. */
    fun moveBack(timesMs: List<Long>, byMs: Long)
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

    /** The user has seen that these are wrongly dated and hid the notice. Nothing happens to the readings. */
    fun hideNotice(timesMs: List<Long>)
    fun noticeHidden(): Set<Long>

    fun lastLook(): Look?
    fun noteLook(look: Look)

    /** Moves readings that were set aside and are not later than [limitMs] back. A reading already there wins. */
    fun putBack(limitMs: Long)
}
