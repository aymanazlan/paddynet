package com.paddynet.app

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.text.format.DateUtils
import android.view.MenuItem
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.SimpleTimeZone
import kotlin.math.roundToInt

/** Weather now, disease risk from the weather, and the 7-day forecast for the farmer's field. */
class WeatherActivity : AppCompatActivity() {

    private lateinit var loading: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_weather)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        loading = findViewById(R.id.weatherLoading)
        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            setNavigationOnClickListener { finish() }
            menu.add(R.string.weather_refresh).apply {
                setIcon(R.drawable.ic_refresh)
                setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                setOnMenuItemClickListener { refresh(); true }
            }
        }

        // The licence asks for a link to Open-Meteo where its data is shown
        findViewById<View>(R.id.attribution).setOnClickListener {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://open-meteo.com/"))) }
        }

        val cached = Weather.cached(this)
        cached?.let { show(it) }
        if (!Weather.isFresh(cached)) refresh()
    }

    private fun refresh() {
        loading.visibility = View.VISIBLE
        lifecycleScope.launch {
            val data = Weather.refresh(this@WeatherActivity)
            loading.visibility = View.GONE
            if (data != null) {
                show(data)
            } else {
                Toast.makeText(this@WeatherActivity, R.string.weather_offline, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun show(data: Weather.Data) {
        val now = data.current
        val today = Weather.upcomingDays(data).firstOrNull()
        findViewById<ImageView>(R.id.nowIcon).setImageResource(Weather.icon(now.code, now.isDay))
        findViewById<TextView>(R.id.nowTemp).text = getString(R.string.wx_degrees, now.temp.roundToInt())
        findViewById<TextView>(R.id.nowDesc).text = Weather.describe(this, now.code)
        findViewById<TextView>(R.id.nowFeels).text = buildString {
            append(getString(R.string.wx_feels_like, now.feelsLike.roundToInt()))
            if (today != null) {
                append("\n")
                append(getString(R.string.wx_high_low_words, today.max.roundToInt(), today.min.roundToInt()))
            }
        }
        findViewById<TextView>(R.id.placeText).text = data.place ?: getString(R.string.wx_your_area)
        findViewById<TextView>(R.id.updatedText).text = getString(
            R.string.wx_updated,
            DateUtils.getRelativeTimeSpanString(data.fetchedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
        )

        findViewById<TextView>(R.id.tileHumidity).text = getString(R.string.wx_percent, now.humidity)
        findViewById<TextView>(R.id.tileWind).text = getString(R.string.wx_kmh, now.windKmh.roundToInt())
        findViewById<TextView>(R.id.tileRain).text = getString(R.string.wx_mm, (today?.rainMm ?: now.precipitation).roundToInt())
        findViewById<TextView>(R.id.tileAir).text = data.aqi?.toString() ?: "–"
        findViewById<TextView>(R.id.tileAirLabel).text =
            data.aqi?.let { Weather.aqiLabel(this, it) } ?: getString(R.string.wx_air)

        val risks = findViewById<LinearLayout>(R.id.riskContainer)
        risks.removeAllViews()
        for (risk in DiseaseRisk.assess(this, data)) {
            val row = layoutInflater.inflate(R.layout.item_risk, risks, false)
            ViewCompat.setBackgroundTintList(
                row.findViewById(R.id.riskDot), ColorStateList.valueOf(DiseaseInfo.color(this, risk.index))
            )
            row.findViewById<TextView>(R.id.riskName).text = DiseaseInfo.name(this, risk.index)
            row.findViewById<TextView>(R.id.riskReason).text = risk.reason
            val (text, pill) = DiseaseRisk.colors(this, risk.level)
            row.findViewById<TextView>(R.id.riskLevel).apply {
                this.text = DiseaseRisk.levelName(this@WeatherActivity, risk.level)
                setTextColor(text)
                ViewCompat.setBackgroundTintList(this, ColorStateList.valueOf(pill))
            }
            risks.addView(row)
        }

        // Day names in the field's own time zone
        val dayFormat = SimpleDateFormat("EEE", Locale.getDefault()).apply {
            timeZone = SimpleTimeZone(data.utcOffsetSeconds * 1000, "field")
        }
        val forecast = findViewById<LinearLayout>(R.id.forecastContainer)
        forecast.removeAllViews()
        Weather.upcomingDays(data).forEachIndexed { i, day ->
            val row = layoutInflater.inflate(R.layout.item_forecast_day, forecast, false)
            row.findViewById<TextView>(R.id.dayName).text =
                if (i == 0) getString(R.string.today) else dayFormat.format(Date(day.time * 1000))
            row.findViewById<ImageView>(R.id.dayIcon).setImageResource(Weather.icon(day.code))
            row.findViewById<TextView>(R.id.dayDesc).text = Weather.describe(this, day.code)
            row.findViewById<TextView>(R.id.dayRain).text =
                getString(R.string.wx_rain_chance, day.rainChance, day.rainMm.roundToInt())
            row.findViewById<TextView>(R.id.dayTemps).text =
                getString(R.string.wx_high_low, day.max.roundToInt(), day.min.roundToInt())
            forecast.addView(row)
        }
    }
}
