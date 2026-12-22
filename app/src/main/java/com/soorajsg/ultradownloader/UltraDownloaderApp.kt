package com.soorajsg.ultradownloader

import android.app.Application
import android.os.Process
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records the previous uncaught application exception so the next launch can
 * show a readable diagnostic screen instead of crashing repeatedly.
 */
class UltraDownloaderApp : Application() {
    override fun onCreate() {
        super.onCreate()

        val systemHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val trace = StringWriter()
                error.printStackTrace(PrintWriter(trace))
                val timestamp = SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss z",
                    Locale.US
                ).format(Date())

                File(filesDir, "ultradownloader_last_crash.txt").writeText(
                    "UltraDownloader crash report\n" +
                        "Time: $timestamp\n" +
                        "Thread: ${thread.name}\n" +
                        "Android: ${android.os.Build.VERSION.RELEASE} " +
                        "(SDK ${android.os.Build.VERSION.SDK_INT})\n" +
                        "Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n\n" +
                        trace.toString()
                )
            } catch (_: Throwable) {
                // Preserve the original exception even if report writing fails.
            }

            if (systemHandler != null) {
                systemHandler.uncaughtException(thread, error)
            } else {
                Process.killProcess(Process.myPid())
            }
        }
    }
}
