package com.paddynet.app

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Map of the user's own geotagged scans (OpenStreetMap, no API key). This is local data only,
 * not official outbreak information.
 */
class OutbreakActivity : AppCompatActivity() {

    private lateinit var map: MapView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Keep the tile cache in app-private storage and identify the app to the tile server
        Configuration.getInstance().apply {
            load(applicationContext, getSharedPreferences("osmdroid", MODE_PRIVATE))
            userAgentValue = packageName
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
        }

        setContentView(R.layout.activity_outbreak)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        map = findViewById(R.id.mapView)
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.controller.setZoom(6.0)
        map.controller.setCenter(GeoPoint(4.2, 102.0)) // Peninsular Malaysia until we have scans

        buildLegend()
        lifecycleScope.launch { loadScans() }
    }

    private suspend fun loadScans() {
        val all = withContext(Dispatchers.IO) { AppDatabase.get(this@OutbreakActivity).diagnosisDao().getAll() }
        val tagged = all.filter { it.latitude != null && it.longitude != null }
        val normal = PaddyClassifier.LABELS[DiseaseInfo.NORMAL_INDEX]
        val diseased = tagged.count { it.label != normal }

        findViewById<TextView>(R.id.summaryText).text =
            getString(R.string.outbreak_summary_fmt, tagged.size, diseased)
        findViewById<View>(R.id.emptyText).visibility = if (tagged.isEmpty()) View.VISIBLE else View.GONE

        val alert = OutbreakAnalyzer.find(all)
        findViewById<TextView>(R.id.alertText).text = if (alert == null) {
            getString(R.string.outbreak_none)
        } else {
            getString(
                R.string.outbreak_alert_fmt,
                DiseaseInfo.nameForLabel(this, alert.label),
                alert.count,
                OutbreakAnalyzer.RADIUS_M,
                OutbreakAnalyzer.WINDOW_DAYS,
            )
        }

        val dateFormat = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault())
        val points = ArrayList<GeoPoint>()
        for (scan in tagged) {
            val point = GeoPoint(scan.latitude!!, scan.longitude!!)
            points.add(point)
            val classIndex = PaddyClassifier.LABELS.indexOf(scan.label).coerceAtLeast(0)
            map.overlays.add(
                Marker(map).apply {
                    position = point
                    icon = dot(DiseaseInfo.color(this@OutbreakActivity, classIndex))
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    title = DiseaseInfo.name(this@OutbreakActivity, classIndex)
                    subDescription = "%.0f%% · %s".format(scan.confidence * 100, dateFormat.format(Date(scan.timestamp)))
                }
            )
        }
        map.invalidate()

        if (points.size == 1) {
            map.controller.setZoom(16.0)
            map.controller.setCenter(points[0])
        } else if (points.size > 1) {
            map.post { map.zoomToBoundingBox(BoundingBox.fromGeoPoints(points), true, 120) }
        }
    }

    private fun dot(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke(4, Color.WHITE)
        setSize(44, 44)
    }

    private fun buildLegend() {
        val legend = findViewById<LinearLayout>(R.id.legend)
        for (i in 0 until DiseaseInfo.count()) {
            legend.addView(
                TextView(this).apply {
                    text = "● " + DiseaseInfo.name(this@OutbreakActivity, i)
                    setTextColor(DiseaseInfo.color(this@OutbreakActivity, i))
                    textSize = 12f
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
    }

    override fun onPause() {
        super.onPause()
        map.onPause()
    }
}
