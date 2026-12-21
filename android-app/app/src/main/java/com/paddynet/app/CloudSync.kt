package com.paddynet.app

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * Optional online sharing of scan results to the PaddyNet database (Supabase).
 *
 * Offline first: every scan is saved in Room as before. When the user has agreed to share,
 * new scans are marked SYNC_PENDING and a WorkManager job sends them once there is internet,
 * retrying with back-off. Only the result is sent: no photo and no name.
 */
object CloudSync {
    // From Supabase: Connect button (or Project Settings > API Keys). Both values are public by design;
    // the database only lets this key ADD scans, never read them.
    private const val SUPABASE_URL = "https://myrmybfbuashwvocytpi.supabase.co"
    private const val SUPABASE_KEY = "sb_publishable_qfAqN32A91_8x_j5PMsDcg_4mVMCoCs"

    /** Matches a row in the model_versions table on the dashboard. */
    const val MODEL_VERSION = "mnv4s-v2"

    private const val TAG = "CloudSync"
    private const val WORK_NAME = "paddynet-sync"
    const val BATCH_SIZE = 50

    val isConfigured: Boolean
        get() = SUPABASE_URL.startsWith("https://") && !SUPABASE_URL.contains("YOUR-") && !SUPABASE_KEY.startsWith("YOUR_")

    /** Starts (or queues) a background upload that waits for internet. Safe to call often. */
    fun schedule(context: Context) {
        if (!isConfigured || !Prefs.shareScans(context)) return
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    enum class Outcome { SENT, REJECTED, TRY_LATER }

    /** Sends one batch (at most 100). Duplicates (same remoteId) are skipped by the server, so a retry is harmless. */
    suspend fun upload(context: Context, scans: List<Diagnosis>): Outcome = withContext(Dispatchers.IO) {
        val deviceId = Prefs.deviceId(context)
        val area = Prefs.area(context).take(80).ifBlank { null }
        val farm = Farm(
            Prefs.farmState(context).ifEmpty { null },
            Prefs.farmDistrict(context).ifEmpty { null },
            Prefs.farmGranary(context).ifEmpty { null },
        )
        val appVersion = appVersion(context)
        val rows = JSONArray()
        for (d in scans) rows.put(toJson(d, deviceId, area, farm, appVersion))
        val body = JSONObject().put("scans", rows)

        // The database function submit_scans adds the rows and skips any it already has
        val connection = URL("$SUPABASE_URL/rest/v1/rpc/submit_scans").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.doOutput = true
            connection.setRequestProperty("apikey", SUPABASE_KEY)
            // Older "anon" keys are JWTs and also go in Authorization; new sb_publishable_ keys must not
            if (SUPABASE_KEY.startsWith("eyJ")) connection.setRequestProperty("Authorization", "Bearer $SUPABASE_KEY")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }

            val code = connection.responseCode
            when {
                code in 200..299 -> {
                    Prefs.setSyncError(context, null)
                    Outcome.SENT
                }
                code == 408 || code == 429 || code >= 500 -> Outcome.TRY_LATER
                else -> {
                    val error = connection.errorStream?.bufferedReader()?.use { it.readText() }
                    Log.w(TAG, "Server refused scans: HTTP $code $error")
                    Prefs.setSyncError(context, "HTTP $code: ${error.orEmpty().take(300)}")
                    Outcome.REJECTED
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "Upload failed, will retry", e)
            Outcome.TRY_LATER
        } finally {
            connection.disconnect()
        }
    }

    /** The farm's place from Profile, sent with each scan. */
    private class Farm(val state: String?, val district: String?, val granary: String?)

    private fun toJson(d: Diagnosis, deviceId: String, area: String?, farm: Farm, appVersion: String) = JSONObject().apply {
        put("id", d.remoteId)
        put("device_id", deviceId)
        put("label", d.label)
        // Float rounding can give 1.0000001; the database only accepts 0..1
        put("confidence", d.confidence.toDouble().coerceIn(0.0, 1.0))
        put("probabilities", JSONArray().apply { d.probabilityArray().forEach { put(it.toDouble().coerceIn(0.0, 1.0)) } })
        put("used_tta", d.usedTta)
        put("inference_ms", d.inferenceMs)
        put("scanned_at", isoUtc(d.timestamp))
        put("area", area ?: JSONObject.NULL)
        // Where the farm is, picked from real lists in Profile (empty means not chosen)
        put("farm_state", farm.state ?: JSONObject.NULL)
        put("farm_district", farm.district ?: JSONObject.NULL)
        put("farm_granary", farm.granary ?: JSONObject.NULL)
        // District only ("Area only" or "Precise"); the point only with "Precise", rounded to about 100 m
        put("district", d.district ?: JSONObject.NULL)
        put("state", d.state ?: JSONObject.NULL)
        put("location_mode", d.locationMode)
        put("latitude", d.latitude?.let { round3(it) } ?: JSONObject.NULL)
        put("longitude", d.longitude?.let { round3(it) } ?: JSONObject.NULL)
        put("app_version", appVersion)
        put("model_version", MODEL_VERSION)
        // The farmer's "Was this result right?" answer, if given. Re-sending a scan with an answer updates it online.
        put("feedback", d.feedback ?: JSONObject.NULL)
        put("true_label", d.trueLabel ?: JSONObject.NULL)
        put("feedback_at", d.feedbackAt?.let { isoUtc(it) } ?: JSONObject.NULL)
    }

    private fun round3(value: Double) = (value * 1000).roundToLong() / 1000.0

    private fun isoUtc(time: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(time))

    private fun appVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull() ?: "1.0"
}

/** Background job: sends every waiting scan in batches, then stops. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        if (!CloudSync.isConfigured || !Prefs.shareScans(context)) return Result.success()
        val dao = AppDatabase.get(context).diagnosisDao()

        while (true) {
            val batch = dao.pendingSync(CloudSync.BATCH_SIZE)
            if (batch.isEmpty()) return Result.success()
            val ids = batch.map { it.id }
            when (CloudSync.upload(context, batch)) {
                CloudSync.Outcome.SENT -> {
                    dao.setSyncState(ids, Diagnosis.SYNC_SENT)
                    Prefs.setLastSync(context, System.currentTimeMillis())
                }
                // Mark them so one bad batch does not block the queue forever
                CloudSync.Outcome.REJECTED -> dao.setSyncState(ids, Diagnosis.SYNC_FAILED)
                CloudSync.Outcome.TRY_LATER -> return Result.retry()
            }
        }
    }
}
