package com.paddynet.app

import android.Manifest
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch

/**
 * Profile works like WhatsApp's settings: a list of rows under the farmer's name, and each row opens
 * its own page (Account, Appearance, Scanning, Privacy and data, About) inside this screen.
 */
class ProfileActivity : AppCompatActivity() {

    private class Page(val row: Int, val page: Int, val title: Int)

    private val pages = listOf(
        Page(R.id.rowAccount, R.id.pageAccount, R.string.section_account),
        Page(R.id.rowAppearance, R.id.pageAppearance, R.string.profile_appearance),
        Page(R.id.rowScanning, R.id.pageScanning, R.string.section_scanning),
        Page(R.id.rowPrivacy, R.id.pagePrivacy, R.string.section_privacy),
        Page(R.id.rowAbout, R.id.pageAbout, R.string.profile_about),
    )
    private var openPage: Page? = null
    private lateinit var hubScroll: View
    private lateinit var pageScroll: View

    // Back closes an open page first, then leaves Profile as usual
    private val closePageOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closePage()
    }

    private lateinit var locationGroup: MaterialButtonToggleGroup
    /** The location choice waiting for Android's permission answer. */
    private var pendingLocationMode = Prefs.LOCATION_OFF
    private lateinit var shareSwitch: MaterialSwitch
    private lateinit var weatherSwitch: MaterialSwitch
    private val dao by lazy { AppDatabase.get(this).diagnosisDao() }

    private val requestLocation =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            when {
                !LocationHelper.hasPermission(this) -> {
                    Toast.makeText(this, R.string.location_permission_denied, Toast.LENGTH_LONG).show()
                    applyLocationMode(Prefs.LOCATION_OFF)
                }
                // Android 12+ lets the farmer give only "approximate": then only the district is saved
                pendingLocationMode == Prefs.LOCATION_PRECISE && !LocationHelper.hasPrecise(this) -> {
                    Toast.makeText(this, R.string.location_approximate_only, Toast.LENGTH_LONG).show()
                    applyLocationMode(Prefs.LOCATION_AREA)
                }
                else -> applyLocationMode(pendingLocationMode)
            }
        }

    private val requestLocationForWeather =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            val granted = LocationHelper.hasPermission(this)
            Prefs.setWeatherOn(this, granted)
            weatherSwitch.isChecked = granted
            if (!granted) Toast.makeText(this, R.string.weather_need_location, Toast.LENGTH_LONG).show()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_profile)
        BottomNav.setup(this, BottomNav.Tab.PROFILE)
        setupPages(savedInstanceState)

        val nameInput = findViewById<TextInputEditText>(R.id.nameInput)
        val areaInput = findViewById<TextInputEditText>(R.id.areaInput)
        updateHeader()
        nameInput.setText(Prefs.userName(this))
        areaInput.setText(Prefs.area(this))
        setupFarmPlace()
        findViewById<android.view.View>(R.id.saveProfileButton).setOnClickListener {
            Prefs.setProfile(this, nameInput.text.toString(), areaInput.text.toString())
            Prefs.setFarmPlace(this, farmState, farmDistrict, farmGranary)
            updateHeader()
            Toast.makeText(this, R.string.profile_saved, Toast.LENGTH_SHORT).show()
            closePage()
        }

        // Appearance: same pattern as language, so applying the mode (which recreates the screen) cannot loop
        val themeGroup = findViewById<MaterialButtonToggleGroup>(R.id.themeGroup)
        themeGroup.check(
            when (Prefs.themeMode(this)) {
                AppCompatDelegate.MODE_NIGHT_NO -> R.id.themeLight
                AppCompatDelegate.MODE_NIGHT_YES -> R.id.themeDark
                else -> R.id.themeSystem
            }
        )
        themeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.themeLight -> AppCompatDelegate.MODE_NIGHT_NO
                R.id.themeDark -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            if (mode != Prefs.themeMode(this)) Prefs.setThemeMode(this, mode)
        }

        // Language: set the initial state before attaching the listener so recreation does not loop
        val group = findViewById<MaterialButtonToggleGroup>(R.id.languageGroup)
        val isMalay = resources.configuration.locales[0].language == "ms"
        group.check(if (isMalay) R.id.langMsButton else R.id.langEnButton)
        group.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val tag = if (checkedId == R.id.langMsButton) "ms" else "en"
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
            }
        }

        findViewById<MaterialSwitch>(R.id.heroVideoSwitch).apply {
            isChecked = Prefs.heroVideo(this@ProfileActivity)
            setOnCheckedChangeListener { _, checked -> Prefs.setHeroVideo(this@ProfileActivity, checked) }
        }

        val ttaSwitch = findViewById<MaterialSwitch>(R.id.ttaSwitch)
        ttaSwitch.isChecked = Prefs.tta(this)
        ttaSwitch.setOnCheckedChangeListener { _, checked -> Prefs.setTta(this, checked) }

        locationGroup = findViewById(R.id.locationGroup)
        // If a permission was taken away in Android settings, show what will really be saved
        val savedMode = Prefs.locationMode(this)
        val mode = when {
            savedMode == Prefs.LOCATION_OFF || !LocationHelper.hasPermission(this) -> Prefs.LOCATION_OFF
            savedMode == Prefs.LOCATION_PRECISE && !LocationHelper.hasPrecise(this) -> Prefs.LOCATION_AREA
            else -> savedMode
        }
        applyLocationMode(mode)
        locationGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            chooseLocationMode(
                when (checkedId) {
                    R.id.locationArea -> Prefs.LOCATION_AREA
                    R.id.locationPrecise -> Prefs.LOCATION_PRECISE
                    else -> Prefs.LOCATION_OFF
                }
            )
        }

        weatherSwitch = findViewById(R.id.weatherSwitch)
        weatherSwitch.isChecked = Prefs.weatherOn(this) && LocationHelper.hasPermission(this)
        weatherSwitch.setOnCheckedChangeListener { _, checked ->
            if (!checked || LocationHelper.hasPermission(this)) {
                Prefs.setWeatherOn(this, checked)
            } else {
                requestLocationForWeather.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            }
        }

        setupSharing()

        findViewById<TextView>(R.id.aboutText).text = "PaddyNet v${appVersion()}\n" + getString(R.string.about_text)
    }

    /** Asks Android only for what the choice needs: approximate for "Area only", exact for "Precise". */
    private fun chooseLocationMode(mode: Int) {
        val allowed = when (mode) {
            Prefs.LOCATION_OFF -> true
            Prefs.LOCATION_AREA -> LocationHelper.hasPermission(this)
            else -> LocationHelper.hasPrecise(this)
        }
        if (allowed) {
            applyLocationMode(mode)
            return
        }
        pendingLocationMode = mode
        requestLocation.launch(
            if (mode == Prefs.LOCATION_PRECISE) {
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            } else {
                arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
        )
    }

    private fun applyLocationMode(mode: Int) {
        Prefs.setLocationMode(this, mode)
        locationGroup.check(
            when (mode) {
                Prefs.LOCATION_AREA -> R.id.locationArea
                Prefs.LOCATION_PRECISE -> R.id.locationPrecise
                else -> R.id.locationOff
            }
        )
        findViewById<TextView>(R.id.locationHint).setText(
            when (mode) {
                Prefs.LOCATION_AREA -> R.string.location_hint_area
                Prefs.LOCATION_PRECISE -> R.string.location_hint_precise
                else -> R.string.location_hint_off
            }
        )
    }

    private fun setupPages(savedInstanceState: Bundle?) {
        hubScroll = findViewById(R.id.hubScroll)
        pageScroll = findViewById(R.id.pageScroll)
        onBackPressedDispatcher.addCallback(this, closePageOnBack)
        for (p in pages) findViewById<View>(p.row).setOnClickListener { showPage(p, animate = true) }
        val account = pages.first()
        findViewById<View>(R.id.profileHeader).setOnClickListener { showPage(account, animate = true) }
        findViewById<View>(R.id.pageBack).setOnClickListener { closePage() }

        findViewById<TextView>(R.id.setupBody).text = getText(R.string.setup_body)
        findViewById<View>(R.id.setupCard).setOnClickListener { showPage(account, animate = true) }
        findViewById<View>(R.id.setupClose).setOnClickListener {
            Prefs.hideSetupCard(this)
            findViewById<View>(R.id.setupCard).visibility = View.GONE
        }

        // Changing theme or language rebuilds the screen; stay on the page the farmer was on
        savedInstanceState?.getInt(STATE_PAGE, -1)?.let { pages.getOrNull(it) }?.let { showPage(it, animate = false) }
    }

    private fun showPage(p: Page, animate: Boolean) {
        openPage = p
        for (other in pages) findViewById<View>(other.page).visibility = if (other == p) View.VISIBLE else View.GONE
        findViewById<View>(R.id.pageBack).visibility = View.VISIBLE
        findViewById<TextView>(R.id.pageTitle).setText(p.title)
        hubScroll.visibility = View.GONE
        pageScroll.scrollTo(0, 0)
        pageScroll.visibility = View.VISIBLE
        if (animate) {
            pageScroll.alpha = 0f
            pageScroll.translationX = 48 * resources.displayMetrics.density
            pageScroll.animate().alpha(1f).translationX(0f).setDuration(200).start()
        }
        closePageOnBack.isEnabled = true
    }

    private fun closePage() {
        openPage = null
        currentFocus?.let { focused ->
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(focused.windowToken, 0)
            focused.clearFocus()
        }
        pageScroll.visibility = View.GONE
        hubScroll.visibility = View.VISIBLE
        hubScroll.alpha = 0f
        hubScroll.animate().alpha(1f).setDuration(160).start()
        findViewById<View>(R.id.pageBack).visibility = View.GONE
        findViewById<TextView>(R.id.pageTitle).setText(R.string.profile_title)
        closePageOnBack.isEnabled = false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_PAGE, openPage?.let { pages.indexOf(it) } ?: -1)
    }

    /** Online sharing: off by default, turned on only after the user reads and accepts what is sent. */
    private fun setupSharing() {
        shareSwitch = findViewById(R.id.shareSwitch)
        val statusRow = findViewById<View>(R.id.shareStatusRow)
        if (!CloudSync.isConfigured) {
            shareSwitch.isEnabled = false
            findViewById<TextView>(R.id.shareHint).setText(R.string.share_not_setup)
            return
        }

        shareSwitch.isChecked = Prefs.shareScans(this)
        statusRow.visibility = if (shareSwitch.isChecked) View.VISIBLE else View.GONE
        shareSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked && !Prefs.shareScans(this)) askToShare()
            if (!checked && Prefs.shareScans(this)) {
                Prefs.setShareScans(this, false)
                statusRow.visibility = View.GONE
                // Anything still waiting stays on the phone only
                lifecycleScope.launch { dao.moveSyncState(Diagnosis.SYNC_PENDING, Diagnosis.SYNC_LOCAL) }
            }
        }

        findViewById<View>(R.id.shareSendNow).setOnClickListener {
            lifecycleScope.launch {
                dao.moveSyncState(Diagnosis.SYNC_FAILED, Diagnosis.SYNC_PENDING)
                CloudSync.schedule(this@ProfileActivity)
                Toast.makeText(this@ProfileActivity, R.string.share_send_queued, Toast.LENGTH_SHORT).show()
            }
        }

        val status = findViewById<TextView>(R.id.shareStatus)
        lifecycleScope.launch {
            dao.observeSyncCounts().collect { counts ->
                fun count(state: Int) = counts.firstOrNull { it.syncState == state }?.count ?: 0
                val last = Prefs.lastSync(this@ProfileActivity)
                val lastText = if (last == 0L) getString(R.string.share_never_sent)
                else getString(R.string.share_last_sent, DateUtils.getRelativeTimeSpanString(last))
                val error = Prefs.syncError(this@ProfileActivity)
                status.text = getString(
                    R.string.share_status,
                    count(Diagnosis.SYNC_SENT), count(Diagnosis.SYNC_PENDING), count(Diagnosis.SYNC_FAILED)
                ) + "\n" + lastText +
                    if (count(Diagnosis.SYNC_FAILED) > 0 && error.isNotEmpty()) "\n" + getString(R.string.share_error, error) else ""
            }
        }
    }

    private fun askToShare() {
        lifecycleScope.launch {
            val earlier = dao.countUnshared()
            var accepted = false
            val dialog = MaterialAlertDialogBuilder(this@ProfileActivity)
                .setTitle(R.string.share_dialog_title)
                .setMessage(R.string.share_dialog_body)
                .setPositiveButton(R.string.share_dialog_new) { _, _ ->
                    accepted = true
                    enableSharing(includeEarlier = false)
                }
                .setNegativeButton(android.R.string.cancel, null)
            if (earlier > 0) {
                dialog.setNeutralButton(getString(R.string.share_dialog_all, earlier)) { _, _ ->
                    accepted = true
                    enableSharing(includeEarlier = true)
                }
            }
            dialog.setOnDismissListener { if (!accepted) shareSwitch.isChecked = false }.show()
        }
    }

    private fun enableSharing(includeEarlier: Boolean) {
        Prefs.setShareScans(this, true)
        findViewById<View>(R.id.shareStatusRow).visibility = View.VISIBLE
        lifecycleScope.launch {
            if (includeEarlier) dao.moveSyncState(Diagnosis.SYNC_LOCAL, Diagnosis.SYNC_PENDING)
            CloudSync.schedule(this@ProfileActivity)
        }
    }

    // The farm's place while the Account page is being edited; saved with the Save button
    private var farmState = ""
    private var farmDistrict = ""
    private var farmGranary = ""

    /** State, then district and granary area for that state, all picked from real lists (Places). */
    private fun setupFarmPlace() {
        farmState = Prefs.farmState(this)
        farmDistrict = Prefs.farmDistrict(this)
        farmGranary = Prefs.farmGranary(this)
        val stateInput = findViewById<MaterialAutoCompleteTextView>(R.id.stateInput)
        stateInput.setSimpleItems(Places.states.toTypedArray())
        stateInput.setText(farmState, false)
        stateInput.setOnItemClickListener { _, _, position, _ ->
            val picked = Places.states[position]
            if (picked != farmState) {
                farmState = picked
                // A state with no districts (Perlis, the Federal Territories) has just one choice: pick it
                farmDistrict = Places.districtsOf(picked).singleOrNull().orEmpty()
                farmGranary = ""
                updateFarmChoices()
            }
        }
        updateFarmChoices()
    }

    private fun updateFarmChoices() {
        val districts = Places.districtsOf(farmState)
        findViewById<View>(R.id.districtLayout).isEnabled = farmState.isNotEmpty()
        findViewById<MaterialAutoCompleteTextView>(R.id.districtInput).apply {
            setSimpleItems(districts.toTypedArray())
            setText(farmDistrict, false)
            setOnItemClickListener { _, _, position, _ -> farmDistrict = districts[position] }
        }

        // "Not in a granary area" first, then the granary areas in this state
        val granaries = Places.granariesIn(farmState)
        val names = listOf(getString(R.string.farm_no_granary)) + granaries.map { it.name }
        findViewById<View>(R.id.granaryLayout).visibility = if (granaries.isEmpty()) View.GONE else View.VISIBLE
        findViewById<MaterialAutoCompleteTextView>(R.id.granaryInput).apply {
            setSimpleItems(names.toTypedArray())
            setText(Places.granary(farmGranary)?.name ?: names.first(), false)
            setOnItemClickListener { _, _, position, _ ->
                farmGranary = if (position == 0) "" else granaries[position - 1].code
            }
        }
    }

    private fun updateHeader() {
        val name = Prefs.userName(this)
        findViewById<View>(R.id.setupCard).visibility =
            if (name.isEmpty() && !Prefs.setupCardHidden(this)) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.profileAvatar).text = name.firstOrNull()?.uppercase() ?: "P"
        findViewById<TextView>(R.id.profileNameText).text = name.ifEmpty { getString(R.string.profile_no_name) }
        findViewById<TextView>(R.id.profileAreaText).text = Prefs.placeLabel(this).ifEmpty { getString(R.string.home_subtitle) }
    }

    private companion object {
        const val STATE_PAGE = "open_page"
    }

    private fun appVersion(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "1.0"
}
