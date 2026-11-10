package com.paddynet.app

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.ImageViewCompat

/**
 * Shared bottom bar (layout/view_bottom_nav.xml) for the four main tabs plus the raised Scan button.
 * The back stack stays as Home plus at most one other tab, so Back from any tab returns Home.
 */
object BottomNav {

    enum class Tab(
        val itemId: Int,
        val pillId: Int,
        val iconId: Int,
        val labelId: Int,
        val target: Class<out Activity>,
    ) {
        HOME(R.id.navHome, R.id.navHomePill, R.id.navHomeIcon, R.id.navHomeLabel, HomeActivity::class.java),
        HISTORY(R.id.navHistory, R.id.navHistoryPill, R.id.navHistoryIcon, R.id.navHistoryLabel, HistoryActivity::class.java),
        LIBRARY(R.id.navLibrary, R.id.navLibraryPill, R.id.navLibraryIcon, R.id.navLibraryLabel, LibraryActivity::class.java),
        PROFILE(R.id.navProfile, R.id.navProfilePill, R.id.navProfileIcon, R.id.navProfileLabel, ProfileActivity::class.java),
    }

    fun setup(activity: Activity, current: Tab) {
        val root = activity.findViewById<View>(R.id.main)
        val bar = activity.findViewById<View>(R.id.bottomNav)
        val barBottom = bar.paddingBottom
        // The bar reaches the screen edge; only its contents are lifted above the gesture area
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, 0)
            bar.setPadding(bar.paddingLeft, bar.paddingTop, bar.paddingRight, barBottom + bars.bottom)
            insets
        }

        val active = ContextCompat.getColor(activity, R.color.pn_primary)
        val inactive = ContextCompat.getColor(activity, R.color.pn_on_surface_variant)
        val bold = ResourcesCompat.getFont(activity, R.font.nunito_extrabold)
        val regular = ResourcesCompat.getFont(activity, R.font.nunito)
        for (tab in Tab.entries) {
            val selected = tab == current
            val color = if (selected) active else inactive
            activity.findViewById<View>(tab.pillId)
                .setBackgroundResource(if (selected) R.drawable.bg_nav_pill else 0)
            ImageViewCompat.setImageTintList(
                activity.findViewById<ImageView>(tab.iconId), ColorStateList.valueOf(color)
            )
            activity.findViewById<TextView>(tab.labelId).apply {
                setTextColor(color)
                typeface = if (selected) bold else regular
            }
            activity.findViewById<View>(tab.itemId).setOnClickListener {
                if (!selected) open(activity, current, tab)
            }
        }
        activity.findViewById<View>(R.id.navScan).setOnClickListener {
            activity.startActivity(Intent(activity, MainActivity::class.java))
        }
    }

    @Suppress("DEPRECATION")
    private fun open(activity: Activity, from: Tab, to: Tab) {
        val intent = Intent(activity, to.target)
        if (to == Tab.HOME) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        activity.startActivity(intent)
        if (from != Tab.HOME) activity.finish()
        // Tabs switch instantly, like a normal bottom bar
        activity.overridePendingTransition(0, 0)
    }
}
