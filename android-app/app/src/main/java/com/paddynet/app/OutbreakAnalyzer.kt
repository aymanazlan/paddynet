package com.paddynet.app

import android.location.Location

/**
 * A possible outbreak: [count] scans of the same disease close together in the last [OutbreakAnalyzer.WINDOW_DAYS] days.
 * With exact locations it is a 1 km circle around [latitude]/[longitude]; with "Area only" scans it is a [district]
 * ("Kuala Muda, Kedah").
 * [endsAt] is when it disappears by itself if no new scans come in.
 */
class OutbreakAlert(
    val label: String,
    val count: Int,
    val endsAt: Long,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val district: String? = null,
) {
    val isCircle: Boolean get() = latitude != null && longitude != null
}

/**
 * Looks for clusters in the user's own scans: at least [MIN_SCANS] scans of the same disease
 * within [RADIUS_M] metres of each other (exact locations), or in the same district ("Area only"),
 * during the last [WINDOW_DAYS] days. Scans the model is not sure about
 * (below [PaddyClassifier.LOW_CONFIDENCE]) do not count. This is a local hint, not official outbreak data.
 */
object OutbreakAnalyzer {
    const val MIN_SCANS = 3
    const val RADIUS_KM = 1
    const val RADIUS_M = RADIUS_KM * 1000
    const val WINDOW_DAYS = 14
    private const val WEEK_MS = 7 * 24L * 60 * 60 * 1000
    const val WINDOW_MS = WINDOW_DAYS * 24L * 60 * 60 * 1000

    /** False for "Not sure, retake" results, which are too weak to count towards an outbreak. */
    fun isSure(scan: Diagnosis): Boolean = scan.confidence >= PaddyClassifier.LOW_CONFIDENCE

    /** Scans with a disease the model is sure about, in the last 7 days. */
    fun diseasedThisWeek(scans: List<Diagnosis>, now: Long = System.currentTimeMillis()): Int {
        val normal = PaddyClassifier.LABELS[DiseaseInfo.NORMAL_INDEX]
        return scans.count { it.timestamp >= now - WEEK_MS && it.label != normal && isSure(it) }
    }

    /** The biggest alert, for the Home card. */
    fun find(scans: List<Diagnosis>, now: Long = System.currentTimeMillis()): OutbreakAlert? =
        findAll(scans, now).maxByOrNull { it.count }

    /** Every alert, biggest first: circles from exact locations, then districts not already covered by a circle. */
    fun findAll(scans: List<Diagnosis>, now: Long = System.currentTimeMillis()): List<OutbreakAlert> {
        val normal = PaddyClassifier.LABELS[DiseaseInfo.NORMAL_INDEX]
        val recent = scans.filter { it.timestamp >= now - WINDOW_MS && it.label != normal && isSure(it) }
        val alerts = ArrayList<OutbreakAlert>()

        for ((label, group) in recent.filter { it.latitude != null && it.longitude != null }.groupBy { it.label }) {
            // Take the biggest cluster, remove its scans, and look again, so two far-apart fields give two circles
            val left = group.toMutableList()
            while (true) {
                val center = left.maxByOrNull { c -> left.count { distanceMetres(c, it) <= RADIUS_M } } ?: break
                val members = left.filter { distanceMetres(center, it) <= RADIUS_M }
                if (members.size < MIN_SCANS) break
                alerts.add(
                    OutbreakAlert(
                        label, members.size, endsAt(members),
                        latitude = center.latitude, longitude = center.longitude, district = center.areaName,
                    )
                )
                left.removeAll(members)
            }
        }

        val covered = alerts.map { it.label to it.district }.toSet()
        for ((key, group) in recent.filter { it.areaName != null }.groupBy { it.label to it.areaName }) {
            if (group.size >= MIN_SCANS && key !in covered) {
                alerts.add(OutbreakAlert(key.first, group.size, endsAt(group), district = key.second))
            }
        }
        return alerts.sortedByDescending { it.count }
    }

    /** The alert lasts until fewer than [MIN_SCANS] of its scans are inside the window. */
    private fun endsAt(members: List<Diagnosis>): Long =
        members.map { it.timestamp }.sortedDescending()[MIN_SCANS - 1] + WINDOW_MS

    private fun distanceMetres(a: Diagnosis, b: Diagnosis): Float {
        val result = FloatArray(1)
        Location.distanceBetween(a.latitude!!, a.longitude!!, b.latitude!!, b.longitude!!, result)
        return result[0]
    }
}
