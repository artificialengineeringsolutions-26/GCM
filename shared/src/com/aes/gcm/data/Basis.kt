package com.aes.gcm.data

/**
 * Which readings of a period its figures use: the chart's main series, Time in Range and anything worked out later.
 *
 * If the directly connected sensor gave any reading in the period, the figures use the sensor's readings only.
 * What came from other apps or an import is left out of them, and the screen says so. Without a sensor reading in the
 * period they use what there is, and the screen says what they rest on.
 */
class Basis(period: List<Reading>) {
    private val sensor = period.filter { it.source == ReadingSource.SENSOR }

    val used: List<Reading> = sensor.ifEmpty { period }

    /** In the period, but in no figure. Empty when there is no sensor reading to go by. */
    val leftOut: List<Reading> = if (sensor.isEmpty()) emptyList() else period.filter { it.source != ReadingSource.SENSOR }

    val restsOnSensor: Boolean get() = sensor.isNotEmpty()

    /** In plain words, or null when there is no reading at all. */
    val note: String? = when {
        period.isEmpty() -> null
        sensor.isNotEmpty() && leftOut.isEmpty() -> "From the sensor"
        sensor.isNotEmpty() -> "From the sensor. ${readings(leftOut.size)} from other sources left out."
        period.all { it.source == ReadingSource.IMPORTED } -> "Rests on imported readings, not on the sensor"
        period.all { it.source == ReadingSource.ANOTHER_APP } -> "Rests on readings from another app, not on the sensor"
        else -> "Rests on readings from other sources, not on the sensor"
    }

    private fun readings(n: Int) = if (n == 1) "1 reading" else "$n readings"
}
