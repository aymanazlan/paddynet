package com.paddynet.app

import android.content.Context
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

/**
 * Rough disease pressure from the weather, so farmers know when to check their field.
 * Rules follow the conditions that favour each disease in the IRRI Rice Knowledge Bank:
 * - Blast: long leaf wetness (humidity 90%+) with mild temperatures, 20-28 °C.
 * - Brown Spot: humidity above about 89% with 25-30 °C.
 * - Bacterial Leaf Blight: warm days (25-34 °C) with heavy rain or strong wind, which spread the bacteria.
 * It is a guide only: it says nothing about whether a plant is infected.
 */
object DiseaseRisk {

    /** The saved forecast is too old, so the risk is unknown (not low). */
    const val NO_DATA = -1
    const val LOW = 0
    const val MEDIUM = 1
    const val HIGH = 2

    /** [index] is the class index in PaddyClassifier.LABELS. */
    data class Risk(val index: Int, val level: Int, val reason: String)

    private const val BLB = 0
    private const val BLAST = 1
    private const val BROWN_SPOT = 2

    /** Looks at the last 24 hours and the next 48 hours (and the next 3 days for rain and wind). */
    fun assess(context: Context, data: Weather.Data): List<Risk> {
        val now = System.currentTimeMillis() / 1000
        val window = data.hours.filter { it.time in (now - 24 * 3600)..(now + 48 * 3600) }
        if (Weather.isExpired(data) || window.isEmpty()) {
            val reason = context.getString(R.string.risk_no_data_reason)
            return listOf(BLAST, BROWN_SPOT, BLB).map { Risk(it, NO_DATA, reason) }
        }

        val blastHours = window.count { it.humidity >= 90 && it.temp in 20.0..28.0 }
        val blast = Risk(
            BLAST,
            level(blastHours, medium = 5, high = 10),
            context.getString(R.string.risk_humid_hours, blastHours, 20, 28),
        )

        val spotHours = window.count { it.humidity >= 89 && it.temp in 25.0..30.0 }
        val spot = Risk(
            BROWN_SPOT,
            level(spotHours, medium = 6, high = 12),
            context.getString(R.string.risk_humid_hours, spotHours, 25, 30),
        )

        val next3 = Weather.upcomingDays(data).take(3)
        val rain = next3.maxOfOrNull { it.rainMm } ?: 0.0
        val wind = next3.maxOfOrNull { it.windMaxKmh } ?: 0.0
        val warm = next3.any { it.max in 25.0..34.0 }
        val blbLevel = when {
            warm && (rain >= 20 || wind >= 30) -> HIGH
            warm && rain >= 10 -> MEDIUM
            else -> LOW
        }
        val blb = Risk(
            BLB,
            blbLevel,
            context.getString(R.string.risk_rain_wind, rain.roundToInt(), wind.roundToInt()),
        )

        return listOf(blast, spot, blb).sortedByDescending { it.level }
    }

    private fun level(hours: Int, medium: Int, high: Int) = when {
        hours >= high -> HIGH
        hours >= medium -> MEDIUM
        else -> LOW
    }

    fun levelName(context: Context, level: Int): String = context.getString(
        when (level) {
            HIGH -> R.string.risk_high
            MEDIUM -> R.string.risk_medium
            NO_DATA -> R.string.risk_no_data
            else -> R.string.risk_low
        }
    )

    /** Text colour and pill colour for a level: red for high, gold for medium, green for low, grey for no data. */
    fun colors(context: Context, level: Int): Pair<Int, Int> = when (level) {
        HIGH -> DiseaseInfo.color(context, BLAST) to DiseaseInfo.tint(context, BLAST)
        MEDIUM -> ContextCompat.getColor(context, R.color.risk_medium_text) to
            ContextCompat.getColor(context, R.color.risk_medium_bg)
        NO_DATA -> ContextCompat.getColor(context, R.color.pn_on_surface_variant) to
            ContextCompat.getColor(context, R.color.pn_outline_variant)
        else -> DiseaseInfo.color(context, DiseaseInfo.NORMAL_INDEX) to DiseaseInfo.tint(context, DiseaseInfo.NORMAL_INDEX)
    }
}
