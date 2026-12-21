package com.paddynet.app

import android.app.Application
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import java.io.File

/** Applies the saved Light/Dark/System choice before the first screen is drawn. */
class PaddyNetApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Development aid: keep the last crash in the app's private files (never shown on screen)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { File(filesDir, CRASH_FILE).writeText(Log.getStackTraceString(error)) }
            previous?.uncaughtException(thread, error)
        }
        AppCompatDelegate.setDefaultNightMode(Prefs.themeMode(this))
        // Send any shared scans still waiting from last time
        CloudSync.schedule(this)
    }

    companion object {
        const val CRASH_FILE = "last_crash.txt"
    }
}
