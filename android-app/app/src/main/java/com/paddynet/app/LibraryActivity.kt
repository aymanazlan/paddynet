package com.paddynet.app

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.widget.ImageViewCompat

/** One card per class; tap a card to show the full cause, signs and advice. */
class LibraryActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_library)
        BottomNav.setup(this, BottomNav.Tab.LIBRARY)

        val container = findViewById<LinearLayout>(R.id.libraryContainer)
        for (i in 0 until DiseaseInfo.count()) {
            val card = layoutInflater.inflate(R.layout.item_disease, container, false)
            ViewCompat.setBackgroundTintList(
                card.findViewById(R.id.diseaseTile), ColorStateList.valueOf(DiseaseInfo.tint(this, i))
            )
            ImageViewCompat.setImageTintList(
                card.findViewById(R.id.diseaseIcon), ColorStateList.valueOf(DiseaseInfo.color(this, i))
            )
            card.findViewById<TextView>(R.id.diseaseName).text = DiseaseInfo.name(this, i)
            card.findViewById<TextView>(R.id.diseasePathogen).text = DiseaseInfo.pathogen(this, i)
            card.findViewById<TextView>(R.id.diseaseSymptom).text = DiseaseInfo.symptom(this, i)
            val info = card.findViewById<TextView>(R.id.diseaseInfo)
            info.text = DiseaseInfo.info(this, i)
            val photoBox = card.findViewById<View>(R.id.diseasePhotoBox)
            val photo = photoRes(i)
            if (photo != 0) {
                card.findViewById<View>(R.id.diseaseTile).clipToOutline = true
                card.findViewById<View>(R.id.diseaseIcon).visibility = View.GONE
                card.findViewById<ImageView>(R.id.diseaseThumb).apply {
                    setImageResource(photo)
                    visibility = View.VISIBLE
                }
                card.findViewById<ImageView>(R.id.diseasePhoto).setImageResource(photo)
            }
            val chevron = card.findViewById<ImageView>(R.id.diseaseChevron)
            card.setOnClickListener {
                val open = info.visibility != View.VISIBLE
                info.visibility = if (open) View.VISIBLE else View.GONE
                if (photo != 0) photoBox.visibility = info.visibility
                chevron.animate().rotation(if (open) 270f else 90f).setDuration(150).start()
            }
            container.addView(card)
        }
    }

    /**
     * Example photo from the Paddy Doctor dataset (res/drawable-nodpi/lib_*.jpg).
     * Looked up by name so the app still builds, with the icon, if a photo is missing.
     */
    @Suppress("DiscouragedApi")
    private fun photoRes(index: Int): Int {
        val name = PHOTOS.getOrNull(index) ?: return 0
        return resources.getIdentifier(name, "drawable", packageName)
    }

    private companion object {
        /** Same order as PaddyClassifier.LABELS. */
        val PHOTOS = listOf("lib_blb", "lib_blast", "lib_brown_spot", "lib_normal")
    }
}
