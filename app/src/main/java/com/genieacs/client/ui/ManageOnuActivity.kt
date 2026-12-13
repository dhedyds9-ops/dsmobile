package com.genieacs.client.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.network.GenieAcsNbiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityManageOnuBinding
import com.genieacs.client.ui.dialog.AddWanBottomSheet
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

class ManageOnuActivity : AppCompatActivity() {

    private lateinit var binding: ActivityManageOnuBinding
    private lateinit var prefs: AppPreferences
    private lateinit var nbiService: GenieAcsNbiService

    private var deviceId: String = ""
    private var deviceModel: String = "Modem ONT"
    private var deviceSn: String = "-"
    private var customerName: String = "Pelanggan Terhubung"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityManageOnuBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)
        nbiService = GenieAcsNbiService(prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        deviceId = intent.getStringExtra(EXTRA_DEVICE_ID) ?: ""
        deviceModel = intent.getStringExtra(EXTRA_DEVICE_MODEL) ?: "Modem ONT"

        // Unify into DeviceDetailActivity to eliminate duplicate screens and crude popups
        val forwardIntent = Intent(this, DeviceDetailActivity::class.java).apply {
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_ID, deviceId)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_MODEL, deviceModel)
        }
        startActivity(forwardIntent)
        finish()
        return
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }
    }

    private fun bindDeviceInfo() {
        binding.tvDeviceModel.text = deviceModel
        binding.tvDeviceSn.text = "SN: $deviceSn"
        binding.tvCustomerName.text = "Pelanggan: $customerName"
    }

    private fun loadLiveStatus() {
        lifecycleScope.launch {
            val res = nbiService.getDeviceDetail(deviceId)
            res.onSuccess { detail ->
                val isOnline = detail.isOnline
                if (isOnline) {
                    binding.tvDeviceStatusBadge.text = "Online"
                    binding.tvDeviceStatusBadge.setTextColor(androidx.core.content.ContextCompat.getColor(this@ManageOnuActivity, R.color.badge_success_text))
                    binding.tvDeviceStatusBadge.backgroundTintList = ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(this@ManageOnuActivity, R.color.status_online_bg))
                    binding.tvStatusUptime.text = "Online • ${detail.lastInform ?: "Aktif"}"
                } else {
                    binding.tvDeviceStatusBadge.text = "Offline"
                    binding.tvDeviceStatusBadge.setTextColor(androidx.core.content.ContextCompat.getColor(this@ManageOnuActivity, R.color.badge_danger_text))
                    binding.tvDeviceStatusBadge.backgroundTintList = ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(this@ManageOnuActivity, R.color.status_offline_bg))
                    binding.tvStatusUptime.text = "Offline"
                }

                // WiFi summary
                val wlanActive = detail.wlanList.firstOrNull()?.isEnabled ?: true
                val activeSsid = detail.wlanList.firstOrNull()?.ssid ?: detail.ssid24.ifBlank { "dsBilling_WiFi" }
                binding.tvWifiStatus.text = if (wlanActive) "2.4 GHz / 5 GHz • $activeSsid" else "Nonaktif"

                // WAN summary
                val wanIp = detail.wanList.firstOrNull()?.ipAddress ?: detail.wanIp.ifBlank { "10.10.1.23" }
                binding.tvWanStatus.text = "Terhubung - IP $wanIp"
            }.onFailure { err ->
                binding.tvDeviceStatusBadge.text = "Offline"
                binding.tvDeviceStatusBadge.setTextColor(androidx.core.content.ContextCompat.getColor(this@ManageOnuActivity, R.color.badge_danger_text))
                binding.tvDeviceStatusBadge.backgroundTintList = ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(this@ManageOnuActivity, R.color.status_offline_bg))
                binding.tvStatusUptime.text = "Offline / Tidak terhubung ke ACS"
                binding.tvWifiStatus.text = "Wi-Fi belum terdeteksi"
                binding.tvWanStatus.text = "IP WAN belum terdeteksi"
            }
        }
    }

    private fun setupQuickActions() {
        // 1. Reboot
        binding.btnQuickReboot.setOnClickListener {
            showRebootDialog()
        }

        // 2. WiFi
        binding.btnQuickWifi.setOnClickListener {
            showWifiConfigDialog()
        }

        // 3. WAN
        binding.btnQuickWan.setOnClickListener {
            showWanBottomSheet()
        }

        // 4. Admin
        binding.btnQuickAdmin.setOnClickListener {
            showAdminDialog()
        }
    }

    private fun setupDetailCards() {
        binding.cardStatusPerangkat.setOnClickListener {
            loadLiveStatus()
            Toast.makeText(this, "Memperbarui status perangkat...", Toast.LENGTH_SHORT).show()
        }

        binding.cardWifiSettings.setOnClickListener {
            showWifiConfigDialog()
        }

        binding.cardWanSettings.setOnClickListener {
            showWanBottomSheet()
        }

        binding.cardParameterTr069.setOnClickListener {
            val intent = Intent(this, DeviceDetailActivity::class.java).apply {
                putExtra(DeviceDetailActivity.EXTRA_DEVICE_ID, deviceId)
                putExtra(DeviceDetailActivity.EXTRA_DEVICE_MODEL, deviceModel)
            }
            startActivity(intent)
        }
    }

    private fun showRebootDialog() {
        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val sheetBinding = com.genieacs.client.databinding.BottomSheetGenericConfirmationBinding.inflate(layoutInflater)
        bottomSheet.setContentView(sheetBinding.root)

        sheetBinding.tvConfirmationTitle.text = "Reboot Perangkat ONU"
        sheetBinding.tvConfirmationMessage.text = "Apakah Anda yakin ingin me-restart modem $deviceModel ($deviceSn)? Perangkat akan offline beberapa saat."
        sheetBinding.btnConfirmAction.text = "REBOOT"
        sheetBinding.btnConfirmAction.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#E02424"))
        sheetBinding.ivConfirmationIcon.setImageResource(R.drawable.ic_modem)

        sheetBinding.btnDismissConfirm.setOnClickListener { bottomSheet.dismiss() }
        sheetBinding.btnConfirmAction.setOnClickListener {
            bottomSheet.dismiss()
            lifecycleScope.launch {
                Toast.makeText(this@ManageOnuActivity, "Mengirim perintah reboot...", Toast.LENGTH_SHORT).show()
                val res = nbiService.rebootDevice(deviceId)
                res.onSuccess {
                    Toast.makeText(this@ManageOnuActivity, "Perintah reboot berhasil dikirim ke perangkat!", Toast.LENGTH_SHORT).show()
                    loadLiveStatus()
                }.onFailure { err ->
                    Toast.makeText(this@ManageOnuActivity, "Gagal reboot: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        bottomSheet.show()
    }

    private fun showWifiConfigDialog() {
        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val sheetBinding = com.genieacs.client.databinding.BottomSheetWifiConfigBinding.inflate(layoutInflater)
        bottomSheet.setContentView(sheetBinding.root)

        sheetBinding.tvWifiOntSn.text = "$deviceModel ($deviceSn)"

        sheetBinding.btnCloseWifiSheet.setOnClickListener { bottomSheet.dismiss() }
        sheetBinding.btnCancelWifiConfig.setOnClickListener { bottomSheet.dismiss() }

        sheetBinding.btnSaveWifiConfig.setOnClickListener {
            val newSsid = sheetBinding.etWifiSsid.text.toString().trim()
            val newPass = sheetBinding.etWifiPass.text.toString().trim()

            if (newSsid.isBlank()) {
                Toast.makeText(this, "Nama SSID tidak boleh kosong", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            bottomSheet.dismiss()
            lifecycleScope.launch {
                Toast.makeText(this@ManageOnuActivity, "Menerapkan konfigurasi WiFi...", Toast.LENGTH_SHORT).show()
                val res = nbiService.commitWifi(
                    deviceId = deviceId,
                    ssid = newSsid,
                    password = newPass,
                    wlanIndex = 1
                )
                res.onSuccess {
                    Toast.makeText(this@ManageOnuActivity, "WiFi berhasil diperbarui!", Toast.LENGTH_SHORT).show()
                    loadLiveStatus()
                }.onFailure { err ->
                    Toast.makeText(this@ManageOnuActivity, "Gagal: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        bottomSheet.show()
    }

    private fun showWanBottomSheet() {
        val sheet = AddWanBottomSheet(
            deviceId = deviceId,
            deviceModel = deviceModel,
            onWanConfigured = { loadLiveStatus() }
        )
        sheet.show(supportFragmentManager, AddWanBottomSheet.TAG)
    }

    private fun showAdminDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Informasi Akses Admin ONU")
            .setMessage("Detail Akses Web GUI ONU:\n\n• URL: http://192.168.1.1\n• User Admin: admin\n• Sandi Default: admin / SupportAdmin\n\nUntuk konfigurasi parameter tingkat lanjut TR-069, buka menu Parameter di bawah.")
            .setPositiveButton("Buka Parameter") { _, _ ->
                val intent = Intent(this, DeviceDetailActivity::class.java).apply {
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_ID, deviceId)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_MODEL, deviceModel)
                }
                startActivity(intent)
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    companion object {
        const val EXTRA_DEVICE_ID = "extra_device_id"
        const val EXTRA_DEVICE_MODEL = "extra_device_model"
        const val EXTRA_DEVICE_SN = "extra_device_sn"
        const val EXTRA_CUSTOMER_NAME = "extra_customer_name"
    }
}
