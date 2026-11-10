package com.paddynet.app

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.ImageViewCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText

/** Three short welcome pages, shown once on first launch. The last page asks for the user's name. */
class OnboardingActivity : AppCompatActivity() {

    private class Page(val icon: Int, val tinted: Boolean, val title: Int, val body: Int)

    private val pages = listOf(
        Page(R.drawable.ic_logo, false, R.string.onboarding_title_1, R.string.onboarding_body_1),
        Page(R.drawable.ic_camera, true, R.string.onboarding_title_2, R.string.onboarding_body_2),
        Page(R.drawable.ic_shield, true, R.string.onboarding_title_3, R.string.onboarding_body_3),
    )
    private var index = 0

    private lateinit var content: View
    private lateinit var dots: LinearLayout
    private lateinit var nextButton: MaterialButton
    private lateinit var nameInput: TextInputEditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_onboarding)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(v.paddingLeft, bars.top, v.paddingRight, bars.bottom)
            insets
        }

        content = findViewById(R.id.pageContent)
        dots = findViewById(R.id.dots)
        nextButton = findViewById(R.id.nextButton)
        nameInput = findViewById(R.id.nameInput)
        nameInput.setText(Prefs.userName(this))

        val size = (8 * resources.displayMetrics.density).toInt()
        repeat(pages.size) {
            dots.addView(View(this).apply {
                setBackgroundResource(R.drawable.bg_dot)
                layoutParams = LinearLayout.LayoutParams(size, size).apply { marginStart = size / 2; marginEnd = size / 2 }
            })
        }

        index = savedInstanceState?.getInt(STATE_INDEX) ?: 0
        bindPage()

        findViewById<View>(R.id.skipButton).setOnClickListener { complete() }
        nextButton.setOnClickListener {
            if (index == pages.lastIndex) complete() else showPage(index + 1)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_INDEX, index)
    }

    /** Slides the old page out and the new one in. */
    private fun showPage(newIndex: Int) {
        val shift = 40 * resources.displayMetrics.density
        content.animate().alpha(0f).translationX(-shift).setDuration(140).withEndAction {
            index = newIndex
            bindPage()
            content.translationX = shift
            content.animate().alpha(1f).translationX(0f).setDuration(200).start()
        }.start()
    }

    private fun bindPage() {
        val page = pages[index]
        val primary = ContextCompat.getColor(this, R.color.pn_primary)
        findViewById<ImageView>(R.id.pageIcon).apply {
            setImageResource(page.icon)
            ImageViewCompat.setImageTintList(this, if (page.tinted) ColorStateList.valueOf(primary) else null)
        }
        findViewById<TextView>(R.id.pageTitle).setText(page.title)
        findViewById<TextView>(R.id.pageBody).setText(page.body)
        val last = index == pages.lastIndex
        findViewById<View>(R.id.nameLayout).visibility = if (last) View.VISIBLE else View.GONE
        findViewById<View>(R.id.skipButton).visibility = if (last) View.INVISIBLE else View.VISIBLE
        nextButton.setText(if (last) R.string.onboarding_start else R.string.onboarding_next)

        val inactive = ContextCompat.getColor(this, R.color.pn_outline)
        for (i in 0 until dots.childCount) {
            ViewCompat.setBackgroundTintList(
                dots.getChildAt(i), ColorStateList.valueOf(if (i == index) primary else inactive)
            )
        }
    }

    private fun complete() {
        val name = nameInput.text?.toString().orEmpty()
        if (name.isNotBlank()) Prefs.setProfile(this, name, Prefs.area(this))
        Prefs.setOnboarded(this)
        finish()
    }

    companion object {
        private const val STATE_INDEX = "page"
    }
}
