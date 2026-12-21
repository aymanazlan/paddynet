package com.paddynet.app

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import java.util.UUID

/** Small on-device settings store. Nothing here leaves the phone (the device id is only sent with shared scans). */
object Prefs {
    private const val FILE = "paddynet_prefs"
    private const val KEY_NAME = "name"
    private const val KEY_AREA = "area" // farm or village name, typed by the farmer (optional)
    private const val KEY_FARM_STATE = "farm_state"
    private const val KEY_FARM_DISTRICT = "farm_district"
    private const val KEY_FARM_GRANARY = "farm_granary"
    private const val KEY_TTA = "tta"
    private const val KEY_SAVE_LOCATION = "save_location" // old on/off switch, read once to pick the mode
    private const val KEY_LOCATION_MODE = "location_mode"

    /** Location saved with a scan: nothing, only the district, or the exact spot. */
    const val LOCATION_OFF = 0
    const val LOCATION_AREA = 1
    const val LOCATION_PRECISE = 2
    private const val KEY_THEME = "theme_mode"
    private const val KEY_ONBOARDED = "onboarded"
    private const val KEY_SETUP_HIDDEN = "setup_card_hidden"
    private const val KEY_WEATHER = "weather_on"
    private const val KEY_HERO_VIDEO = "hero_video"
    private const val KEY_SHARE_SCANS = "share_scans"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_LAST_SYNC = "last_sync"
    private const val KEY_SYNC_ERROR = "sync_error"

    private fun sp(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun userName(context: Context): String = sp(context).getString(KEY_NAME, "").orEmpty()
    fun area(context: Context): String = sp(context).getString(KEY_AREA, "").orEmpty()
    /** Where the farm is, picked from Places so names match on the dashboard. Empty when not chosen. */
    fun farmState(context: Context): String = sp(context).getString(KEY_FARM_STATE, "").orEmpty()
    fun farmDistrict(context: Context): String = sp(context).getString(KEY_FARM_DISTRICT, "").orEmpty()
    /** A Places.Granary code such as "MADA", or empty when the farm is not in a granary area. */
    fun farmGranary(context: Context): String = sp(context).getString(KEY_FARM_GRANARY, "").orEmpty()

    fun setFarmPlace(context: Context, state: String, district: String, granary: String) = sp(context).edit {
        putString(KEY_FARM_STATE, state)
        putString(KEY_FARM_DISTRICT, district)
        putString(KEY_FARM_GRANARY, granary)
    }

    /** "Kampung Tok Pasai · Kota Setar, Kedah", or whichever parts the farmer filled in ("" if none). */
    fun placeLabel(context: Context): String {
        val state = farmState(context)
        val district = farmDistrict(context).takeIf { it != state }.orEmpty()
        val place = listOf(district, state).filter { it.isNotEmpty() }.joinToString(", ")
        return listOf(area(context), place).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    fun tta(context: Context): Boolean = sp(context).getBoolean(KEY_TTA, true)
    fun locationMode(context: Context): Int {
        val prefs = sp(context)
        // Before the choice existed, "on" meant the exact spot
        val old = if (prefs.getBoolean(KEY_SAVE_LOCATION, false)) LOCATION_PRECISE else LOCATION_OFF
        return prefs.getInt(KEY_LOCATION_MODE, old)
    }

    fun setLocationMode(context: Context, mode: Int) = sp(context).edit { putInt(KEY_LOCATION_MODE, mode) }

    fun saveLocation(context: Context): Boolean = locationMode(context) != LOCATION_OFF

    /** One of AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, MODE_NIGHT_NO (light) or MODE_NIGHT_YES (dark). */
    fun themeMode(context: Context): Int =
        sp(context).getInt(KEY_THEME, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    fun onboarded(context: Context): Boolean = sp(context).getBoolean(KEY_ONBOARDED, false)
    fun setOnboarded(context: Context) = sp(context).edit { putBoolean(KEY_ONBOARDED, true) }

    /** Weather on Home, from the phone's location. Off until the farmer turns it on. */
    fun weatherOn(context: Context): Boolean = sp(context).getBoolean(KEY_WEATHER, false)
    fun setWeatherOn(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_WEATHER, on) }

    /** The moving paddy video on Home. On by default; battery saver turns it off anyway. */
    fun heroVideo(context: Context): Boolean = sp(context).getBoolean(KEY_HERO_VIDEO, true)
    fun setHeroVideo(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_HERO_VIDEO, on) }

    /** Ticked steps of the treatment checklist for one scan, as checklist positions. */
    fun treatDone(context: Context, diagnosisId: Long): Set<Int> =
        sp(context).getStringSet("treat_$diagnosisId", emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet()

    fun setTreatDone(context: Context, diagnosisId: Long, done: Set<Int>) =
        sp(context).edit { putStringSet("treat_$diagnosisId", done.map { it.toString() }.toSet()) }

    /** When the "Re-check in 7 days" reminder for a scan fires (ms), or 0 when none is set. */
    fun recheckAt(context: Context, diagnosisId: Long): Long = sp(context).getLong("recheck_$diagnosisId", 0L)
    fun setRecheckAt(context: Context, diagnosisId: Long, at: Long) = sp(context).edit {
        if (at == 0L) remove("recheck_$diagnosisId") else putLong("recheck_$diagnosisId", at)
    }

    /** The "Finish your profile" card on Profile, closed with its X. */
    fun setupCardHidden(context: Context): Boolean = sp(context).getBoolean(KEY_SETUP_HIDDEN, false)
    fun hideSetupCard(context: Context) = sp(context).edit { putBoolean(KEY_SETUP_HIDDEN, true) }

    fun setProfile(context: Context, name: String, area: String) = sp(context).edit {
        putString(KEY_NAME, name.trim())
        putString(KEY_AREA, area.trim())
    }

    fun setTta(context: Context, value: Boolean) = sp(context).edit { putBoolean(KEY_TTA, value) }

    /** Saves the choice and applies it at once; open screens are recreated in the new colours. */
    fun setThemeMode(context: Context, mode: Int) {
        sp(context).edit { putInt(KEY_THEME, mode) }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    /** Online sharing of scan results (off until the user agrees in Profile). */
    fun shareScans(context: Context): Boolean = sp(context).getBoolean(KEY_SHARE_SCANS, false)
    fun setShareScans(context: Context, value: Boolean) =
        sp(context).edit { putBoolean(KEY_SHARE_SCANS, value) }

    /** Random id for this install, so the dashboard can count devices without knowing who you are. */
    fun deviceId(context: Context): String {
        sp(context).getString(KEY_DEVICE_ID, null)?.let { return it }
        val id = UUID.randomUUID().toString()
        sp(context).edit { putString(KEY_DEVICE_ID, id) }
        return id
    }

    fun lastSync(context: Context): Long = sp(context).getLong(KEY_LAST_SYNC, 0L)
    fun setLastSync(context: Context, time: Long) = sp(context).edit { putLong(KEY_LAST_SYNC, time) }

    /** Last reason the server refused shared scans, shown in Profile to help fix setup problems. */
    fun syncError(context: Context): String = sp(context).getString(KEY_SYNC_ERROR, "").orEmpty()
    fun setSyncError(context: Context, message: String?) =
        sp(context).edit { if (message == null) remove(KEY_SYNC_ERROR) else putString(KEY_SYNC_ERROR, message) }
}
