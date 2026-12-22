package com.paddynet.app

import android.Manifest
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.infowindow.InfoWindow
import java.io.File
import java.text.DateFormat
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

        buildFilter()
        findViewById<View>(R.id.myLocationButton).setOnClickListener { showMyLocation() }
        lifecycleScope.launch { loadScans() }
    }

    // Loaded once, then drawn again whenever the disease filter changes
    private var allScans: List<Diagnosis> = emptyList()
    private var alerts: List<OutbreakAlert> = emptyList()
    private var loadedAt = 0L
    private var firstDraw = true
    /** Class indexes shown on the map; all four at the start. */
    private val shown = (0 until DiseaseInfo.count()).toMutableSet()
    private var meMarker: Marker? = null

    private val askLocation =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (LocationHelper.hasPermission(this)) {
                showMyLocation()
            } else {
                Toast.makeText(this, R.string.outbreak_need_location, Toast.LENGTH_LONG).show()
            }
        }

    private suspend fun loadScans() {
        allScans = withContext(Dispatchers.IO) { AppDatabase.get(this@OutbreakActivity).diagnosisDao().getAll() }
        loadedAt = System.currentTimeMillis()
        alerts = OutbreakAnalyzer.findAll(allScans, loadedAt)
        draw()
    }

    private fun labelIndex(label: String) = PaddyClassifier.LABELS.indexOf(label).coerceAtLeast(0)

    /** Draws the scans, circles and alert text for the diseases ticked in the filter. */
    private fun draw() {
        val scans = allScans.filter { labelIndex(it.label) in shown }
        val tagged = scans.filter { it.latitude != null && it.longitude != null }
        val areaOnly = scans.count { it.latitude == null && it.district != null }
        val normal = PaddyClassifier.LABELS[DiseaseInfo.NORMAL_INDEX]
        val diseased = tagged.count { it.label != normal && OutbreakAnalyzer.isSure(it) }
        val visibleAlerts = alerts.filter { labelIndex(it.label) in shown }

        var summary = getString(R.string.outbreak_summary_fmt, tagged.size, diseased)
        if (areaOnly > 0) summary += "\n" + getString(R.string.outbreak_area_only_fmt, areaOnly)
        findViewById<TextView>(R.id.summaryText).text = summary
        findViewById<View>(R.id.emptyText).visibility =
            if (allScans.none { it.latitude != null || it.district != null }) View.VISIBLE else View.GONE

        val dayFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
        findViewById<TextView>(R.id.alertText).text = if (visibleAlerts.isEmpty()) {
            getString(R.string.outbreak_none)
        } else {
            val lines = visibleAlerts.map { alert ->
                val name = DiseaseInfo.nameForLabel(this, alert.label)
                val until = dayFormat.format(Date(alert.endsAt))
                if (alert.isCircle) {
                    getString(R.string.outbreak_line_circle, name, alert.count, OutbreakAnalyzer.RADIUS_KM, until)
                } else {
                    getString(R.string.outbreak_line_district, name, alert.count, alert.district, until)
                }
            }
            getString(R.string.outbreak_alert_header, OutbreakAnalyzer.WINDOW_DAYS) + "\n" + lines.joinToString("\n")
        }

        InfoWindow.closeAllInfoWindowsOn(map)
        map.overlays.clear()

        // Circles. Overlapping ones must all stay visible, so: light fills first, then every outline on top.
        // Each disease has its own line pattern, and the outline drawn first is the thickest, so two circles
        // in the same place show as two rings instead of one hiding the other.
        val circles = visibleAlerts.filter { it.isCircle }.sortedByDescending { it.count }
        val density = resources.displayMetrics.density
        for (alert in circles) {
            val color = DiseaseInfo.color(this, labelIndex(alert.label))
            map.overlays.add(
                Polygon(map).apply {
                    setPoints(circlePoints(alert))
                    fillPaint.color = ColorUtils.setAlphaComponent(color, 0x1F)
                    outlinePaint.color = Color.TRANSPARENT
                    setInfoWindow(null)
                }
            )
        }
        circles.forEachIndexed { order, alert ->
            val index = labelIndex(alert.label)
            val color = DiseaseInfo.color(this, index)
            val width = (6f - 1.5f * order).coerceAtLeast(2.5f) * density
            map.overlays.add(
                Polygon(map).apply {
                    setPoints(circlePoints(alert))
                    fillPaint.color = Color.TRANSPARENT
                    outlinePaint.color = color
                    outlinePaint.strokeWidth = width
                    outlinePaint.isAntiAlias = true
                    outlinePaint.pathEffect = dashFor(index, density)
                    title = getString(R.string.outbreak_title_fmt, DiseaseInfo.nameForLabel(this@OutbreakActivity, alert.label))
                    snippet = getString(R.string.outbreak_until_fmt, dayFormat.format(Date(alert.endsAt)))
                }
            )
        }

        val dateFormat = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault())
        val points = ArrayList<GeoPoint>()
        // Old (faded) dots first, so new ones sit on top
        for (scan in tagged.sortedBy { it.timestamp }) {
            val point = GeoPoint(scan.latitude!!, scan.longitude!!)
            points.add(point)
            val classIndex = labelIndex(scan.label)
            // Scans that do not count (older than the alert window, or not sure) are faded
            val faded = scan.timestamp < loadedAt - OutbreakAnalyzer.WINDOW_MS || !OutbreakAnalyzer.isSure(scan)
            map.overlays.add(
                Marker(map).apply {
                    position = point
                    icon = dot(DiseaseInfo.color(this@OutbreakActivity, classIndex), faded = faded)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    title = DiseaseInfo.name(this@OutbreakActivity, classIndex)
                    subDescription = "%.0f%% · %s".format(scan.confidence * 100, dateFormat.format(Date(scan.timestamp)))
                }
            )
        }
        meMarker?.let { map.overlays.add(it) }
        map.invalidate()

        // Fit the map to the scans only the first time, so changing the filter does not jump around
        if (firstDraw) {
            firstDraw = false
            if (points.size == 1) {
                map.controller.setZoom(16.0)
                map.controller.setCenter(points[0])
            } else if (points.size > 1) {
                map.post { map.zoomToBoundingBox(BoundingBox.fromGeoPoints(points), true, 120) }
            }
        }
    }

    private fun circlePoints(alert: OutbreakAlert) =
        Polygon.pointsAsCircle(GeoPoint(alert.latitude!!, alert.longitude!!), OutbreakAnalyzer.RADIUS_M.toDouble())

    /** A different line for each disease: solid, long dash, short dash, dots. */
    private fun dashFor(index: Int, density: Float): DashPathEffect? = when (index) {
        0 -> DashPathEffect(floatArrayOf(14f * density, 6f * density), 0f)
        2 -> DashPathEffect(floatArrayOf(6f * density, 5f * density), 0f)
        DiseaseInfo.NORMAL_INDEX -> DashPathEffect(floatArrayOf(2f * density, 4f * density), 0f)
        else -> null
    }

    /** Zooms to where the phone is now. Shown on this phone only: it is not saved or sent. */
    private fun showMyLocation() {
        if (!LocationHelper.hasPermission(this)) {
            askLocation.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
            return
        }
        val button = findViewById<View>(R.id.myLocationButton)
        button.isEnabled = false
        Toast.makeText(this, R.string.outbreak_locating, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val here = LocationHelper.current(this@OutbreakActivity)
            button.isEnabled = true
            if (here == null) {
                Toast.makeText(this@OutbreakActivity, R.string.outbreak_location_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            val point = GeoPoint(here.first, here.second)
            val marker = meMarker ?: Marker(map).apply {
                icon = meDot()
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                title = getString(R.string.outbreak_you_are_here)
            }.also {
                meMarker = it
                map.overlays.add(it)
            }
            marker.position = point
            // Approximate location can be a few km off, so do not zoom in as far
            map.controller.animateTo(point, if (LocationHelper.hasPrecise(this@OutbreakActivity)) 16.0 else 13.0, 600L)
            map.invalidate()
        }
    }

    private fun meDot(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.rgb(0x1A, 0x73, 0xE8))
        setStroke(6, Color.WHITE)
        setSize(48, 48)
    }

    private fun dot(color: Int, faded: Boolean): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(if (faded) ColorUtils.setAlphaComponent(color, 0x59) else color)
        setStroke(4, if (faded) Color.argb(0x99, 0xFF, 0xFF, 0xFF) else Color.WHITE)
        setSize(if (faded) 32 else 44, if (faded) 32 else 44)
    }

    /** One chip per disease (with its colour). Untick a chip to hide that disease's dots, circles and alerts. */
    private fun buildFilter() {
        val group = findViewById<ChipGroup>(R.id.filterChips)
        for (i in 0 until DiseaseInfo.count()) {
            val chip = layoutInflater.inflate(R.layout.item_filter_chip, group, false) as Chip
            val color = DiseaseInfo.color(this, i)
            chip.text = DiseaseInfo.name(this, i)
            chip.isChecked = true
            chip.chipIcon = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setSize(24, 24)
            }
            chip.isChipIconVisible = true
            chip.setOnCheckedChangeListener { _, checked ->
                if (checked) shown.add(i) else shown.remove(i)
                draw()
            }
            group.addView(chip)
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
