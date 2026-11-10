package com.paddynet.app

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Weather for the farmer's field from Open-Meteo (free, no API key, CC BY 4.0).
 * The location is used only for this request, rounded to about 1 km, and is never sent to PaddyNet.
 * The last answer is kept on the phone so the card still shows something offline.
 */
object Weather {

    data class Current(
        val temp: Double, val feelsLike: Double, val humidity: Int, val precipitation: Double,
        val code: Int, val isDay: Boolean, val windKmh: Double,
    )

    /** One hour of the forecast; [time] is Unix seconds. */
    data class Hour(val time: Long, val temp: Double, val humidity: Double, val precipitation: Double)

    /** One day; [time] is local midnight in Unix seconds. */
    data class Day(
        val time: Long, val code: Int, val max: Double, val min: Double,
        val rainMm: Double, val rainChance: Int, val windMaxKmh: Double,
    )

    data class Data(
        val fetchedAt: Long,
        val utcOffsetSeconds: Int,
        val current: Current,
        val hours: List<Hour>,
        val days: List<Day>,
        /** US AQI (0-500); null when the air quality service did not answer. */
        val aqi: Int?,
        /** Town and state, e.g. "Arau, Perlis". Shown only on this phone; null if unknown. */
        val place: String?,
    )

    private const val CACHE_FILE = "weather_cache.json"
    private const val FRESH_MS = 30 * 60 * 1000L
    private const val TIMEOUT_MS = 10_000

    fun cached(context: Context): Data? = runCatching {
        val file = File(context.filesDir, CACHE_FILE)
        if (!file.exists()) null else parse(JSONObject(file.readText()))
    }.getOrNull()

    fun isFresh(data: Data?): Boolean = data != null && System.currentTimeMillis() - data.fetchedAt < FRESH_MS

    /** Gets a new forecast. Falls back to the last place used when the phone cannot get a fix. Null if offline. */
    suspend fun refresh(context: Context): Data? = withContext(Dispatchers.IO) {
        runCatching {
            val old = runCatching { JSONObject(File(context.filesDir, CACHE_FILE).readText()) }.getOrNull()
            val place = LocationHelper.current(context)
                ?: old?.let { it.getDouble("lat") to it.getDouble("lon") }
                ?: return@runCatching null
            // About 1 km is plenty for weather and keeps the exact field private
            val lat = "%.2f".format(Locale.US, place.first)
            val lon = "%.2f".format(Locale.US, place.second)

            val forecast = get(
                "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                    "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,precipitation," +
                    "weather_code,wind_speed_10m" +
                    "&hourly=temperature_2m,relative_humidity_2m,precipitation" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum," +
                    "precipitation_probability_max,wind_speed_10m_max" +
                    "&timezone=auto&timeformat=unixtime&past_days=1&forecast_days=7"
            )
            // Air quality is a separate service; the card still works without it
            val air = runCatching {
                get("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi")
            }.getOrNull()

            val town = placeName(context, lat.toDouble(), lon.toDouble()) ?: old?.optString("place")?.ifEmpty { null }

            val saved = JSONObject()
                .put("fetchedAt", System.currentTimeMillis())
                .put("lat", place.first)
                .put("lon", place.second)
                .put("forecast", JSONObject(forecast))
                .put("air", air?.let { JSONObject(it) } ?: JSONObject.NULL)
                .put("place", town ?: "")
            val data = parse(saved)
            File(context.filesDir, CACHE_FILE).writeText(saved.toString())
            data
        }.getOrNull()
    }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            if (connection.responseCode !in 200..299) error("HTTP ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(saved: JSONObject): Data {
        val f = saved.getJSONObject("forecast")
        val c = f.getJSONObject("current")
        val current = Current(
            temp = c.getDouble("temperature_2m"),
            feelsLike = c.optDouble("apparent_temperature", c.getDouble("temperature_2m")),
            humidity = c.optInt("relative_humidity_2m"),
            precipitation = c.optDouble("precipitation", 0.0).orZero(),
            code = c.optInt("weather_code"),
            isDay = c.optInt("is_day", 1) == 1,
            windKmh = c.optDouble("wind_speed_10m", 0.0).orZero(),
        )

        val h = f.getJSONObject("hourly")
        val hTime = h.getJSONArray("time")
        val hours = (0 until hTime.length()).map { i ->
            Hour(
                time = hTime.getLong(i),
                temp = h.getJSONArray("temperature_2m").num(i),
                humidity = h.getJSONArray("relative_humidity_2m").num(i),
                precipitation = h.getJSONArray("precipitation").num(i).orZero(),
            )
        }

        val d = f.getJSONObject("daily")
        val dTime = d.getJSONArray("time")
        val days = (0 until dTime.length()).map { i ->
            Day(
                time = dTime.getLong(i),
                code = d.getJSONArray("weather_code").optInt(i),
                max = d.getJSONArray("temperature_2m_max").num(i),
                min = d.getJSONArray("temperature_2m_min").num(i),
                rainMm = d.getJSONArray("precipitation_sum").num(i).orZero(),
                rainChance = d.getJSONArray("precipitation_probability_max").optInt(i, 0),
                windMaxKmh = d.getJSONArray("wind_speed_10m_max").num(i).orZero(),
            )
        }

        val aqi = saved.optJSONObject("air")?.optJSONObject("current")?.let {
            if (it.isNull("us_aqi")) null else it.optInt("us_aqi")
        }
        val place = saved.optString("place").ifEmpty { null }
        return Data(saved.getLong("fetchedAt"), f.optInt("utc_offset_seconds"), current, hours, days, aqi, place)
    }

    /** Town name from the phone's geocoder (rounded point), e.g. "Arau, Perlis". Null if it cannot tell. */
    private suspend fun placeName(context: Context, lat: Double, lon: Double): String? = runCatching {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())
        val address: Address? = withTimeoutOrNull(5000) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocation(lat, lon, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) {
                            if (cont.isActive) cont.resume(addresses.firstOrNull())
                        }

                        override fun onError(errorMessage: String?) {
                            if (cont.isActive) cont.resume(null)
                        }
                    })
                }
            } else {
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
            }
        }
        address?.let { a ->
            listOfNotNull(a.locality ?: a.subLocality ?: a.subAdminArea, a.adminArea)
                .distinct().joinToString(", ").ifEmpty { null }
        }
    }.getOrNull()

    private fun JSONArray.num(i: Int): Double = if (isNull(i)) Double.NaN else optDouble(i)
    private fun Double.orZero(): Double = if (isNaN()) 0.0 else this

    /** Days from today on (the forecast also holds yesterday, used for the risk check). */
    fun upcomingDays(data: Data): List<Day> {
        val now = System.currentTimeMillis() / 1000
        return data.days.filter { it.time + 24 * 3600 > now }
    }

    // --- How a weather code looks and reads (WMO codes as used by Open-Meteo) ---

    fun icon(code: Int, isDay: Boolean = true): Int = when (code) {
        0 -> if (isDay) R.drawable.ic_sun else R.drawable.ic_moon
        1, 2 -> R.drawable.ic_cloud_sun
        3 -> R.drawable.ic_cloud
        45, 48 -> R.drawable.ic_fog
        95, 96, 99 -> R.drawable.ic_storm
        in 51..67, in 80..82 -> R.drawable.ic_rain
        else -> R.drawable.ic_cloud
    }

    fun describe(context: Context, code: Int): String = context.getString(
        when (code) {
            0 -> R.string.wx_clear
            1 -> R.string.wx_mostly_clear
            2 -> R.string.wx_partly_cloudy
            3 -> R.string.wx_cloudy
            45, 48 -> R.string.wx_fog
            in 51..57 -> R.string.wx_drizzle
            61, 66, 80 -> R.string.wx_light_rain
            63, 81 -> R.string.wx_rain
            65, 67, 82 -> R.string.wx_heavy_rain
            95, 96, 99 -> R.string.wx_storm
            else -> R.string.wx_cloudy
        }
    )

    /** US AQI band name, e.g. "Good" or "Unhealthy". */
    fun aqiLabel(context: Context, aqi: Int): String = context.getString(
        when {
            aqi <= 50 -> R.string.aqi_good
            aqi <= 100 -> R.string.aqi_moderate
            aqi <= 150 -> R.string.aqi_sensitive
            aqi <= 200 -> R.string.aqi_unhealthy
            aqi <= 300 -> R.string.aqi_very_unhealthy
            else -> R.string.aqi_hazardous
        }
    )
}
