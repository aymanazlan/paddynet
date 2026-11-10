package com.paddynet.app

import android.location.Location

class OutbreakAlert(val label: String, val count: Int)

/**
 * Looks for a cluster in the user's own geotagged scans: at least [MIN_SCANS] scans of the same
 * disease within [RADIUS_M] metres of each other during the last [WINDOW_DAYS] days.
 * This is a local hint, not official outbreak data.
 */
object OutbreakAnalyzer {
    const val MIN_SCANS = 3
    const val RADIUS_M = 1000
    const val WINDOW_DAYS = 14

    fun find(scans: List<Diagnosis>, now: Long = System.currentTimeMillis()): OutbreakAlert? {
        val cutoff = now - WINDOW_DAYS * 24L * 60 * 60 * 1000
        val normal = PaddyClassifier.LABELS[DiseaseInfo.NORMAL_INDEX]
        val recent = scans.filter {
            it.latitude != null && it.longitude != null && it.timestamp >= cutoff && it.label != normal
        }

        var best: OutbreakAlert? = null
        for ((label, group) in recent.groupBy { it.label }) {
            for (center in group) {
                val n = group.count { distanceMetres(center, it) <= RADIUS_M }
                val current = best
                if (n >= MIN_SCANS && (current == null || n > current.count)) {
                    best = OutbreakAlert(label, n)
                }
            }
        }
        return best
    }

    private fun distanceMetres(a: Diagnosis, b: Diagnosis): Float {
        val result = FloatArray(1)
        Location.distanceBetween(a.latitude!!, a.longitude!!, b.latitude!!, b.longitude!!, result)
        return result[0]
    }
}
