package com.genieacs.client.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.network.AccessDeniedException
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityLoginBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.net.URI

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private lateinit var prefs: AppPreferences
    private var isPasswordVisible: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        com.genieacs.client.GenieAcsApp.resetSessionExpiredGuard()
        prefs = AppPreferences(this)

        // Session Auto-login Check
        if (prefs.isLoggedIn && prefs.hasConfiguredServer) {
            if (prefs.rememberMe) {
                navigateToMain()
                return
            } else {
                // If remember me was unchecked, discard session token upon restart
                prefs.clearSession()
            }
        }

        setupUI()
        setupListeners()
        checkForUpdates(silent = true)
    }

    override fun onResume() {
        super.onResume()
        com.genieacs.client.utils.AppUpdateHelper.resumePendingInstallIfAllowed(this)
    }

    private fun setupUI() {
        binding.cbRememberMe.isChecked = prefs.rememberMe
        binding.etLoginUsername.setText(prefs.userName.ifBlank { prefs.userEmail })
        updatePartnerDisplay()
        fetchPartnerInfoFromWeb()
    }

    private fun updatePartnerDisplay() {
        val partnerName = prefs.partnerName.ifBlank { "PT MSTORE DIGITAL NUSANTARA" }
        val licenseNo = prefs.partnerLicenseNo.ifBlank { "Izin ISP Kominfo RI" }
        binding.tvPartnerCardTitle.text = "Mitra Resmi ISP"
        binding.tvPartnerCardSubtitle.text = "$partnerName • $licenseNo"
    }

    private fun fetchPartnerInfoFromWeb() {
        lifecycleScope.launch {
            val candidateServers = mutableListOf<String>()
            val activeUrl = AppPreferences.sanitizeServerUrl(prefs.dsBillingUrl.ifBlank { AppPreferences.DEFAULT_DSBILLING_URL })
            candidateServers.add(activeUrl)

            for (clusterServer in AppPreferences.DEFAULT_CLUSTER_SERVERS) {
                val sanitized = AppPreferences.sanitizeServerUrl(clusterServer)
                if (candidateServers.none { it.equals(sanitized, ignoreCase = true) }) {
                    candidateServers.add(sanitized)
                }
            }

            for (serverUrl in candidateServers) {
                try {
                    val apiService = DsBillingApiService(baseUrl = serverUrl)
                    val res = apiService.getPartnerInfo()
                    if (res.isSuccess) {
                        val data = res.getOrThrow()
                        prefs.savePartnerInfo(data)
                        updatePartnerDisplay()
                        break
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun showPartnerInfoDialog() {
        val partnerName = prefs.partnerLegalName.ifBlank { prefs.partnerName.ifBlank { "PT MSTORE DIGITAL NUSANTARA" } }
        val licenseNo = prefs.partnerLicenseNo.ifBlank { "Izin Penyelenggara Jasa Internet (ISP) Kominfo RI" }
        val serviceType = prefs.partnerServiceType.ifBlank { "Dedicated Internet & FTTH Backbone" }
        val description = prefs.partnerDescription.ifBlank {
            "Layanan internet diselenggarakan secara legal melalui kemitraan strategis dengan $partnerName sebagai penyedia jaringan backbone dan upstream berlisensi resmi Kominfo RI."
        }

        val msg = """
            Penyelenggara:
            $partnerName

            Legalitas & Lisensi:
            $licenseNo

            Kategori Layanan:
            $serviceType

            Keterangan Kemitraan:
            $description
        """.trimIndent()

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("🤝 Kemitraan Resmi & Upstream ISP")
            .setMessage(msg)
            .setPositiveButton("Tutup", null)

        val website = prefs.partnerWebsite
        if (website.isNotBlank()) {
            builder.setNeutralButton("Kunjungi Website") { _, _ ->
                try {
                    val fullUrl = if (!website.startsWith("http://") && !website.startsWith("https://")) "https://$website" else website
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fullUrl)))
                } catch (_: Exception) {
                    Toast.makeText(this, "Tidak dapat membuka peramban web.", Toast.LENGTH_SHORT).show()
                }
            }
        }

        builder.show()
    }

    private fun setupListeners() {
        // Password Visibility Toggle
        binding.btnTogglePasswordVisibility.setOnClickListener {
            togglePasswordVisibility()
        }

        // Login Button
        binding.btnLoginConnect.setOnClickListener {
            attemptLogin()
        }

        // Keyboard Done Action
        binding.etLoginPassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                attemptLogin()
                true
            } else {
                false
            }
        }

        // Mitra ISP Card (Replaces technical Server Config)
        binding.btnPartnerIspCard.setOnClickListener {
            showPartnerInfoDialog()
        }

        // Hidden developer trigger: Long press logo to open advanced Server URL settings if ever needed
        binding.ivLoginLogo.setOnLongClickListener {
            showServerConfigDialog()
            true
        }

        // Forgot Password
        binding.btnForgotPassword.setOnClickListener {
            showForgotPasswordDialog()
        }

        // Privacy Policy & Terms of Service
        binding.tvPrivacyPolicy.setOnClickListener {
            val url = "${prefs.dsBillingUrl.trimEnd('/')}/terms"
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "Tidak dapat membuka peramban web.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun togglePasswordVisibility() {
        isPasswordVisible = !isPasswordVisible
        if (isPasswordVisible) {
            binding.etLoginPassword.transformationMethod = HideReturnsTransformationMethod.getInstance()
            binding.btnTogglePasswordVisibility.setImageResource(R.drawable.ic_eye_toggle_on)
        } else {
            binding.etLoginPassword.transformationMethod = PasswordTransformationMethod.getInstance()
            binding.btnTogglePasswordVisibility.setImageResource(R.drawable.ic_eye_toggle_off)
        }
        binding.etLoginPassword.setSelection(binding.etLoginPassword.text?.length ?: 0)
    }

    private fun attemptLogin() {
        val loginInput = binding.etLoginUsername.text?.toString()?.trim().orEmpty()
        val pass = binding.etLoginPassword.text?.toString().orEmpty()

        if (loginInput.isBlank()) {
            showError("Username atau Email wajib diisi.")
            binding.etLoginUsername.requestFocus()
            return
        }

        if (pass.isBlank()) {
            showError("Kata sandi wajib diisi.")
            binding.etLoginPassword.requestFocus()
            return
        }

        // Build candidate cluster servers (active server first, then default cluster candidates)
        val candidateServers = mutableListOf<String>()
        val activeUrl = AppPreferences.sanitizeServerUrl(prefs.dsBillingUrl.ifBlank { AppPreferences.DEFAULT_DSBILLING_URL })
        candidateServers.add(activeUrl)

        for (clusterServer in AppPreferences.DEFAULT_CLUSTER_SERVERS) {
            val sanitized = AppPreferences.sanitizeServerUrl(clusterServer)
            if (candidateServers.none { it.equals(sanitized, ignoreCase = true) }) {
                candidateServers.add(sanitized)
            }
        }

        // Prevent double submit & show progress
        setLoadingState(true)

        lifecycleScope.launch {
            var lastError: Throwable? = null
            var loginSuccess = false

            for (serverUrl in candidateServers) {
                try {
                    val apiService = DsBillingApiService(baseUrl = serverUrl)
                    val res = apiService.login(loginInput, pass)

                    if (res.isSuccess) {
                        val loginRes = res.getOrThrow()
                        val finalUrl = AppPreferences.sanitizeServerUrl(loginRes.server_url?.ifBlank { null } ?: serverUrl)
                        saveSessionData(loginRes, finalUrl)
                        loginSuccess = true

                        val brand = loginRes.user.brand_name?.ifBlank { null }
                            ?: if (finalUrl.contains("winets", ignoreCase = true)) "Winets" else "Mstore"

                        showLoginSuccessPopup(loginRes.user, brand) {
                            navigateToMain()
                        }
                        break
                    } else {
                        lastError = res.exceptionOrNull()
                        // If access denied due to role restriction (e.g. customer), do not retry other servers
                        if (lastError is AccessDeniedException) {
                            break
                        }
                    }
                } catch (e: Exception) {
                    lastError = e
                }
            }

            setLoadingState(false)

            if (!loginSuccess) {
                val errorMsg = when (lastError) {
                    is AccessDeniedException -> lastError.message ?: "Akses ditolak: Aplikasi khusus staf internal operasional ISP."
                    else -> lastError?.message ?: "Login gagal. Periksa username dan password Anda pada cluster server."
                }
                showError(errorMsg)
            }
        }
    }



    private fun showServerConfigDialog() {
        val input = EditText(this).apply {
            setText(prefs.dsBillingUrl)
            hint = "https://mstore.mstore.id"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }

        val container = FrameLayout(this).apply {
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("⚙️ Pengaturan Server (Opsional)")
            .setMessage("Aplikasi otomatis mendeteksi cluster Mstore dan Winets. Anda hanya perlu mengubah URL ini jika menggunakan server khusus on-premise atau domain kustom.")
            .setView(container)
            .setPositiveButton("Simpan") { _, _ ->
                val raw = input.text?.toString()?.trim().orEmpty()
                if (raw.isNotBlank()) {
                    val sanitized = AppPreferences.sanitizeServerUrl(raw)
                    if (isValidServerUrl(sanitized)) {
                        // Warn if switching server will revoke active session
                        if (prefs.isLoggedIn && sanitized != prefs.dsBillingUrl) {
                            showServerChangeWarningDialog(sanitized)
                        } else {
                            prefs.setServerUrlSafely(sanitized)
                            updatePartnerDisplay()
                            fetchPartnerInfoFromWeb()
                            Toast.makeText(this, "URL Server diperbarui: $sanitized", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        showError("Format URL Server tidak valid atau tidak aman. Gunakan format HTTPS.")
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showServerChangeWarningDialog(newUrl: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Ganti Alamat Server?")
            .setMessage("Mengubah alamat server akan menghapus sesi token aktif sebelumnya demi mencegah kebocoran kredensial ke server lain. Lanjutkan?")
            .setPositiveButton("Ya, Ganti") { _, _ ->
                prefs.setServerUrlSafely(newUrl)
                updatePartnerDisplay()
                fetchPartnerInfoFromWeb()
                Toast.makeText(this, "Server diganti. Silakan masuk kembali.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showForgotPasswordDialog() {
        val input = EditText(this).apply {
            hint = "Username atau Email akun Anda"
            setText(binding.etLoginUsername.text?.toString()?.trim().orEmpty())
            setSingleLine(true)
        }

        val container = FrameLayout(this).apply {
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Lupa Password Akun?")
            .setMessage("Demi keamanan operasional jaringan ISP, reset akun teknisi & staf diproses melalui Administrator / NOC cabang Anda. Masukkan username/email untuk mengirim permintaan:")
            .setView(container)
            .setPositiveButton("Kirim Permintaan") { _, _ ->
                val userOrEmail = input.text?.toString()?.trim().orEmpty()
                if (userOrEmail.isNotBlank()) {
                    lifecycleScope.launch {
                        val apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl)
                        val res = apiService.requestPasswordReset(userOrEmail)
                        res.onSuccess { msg ->
                            MaterialAlertDialogBuilder(this@LoginActivity)
                                .setTitle("Permintaan Terkirim")
                                .setMessage(msg)
                                .setPositiveButton("OK", null)
                                .show()
                        }.onFailure { err ->
                            Toast.makeText(this@LoginActivity, err.message ?: "Gagal mengirim permintaan reset", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun isValidServerUrl(url: String): Boolean {
        return try {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase() ?: ""
            val host = uri.host ?: ""
            (scheme == "https" || (scheme == "http" && (host == "10.0.2.2" || host == "localhost" || host == "127.0.0.1"))) && host.isNotBlank()
        } catch (_: Exception) {
            false
        }
    }

    private fun showLoginSuccessPopup(user: com.genieacs.client.data.model.DsBillingUser, brand: String, onContinue: () -> Unit) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_login_success, null)
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val tvName = dialogView.findViewById<android.widget.TextView>(R.id.tvSuccessUserName)
        val tvRole = dialogView.findViewById<android.widget.TextView>(R.id.tvSuccessUserRole)
        val tvBrand = dialogView.findViewById<android.widget.TextView>(R.id.tvSuccessBrand)
        val btnContinue = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnContinueToDashboard)

        tvName?.text = user.name
        val roleStr = user.job_title?.ifBlank { null } ?: when (user.role.uppercase()) {
            "RESELLER" -> "Reseller Premium"
            "TEKNISI", "TECHNICIAN" -> "Teknisi Lapangan"
            "ADMINISTRATOR", "ADMIN" -> "Administrator ISP"
            "SUPERADMIN" -> "Super Administrator"
            else -> user.role
        }
        tvRole?.text = roleStr
        val branchStr = user.branch_name ?: user.wilayah ?: "Pusat"
        tvBrand?.text = "Sistem: $brand · $branchStr"

        btnContinue?.setOnClickListener {
            dialog.dismiss()
            onContinue()
        }

        dialog.show()

        lifecycleScope.launch {
            kotlinx.coroutines.delay(1400)
            if (dialog.isShowing) {
                dialog.dismiss()
                onContinue()
            }
        }
    }

    private fun saveSessionData(loginRes: com.genieacs.client.data.model.DsBillingLoginResponse, formattedUrl: String) {
        val remember = binding.cbRememberMe.isChecked
        prefs.rememberMe = remember

        // Save server URL and encrypted token in Android Keystore
        prefs.dsBillingUrl = formattedUrl
        prefs.dsBillingToken = loginRes.token
        prefs.userId = loginRes.user.id
        prefs.userName = loginRes.user.name
        prefs.username = loginRes.user.username ?: loginRes.user.email
        prefs.userEmail = loginRes.user.email
        prefs.userRole = loginRes.user.role
        prefs.jobTitle = loginRes.user.job_title ?: loginRes.user.role
        prefs.branchId = loginRes.user.branch_id
        prefs.userWilayah = loginRes.user.wilayah
        prefs.branchName = loginRes.user.branch_name
        prefs.brandName = loginRes.user.brand_name
        prefs.brandLogoUrl = loginRes.user.logo_url
        prefs.companyId = loginRes.user.company_id ?: 1L
        prefs.permissions = loginRes.user.permissions
        prefs.cachedDevicesJson = ""

        // Sync FCM device token asynchronously
        val fcmToken = prefs.fcmToken
        if (fcmToken.isNotBlank()) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val api = DsBillingApiService(formattedUrl, loginRes.token)
                    api.registerDeviceToken(
                        deviceId = prefs.deviceId,
                        fcmToken = fcmToken,
                        deviceName = "Android ${android.os.Build.MODEL}",
                        appVersion = com.genieacs.client.BuildConfig.VERSION_NAME
                    )
                } catch (_: Exception) {}
            }
        }
    }



    private fun setLoadingState(isLoading: Boolean) {
        binding.progressLogin.visibility = if (isLoading) View.VISIBLE else View.GONE
        binding.btnLoginConnect.isEnabled = !isLoading
        binding.etLoginUsername.isEnabled = !isLoading
        binding.etLoginPassword.isEnabled = !isLoading
        binding.btnPartnerIspCard.isEnabled = !isLoading
        if (isLoading) {
            binding.tvLoginError.visibility = View.GONE
        }
    }

    private fun showError(message: String) {
        binding.tvLoginError.text = message
        binding.tvLoginError.visibility = View.VISIBLE
        binding.scrollViewLogin.smoothScrollTo(0, binding.tvLoginError.top)
    }

    private fun checkForUpdates(silent: Boolean = false) {
        val currentVersionCode = try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                pInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pInfo.versionCode
            }
        } catch (_: Exception) {
            1
        }

        lifecycleScope.launch {
            val serverUrl = prefs.dsBillingUrl.ifBlank { AppPreferences.DEFAULT_DSBILLING_URL }
            val api = DsBillingApiService(serverUrl, prefs.dsBillingToken)
            val result = api.checkUpdate(currentVersionCode)
            result.onSuccess { updateInfo ->
                if (updateInfo.update_available) {
                    com.genieacs.client.utils.AppUpdateHelper.showUpdateDialog(this@LoginActivity, updateInfo)
                } else if (!silent) {
                    Toast.makeText(this@LoginActivity, "dsBilling versi terbaru (v${updateInfo.latest_version_name})", Toast.LENGTH_SHORT).show()
                }
            }.onFailure {
                if (!silent) {
                    Toast.makeText(this@LoginActivity, "Gagal memeriksa pembaruan: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun navigateToMain() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        finish()
    }
}
