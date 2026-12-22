package com.paddynet.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Weak scans must not make an outbreak, and an old forecast must not be used for disease risk. */
class TrustRulesTest {
    private val now = 1_800_000_000_000L

    private fun scan(confidence: Float) = Diagnosis(
        imagePath = "", label = PaddyClassifier.LABELS[0], confidence = confidence, probabilities = "",
        usedTta = true, inferenceMs = 0, timestamp = now - 1000, district = "Kuala Muda", state = "Kedah",
    )

    @Test
    fun weakScanDoesNotCount() {
        assertTrue(OutbreakAnalyzer.findAll(listOf(scan(0.938f), scan(0.933f), scan(0.439f)), now).isEmpty())
    }

    @Test
    fun threeSureScansMakeAnAlert() {
        val alerts = OutbreakAnalyzer.findAll(listOf(scan(0.938f), scan(0.933f), scan(0.70f), scan(0.439f)), now)
        assertEquals(listOf(3), alerts.map { it.count })
    }

    @Test
    fun diseasedThisWeekSkipsHealthyWeakAndOld() {
        val healthy = scan(0.95f).copy(label = PaddyClassifier.LABELS[DiseaseInfo.NORMAL_INDEX])
        val old = scan(0.95f).copy(timestamp = now - 8 * 24 * 3_600_000L)
        assertEquals(1, OutbreakAnalyzer.diseasedThisWeek(listOf(scan(0.9f), scan(0.439f), healthy, old), now))
    }

    @Test
    fun weakResultNeverGetsTreatmentSteps() {
        for (i in PaddyClassifier.LABELS.indices) assertEquals(Advice.NOT_SURE, Advice.of(i, 0.699f))
        for (i in 0..2) assertEquals(Advice.TREAT, Advice.of(i, 0.70f))
        assertEquals(Advice.KEEP_HEALTHY, Advice.of(DiseaseInfo.NORMAL_INDEX, 0.70f))
        assertFalse(Advice.KEEP_HEALTHY.showsContact)
        assertFalse(Advice.NOT_SURE.showsRecheck)
    }

    @Test
    fun forecastExpiresAfterADay() {
        val current = Weather.Current(27.0, 34.0, 93, 0.0, 51, true, 5.0)
        fun data(hoursOld: Int) =
            Weather.Data(now - hoursOld * 3_600_000L, 28800, current, emptyList(), emptyList(), null, null)
        assertFalse(Weather.isExpired(data(23), now))
        assertTrue(Weather.isExpired(data(25), now))
    }
}
