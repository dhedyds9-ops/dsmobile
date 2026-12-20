package com.genieacs.client.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.genieacs.client.R
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivitySettingsBinding
import com.genieacs.client.ui.dialog.ProfileAndSettingsBottomSheet

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var prefs: AppPreferences

    // Guard anti-double-tap saat memeriksa pembaruan (pengganti modal ProgressDialog).
    private var isCheckingUpdate = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)

        setupToolbar()
        populateUserData()
        setupSettingsActions()
        setupBottomNavigation()
    }

    override fun onResume() {
        super.onResume()
        populateUserData()
        com.genieacs.client.utils.AppUpdateHelper.resumePendingInstallIfAllowed(this)
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }
        binding.btnSettingsAction.setOnClickListener {
            openProfileSheet()
        }
    }

    private fun populateUserData() {
        val userName = prefs.userName.ifBlank { "Dedi Suryadi" }
        binding.tvSettingsUserName.text = userName

        val userRole = prefs.userRole.uppercase()
        val roleDisplay = when (userRole) {
            "RESELLER" -> "Reseller Premium"
            "TEKNISI", "TECHNICIAN" -> "Teknisi Lapangan"
            "ADMINISTRATOR", "ADMIN" -> "Administrator ISP"
            "SUPERADMIN" -> "Super Administrator"
            else -> if (userRole.isNotBlank()) userRole else "Reseller Premium"
        }
        binding.tvSettingsUserRole.text = roleDisplay

        // Extract initials (e.g., "Dedi Suryadi" -> "DS")
        val initials = userName.split(" ")
            .filter { it.isNotBlank() }
            .take(2)
            .map { it.first().uppercaseChar() }
            .joinToString("")
        binding.tvSettingsAvatarInitials.text = if (initials.isNotBlank()) initials else "DS"

        // Theme label
        val currentNight = prefs.themeMode == AppPreferences.THEME_DARK
        binding.tvCurrentThemeLabel.text = if (currentNight) "Gelap" else "Terang"

        // Version name
        try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            binding.tvAppVersion.text = "v${pInfo.versionName}"
        } catch (_: Exception) {
            binding.tvAppVersion.text = "v1.0.0"
        }
    }

    private fun setupSettingsActions() {
        // 1. Profile Hero Card
        binding.cardUserProfile.setOnClickListener {
            openProfileSheet()
        }

        // 2. Informasi Aplikasi / Profil Staf
        binding.btnSettingAppInfo.setOnClickListener {
            openProfileSheet()
        }

        // Keamanan Akun & Sandi
        binding.btnSettingSecurity.setOnClickListener {
            openSecuritySheet()
        }

        // 3. Pengaturan Notifikasi
        binding.switchNotifications.setOnCheckedChangeListener { _, isChecked ->
            val msg = if (isChecked) "Notifikasi operasional diaktifkan" else "Notifikasi dibisukan"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        // 4. Mode Tampilan (Terang / Gelap)
        binding.btnSettingThemeMode.setOnClickListener {
            toggleThemeMode()
        }

        // 5. Bahasa
        binding.btnSettingLanguage.setOnClickListener {
            Toast.makeText(this, "Bahasa default saat ini: Bahasa Indonesia", Toast.LENGTH_SHORT).show()
        }

        // 6. Backup & Restore
        binding.btnSettingBackup.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Backup & Restore")
                .setMessage("Data transaksi, log teknisi, dan konfigurasi OLT disinkronkan secara otomatis dan terenkripsi ke server cloud dsBilling.")
                .setPositiveButton("Mengerti", null)
                .show()
        }

        // 7. Bantuan
        binding.btnSettingHelp.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Bantuan & Dukungan dsBilling")
                .setMessage("Butuh panduan operasional atau integrasi teknis MikroTik / GenieACS?\n\nHubungi tim bantuan teknis dsBilling.")
                .setPositiveButton("Buka Dokumentasi") { _, _ ->
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com"))
                    try { startActivity(intent) } catch (_: Exception) {}
                }
                .setNegativeButton("Tutup", null)
                .show()
        }

        // 8. Tentang Aplikasi & Cek Pembaruan
        binding.btnSettingAbout.setOnClickListener {
            if (isCheckingUpdate) return@setOnClickListener
            val pInfo = try { packageManager.getPackageInfo(packageName, 0) } catch (_: Exception) { null }
            val vName = pInfo?.versionName ?: "1.1.2"
            val vCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                pInfo?.longVersionCode?.toInt() ?: 1
            } else {
                @Suppress("DEPRECATION")
                pInfo?.versionCode ?: 1
            }

            isCheckingUpdate = true
            binding.progressBarTop.visibility = View.VISIBLE

            this@SettingsActivity.lifecycleScope.launch {
                val api = com.genieacs.client.data.network.DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                val result = api.checkUpdate(vCode)
                isCheckingUpdate = false
                if (isFinishing || isDestroyed) return@launch
                binding.progressBarTop.visibility = View.GONE

                result.onSuccess { updateInfo ->
                    if (updateInfo.update_available) {
                        com.genieacs.client.utils.AppUpdateHelper.showUpdateDialog(this@SettingsActivity, updateInfo)
                    } else {
                        AlertDialog.Builder(this@SettingsActivity)
                            .setTitle("dsBilling — Versi Terbaru")
                            .setMessage("Aplikasi Anda sudah menggunakan versi paling baru (v${updateInfo.latest_version_name}).\n\nPlatform Manajemen ISP Multi-Tenant, MikroTik API & GenieACS TR-069.\n\n© 2026 dsBilling Ecosystem.")
                            .setPositiveButton("Tutup", null)
                            .show()
                    }
                }.onFailure { err ->
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle("dsBilling — Versi ${vName}")
                        .setMessage("Versi Aplikasi: v${vName}\n\nTidak dapat terhubung ke server pembaruan: ${err.message}")
                        .setPositiveButton("Tutup", null)
                        .show()
                }
            }
        }

        // 9. Keluar Akun (Logout)
        binding.btnLogout.setOnClickListener {
            confirmLogout()
        }
    }

    private fun toggleThemeMode() {
        val newTheme = if (prefs.themeMode == AppPreferences.THEME_DARK) {
            AppPreferences.THEME_LIGHT
        } else {
            AppPreferences.THEME_DARK
        }
        prefs.themeMode = newTheme
        com.genieacs.client.GenieAcsApp.applyTheme(newTheme)
        binding.tvCurrentThemeLabel.text = if (newTheme == AppPreferences.THEME_DARK) "Gelap" else "Terang"
        Toast.makeText(this, "Tema diubah ke ${if (newTheme == AppPreferences.THEME_DARK) "Mode Gelap" else "Mode Terang"}", Toast.LENGTH_SHORT).show()
    }

    private fun openProfileSheet() {
        val sheet = ProfileAndSettingsBottomSheet()
        sheet.onThemeChangedListener = {
            val isDark = prefs.themeMode == AppPreferences.THEME_DARK
            binding.tvCurrentThemeLabel.text = if (isDark) "Gelap" else "Terang"
        }
        sheet.onLogoutListener = {
            confirmLogout()
        }
        sheet.show(supportFragmentManager, ProfileAndSettingsBottomSheet.TAG)
    }

    private fun openSecuritySheet() {
        val sheet = com.genieacs.client.ui.dialog.SecuritySettingsBottomSheet.newInstance()
        sheet.onProfileUpdatedListener = {
            populateUserData()
        }
        sheet.show(supportFragmentManager, com.genieacs.client.ui.dialog.SecuritySettingsBottomSheet.TAG)
    }

    private fun confirmLogout() {
        AlertDialog.Builder(this)
            .setTitle("Konfirmasi Keluar")
            .setMessage("Apakah Anda yakin ingin keluar dari akun dsBilling?")
            .setPositiveButton("Keluar") { _, _ ->
                prefs.clearSession()
                val intent = Intent(this, LoginActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
                startActivity(intent)
                finish()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun setupBottomNavigation() {
        binding.bottomNavigation.selectedItemId = R.id.nav_settings
        binding.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> {
                    startActivity(Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    })
                    finish()
                    true
                }
                R.id.nav_devices -> {
                    startActivity(Intent(this, DeviceActivity::class.java))
                    finish()
                    true
                }
                R.id.nav_map -> {
                    startActivity(Intent(this, NetworkMapActivity::class.java))
                    finish()
                    true
                }
                R.id.nav_settings -> true
                else -> false
            }
        }
    }
}
