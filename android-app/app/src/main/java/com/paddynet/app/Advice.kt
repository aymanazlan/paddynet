package com.paddynet.app

/** Which advice cards a result shows. A result below the limit never gets treatment steps for a disease. */
enum class Advice(val showsContact: Boolean, val showsRecheck: Boolean) {
    TREAT(showsContact = true, showsRecheck = true),
    KEEP_HEALTHY(showsContact = false, showsRecheck = false),
    NOT_SURE(showsContact = true, showsRecheck = false);

    companion object {
        fun of(top: Int, confidence: Float): Advice = when {
            confidence < PaddyClassifier.LOW_CONFIDENCE -> NOT_SURE
            top == DiseaseInfo.NORMAL_INDEX -> KEEP_HEALTHY
            else -> TREAT
        }
    }
}
