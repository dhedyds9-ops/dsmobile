package com.genieacs.client.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityCrashBinding

class CrashActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCrashBinding

    companion object {
        const val EXTRA_CRASH_INFO = "extra_crash_info"
        const val EXTRA_CRASH_CAUSE = "extra_crash_cause"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCrashBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val crashCause = intent.getStringExtra(EXTRA_CRASH_CAUSE) ?: "Unknown Exception"
        val crashInfo = intent.getStringExtra(EXTRA_CRASH_INFO) ?: "No stack trace available."

        binding.tvCrashCause.text = crashCause
        binding.tvStackTrace.text = crashInfo

        binding.btnCopyError.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("dsBilling Crash Report", "$crashCause\n\n$crashInfo")
            clipboard.setPrimaryClip(clip)
            Toast.makeText(this, "Laporan error disalin ke clipboard!", Toast.LENGTH_SHORT).show()
        }

        binding.btnShareLog.setOnClickListener {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Laporan Gangguan dsBilling Mobile")
                putExtra(Intent.EXTRA_TEXT, "Penyebab:\n$crashCause\n\nStack Trace:\n$crashInfo")
            }
            startActivity(Intent.createChooser(intent, "Kirim Laporan Gangguan"))
        }

        binding.btnResetAndRestart.setOnClickListener {
            try {
                // Clear user session to fix corrupted local preferences
                val prefs = AppPreferences(this)
                prefs.dsBillingToken = ""
                prefs.cachedDevicesJson = ""
            } catch (_: Exception) {}

            val restartIntent = Intent(this, LoginActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            startActivity(restartIntent)
            finish()
        }
    }
}
