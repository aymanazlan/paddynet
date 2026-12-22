package com.paddynet.app

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.DateFormat
import android.text.style.BulletSpan
import android.util.Log
import android.view.View
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ResultActivity : AppCompatActivity() {

    companion object {
        private const val NOT_SURE_OFFSET = 100
        const val EXTRA_IMAGE_PATH = "image_path"
        const val EXTRA_USE_TTA = "use_tta"
        /** True for a photo picked from the gallery: where it was taken is unknown, so it gets no location. */
        const val EXTRA_FROM_GALLERY = "from_gallery"
        const val EXTRA_DIAGNOSIS_ID = "diagnosis_id"
        private const val STATE_SAVED_ID = "saved_id"
        private const val TAG = "PaddyNet"
    }

    private var classifier: PaddyClassifier? = null
    private var savedId = -1L
    /** Index of the predicted class, used to leave it out of the "What is it really?" list. */
    private var shownTop = -1
    // What is on screen, for Share and Save photo
    private var shownBitmap: Bitmap? = null
    private var shownConfidence = 0f
    private var shownPath: String? = null
    private var shownTime = 0L

    private lateinit var content: View
    private lateinit var loadingView: View
    private var pulse: ObjectAnimator? = null
    private lateinit var errorText: TextView

    // Android 13+: the re-check reminder needs permission to show a notification
    private val requestNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) setRecheck() else Toast.makeText(this, R.string.recheck_need_permission, Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_result)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        findViewById<View>(R.id.scanAgainButton).setOnClickListener {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            finish()
        }
        findViewById<View>(R.id.learnMoreButton).setOnClickListener {
            startActivity(Intent(this, LibraryActivity::class.java))
        }
        content = findViewById(R.id.content)
        loadingView = findViewById(R.id.loadingView)
        pulse = ObjectAnimator.ofPropertyValuesHolder(
            findViewById(R.id.loadingLogo),
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.12f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.12f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 1f, 0.55f),
        ).apply {
            duration = 650
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
        errorText = findViewById(R.id.errorText)
        findViewById<View>(R.id.feedbackYes).setOnClickListener {
            saveFeedback(Diagnosis.FEEDBACK_CORRECT, null)
        }
        findViewById<View>(R.id.feedbackNo).setOnClickListener { askTrueLabel() }
        findViewById<View>(R.id.feedbackChange).setOnClickListener { showFeedback(null, null) }
        findViewById<View>(R.id.shareButton).setOnClickListener { shareResult() }
        findViewById<View>(R.id.savePhotoButton).apply {
            visibility = if (ResultShare.canSavePhoto()) View.VISIBLE else View.GONE
            setOnClickListener { savePhoto() }
        }

        // After rotation, show the already-saved result instead of running and saving again
        val historyId = savedInstanceState?.getLong(STATE_SAVED_ID, -1L)?.takeIf { it >= 0 }
            ?: intent.getLongExtra(EXTRA_DIAGNOSIS_ID, -1L)

        if (historyId >= 0) {
            savedId = historyId
            loadFromHistory(historyId)
        } else {
            val path = intent.getStringExtra(EXTRA_IMAGE_PATH)
            if (path == null) {
                showError(getString(R.string.err_no_image))
            } else {
                analyse(path, intent.getBooleanExtra(EXTRA_USE_TTA, true))
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(STATE_SAVED_ID, savedId)
    }

    private fun analyse(path: String, useTta: Boolean) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    val bitmap = ImageUtils.decodeFile(path) ?: error("Could not read image")
                    val clf = classifier ?: PaddyClassifier(applicationContext).also { classifier = it }
                    bitmap to clf.classify(bitmap, useTta)
                }
            }
            result.onSuccess { (bitmap, prediction) ->
                if (!prediction.isLeaf) {
                    showNotLeaf(bitmap)
                    return@onSuccess
                }
                shownPath = path
                shownTime = System.currentTimeMillis()
                show(bitmap, prediction.probabilities, prediction.topIndex, useTta, prediction.inferenceMs)

                // The result is already on screen; tagging the location may take a few seconds.
                // "Area only" keeps just the district name, never the point itself.
                // A gallery photo may come from somewhere else, so it never gets the phone's location.
                val locationMode = if (intent.getBooleanExtra(EXTRA_FROM_GALLERY, false)) Prefs.LOCATION_OFF
                else Prefs.locationMode(this@ResultActivity)
                val point = if (locationMode != Prefs.LOCATION_OFF) LocationHelper.current(this@ResultActivity) else null
                val district = point?.let { LocationHelper.district(this@ResultActivity, it.first, it.second) }
                val location = point?.takeIf { locationMode == Prefs.LOCATION_PRECISE }
                val diagnosis = Diagnosis(
                    imagePath = path,
                    label = prediction.label,
                    confidence = prediction.confidence,
                    probabilities = prediction.probabilities.joinToString(","),
                    usedTta = useTta,
                    inferenceMs = prediction.inferenceMs,
                    latitude = location?.first,
                    longitude = location?.second,
                    district = district?.first,
                    state = district?.second,
                    syncState = if (Prefs.shareScans(this@ResultActivity)) Diagnosis.SYNC_PENDING else Diagnosis.SYNC_LOCAL,
                )
                savedId = withContext(Dispatchers.IO) {
                    AppDatabase.get(this@ResultActivity).diagnosisDao().insert(diagnosis)
                }
                // The answer buttons, ticks and reminder work once the scan is saved
                showFeedback(null, null)
                showTreatment(shownTop)
                // Sends now if online, otherwise waits for internet in the background
                CloudSync.schedule(this@ResultActivity)
            }.onFailure {
                Log.e(TAG, "Inference failed", it)
                showError(getString(R.string.err_analysis_failed, it.message))
            }
        }
    }

    private fun loadFromHistory(id: Long) {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val d = AppDatabase.get(this@ResultActivity).diagnosisDao().getById(id)
                d?.let { it to ImageUtils.decodeFile(it.imagePath) }
            }
            if (loaded == null) {
                showError(getString(R.string.err_record_not_found))
                return@launch
            }
            val (d, bitmap) = loaded
            val probs = d.probabilityArray()
            shownPath = d.imagePath
            shownTime = d.timestamp
            show(bitmap, probs, probs.indices.maxBy { probs[it] }, d.usedTta, d.inferenceMs)
            showFeedback(d.feedback, d.trueLabel)
        }
    }

    private fun show(bitmap: Bitmap?, probs: FloatArray, top: Int, usedTta: Boolean, inferenceMs: Long) {
        revealContent()
        shownTop = top
        shownBitmap = bitmap
        shownConfidence = probs[top]
        findViewById<View>(R.id.feedbackCard).visibility = View.VISIBLE
        findViewById<View>(R.id.shareRow).visibility = View.VISIBLE
        findViewById<View>(R.id.tipsCard).visibility = View.GONE

        val color = DiseaseInfo.color(this, top)
        findViewById<ImageView>(R.id.leafImage).setImageBitmap(bitmap)
        // Every saved result has already passed the leaf check
        findViewById<View>(R.id.leafBadge).visibility = View.VISIBLE
        styleCard(color, DiseaseInfo.tint(this, top))
        findViewById<TextView>(R.id.kickerText).apply {
            setText(if (top == DiseaseInfo.NORMAL_INDEX) R.string.healthy_label else R.string.detected_label)
            setTextColor(color)
        }
        findViewById<TextView>(R.id.labelText).text = DiseaseInfo.name(this, top)
        findViewById<TextView>(R.id.confidenceText).apply {
            visibility = View.VISIBLE
            text = getString(R.string.confidence_short, probs[top] * 100)
            setTextColor(color)
        }
        findViewById<View>(R.id.warningText).visibility =
            if (probs[top] < PaddyClassifier.LOW_CONFIDENCE) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.metaText).text =
            getString(if (usedTta) R.string.meta_tta else R.string.meta_single, seconds(inferenceMs))
        findViewById<View>(R.id.allClassesTitle).visibility = View.VISIBLE
        // A weak result must not show spraying advice for a disease it is not sure about
        findViewById<View>(R.id.infoCard).visibility =
            if (Advice.of(top, probs[top]) == Advice.NOT_SURE) View.GONE else View.VISIBLE
        findViewById<View>(R.id.learnMoreButton).visibility = View.VISIBLE
        findViewById<TextView>(R.id.infoText).text = DiseaseInfo.info(this, top)
        showTreatment(top)

        val container = findViewById<LinearLayout>(R.id.probabilityContainer)
        container.removeAllViews()
        // The other classes, highest probability first
        for (i in probs.indices.filter { it != top }.sortedByDescending { probs[it] }) {
            val row = layoutInflater.inflate(R.layout.item_probability, container, false)
            row.findViewById<TextView>(R.id.className).text = DiseaseInfo.name(this, i)
            row.findViewById<LinearProgressIndicator>(R.id.classBar).apply {
                setIndicatorColor(DiseaseInfo.color(this@ResultActivity, i))
                progress = (probs[i] * 1000).toInt()
            }
            row.findViewById<TextView>(R.id.classPercent).text = "%.1f%%".format(probs[i] * 100)
            container.addView(row)
        }
    }

    /** Shown instead of a diagnosis when the photo does not look like a rice leaf. Not saved to history. */
    private fun showNotLeaf(bitmap: Bitmap?) {
        revealContent()
        val warning = ContextCompat.getColor(this, R.color.warning)
        findViewById<ImageView>(R.id.leafImage).setImageBitmap(bitmap)
        findViewById<View>(R.id.leafBadge).visibility = View.GONE
        styleCard(warning, ContextCompat.getColor(this, R.color.pn_alert_bg))
        findViewById<TextView>(R.id.kickerText).apply {
            setText(R.string.leaf_check_failed)
            setTextColor(warning)
        }
        findViewById<TextView>(R.id.labelText).text = getString(R.string.not_leaf_title)
        findViewById<View>(R.id.confidenceText).visibility = View.GONE
        findViewById<View>(R.id.warningText).visibility = View.GONE
        findViewById<TextView>(R.id.metaText).text = getString(R.string.not_leaf_body)
        findViewById<View>(R.id.allClassesTitle).visibility = View.GONE
        findViewById<LinearLayout>(R.id.probabilityContainer).removeAllViews()
        findViewById<View>(R.id.infoCard).visibility = View.GONE
        findViewById<View>(R.id.learnMoreButton).visibility = View.GONE
        findViewById<View>(R.id.feedbackCard).visibility = View.GONE
        findViewById<View>(R.id.treatCard).visibility = View.GONE
        findViewById<View>(R.id.contactCard).visibility = View.GONE
        findViewById<View>(R.id.shareRow).visibility = View.GONE
        findViewById<View>(R.id.tipsCard).visibility = View.VISIBLE
    }

    /** "0.1", or two decimals for very fast scans ("0.04"), so it never shows 0.0. */
    private fun seconds(ms: Long): String = (if (ms < 95) "%.2f" else "%.1f").format(ms / 1000.0)

    private fun shareResult() {
        if (shownTop < 0) return
        val top = shownTop
        lifecycleScope.launch {
            val ok = runCatching {
                val picture = withContext(Dispatchers.Default) {
                    ResultShare.compose(this@ResultActivity, shownBitmap, top, shownConfidence, shownTime)
                }
                val text = getString(
                    R.string.share_text, DiseaseInfo.name(this@ResultActivity, top), shownConfidence * 100
                )
                ResultShare.share(this@ResultActivity, picture, text)
            }.onFailure { Log.e(TAG, "Share failed", it) }.isSuccess
            if (!ok) Toast.makeText(this@ResultActivity, R.string.share_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun savePhoto() {
        val path = shownPath ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val time = shownTime
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { ResultShare.savePhoto(this@ResultActivity, path, time) }
            Toast.makeText(
                this@ResultActivity, if (ok) R.string.photo_saved else R.string.photo_save_failed, Toast.LENGTH_SHORT
            ).show()
        }
    }

    /** The "What to do now" checklist and the re-check reminder; only for a disease. */
    private fun showTreatment(top: Int) {
        val advice = Advice.of(top, shownConfidence)
        val steps = resources.getStringArray(
            when {
                advice == Advice.NOT_SURE -> R.array.notsure_items
                top == 0 -> R.array.treat_0
                top == 1 -> R.array.treat_1
                top == 2 -> R.array.treat_2
                else -> R.array.treat_3
            }
        )
        // "Not sure" steps are stored at their own positions, apart from the disease checklists
        val offset = if (advice == Advice.NOT_SURE) NOT_SURE_OFFSET else 0
        findViewById<View>(R.id.treatCard).visibility = View.VISIBLE
        findViewById<TextView>(R.id.treatTitle).setText(
            when (advice) {
                Advice.TREAT -> R.string.treat_title
                Advice.KEEP_HEALTHY -> R.string.treat_title_normal
                Advice.NOT_SURE -> R.string.notsure_title
            }
        )
        showContact(advice)
        val list = findViewById<LinearLayout>(R.id.treatList)
        val progress = findViewById<TextView>(R.id.treatProgress)
        val done = if (savedId >= 0) Prefs.treatDone(this, savedId).toMutableSet() else mutableSetOf()
        fun updateProgress() {
            progress.text = getString(R.string.treat_progress, steps.indices.count { it + offset in done }, steps.size)
        }
        list.removeAllViews()
        steps.forEachIndexed { i, step ->
            val box = MaterialCheckBox(this).apply {
                text = step
                textSize = 14f
                setTextColor(ContextCompat.getColor(this@ResultActivity, R.color.pn_on_surface))
                isChecked = i + offset in done
                // Ticks are kept per scan, so they come back when opened from History
                isEnabled = savedId >= 0
                setOnCheckedChangeListener { _, checked ->
                    if (checked) done.add(i + offset) else done.remove(i + offset)
                    if (savedId >= 0) Prefs.setTreatDone(this@ResultActivity, savedId, done)
                    updateProgress()
                }
            }
            list.addView(box)
        }
        updateProgress()
        // A reminder that is already set stays visible, so it can still be cancelled
        val reminderSet = savedId >= 0 && Recheck.dueAt(this, savedId) > System.currentTimeMillis()
        val recheck = if (advice.showsRecheck || reminderSet) View.VISIBLE else View.GONE
        findViewById<View>(R.id.recheckDivider).visibility = recheck
        findViewById<View>(R.id.recheckRow).visibility = recheck
        showRecheck()
    }

    /** When and who to ask for help, naming the granary agency picked in Profile. */
    private fun showContact(advice: Advice) {
        findViewById<View>(R.id.contactCard).visibility = if (advice.showsContact) View.VISIBLE else View.GONE
        val gap = (4 * resources.displayMetrics.density).toInt()
        findViewById<TextView>(R.id.contactList).text = SpannableStringBuilder().apply {
            resources.getStringArray(R.array.contact_items).forEachIndexed { i, item ->
                if (i > 0) append("\n")
                append(item, BulletSpan(gap * 2), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        // "MADA (Muda)" is shown as "MADA"
        val agency = Places.granary(Prefs.farmGranary(this))?.name?.substringBefore(" (")
        findViewById<TextView>(R.id.contactWho).text =
            if (agency == null) getString(R.string.contact_who_no_granary) else getString(R.string.contact_who, agency)
    }

    private fun showRecheck() {
        val text = findViewById<TextView>(R.id.recheckText)
        val button = findViewById<MaterialButton>(R.id.recheckButton)
        val due = if (savedId >= 0) Recheck.dueAt(this, savedId) else 0L
        val isSet = due > System.currentTimeMillis()
        text.text = if (isSet) {
            getString(R.string.recheck_set, DateFormat.format("d MMM yyyy", due))
        } else {
            getString(R.string.recheck_ask)
        }
        button.setText(if (isSet) R.string.recheck_cancel else R.string.recheck_button)
        button.setIconResource(if (isSet) R.drawable.ic_close else R.drawable.ic_notify)
        button.isEnabled = savedId >= 0
        button.setOnClickListener {
            when {
                isSet -> {
                    Recheck.cancel(this, savedId)
                    showRecheck()
                }
                Recheck.canNotify(this) -> setRecheck()
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                    requestNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun setRecheck() {
        if (savedId < 0 || shownTop < 0) return
        Recheck.schedule(this, savedId, PaddyClassifier.LABELS[shownTop])
        Toast.makeText(this, R.string.recheck_toast, Toast.LENGTH_SHORT).show()
        showRecheck()
    }

    /** Shows the Yes / No buttons, or the saved answer with a Change button. */
    private fun showFeedback(feedback: String?, trueLabel: String?) {
        val answered = feedback != null
        findViewById<View>(R.id.feedbackButtons).visibility = if (answered) View.GONE else View.VISIBLE
        findViewById<View>(R.id.feedbackHint).visibility = if (answered) View.GONE else View.VISIBLE
        findViewById<View>(R.id.feedbackAnswered).visibility = if (answered) View.VISIBLE else View.GONE
        findViewById<View>(R.id.feedbackYes).isEnabled = savedId >= 0
        findViewById<View>(R.id.feedbackNo).isEnabled = savedId >= 0
        if (answered) {
            findViewById<TextView>(R.id.feedbackAnswer).text = when {
                feedback == Diagnosis.FEEDBACK_CORRECT -> getString(R.string.feedback_said_correct)
                trueLabel != null -> getString(R.string.feedback_said_wrong, DiseaseInfo.nameForLabel(this, trueLabel))
                else -> getString(R.string.feedback_said_unsure)
            }
        }
    }

    /** "No, it's wrong": the farmer picks what it really is, or "Not sure". */
    private fun askTrueLabel() {
        val choices = PaddyClassifier.LABELS.indices.filter { it != shownTop }
        val names = choices.map { DiseaseInfo.name(this, it) } + getString(R.string.feedback_not_sure)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.feedback_pick)
            .setItems(names.toTypedArray()) { _, which ->
                saveFeedback(Diagnosis.FEEDBACK_WRONG, choices.getOrNull(which)?.let { PaddyClassifier.LABELS[it] })
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun saveFeedback(feedback: String, trueLabel: String?) {
        if (savedId < 0) return
        val id = savedId
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                AppDatabase.get(this@ResultActivity).diagnosisDao()
                    .setFeedback(id, feedback, trueLabel, System.currentTimeMillis())
            }
            // Sends the answer too if sharing is on (now, or when there is internet)
            CloudSync.schedule(this@ResultActivity)
            showFeedback(feedback, trueLabel)
            Toast.makeText(this@ResultActivity, R.string.feedback_thanks, Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopLoading() {
        pulse?.cancel()
        loadingView.visibility = View.GONE
    }

    /** Fades the result in from slightly below, so it does not just pop up. */
    private fun revealContent() {
        stopLoading()
        if (content.visibility == View.VISIBLE) return
        content.alpha = 0f
        content.translationY = 24 * resources.displayMetrics.density
        content.visibility = View.VISIBLE
        content.animate().alpha(1f).translationY(0f).setDuration(280).start()
    }

    private fun styleCard(accent: Int, background: Int) {
        findViewById<MaterialCardView>(R.id.resultCard).setCardBackgroundColor(background)
        findViewById<View>(R.id.resultAccent).setBackgroundColor(accent)
    }

    private fun showError(message: String) {
        stopLoading()
        errorText.text = message
        errorText.visibility = View.VISIBLE
    }

    override fun onDestroy() {
        super.onDestroy()
        pulse?.cancel()
        classifier?.close()
    }
}
