package com.paddynet.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * "Re-check in 7 days": after a disease result, a reminder to scan the same plot again,
 * so the farmer sees whether the treatment is working. Everything stays on the phone.
 */
object Recheck {

    const val DAYS = 7L
    private const val CHANNEL = "recheck"
    private const val KEY_LABEL = "label"
    private const val KEY_ID = "diagnosis_id"

    private fun workName(diagnosisId: Long) = "recheck_$diagnosisId"

    /** When the reminder for this scan will fire, or 0 if none is set. */
    fun dueAt(context: Context, diagnosisId: Long): Long = Prefs.recheckAt(context, diagnosisId)

    fun schedule(context: Context, diagnosisId: Long, label: String) {
        val request = OneTimeWorkRequestBuilder<RecheckWorker>()
            .setInitialDelay(DAYS, TimeUnit.DAYS)
            .setInputData(workDataOf(KEY_LABEL to label, KEY_ID to diagnosisId))
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(workName(diagnosisId), ExistingWorkPolicy.REPLACE, request)
        Prefs.setRecheckAt(context, diagnosisId, System.currentTimeMillis() + TimeUnit.DAYS.toMillis(DAYS))
    }

    fun cancel(context: Context, diagnosisId: Long) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(workName(diagnosisId))
        Prefs.setRecheckAt(context, diagnosisId, 0L)
    }

    /** Android 13+ asks before an app may show notifications. */
    fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    internal fun notify(context: Context, diagnosisId: Long, label: String) {
        if (!canNotify(context)) return
        val manager = NotificationManagerCompat.from(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL, context.getString(R.string.recheck_channel), NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        // Tapping opens the camera, with Home behind it for Back
        val open = PendingIntent.getActivities(
            context,
            diagnosisId.toInt(),
            arrayOf(
                Intent(context, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                Intent(context, MainActivity::class.java),
            ),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setColor(ContextCompat.getColor(context, R.color.pn_primary))
            .setContentTitle(context.getString(R.string.recheck_title))
            .setContentText(context.getString(R.string.recheck_body, DiseaseInfo.nameForLabel(context, label)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(diagnosisId.toInt(), notification)
        } catch (e: SecurityException) {
            // Permission was taken away after the reminder was set
        }
        Prefs.setRecheckAt(context, diagnosisId, 0L)
    }

    class RecheckWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
        override fun doWork(): Result {
            val label = inputData.getString(KEY_LABEL) ?: return Result.success()
            notify(applicationContext, inputData.getLong(KEY_ID, 0L), label)
            return Result.success()
        }
    }
}
