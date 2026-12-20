package com.genieacs.client

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.ui.CrashActivity
import com.genieacs.client.ui.LoginActivity
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.atomic.AtomicBoolean

class GenieAcsApp : Application() {

    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext

        // 1. Production Global Uncaught Exception Handler
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                val pw = PrintWriter(sw)
                throwable.printStackTrace(pw)
                val stackTrace = sw.toString()
                val cause = "${throwable.javaClass.name}: ${throwable.message ?: "No message"}"

                Log.e("GenieAcsCrash", "FATAL CRASH on thread ${thread.name}: $cause\n$stackTrace")

                val intent = Intent(this, CrashActivity::class.java).apply {
                    putExtra(CrashActivity.EXTRA_CRASH_CAUSE, cause)
                    putExtra(CrashActivity.EXTRA_CRASH_INFO, stackTrace)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                startActivity(intent)

                // Allow 300ms for ActivityManager IPC dispatch before process termination
                try {
                    Thread.sleep(300)
                } catch (_: InterruptedException) {}

                android.os.Process.killProcess(android.os.Process.myPid())
                System.exit(10)
            } catch (t: Throwable) {
                defaultHandler?.uncaughtException(thread, throwable)
            }
        }

        // 2. Safe theme & locale setup (harus sinkron agar tema/locale siap sebelum Activity dibuat)
        try {
            val prefs = AppPreferences(this)
            applyTheme(prefs.themeMode)
            if (prefs.language != AppPreferences.LANG_SYSTEM) {
                applyLanguage(prefs.language)
            }
        } catch (t: Throwable) {
            Log.e("GenieAcsApp", "Error in theme/locale init: ${t.message}")
        }

        // 3. Inisialisasi channel notifikasi & poller latar SETELAH onCreate selesai, agar cold start
        // tidak tertahan. Channel juga dibuat lazy oleh NotificationPoller/NotificationHelper.
        Handler(Looper.getMainLooper()).post {
            try {
                com.genieacs.client.notification.NotificationHelper.createNotificationChannels(this)
                if (AppPreferences(this).isLoggedIn) {
                    com.genieacs.client.notification.NotificationPoller.start(this)
                }
            } catch (t: Throwable) {
                Log.e("GenieAcsApp", "Error starting notification poller: ${t.message}")
            }
        }
    }

    companion object {
        @Volatile
        private var appContext: Context? = null
        private val sessionExpiredHandled = AtomicBoolean(false)

        /**
         * Direktori cache HTTP OkHttp (disk cache) — dipakai OkHttpClient bersama agar
         * respons GET yang cacheable (mis. daftar device/OLT/ODP) dapat dilayani dari disk
         * tanpa membebani jaringan. Mengembalikan null bila Application belum siap.
         */
        fun httpCacheDir(): java.io.File? {
            val ctx = appContext ?: return null
            return java.io.File(ctx.cacheDir, "http_cache")
        }

        fun resetSessionExpiredGuard() {
            sessionExpiredHandled.set(false)
        }

        fun handleSessionExpired() {
            val ctx = appContext ?: return
            if (!sessionExpiredHandled.compareAndSet(false, true)) return

            try {
                AppPreferences(ctx).clearSession()
                com.genieacs.client.notification.NotificationPoller.stop()
            } catch (t: Throwable) {
                Log.e("GenieAcsApp", "Error clearing expired session: ${t.message}")
            }

            Handler(Looper.getMainLooper()).post {
                try {
                    Toast.makeText(ctx, "Sesi telah berakhir. Silakan login kembali.", Toast.LENGTH_LONG).show()
                    val intent = Intent(ctx, LoginActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    }
                    ctx.startActivity(intent)
                } catch (t: Throwable) {
                    Log.e("GenieAcsApp", "Failed to navigate to LoginActivity: ${t.message}")
                }
            }
        }

        fun applyTheme(themeMode: Int) {
            val mode = when (themeMode) {
                AppPreferences.THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
                AppPreferences.THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            AppCompatDelegate.setDefaultNightMode(mode)
        }

        fun applyLanguage(languageCode: String) {
            try {
                if (languageCode != AppPreferences.LANG_SYSTEM) {
                    val locales = LocaleListCompat.forLanguageTags(languageCode)
                    AppCompatDelegate.setApplicationLocales(locales)
                }
            } catch (t: Throwable) {
                Log.e("GenieAcsApp", "Error applying language: ${t.message}")
            }
        }
    }
}
