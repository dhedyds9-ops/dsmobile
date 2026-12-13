package com.genieacs.client.ui.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetSecuritySettingsBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

class SecuritySettingsBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetSecuritySettingsBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var apiService: DsBillingApiService

    var onProfileUpdatedListener: (() -> Unit)? = null

    companion object {
        const val TAG = "SecuritySettingsBottomSheet"
        fun newInstance() = SecuritySettingsBottomSheet()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetSecuritySettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())
        apiService = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        initViews()
        setupListeners()
    }

    private fun initViews() {
        val currentName = prefs.userName
        val currentUsername = prefs.username

        binding.etProfileName.setText(currentName)
        binding.etProfileUsername.setText(currentUsername)
    }

    private fun setupListeners() {
        binding.btnCloseSecurity.setOnClickListener {
            dismiss()
        }

        binding.btnSaveProfile.setOnClickListener {
            performUpdateProfile()
        }

        binding.btnChangePassword.setOnClickListener {
            performChangePassword()
        }
    }

    private fun performUpdateProfile() {
        val name = binding.etProfileName.text?.toString()?.trim().orEmpty()
        val username = binding.etProfileUsername.text?.toString()?.trim().orEmpty()

        binding.tilProfileName.error = null
        binding.tilProfileUsername.error = null

        var hasError = false
        if (name.isBlank()) {
            binding.tilProfileName.error = "Nama pengguna tidak boleh kosong"
            hasError = true
        }
        if (username.isBlank()) {
            binding.tilProfileUsername.error = "Username login tidak boleh kosong"
            hasError = true
        }

        if (hasError) return

        setLoadingState(true)

        lifecycleScope.launch {
            val result = apiService.updateProfile(name = name, username = username, phone = null)
            setLoadingState(false)

            result.onSuccess { resObj ->
                prefs.userName = name
                prefs.username = username

                val message = resObj.get("message")?.takeIf { it.isJsonPrimitive }?.asString ?: "Profil dan username berhasil disimpan."
                Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()

                onProfileUpdatedListener?.invoke()
            }.onFailure { err ->
                AlertDialog.Builder(requireContext())
                    .setTitle("Gagal Menyimpan Profil")
                    .setMessage(err.message ?: "Terjadi kesalahan saat menyimpan profil.")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun performChangePassword() {
        val currentPassword = binding.etCurrentPassword.text?.toString()?.trim().orEmpty()
        val newPassword = binding.etNewPassword.text?.toString()?.trim().orEmpty()
        val confirmPassword = binding.etConfirmPassword.text?.toString()?.trim().orEmpty()

        binding.tilCurrentPassword.error = null
        binding.tilNewPassword.error = null
        binding.tilConfirmPassword.error = null

        var hasError = false
        if (currentPassword.isBlank()) {
            binding.tilCurrentPassword.error = "Kata sandi saat ini wajib diisi"
            hasError = true
        }
        if (newPassword.length < 8) {
            binding.tilNewPassword.error = "Kata sandi baru minimal 8 karakter"
            hasError = true
        }
        if (newPassword != confirmPassword) {
            binding.tilConfirmPassword.error = "Konfirmasi kata sandi tidak cocok"
            hasError = true
        }

        if (hasError) return

        setLoadingState(true)

        lifecycleScope.launch {
            val result = apiService.changePassword(
                currentPassword = currentPassword,
                newPassword = newPassword,
                confirmPassword = confirmPassword
            )
            setLoadingState(false)

            result.onSuccess { successMsg ->
                binding.etCurrentPassword.text = null
                binding.etNewPassword.text = null
                binding.etConfirmPassword.text = null

                AlertDialog.Builder(requireContext())
                    .setTitle("Kata Sandi Diperbarui")
                    .setMessage(successMsg.ifBlank { "Kata sandi berhasil diperbarui. Silakan gunakan kata sandi baru untuk sesi login berikutnya." })
                    .setPositiveButton("Selesai") { _, _ ->
                        dismiss()
                    }
                    .setCancelable(false)
                    .show()
            }.onFailure { err ->
                AlertDialog.Builder(requireContext())
                    .setTitle("Gagal Mengubah Sandi")
                    .setMessage(err.message ?: "Terjadi kesalahan saat mengubah kata sandi.")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun setLoadingState(isLoading: Boolean) {
        binding.progressBarSecurity.visibility = if (isLoading) View.VISIBLE else View.GONE
        binding.btnSaveProfile.isEnabled = !isLoading
        binding.btnChangePassword.isEnabled = !isLoading
        binding.etProfileName.isEnabled = !isLoading
        binding.etProfileUsername.isEnabled = !isLoading
        binding.etCurrentPassword.isEnabled = !isLoading
        binding.etNewPassword.isEnabled = !isLoading
        binding.etConfirmPassword.isEnabled = !isLoading
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
