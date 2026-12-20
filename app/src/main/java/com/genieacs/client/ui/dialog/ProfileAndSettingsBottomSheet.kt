package com.genieacs.client.ui.dialog

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetProfileSettingsBinding
import com.genieacs.client.ui.LoginActivity
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

class ProfileAndSettingsBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetProfileSettingsBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences

    var onThemeChangedListener: (() -> Unit)? = null
    var onLogoutListener: (() -> Unit)? = null

    // Guard anti-double-tap saat memeriksa pembaruan (pengganti modal ProgressDialog).
    private var isCheckingUpdate = false

    companion object {
        const val TAG = "ProfileAndSettingsBottomSheet"
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetProfileSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())

        setupProfileHeader()
        setupActionListeners()
    }

    private fun setupProfileHeader() {
        val name = prefs.userName.ifBlank { prefs.userEmail.ifBlank { "Staf dsBilling" } }
        val role = prefs.userRole.uppercase()
        val jobTitle = prefs.jobTitle.ifBlank { role }
        val branchId = prefs.branchId ?: 1
        val email = prefs.userEmail.ifBlank { "-" }
        val serverUrl = prefs.dsBillingUrl.ifBlank { "https://mstore.mstore.id" }

        binding.tvProfileName.text = name
        binding.tvProfileRoleBadge.text = role
        binding.tvProfileJobFunction.text = jobTitle
        binding.tvProfileEmail.text = "Email: $email"
        binding.tvProfileServerUrl.text = "Server: $serverUrl"
        binding.tvProfileBranchInfo.text = "Cabang #$branchId • dsBilling SaaS Multi-Tenant"

        // Initials (2 letters)
        val initials = name.split(" ")
            .filter { it.isNotBlank() }
            .take(2)
            .map { it.first().uppercaseChar() }
            .joinToString("")
        binding.tvAvatarInitials.text = if (initials.isNotBlank()) initials else "DS"

        // Theme label
        updateThemeUI()

        // Language label
        binding.tvCurrentLanguage.text = if (prefs.language == AppPreferences.LANG_EN) "English" else "Bahasa Indonesia"

        // App Version Name
        val pInfo = try { requireContext().packageManager.getPackageInfo(requireContext().packageName, 0) } catch (_: Exception) { null }
        binding.tvAppVersionCode.text = "v${pInfo?.versionName ?: "1.1.2"}"
    }

    private fun updateThemeUI() {
        val isDark = prefs.themeMode == AppPreferences.THEME_DARK
        binding.tvCurrentThemeLabel.text = if (isDark) "Mode Gelap (Aktif)" else "Mode Terang (Aktif)"
        binding.ivThemeIcon.setImageResource(if (isDark) R.drawable.ic_theme_light else R.drawable.ic_theme_dark)
        binding.tvThemeToggleAction.text = if (isDark) "Ubah Terang" else "Ubah Gelap"
    }

    private fun setupActionListeners() {
        binding.btnCloseProfile.setOnClickListener {
            dismiss()
        }

        // Security & Password Settings
        binding.btnRowSecuritySettings.setOnClickListener {
            val secSheet = SecuritySettingsBottomSheet.newInstance()
            secSheet.onProfileUpdatedListener = {
                setupProfileHeader()
            }
            secSheet.show(parentFragmentManager, SecuritySettingsBottomSheet.TAG)
        }

        // Toggle Theme
        binding.btnRowToggleTheme.setOnClickListener {
            val newTheme = if (prefs.themeMode == AppPreferences.THEME_DARK) {
                AppPreferences.THEME_LIGHT
            } else {
                AppPreferences.THEME_DARK
            }
            prefs.themeMode = newTheme
            com.genieacs.client.GenieAcsApp.applyTheme(newTheme)
            updateThemeUI()
            onThemeChangedListener?.invoke()
            Toast.makeText(requireContext(), "Tema diubah ke ${if (newTheme == AppPreferences.THEME_DARK) "Mode Gelap" else "Mode Terang"}", Toast.LENGTH_SHORT).show()
        }

        // Change Language
        binding.btnRowLanguage.setOnClickListener {
            showLanguageDialog()
        }

        // Web Portal (SSO 1-Klik ke Web Portal dsBilling)
        binding.btnRowWebPortal.setOnClickListener {
            dismiss()
            try {
                val intent = Intent(requireContext(), com.genieacs.client.ui.WebPortalActivity::class.java)
                startActivity(intent)
            } catch (e: Exception) {
                val base = prefs.dsBillingUrl.ifBlank { "https://mstore.mstore.id" }.trimEnd('/')
                val role = prefs.userRole.uppercase()
                val targetUrl = when (role) {
                    "TECHNICIAN" -> "$base/technician-portal/dashboard"
                    "RESELLER" -> "$base/reseller-portal/dashboard"
                    "WAREHOUSE", "ADMIN_GUDANG" -> "$base/inventory/dashboard"
                    "NOC" -> "$base/noc"
                    else -> "$base/dashboard"
                }
                try {
                    val fallbackIntent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))
                    startActivity(fallbackIntent)
                } catch (ex: Exception) {
                    Toast.makeText(requireContext(), "Tidak dapat membuka portal: ${ex.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // Check Update (OTA)
        binding.btnRowCheckUpdate.setOnClickListener {
            if (isCheckingUpdate) return@setOnClickListener
            val ctx = requireContext()
            val act = activity as? AppCompatActivity ?: return@setOnClickListener
            val pInfo = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0) } catch (_: Exception) { null }
            val vCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                pInfo?.longVersionCode?.toInt() ?: 1
            } else {
                @Suppress("DEPRECATION")
                pInfo?.versionCode ?: 1
            }

            isCheckingUpdate = true
            binding.progressBarSheetHeader.visibility = View.VISIBLE

            act.lifecycleScope.launch {
                val api = com.genieacs.client.data.network.DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                val result = api.checkUpdate(vCode)
                isCheckingUpdate = false
                if (_binding != null) binding.progressBarSheetHeader.visibility = View.GONE

                if (act.isFinishing || act.isDestroyed) return@launch

                result.onSuccess { updateInfo ->
                    if (updateInfo.update_available) {
                        dismissAllowingStateLoss()
                        act.window.decorView.post {
                            if (!act.isFinishing && !act.isDestroyed) {
                                com.genieacs.client.utils.AppUpdateHelper.showUpdateDialog(act, updateInfo)
                            }
                        }
                    } else {
                        AlertDialog.Builder(act)
                            .setTitle("Aplikasi Sudah Terbaru")
                            .setMessage("Anda sudah menggunakan versi terbaru (v${pInfo?.versionName ?: updateInfo.latest_version_name}).\n\nSistem pembaruan otomatis OTA dsBilling aktif.")
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }.onFailure { err ->
                    Toast.makeText(act, "Gagal memeriksa pembaruan: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // Logout
        binding.btnLogoutProfile.setOnClickListener {
            confirmLogout()
        }
    }

    private fun showLanguageDialog() {
        val languages = arrayOf("Bahasa Indonesia", "English")
        val currentIdx = if (prefs.language == AppPreferences.LANG_EN) 1 else 0

        AlertDialog.Builder(requireContext())
            .setTitle("Pilih Bahasa / Language")
            .setSingleChoiceItems(languages, currentIdx) { dialog, which ->
                val newLang = if (which == 1) AppPreferences.LANG_EN else AppPreferences.LANG_ID
                prefs.language = newLang
                binding.tvCurrentLanguage.text = languages[which]
                dialog.dismiss()
                Toast.makeText(requireContext(), "Bahasa berhasil diubah.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmLogout() {
        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(requireContext())
        val sheetBinding = com.genieacs.client.databinding.BottomSheetGenericConfirmationBinding.inflate(layoutInflater)
        bottomSheet.setContentView(sheetBinding.root)

        val targetName = prefs.userName.ifBlank { prefs.userRole }
        sheetBinding.tvConfirmationTitle.text = "Keluar Akun"
        sheetBinding.tvConfirmationMessage.text = "Apakah Anda yakin ingin keluar dari akun $targetName? Sesi login akan diakhiri."
        sheetBinding.btnConfirmAction.text = "YA, KELUAR"
        sheetBinding.btnConfirmAction.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#E02424"))
        sheetBinding.ivConfirmationIcon.setImageResource(com.genieacs.client.R.drawable.ic_logout)

        sheetBinding.btnDismissConfirm.setOnClickListener { bottomSheet.dismiss() }
        sheetBinding.btnConfirmAction.setOnClickListener {
            bottomSheet.dismiss()
            dismiss()
            onLogoutListener?.invoke() ?: performLogout()
        }

        bottomSheet.show()
    }

    private fun performLogout() {
        prefs.clearSession()
        val intent = Intent(requireContext(), LoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        activity?.finish()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
