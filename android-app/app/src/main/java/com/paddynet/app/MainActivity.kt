package com.paddynet.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.CircularProgressIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var captureButton: ImageButton
    private lateinit var galleryButton: ImageButton
    private lateinit var torchButton: ImageButton
    private lateinit var hintText: TextView
    private lateinit var ttaSwitch: MaterialSwitch
    private lateinit var liveSwitch: MaterialSwitch
    private lateinit var liveOverlay: TextView
    private lateinit var progress: CircularProgressIndicator

    private var camera: Camera? = null
    private var torchOn = false
    private var imageCapture: ImageCapture? = null
    private var imageAnalysis: ImageAnalysis? = null
    private lateinit var cameraExecutor: ExecutorService

    // Created on the camera thread the first time live scanning runs
    @Volatile
    private var liveClassifier: PaddyClassifier? = null
    private var lastLiveRun = 0L

    private val requestCameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startCamera()
            } else {
                captureButton.isEnabled = false
                Toast.makeText(this, R.string.camera_permission_denied, Toast.LENGTH_LONG).show()
            }
        }

    private val pickImage =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) handleGalleryImage(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        previewView = findViewById(R.id.previewView)
        captureButton = findViewById(R.id.captureButton)
        galleryButton = findViewById(R.id.galleryButton)
        torchButton = findViewById(R.id.torchButton)
        hintText = findViewById(R.id.hintText)
        ttaSwitch = findViewById(R.id.ttaSwitch)
        liveSwitch = findViewById(R.id.liveSwitch)
        liveOverlay = findViewById(R.id.liveOverlay)
        progress = findViewById(R.id.progress)
        cameraExecutor = Executors.newSingleThreadExecutor()

        ttaSwitch.isChecked = Prefs.tta(this)
        ttaSwitch.setOnCheckedChangeListener { _, checked -> Prefs.setTta(this, checked) }
        liveSwitch.setOnCheckedChangeListener { _, checked -> setLive(checked) }

        captureButton.setOnClickListener { takePhoto() }
        galleryButton.setOnClickListener {
            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        torchButton.setOnClickListener { setTorch(!torchOn) }
        findViewById<View>(R.id.backButton).setOnClickListener { finish() }
        // Tap the leaf on the preview to focus on it
        previewView.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                camera?.cameraControl?.startFocusAndMetering(
                    FocusMeteringAction.Builder(point).setAutoCancelDuration(4, TimeUnit.SECONDS).build()
                )
                v.performClick()
            }
            true
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            requestCameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onResume() {
        super.onResume()
        // The default may have been changed in Profile
        if (ttaSwitch.isChecked != Prefs.tta(this)) ttaSwitch.isChecked = Prefs.tta(this)
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            // 4:3 for all use cases so the preview shows exactly what gets captured
            val resolutionSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
            val preview = Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .build()
                .also { it.setSurfaceProvider(previewView.surfaceProvider) }
            imageCapture = ImageCapture.Builder()
                .setResolutionSelector(resolutionSelector)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            imageAnalysis = analysis
            try {
                provider.unbindAll()
                val bound = provider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture, analysis
                )
                camera = bound
                torchButton.visibility = if (bound.cameraInfo.hasFlashUnit()) View.VISIBLE else View.GONE
                if (torchOn) setTorch(true)
                if (liveSwitch.isChecked) setLive(true)
            } catch (e: Exception) {
                Log.e(TAG, "Camera binding failed", e)
                Toast.makeText(this, getString(R.string.err_camera, e.message), Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun setTorch(on: Boolean) {
        torchOn = on
        camera?.cameraControl?.enableTorch(on)
        // Gold when the light is on
        val tint = if (on) 0xFFD9A520.toInt() else ContextCompat.getColor(this, R.color.white)
        ImageViewCompat.setImageTintList(torchButton, ColorStateList.valueOf(tint))
    }

    private fun setLive(enabled: Boolean) {
        liveOverlay.visibility = if (enabled) View.VISIBLE else View.GONE
        hintText.visibility = if (enabled) View.GONE else View.VISIBLE
        liveOverlay.text = ""
        val analysis = imageAnalysis ?: return
        if (enabled) analysis.setAnalyzer(cameraExecutor, ::analyzeFrame) else analysis.clearAnalyzer()
    }

    /** Live scan: one fast view (no TTA) about 3 times a second. Tap Capture for the full result. */
    private fun analyzeFrame(image: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLiveRun < LIVE_INTERVAL_MS) {
            image.close()
            return
        }
        lastLiveRun = now
        try {
            val bitmap = ImageUtils.rotate(image.toBitmap(), image.imageInfo.rotationDegrees)
            val classifier = liveClassifier
                ?: PaddyClassifier(applicationContext).also { liveClassifier = it }
            val prediction = classifier.classify(bitmap, useTta = false)
            runOnUiThread { showLive(prediction) }
        } catch (e: Exception) {
            Log.e(TAG, "Live analysis failed", e)
        } finally {
            image.close()
        }
    }

    private fun showLive(prediction: Prediction) {
        if (!liveSwitch.isChecked) return
        liveOverlay.text = if (prediction.isLeaf) {
            getString(
                R.string.live_result,
                DiseaseInfo.name(this, prediction.topIndex),
                prediction.confidence * 100,
            )
        } else {
            getString(R.string.live_no_leaf)
        }
    }

    private fun takePhoto() {
        val capture = imageCapture ?: return
        captureButton.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        setBusy(true)
        capture.takePicture(cameraExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val file = try {
                    val bitmap = ImageUtils.rotate(image.toBitmap(), image.imageInfo.rotationDegrees)
                    ImageUtils.saveJpeg(this@MainActivity, bitmap)
                } catch (e: Exception) {
                    Log.e(TAG, "Saving capture failed", e)
                    null
                } finally {
                    image.close()
                }
                runOnUiThread {
                    setBusy(false)
                    if (file != null) openResult(file) else showError(getString(R.string.err_save_photo))
                }
            }

            override fun onError(exception: ImageCaptureException) {
                Log.e(TAG, "Capture failed", exception)
                runOnUiThread {
                    setBusy(false)
                    showError(getString(R.string.err_capture_failed, exception.message))
                }
            }
        })
    }

    private fun handleGalleryImage(uri: Uri) {
        setBusy(true)
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching { ImageUtils.saveJpeg(this@MainActivity, ImageUtils.decodeUri(this@MainActivity, uri)) }
                    .onFailure { Log.e(TAG, "Gallery image failed", it) }
                    .getOrNull()
            }
            setBusy(false)
            if (file != null) openResult(file, fromGallery = true) else showError(getString(R.string.err_open_image))
        }
    }

    private fun openResult(file: File, fromGallery: Boolean = false) {
        startActivity(
            Intent(this, ResultActivity::class.java)
                .putExtra(ResultActivity.EXTRA_IMAGE_PATH, file.absolutePath)
                .putExtra(ResultActivity.EXTRA_USE_TTA, ttaSwitch.isChecked)
                .putExtra(ResultActivity.EXTRA_FROM_GALLERY, fromGallery)
        )
    }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        captureButton.isEnabled = !busy
        galleryButton.isEnabled = !busy
        captureButton.alpha = if (busy) 0.5f else 1f
    }

    private fun showError(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        super.onDestroy()
        imageAnalysis?.clearAnalyzer()
        cameraExecutor.shutdown()
        // Let an in-flight live frame finish before freeing the model
        cameraExecutor.awaitTermination(500, TimeUnit.MILLISECONDS)
        liveClassifier?.close()
        liveClassifier = null
    }

    companion object {
        private const val TAG = "PaddyNet"
        private const val LIVE_INTERVAL_MS = 350L
    }
}
