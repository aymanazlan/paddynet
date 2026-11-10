package com.paddynet.app

import android.content.Context
import androidx.core.content.ContextCompat

/** Localised names, notes and colours for each class, in the same order as PaddyClassifier.LABELS. */
object DiseaseInfo {
    const val NORMAL_INDEX = 3

    private val nameRes = intArrayOf(R.string.class_0, R.string.class_1, R.string.class_2, R.string.class_3)
    private val infoRes =
        intArrayOf(R.string.disease_info_0, R.string.disease_info_1, R.string.disease_info_2, R.string.disease_info_3)

    // Day and dark-mode shades live in values/colors.xml and values-night/colors.xml
    private val colorRes =
        intArrayOf(R.color.disease_blb, R.color.disease_blast, R.color.disease_brown_spot, R.color.disease_normal)

    private val tintRes = intArrayOf(
        R.color.disease_blb_tint, R.color.disease_blast_tint, R.color.disease_brown_spot_tint, R.color.disease_normal_tint
    )
    private val pathogenRes = intArrayOf(R.string.pathogen_0, R.string.pathogen_1, R.string.pathogen_2, R.string.pathogen_3)
    private val symptomRes = intArrayOf(R.string.symptom_0, R.string.symptom_1, R.string.symptom_2, R.string.symptom_3)

    fun count(): Int = nameRes.size

    fun name(context: Context, index: Int): String = context.getString(nameRes[index])

    /** The database stores the English label; this turns it into the name shown in the current language. */
    fun nameForLabel(context: Context, label: String): String {
        val index = PaddyClassifier.LABELS.indexOf(label)
        return if (index >= 0) name(context, index) else label
    }

    fun info(context: Context, index: Int): String = context.getString(infoRes[index])

    fun color(context: Context, index: Int): Int = ContextCompat.getColor(context, colorRes[index])

    /** Soft background shade that goes with color(): used for result cards and tags. */
    fun tint(context: Context, index: Int): Int = ContextCompat.getColor(context, tintRes[index])

    fun pathogen(context: Context, index: Int): String = context.getString(pathogenRes[index])

    fun symptom(context: Context, index: Int): String = context.getString(symptomRes[index])
}
