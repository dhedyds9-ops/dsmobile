package com.genieacs.client.ui.dialog

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingDeviceDiagnostics
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.network.GenieAcsNbiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetDeviceDiagnosticsBinding
import com.genieacs.client.ui.DeviceDetailActivity
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

class DeviceDiagnosticsBottomSheet(
    private val serialNumber: String,
    private val deviceId: String? = null
) : BottomSheetDialogFragment() {

    private var _binding: BottomSheetDeviceDiagnosticsBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var apiService: DsBillingApiService
    private lateinit var nbiService: GenieAcsNbiService

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetDeviceDiagnosticsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())
        apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)
        nbiService = GenieAcsNbiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        binding.tvDiagTitle.text = "📡 Diagnostik ONT"
        binding.tvDiagSubtitle.text = "SN: $serialNumber"

        setupListeners()
        loadDiagnostics()
    }

    private fun setupListeners() {
        binding.btnDiagClose.setOnClickListener {
            dismiss()
        }

        binding.btnDiagSummon.setOnClickListener {
            summonOnt()
        }

        binding.btnDiagReboot.setOnClickListener {
            rebootOnt()
        }

        binding.btnDiagOpenDetail.setOnClickListener {
            openDetailActivity()
        }
    }

    private fun loadDiagnostics() {
        lifecycleScope.launch {
            val res = apiService.getDeviceDiagnostics(serialNumber)
            res.onSuccess { diag ->
                bindDiagnostics(diag)
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal memuat diagnostik: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun bindDiagnostics(diag: DsBillingDeviceDiagnostics) {
        val ctx = requireContext()

        binding.tvDiagSubtitle.text = "SN: ${diag.serial_number} • ${diag.model ?: "ONT Terminal"}"

        // Online Status
        if (diag.is_online) {
            binding.tvDiagOnlineStatus.text = "ONLINE"
            binding.tvDiagOnlineStatus.setBackgroundResource(R.drawable.bg_badge_online)
            binding.tvDiagOnlineStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_online))
        } else {
            binding.tvDiagOnlineStatus.text = "OFFLINE"
            binding.tvDiagOnlineStatus.setBackgroundResource(R.drawable.bg_badge_offline)
            binding.tvDiagOnlineStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_offline))
        }

        binding.tvDiagLastSeen.text = "Last Inform: ${diag.last_seen_at ?: "Belum pernah inform"}"

        // Optical Power
        val rx = diag.rx_power_dbm
        val tx = diag.tx_power_dbm

        if (rx != null) {
            binding.tvDiagRxPower.text = "$rx dBm"
            binding.tvDiagQualityBadge.text = diag.optical_quality

            val colorRes = when (diag.optical_quality.lowercase()) {
                "optimal" -> R.color.status_online
                "loss/kritis", "loss" -> R.color.status_offline
                else -> R.color.status_warning
            }
            binding.tvDiagQualityBadge.setTextColor(ContextCompat.getColor(ctx, colorRes))
            binding.tvDiagRxPower.setTextColor(ContextCompat.getColor(ctx, colorRes))
        } else {
            binding.tvDiagRxPower.text = "Belum Ada"
            binding.tvDiagQualityBadge.text = "Tidak Ada Data"
            binding.tvDiagQualityBadge.setTextColor(ContextCompat.getColor(ctx, R.color.genie_text_muted))
        }

        binding.tvDiagTxPower.text = if (tx != null) "TX Optical Power: $tx dBm" else "TX Optical Power: -"

        // ODP & Wi-Fi
        val odpText = if (diag.odp != null) "🔌 ODP: ${diag.odp.code} (${diag.odp.name ?: ""})" else "🔌 ODP: Belum Dihubungkan"
        binding.tvDiagOdpInfo.text = odpText

        binding.tvDiagWifiSsid.text = "📶 Wi-Fi SSID: ${diag.wifi_ssid ?: "Default / Belum diatur"}"
        binding.tvDiagMacAddress.text = "MAC: ${diag.mac_address ?: "Tidak tersedia"}"
    }

    private fun summonOnt() {
        val targetId = deviceId ?: serialNumber
        Toast.makeText(requireContext(), "Mengirim perintah Summon ke ONT...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val res = nbiService.refreshDevice(targetId)
            res.onSuccess {
                Toast.makeText(requireContext(), "Perintah Summon terkirim via TR-069!", Toast.LENGTH_SHORT).show()
                loadDiagnostics()
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal summon: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun rebootOnt() {
        val targetId = deviceId ?: serialNumber
        Toast.makeText(requireContext(), "Mengirim perintah Reboot ke ONT...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val res = nbiService.rebootDevice(targetId)
            res.onSuccess {
                Toast.makeText(requireContext(), "Perintah Reboot terkirim ke modem!", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal reboot: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openDetailActivity() {
        val targetId = deviceId ?: serialNumber
        val intent = Intent(requireContext(), DeviceDetailActivity::class.java).apply {
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_ID, targetId)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_MODEL, "ONT Terminal")
        }
        startActivity(intent)
        dismiss()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "DeviceDiagnosticsBottomSheet"
    }
}
