package com.genieacs.client.ui.dialog

import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.data.model.DsBillingOdp
import com.genieacs.client.data.model.DsBillingOnuDevice
import com.genieacs.client.data.model.DsBillingWorkOrder
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetProvisionOntBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

class OntProvisioningBottomSheet(
    private val workOrder: DsBillingWorkOrder? = null,
    private val prefilledSn: String? = null,
    private val onProvisionSuccess: ((DsBillingOnuDevice) -> Unit)? = null
) : BottomSheetDialogFragment() {

    private var _binding: BottomSheetProvisionOntBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var apiService: DsBillingApiService

    private var availableOdps: List<DsBillingOdp> = emptyList()
    private var selectedOdp: DsBillingOdp? = null

    private val scanBarcodeLauncher = registerForActivityResult(
        com.journeyapps.barcodescanner.ScanContract()
    ) { result ->
        if (result.contents != null) {
            val clean = result.contents.trim().uppercase()
            binding.etProvisionSn.setText(clean)
            Toast.makeText(requireContext(), "Barcode SN terbaca: $clean", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetProvisionOntBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())
        apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        setupUI()
        setupListeners()
        loadAvailableOdps()
    }

    private fun setupUI() {
        if (workOrder != null) {
            val custName = workOrder.customer?.name ?: "Pelanggan"
            binding.tvProvisionSubtitle.text = "SPK #${workOrder.id} • $custName"

            // Prefill recommended Wi-Fi SSID
            val cleanCustName = custName.replace(" ", "_").filter { it.isLetterOrDigit() || it == '_' }
            binding.etProvisionSsid.setText("${cleanCustName}_WiFi")
            binding.etProvisionWifiPassword.setText("12345678")
        } else {
            binding.tvProvisionSubtitle.text = "Scan Barcode ONT Lapangan (dsBilling)"
            binding.etProvisionSsid.setText("dsBilling_WiFi")
            binding.etProvisionWifiPassword.setText("12345678")
        }

        if (!prefilledSn.isNullOrBlank()) {
            binding.etProvisionSn.setText(prefilledSn.trim().uppercase())
        }

        binding.etProvisionModel.setText("ZTE F663")
    }

    private fun setupListeners() {
        binding.btnProvisionClose.setOnClickListener {
            dismiss()
        }

        binding.btnScanBarcode.setOnClickListener {
            launchBarcodeScanner()
        }

        binding.btnPasteSn.setOnClickListener {
            pasteFromClipboard()
        }

        binding.btnSelectOdp.setOnClickListener {
            showOdpSelectionDialog()
        }

        binding.btnSubmitProvision.setOnClickListener {
            submitProvisioning()
        }
    }

    private fun launchBarcodeScanner() {
        val options = com.journeyapps.barcodescanner.ScanOptions().apply {
            setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.ALL_CODE_TYPES)
            setPrompt("Arahkan kamera ke Barcode / QR Code SN ONT")
            setCameraId(0)
            setBeepEnabled(true)
            setBarcodeImageEnabled(true)
            setOrientationLocked(false)
        }
        try {
            scanBarcodeLauncher.launch(options)
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Tidak dapat membuka scanner kamera: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun pasteFromClipboard() {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        if (clip != null && clip.itemCount > 0) {
            val text = clip.getItemAt(0).text?.toString()?.trim()?.uppercase()
            if (!text.isNullOrBlank()) {
                binding.etProvisionSn.setText(text)
                Toast.makeText(requireContext(), "SN Ditempel: $text", Toast.LENGTH_SHORT).show()
                return
            }
        }
        Toast.makeText(requireContext(), "Clipboard kosong", Toast.LENGTH_SHORT).show()
    }

    private fun loadAvailableOdps() {
        lifecycleScope.launch {
            val res = apiService.getOdps()
            res.onSuccess { list ->
                availableOdps = list
                if (list.isNotEmpty() && selectedOdp == null) {
                    val firstAvailable = list.firstOrNull { it.available_ports > 0 } ?: list.first()
                    selectOdp(firstAvailable)
                }
            }
        }
    }

    private fun selectOdp(odp: DsBillingOdp) {
        selectedOdp = odp
        binding.btnSelectOdp.text = "🔌 ODP: ${odp.code} (${odp.name})"
        binding.tvSelectedOdpInfo.text = "Lokasi: ${odp.address ?: "ODP"} • Tersedia ${odp.available_ports} dari ${odp.port_count} Port"
    }

    private fun showOdpSelectionDialog() {
        if (availableOdps.isEmpty()) {
            Toast.makeText(requireContext(), "Memuat daftar ODP...", Toast.LENGTH_SHORT).show()
            loadAvailableOdps()
            return
        }

        val items = availableOdps.map { odp ->
            val dist = if (odp.distance_meters != null) " (~${odp.distance_meters}m)" else ""
            "${odp.code} • ${odp.name} [Sisa ${odp.available_ports}/${odp.port_count} Port]$dist"
        }.toTypedArray()

        AlertDialog.Builder(requireContext())
            .setTitle("Pilih Titik Distribusi ODP")
            .setItems(items) { _, which ->
                selectOdp(availableOdps[which])
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun submitProvisioning() {
        val sn = binding.etProvisionSn.text?.toString()?.trim()?.uppercase()
        if (sn.isNullOrBlank() || sn.length < 4) {
            Toast.makeText(requireContext(), "Serial Number (SN) ONT wajib diisi minimal 4 karakter", Toast.LENGTH_SHORT).show()
            return
        }

        val mac = binding.etProvisionMac.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val model = binding.etProvisionModel.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val portStr = binding.etProvisionPort.text?.toString()?.trim()
        val port = portStr?.toIntOrNull()
        val ssid = binding.etProvisionSsid.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val wifiPass = binding.etProvisionWifiPassword.text?.toString()?.trim()?.takeIf { it.isNotBlank() }

        binding.btnSubmitProvision.isEnabled = false
        binding.btnSubmitProvision.text = "Memproses Provisioning..."

        lifecycleScope.launch {
            val res = apiService.provisionOnt(
                serialNumber = sn,
                macAddress = mac,
                model = model,
                workOrderId = workOrder?.id,
                customerId = workOrder?.customer_id,
                odpId = selectedOdp?.id,
                odpPort = port,
                wifiSsid = ssid,
                wifiPassword = wifiPass
            )

            binding.btnSubmitProvision.isEnabled = true
            binding.btnSubmitProvision.text = "⚡ Pasang & Provisioning ONT"

            res.onSuccess { result ->
                val onu = result.onu
                val msg = "ONT SN ${onu?.serial_number ?: sn} berhasil dipasangkan & siap digunakan!"
                Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()

                if (onu != null) {
                    onProvisionSuccess?.invoke(onu)
                }
                dismissAllowingStateLoss()
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal provisioning: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "OntProvisioningBottomSheet"
    }
}
