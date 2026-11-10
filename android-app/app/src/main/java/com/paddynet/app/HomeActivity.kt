package com.paddynet.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Launcher screen: dashboard built from the scans saved on this phone, plus shortcuts. */
class HomeActivity : AppCompatActivity() {

    private lateinit var adapter: HistoryAdapter
    private var weatherBusy = false
    private lateinit var heroVideo: HeroVideo

    private val askLocationForWeather =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (LocationHelper.hasPermission(this)) {
                Prefs.setWeatherOn(this, true)
                updateWeather()
            } else {
                Toast.makeText(this, R.string.weather_need_location, Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_home)
        BottomNav.setup(this, BottomNav.Tab.HOME)

        bindNav(R.id.heroScanButton, MainActivity::class.java)
        heroVideo = HeroVideo(this, findViewById(R.id.heroCard), findViewById(R.id.heroVideo))
        bindNav(R.id.newsShortcut, NewsActivity::class.java)
        bindNav(R.id.mapShortcut, OutbreakActivity::class.java)
        bindNav(R.id.outbreakCard, OutbreakActivity::class.java)
        bindNav(R.id.avatarText, ProfileActivity::class.java)
        bindNav(R.id.seeAllText, HistoryActivity::class.java)
        bindNav(R.id.weatherOn, WeatherActivity::class.java)
        findViewById<View>(R.id.weatherTurnOn).setOnClickListener {
            if (LocationHelper.hasPermission(this)) {
                Prefs.setWeatherOn(this, true)
                updateWeather()
            } else {
                askLocationForWeather.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            }
        }

        // Quick light/dark switch; Profile also offers "System"
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        findViewById<ImageButton>(R.id.themeToggle).apply {
            setImageResource(if (isNight) R.drawable.ic_sun else R.drawable.ic_moon)
            setOnClickListener {
                Prefs.setThemeMode(
                    this@HomeActivity,
                    if (isNight) AppCompatDelegate.MODE_NIGHT_NO else AppCompatDelegate.MODE_NIGHT_YES,
                )
            }
        }

        adapter = HistoryAdapter(onClick = { d ->
            startActivity(
                Intent(this, ResultActivity::class.java).putExtra(ResultActivity.EXTRA_DIAGNOSIS_ID, d.id)
            )
        })
        findViewById<RecyclerView>(R.id.recentList).apply {
            layoutManager = LinearLayoutManager(this@HomeActivity)
            adapter = this@HomeActivity.adapter
        }

        showLastCrash()
        if (savedInstanceState == null) animateIn()
        if (!Prefs.onboarded(this)) startActivity(Intent(this, OnboardingActivity::class.java))

        val dao = AppDatabase.get(this).diagnosisDao()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                dao.observeAll().collect { render(it) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        heroVideo.onResume()
        // Profile may have changed
        val name = Prefs.userName(this)
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greeting = getString(
            when {
                hour < 12 -> R.string.greet_morning
                hour < 19 -> R.string.greet_afternoon
                else -> R.string.greet_evening
            }
        )
        findViewById<TextView>(R.id.greetingText).text =
            if (name.isEmpty()) greeting else getString(R.string.greet_with_name, greeting, name)
        findViewById<TextView>(R.id.avatarText).text =
            name.firstOrNull()?.uppercase() ?: "P"

        val today = SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date())
        // Profile area first, then the town from the weather, then the app's tagline
        val area = Prefs.area(this)
            .ifEmpty { Weather.cached(this)?.place.takeIf { Prefs.weatherOn(this) }.orEmpty() }
            .ifEmpty { getString(R.string.home_subtitle) }
        findViewById<TextView>(R.id.locationText).text = "$area · $today"
        updateWeather()
    }

    override fun onPause() {
        super.onPause()
        heroVideo.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        heroVideo.onDestroy()
    }

    /** Shows the saved weather at once, then fetches new weather if it is older than 30 minutes. */
    private fun updateWeather() {
        val on = Prefs.weatherOn(this) && LocationHelper.hasPermission(this)
        findViewById<View>(R.id.weatherOff).visibility = if (on) View.GONE else View.VISIBLE
        findViewById<View>(R.id.weatherOn).visibility = if (on) View.VISIBLE else View.GONE
        if (!on) return
        val cached = Weather.cached(this)
        showWeather(cached)
        if (!Weather.isFresh(cached) && !weatherBusy) {
            weatherBusy = true
            lifecycleScope.launch {
                val fresh = Weather.refresh(this@HomeActivity)
                if (fresh != null) {
                    showWeather(fresh)
                } else if (cached == null) {
                    findViewById<TextView>(R.id.weatherDesc).setText(R.string.weather_offline_short)
                }
                weatherBusy = false
            }
        }
    }

    private fun showWeather(data: Weather.Data?) {
        val risk = findViewById<TextView>(R.id.weatherRisk)
        if (data == null) {
            findViewById<TextView>(R.id.weatherTemp).text = "–"
            findViewById<TextView>(R.id.weatherDesc).setText(R.string.weather_loading)
            findViewById<TextView>(R.id.weatherMeta).text = ""
            risk.visibility = View.GONE
            return
        }
        val now = data.current
        findViewById<ImageView>(R.id.weatherIcon).setImageResource(Weather.icon(now.code, now.isDay))
        findViewById<TextView>(R.id.weatherTemp).text = getString(R.string.wx_degrees, now.temp.roundToInt())
        findViewById<TextView>(R.id.weatherDesc).text = Weather.describe(this, now.code)
        findViewById<TextView>(R.id.weatherMeta).text =
            getString(R.string.wx_meta_short, now.feelsLike.roundToInt(), now.humidity)

        // The highest risk, so the farmer sees at a glance whether to check the field
        val top = DiseaseRisk.assess(this, data).first()
        val (text, pill) = DiseaseRisk.colors(this, top.level)
        risk.visibility = View.VISIBLE
        risk.text = if (top.level == DiseaseRisk.LOW) getString(R.string.risk_all_low)
        else getString(R.string.risk_pill, DiseaseInfo.name(this, top.index), DiseaseRisk.levelName(this, top.level))
        risk.setTextColor(text)
        ViewCompat.setBackgroundTintList(risk, ColorStateList.valueOf(pill))
    }

    /** Cards rise and fade in one after another when Home first opens. */
    private fun animateIn() {
        val content = findViewById<LinearLayout>(R.id.homeContent)
        val shift = 16 * resources.displayMetrics.density
        for (i in 0 until content.childCount) {
            content.getChildAt(i).apply {
                alpha = 0f
                translationY = shift
                animate().alpha(1f).translationY(0f).setStartDelay(i * 35L).setDuration(260).start()
            }
        }
    }

    /** Development aid: shows the error from the last crash with a Copy button, then forgets it. */
    private fun showLastCrash() {
        val file = File(filesDir, PaddyNetApp.CRASH_FILE)
        if (!file.exists()) return
        val trace = file.readText()
        file.delete()
        AlertDialog.Builder(this)
            .setTitle("PaddyNet crashed last time")
            .setMessage(trace.take(4000))
            .setPositiveButton("Copy") { _, _ ->
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("PaddyNet crash", trace))
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun bindNav(viewId: Int, target: Class<*>) {
        findViewById<View>(viewId).setOnClickListener { startActivity(Intent(this, target)) }
    }

    private fun render(scans: List<Diagnosis>) {
        val total = scans.size
        val healthyLabel = PaddyClassifier.LABELS[DiseaseInfo.NORMAL_INDEX]
        val dash = "–"

        findViewById<TextView>(R.id.statTotal).text = total.toString()
        findViewById<TextView>(R.id.statHealthy).text =
            if (total == 0) dash else "${(scans.count { it.label == healthyLabel } * 100f / total).roundToInt()}%"
        findViewById<TextView>(R.id.statConfidence).text =
            if (total == 0) dash else "${(scans.map { it.confidence }.average() * 100).roundToInt()}%"

        val container = findViewById<LinearLayout>(R.id.breakdownContainer)
        container.removeAllViews()
        for (i in 0 until DiseaseInfo.count()) {
            val count = scans.count { it.label == PaddyClassifier.LABELS[i] }
            val color = DiseaseInfo.color(this, i)
            val row = layoutInflater.inflate(R.layout.item_breakdown, container, false)
            ViewCompat.setBackgroundTintList(row.findViewById(R.id.classDot), ColorStateList.valueOf(color))
            row.findViewById<TextView>(R.id.className).text = DiseaseInfo.name(this, i)
            row.findViewById<LinearProgressIndicator>(R.id.classBar).apply {
                setIndicatorColor(color)
                progress = if (total == 0) 0 else count * 1000 / total
            }
            row.findViewById<TextView>(R.id.classPercent).text = count.toString()
            container.addView(row)
        }

        val alert = OutbreakAnalyzer.find(scans)
        val card = findViewById<View>(R.id.outbreakCard)
        if (alert == null) {
            card.visibility = View.GONE
        } else {
            card.visibility = View.VISIBLE
            findViewById<TextView>(R.id.outbreakTitle).text =
                getString(R.string.outbreak_title_fmt, DiseaseInfo.nameForLabel(this, alert.label))
            findViewById<TextView>(R.id.outbreakText).text = getString(
                R.string.outbreak_body_fmt,
                alert.count,
                OutbreakAnalyzer.RADIUS_M,
                OutbreakAnalyzer.WINDOW_DAYS,
            )
        }

        adapter.submitList(scans.take(3))
        findViewById<View>(R.id.recentEmpty).visibility = if (total == 0) View.VISIBLE else View.GONE
        findViewById<View>(R.id.seeAllText).visibility = if (total > 3) View.VISIBLE else View.GONE
    }
}
