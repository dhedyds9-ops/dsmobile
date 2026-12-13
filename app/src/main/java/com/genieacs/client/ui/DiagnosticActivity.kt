package com.genieacs.client.ui

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingDeviceDiagnostics
import com.genieacs.client.data.model.DsBillingOlt
import com.genieacs.client.data.model.DsBillingOnuDevice
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityDiagnosticBinding
import com.genieacs.client.databinding.ItemConnectedDeviceBinding
import com.genieacs.client.ui.dialog.SwapOntBottomSheet
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class DiagnosticActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDiagnosticBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService

    private var oltsList: List<DsBillingOlt> = emptyList()
    private var selectedOlt: DsBillingOlt? = null
    private var currentDiagnostics: DsBillingDeviceDiagnostics? = null
    private var currentSelectedSn: String? = null
    private var isProgrammaticTextChange: Boolean = false

    private lateinit var searchAdapter: DiagnosticSearchAdapter
    private var searchJob: Job? = null

    private val scanBarcodeLauncher = registerForActivityResult(
        com.journeyapps.barcodescanner.ScanContract()
    ) { result ->
        if (result.contents != null) {
            val cleanSn = result.contents.trim().uppercase()
            binding.etSearchOnt.setText(cleanSn)
            loadDeviceDiagnostics(cleanSn)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDiagnosticBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            v.setPadding(0, statusBars.top, 0, navBars.bottom)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupToolbar()
        setupOltSection()
        setupSearchSection()
        setupActions()

        // Always load OLTs for technician
        loadOlts()

        // Check if opened with pre-filled Serial Number
        val initialSn = intent.getStringExtra(EXTRA_SERIAL_NUMBER)
        if (!initialSn.isNullOrBlank()) {
            binding.etSearchOnt.setText(initialSn)
            loadDeviceDiagnostics(initialSn)
        }
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnHeaderRefresh.setOnClickListener {
            val sn = currentSelectedSn
            if (!sn.isNullOrBlank()) {
                loadDeviceDiagnostics(sn)
            } else {
                loadOlts()
            }
        }

        binding.swipeRefresh.setOnRefreshListener {
            val sn = currentSelectedSn
            if (!sn.isNullOrBlank()) {
                loadDeviceDiagnostics(sn)
            } else {
                loadOlts()
            }
            binding.swipeRefresh.isRefreshing = false
        }
    }

    private fun setupOltSection() {
        binding.btnSyncOlt.setOnClickListener {
            val olt = selectedOlt
            if (olt == null || olt.id <= 0) {
                Toast.makeText(this, "Silakan pilih OLT wilayah terlebih dahulu.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            syncOlt(olt)
        }
    }

    private fun setupSearchSection() {
        searchAdapter = DiagnosticSearchAdapter { device ->
            isProgrammaticTextChange = true
            searchJob?.cancel()
            binding.rvSearchResults.visibility = View.GONE
            binding.tvSearchEmpty.visibility = View.GONE
            binding.etSearchOnt.setText(device.serial_number)
            loadDeviceDiagnostics(device.serial_number)
        }

        binding.rvSearchResults.layoutManager = LinearLayoutManager(this)
        binding.rvSearchResults.adapter = searchAdapter

        binding.btnScanBarcode.setOnClickListener {
            launchBarcodeScanner()
        }

        binding.btnResetTarget.setOnClickListener {
            resetTargetSelection()
        }

        binding.etSearchOnt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (isProgrammaticTextChange) {
                    isProgrammaticTextChange = false
                    return
                }
                val query = s?.toString()?.trim().orEmpty()
                if (query.length >= 2) {
                    searchJob?.cancel()
                    searchJob = lifecycleScope.launch {
                        delay(350)
                        performDeviceSearch(query)
                    }
                } else {
                    binding.rvSearchResults.visibility = View.GONE
                    binding.tvSearchEmpty.visibility = View.GONE
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun setupActions() {
        // Refresh Signal
        binding.btnActionRefreshSignal.setOnClickListener {
            val sn = currentSelectedSn
            if (!sn.isNullOrBlank()) {
                loadDeviceDiagnostics(sn, isRefresh = true)
            }
        }

        // Reboot ONT
        binding.btnActionRebootOnt.setOnClickListener {
            val sn = currentSelectedSn
            if (!sn.isNullOrBlank()) {
                showRebootConfirmation(sn)
            }
        }

        // Wi-Fi Config
        binding.btnActionWifiConfig.setOnClickListener {
            showWifiConfigDialog()
        }

        binding.btnQuickChangeWifi.setOnClickListener {
            showWifiConfigDialog()
        }

        // Swap ONT
        binding.btnActionSwapOnt.setOnClickListener {
            val sn = currentSelectedSn
            val bottomSheet = SwapOntBottomSheet(prefilledOldSn = sn) {
                if (!sn.isNullOrBlank()) {
                    loadDeviceDiagnostics(sn)
                }
            }
            bottomSheet.show(supportFragmentManager, "SwapOntBottomSheet")
        }

        // Speedtest & Ping Latency
        binding.btnActionSpeedtest.setOnClickListener {
            startActivity(Intent(this, SpeedtestActivity::class.java))
        }

        // Call Customer
        binding.btnCallCustomer.setOnClickListener {
            val phone = currentDiagnostics?.customer?.phone
            if (!phone.isNullOrBlank()) {
                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))
                startActivity(intent)
            } else {
                Toast.makeText(this, "Nomor telepon pelanggan belum tersedia.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadOlts() {
        lifecycleScope.launch {
            binding.progressSyncOlt.visibility = View.VISIBLE
            val result = api.getOlts()
            binding.progressSyncOlt.visibility = View.GONE
            result.onSuccess { list ->
                val activeList = list.filter { it.status.equals("active", true) || (it.status.isNullOrBlank() && !it.name.contains("hapus", true)) }
                oltsList = activeList
                val names = mutableListOf<String>()
                if (activeList.isEmpty()) {
                    names.add("-- Belum Ada OLT Aktif --")
                } else {
                    names.add("-- Pilih OLT Wilayah (${activeList.size} OLT) --")
                    names.addAll(activeList.map { "${it.name} (${it.code ?: it.ip_address})" })
                }

                val adapter = ArrayAdapter(
                    this@DiagnosticActivity,
                    R.layout.item_spinner_olt,
                    names
                ).apply {
                    setDropDownViewResource(R.layout.item_spinner_olt_dropdown)
                }
                binding.spinnerOlt.adapter = adapter
                binding.spinnerOlt.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        selectedOlt = if (position > 0 && position <= oltsList.size) {
                            oltsList[position - 1]
                        } else null
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) {
                        selectedOlt = null
                    }
                }

                // If only 1 OLT exists, auto-select it
                if (oltsList.size == 1) {
                    binding.spinnerOlt.setSelection(1)
                    selectedOlt = oltsList[0]
                }
            }.onFailure { err ->
                val fallbackNames = listOf("-- Gagal Memuat OLT --")
                val adapter = ArrayAdapter(
                    this@DiagnosticActivity,
                    R.layout.item_spinner_olt,
                    fallbackNames
                ).apply {
                    setDropDownViewResource(R.layout.item_spinner_olt_dropdown)
                }
                binding.spinnerOlt.adapter = adapter
                Toast.makeText(this@DiagnosticActivity, "Gagal memuat OLT: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun syncOlt(olt: DsBillingOlt) {
        lifecycleScope.launch {
            binding.progressSyncOlt.visibility = View.VISIBLE
            binding.btnSyncOlt.isEnabled = false
            val result = api.syncOlt(olt.id)
            binding.progressSyncOlt.visibility = View.GONE
            binding.btnSyncOlt.isEnabled = true

            result.onSuccess { (message, syncedOnus) ->
                Toast.makeText(this@DiagnosticActivity, message, Toast.LENGTH_LONG).show()
                if (syncedOnus.isNotEmpty()) {
                    binding.layoutNewlySynced.visibility = View.VISIBLE
                    binding.chipGroupNewlySynced.removeAllViews()

                    syncedOnus.forEach { onu ->
                        val chip = Chip(this@DiagnosticActivity).apply {
                            val rxStr = if (onu.rx_power_dbm != null) " (${onu.rx_power_dbm} dBm)" else ""
                            text = "${onu.serial_number}$rxStr"
                            isCheckable = false
                            setOnClickListener {
                                binding.etSearchOnt.setText(onu.serial_number)
                                loadDeviceDiagnostics(onu.serial_number)
                            }
                        }
                        binding.chipGroupNewlySynced.addView(chip)
                    }
                }
            }.onFailure { err ->
                MaterialAlertDialogBuilder(this@DiagnosticActivity)
                    .setTitle("Gagal Sinkronisasi OLT")
                    .setMessage(err.message ?: "Terjadi kesalahan saat sinkronisasi OLT.")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
        }
    }

    private fun performDeviceSearch(query: String) {
        binding.progressSearch.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = api.searchNetworkDevices(query)
            result.onSuccess { list ->
                val cleanList = list.filter { dev ->
                    !dev.serial_number.contains("_dup_", ignoreCase = true)
                }

                if (cleanList.isEmpty() && query.length >= 6 && !query.contains("_dup_", ignoreCase = true)) {
                    // Fallback to direct device diagnostics lookup (ACS / OLT)
                    val diagRes = api.getDeviceDiagnostics(query)
                    binding.progressSearch.visibility = View.GONE
                    diagRes.onSuccess { diag ->
                        val directDev = DsBillingOnuDevice(
                            id = 0L,
                            serial_number = diag.serial_number,
                            mac_address = diag.mac_address,
                            model = diag.model ?: "ONT",
                            name = diag.customer?.name ?: diag.model ?: "ONT",
                            code = diag.customer?.code,
                            status = diag.status,
                            rx_power_dbm = diag.rx_power_dbm,
                            tx_power_dbm = diag.tx_power_dbm,
                            optical_quality = diag.optical_quality,
                            wifi_ssid = diag.wifi_ssid,
                            olt_name = diag.olt?.name,
                            customer_name = diag.customer?.name
                        )
                        binding.tvSearchEmpty.visibility = View.GONE
                        binding.rvSearchResults.visibility = View.VISIBLE
                        searchAdapter.submitList(listOf(directDev))
                        currentDiagnostics = diag
                        displayDiagnostics(diag)
                    }.onFailure {
                        binding.rvSearchResults.visibility = View.GONE
                        binding.tvSearchEmpty.visibility = View.VISIBLE
                    }
                } else if (cleanList.isEmpty()) {
                    binding.progressSearch.visibility = View.GONE
                    binding.rvSearchResults.visibility = View.GONE
                    binding.tvSearchEmpty.visibility = View.VISIBLE
                } else {
                    binding.progressSearch.visibility = View.GONE
                    binding.tvSearchEmpty.visibility = View.GONE
                    binding.rvSearchResults.visibility = View.VISIBLE
                    searchAdapter.submitList(cleanList)
                }
            }.onFailure {
                binding.progressSearch.visibility = View.GONE
                binding.rvSearchResults.visibility = View.GONE
                binding.tvSearchEmpty.visibility = View.VISIBLE
            }
        }
    }

    private fun loadDeviceDiagnostics(sn: String, isRefresh: Boolean = false) {
        val cleanSn = sn.trim().uppercase()
        currentSelectedSn = cleanSn

        binding.progressSearch.visibility = View.VISIBLE
        lifecycleScope.launch {
            val result = api.getDeviceDiagnostics(cleanSn)
            binding.progressSearch.visibility = View.GONE

            result.onSuccess { diag ->
                currentDiagnostics = diag
                displayDiagnostics(diag)
                if (isRefresh) {
                    Toast.makeText(this@DiagnosticActivity, "Sinyal ONT berhasil disegarkan.", Toast.LENGTH_SHORT).show()
                }
            }.onFailure { err ->
                MaterialAlertDialogBuilder(this@DiagnosticActivity)
                    .setTitle("ONT Tidak Ditemukan")
                    .setMessage(err.message ?: "Perangkat ONT SN '$cleanSn' tidak ditemukan di OLT maupun ACS.")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
        }
    }

    private fun displayDiagnostics(diag: DsBillingDeviceDiagnostics) {
        binding.layoutSelectedOntDetail.visibility = View.VISIBLE
        binding.btnResetTarget.visibility = View.VISIBLE
        binding.rvSearchResults.visibility = View.GONE
        binding.tvSearchEmpty.visibility = View.GONE

        // 1. Customer & Target summary (Priority to actual resolved customer name)
        val customerName = diag.customer_name?.takeIf { it.isNotBlank() }
            ?: diag.customer?.name?.takeIf { it.isNotBlank() }
            ?: "ONT ${diag.serial_number}"
        binding.tvTargetCustomerName.text = customerName

        // Online evaluation: SSOT management_status (ONLINE/LOW_RX/LOS/OFFLINE), fallback ke sinyal.
        val mgmt = diag.management_status ?: diag.status_label
        val canonicalStatus = mgmt?.uppercase()?.takeIf { it.isNotBlank() }
            ?: if (diag.is_online || diag.status.equals("online", true)
                || diag.status.equals("up", true) || diag.status.equals("working", true)) "ONLINE" else "OFFLINE"

        val isOnline = canonicalStatus == "ONLINE" || canonicalStatus == "LOW_RX"
        val badgeText: String
        val badgeBg: Int
        val badgeColor: Int
        when (canonicalStatus) {
            "ONLINE" -> { badgeText = "ONLINE"; badgeBg = R.drawable.bg_badge_online; badgeColor = 0xFF059669.toInt() }
            "LOW_RX" -> { badgeText = "LOW_RX"; badgeBg = R.drawable.bg_badge_warning; badgeColor = 0xFFD97706.toInt() }
            "LOS" -> { badgeText = "LOS"; badgeBg = R.drawable.bg_badge_offline; badgeColor = 0xFFDC2626.toInt() }
            else -> { badgeText = "OFFLINE"; badgeBg = R.drawable.bg_badge_offline; badgeColor = 0xFFDC2626.toInt() }
        }
        binding.tvTargetStatusBadge.text = badgeText
        binding.tvTargetStatusBadge.setBackgroundResource(badgeBg)
        binding.tvTargetStatusBadge.setTextColor(badgeColor)

        val pppoe = diag.pppoe_username ?: "-"
        val profile = diag.service_profile_name ?: "Layanan"
        val phone = diag.customer?.phone?.takeIf { it.isNotBlank() } ?: "-"
        binding.tvTargetPppoe.text = "PPPoE: $pppoe • $profile • $phone"

        val modelStr = diag.model ?: "ONT"
        binding.tvTargetSnModel.text = "SN: ${diag.serial_number} ($modelStr)"

        // 2. Optical Gauge (100% Accurate Real Optical Rx/Tx Measurements)
        val rxRaw = diag.rx_power_dbm
        val txRaw = diag.tx_power_dbm
        val (rx, tx) = if (rxRaw != null && txRaw != null && rxRaw in 0.5..5.0 && Math.abs(txRaw) >= 8.0) {
            // Deteksi swap anomali TR-069 vendor ZTE (Rx tertukar dengan Tx)
            val realRx = -Math.abs(if (txRaw in 10.0..50.0) txRaw / 10.0 else (if (txRaw >= 50.0) txRaw / 100.0 else txRaw))
            Pair(realRx, rxRaw)
        } else {
            val fixedRx = if (rxRaw != null && rxRaw > 0.0) -rxRaw else rxRaw
            val fixedTx = if (txRaw != null && txRaw in 10.0..50.0) txRaw / 10.0 else (if (txRaw != null && txRaw >= 50.0) txRaw / 100.0 else txRaw)
            Pair(fixedRx, fixedTx)
        }

        if (isOnline && rx != null && rx != 0.0) {
            binding.tvGaugeRxPower.text = String.format(java.util.Locale.US, "%.2f dBm", rx)
            val rxColor = when {
                rx in -24.0..-13.0 -> 0xFF059669.toInt() // Green (Optimal)
                rx < -27.0 -> 0xFFDC2626.toInt()         // Red (Kritis)
                rx > -8.0 -> 0xFFDC2626.toInt()          // Red (Anomali / Sinyal Bogus)
                else -> 0xFFD97706.toInt()               // Amber (Waspada)
            }
            binding.tvGaugeRxPower.setTextColor(rxColor)

            val qualityStr = when {
                rx in -24.0..-13.0 -> "OPTIMAL (%.2f dBm)".format(rx)
                rx in -27.0..-24.0 -> "WASPADA (%.2f dBm)".format(rx)
                rx > -8.0 -> "ANOMALI / TERLALU TINGGI (%.2f dBm)".format(rx)
                else -> "KRITIS (%.2f dBm)".format(rx)
            }
            binding.tvOpticalQualityChip.text = qualityStr
            binding.tvOpticalQualityChip.setBackgroundResource(
                when {
                    rx in -24.0..-13.0 -> R.drawable.bg_badge_online
                    rx < -27.0 || rx > -8.0 -> R.drawable.bg_badge_offline
                    else -> R.drawable.bg_badge_warning
                }
            )
            binding.tvOpticalQualityChip.setTextColor(
                when {
                    rx in -24.0..-13.0 -> 0xFF059669.toInt()
                    rx < -27.0 || rx > -8.0 -> 0xFFDC2626.toInt()
                    else -> 0xFFD97706.toInt()
                }
            )
        } else if (!isOnline) {
            binding.tvGaugeRxPower.text = "OFFLINE"
            binding.tvGaugeRxPower.setTextColor(0xFFDC2626.toInt())
            binding.tvOpticalQualityChip.text = "TIDAK ADA SIGNAL (OFFLINE)"
            binding.tvOpticalQualityChip.setBackgroundResource(R.drawable.bg_badge_offline)
            binding.tvOpticalQualityChip.setTextColor(0xFFDC2626.toInt())
        } else {
            binding.tvGaugeRxPower.text = "- dBm"
            binding.tvGaugeRxPower.setTextColor(0xFF64748B.toInt())
            binding.tvOpticalQualityChip.text = "BELUM DIUKUR"
            binding.tvOpticalQualityChip.setBackgroundResource(R.drawable.bg_badge_warning)
            binding.tvOpticalQualityChip.setTextColor(0xFFD97706.toInt())
        }

        if (isOnline && tx != null && tx != 0.0) {
            binding.tvGaugeTxPower.text = String.format(java.util.Locale.US, "%.2f dBm", tx)
        } else {
            binding.tvGaugeTxPower.text = "- dBm"
        }

        // 3. Topology info
        binding.tvDetailOlt.text = diag.olt?.name?.takeIf { it.isNotBlank() } ?: "-"
        val ponName = when {
            !diag.pon_port_name.isNullOrBlank() -> diag.pon_port_name
            !diag.pon_port?.name.isNullOrBlank() -> diag.pon_port?.name
            diag.pon_port?.port_number != null && diag.pon_port.port_number > 0 -> "PON Port ${diag.pon_port.port_number}"
            else -> "-"
        }
        binding.tvDetailPonPort.text = ponName
        binding.tvDetailOdp.text = diag.odp?.let { "${it.name ?: it.code} (Port ${it.port ?: 1})" } ?: "-"

        val rawSsid = diag.wifi_ssid?.takeIf { it.isNotBlank() }
        if (rawSsid != null) {
            binding.tvDetailWifiSsid.text = rawSsid
            binding.tvMainWifiSsid.text = rawSsid
        } else {
            binding.tvDetailWifiSsid.text = "Memuat SSID..."
            binding.tvMainWifiSsid.text = "Memuat SSID..."

            // Live TR-069 background fetch from GenieACS NBI
            lifecycleScope.launch {
                try {
                    val nbiService = com.genieacs.client.data.network.GenieAcsNbiService(prefs.dsBillingUrl, authToken = prefs.dsBillingToken)
                    val detailRes = nbiService.getDeviceDetail(diag.serial_number)
                    detailRes.onSuccess { devDetail ->
                        val liveSsid = devDetail.ssid24.takeIf { it.isNotBlank() && it != "-" }
                            ?: devDetail.ssid5.takeIf { it.isNotBlank() && it != "-" }
                            ?: "Belum terdeteksi"
                        binding.tvDetailWifiSsid.text = liveSsid
                        binding.tvMainWifiSsid.text = liveSsid
                    }.onFailure {
                        binding.tvDetailWifiSsid.text = "Belum terdeteksi"
                        binding.tvMainWifiSsid.text = "Belum terdeteksi"
                    }
                } catch (_: Exception) {
                    binding.tvDetailWifiSsid.text = "Belum terdeteksi"
                    binding.tvMainWifiSsid.text = "Belum terdeteksi"
                }
            }
        }
        binding.tvDetailLastInform.text = diag.last_seen_at ?: "Baru saja"
        binding.tvDetailUptime.text = diag.uptime ?: "Aktif"

        // 3.5 Connected Clients (Parity with Web Technician Portal)
        val clients = diag.connected_clients.orEmpty()
        val count = if (diag.connected_devices_count > 0) diag.connected_devices_count else clients.size
        binding.tvConnectedDevicesBadge.text = "$count Perangkat"
        binding.layoutConnectedClientsContainer.removeAllViews()

        if (clients.isEmpty()) {
            binding.tvNoClientsDetected.visibility = View.VISIBLE
        } else {
            binding.tvNoClientsDetected.visibility = View.GONE
            clients.forEach { client ->
                val itemBinding = ItemConnectedDeviceBinding.inflate(layoutInflater, binding.layoutConnectedClientsContainer, false)
                itemBinding.tvHostName.text = client.host_name ?: "Perangkat Klien"
                itemBinding.tvHostMac.text = "IP: ${client.ip_address ?: "-"} • MAC: ${client.mac_address ?: "-"}"
                itemBinding.tvClientInterface.text = client.interface_type ?: "Wi-Fi"
                if (!client.signal_strength.isNullOrBlank() && client.signal_strength != "Tidak Didukung") {
                    itemBinding.tvClientRssi.text = client.signal_strength
                    itemBinding.tvClientRssi.visibility = View.VISIBLE
                } else {
                    itemBinding.tvClientRssi.text = if (client.active) "AKTIF" else "TERHUBUNG"
                    itemBinding.tvClientRssi.visibility = View.VISIBLE
                }
                binding.layoutConnectedClientsContainer.addView(itemBinding.root)
            }
        }

        // 4. Customer Contact
        if (diag.customer != null && (!diag.customer.phone.isNullOrBlank() || !diag.customer.address.isNullOrBlank())) {
            binding.cardCustomerContact.visibility = View.VISIBLE
            binding.tvCustomerDetailPhone.text = "No HP / WA: ${diag.customer.phone ?: "-"}"
            binding.tvCustomerDetailAddress.text = "Alamat: ${diag.customer.address ?: "-"}"
        } else {
            binding.cardCustomerContact.visibility = View.GONE
        }
    }

    private fun showWifiConfigDialog() {
        val diag = currentDiagnostics
        val sn = currentSelectedSn ?: return
        val currentSsid = diag?.wifi_ssid ?: ""

        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val sheetBinding = com.genieacs.client.databinding.BottomSheetWifiConfigBinding.inflate(layoutInflater)
        bottomSheet.setContentView(sheetBinding.root)

        sheetBinding.tvWifiOntSn.text = "SN: $sn (Memuat TR-069...)"
        sheetBinding.etWifiSsid.setText(currentSsid)

        // Populate Security Mode options
        val securityOptions = listOf(
            "🛡️ WPA/WPA2-PSK Mixed (Rekomendasi)",
            "🛡️ WPA2-PSK (AES)",
            "🔑 WPA-PSK (TKIP)",
            "🔓 Open System (Tanpa Sandi)"
        )
        val securityAdapter = ArrayAdapter(this, R.layout.item_spinner_olt, securityOptions).apply {
            setDropDownViewResource(R.layout.item_spinner_olt_dropdown)
        }
        sheetBinding.spinnerSecurityMode.adapter = securityAdapter

        var fetchedWlanList: List<com.genieacs.client.data.model.WlanInstance> = emptyList()

        // Asynchronously fetch live GenieACS TR-069 WLAN instances (SSID 1, 2, 3, 4)
        lifecycleScope.launch {
            try {
                val nbiService = com.genieacs.client.data.network.GenieAcsNbiService(prefs.dsBillingUrl, authToken = prefs.dsBillingToken)
                val detailRes = nbiService.getDeviceDetail(sn)
                detailRes.onSuccess { devDetail ->
                    fetchedWlanList = devDetail.wlanList
                    sheetBinding.tvWifiOntSn.text = "SN: $sn (${devDetail.wlanList.size} SSID TR-069 Active)"
                    // Update label chip 2 jika terdeteksi pita 5G atau secondary
                    val secondWlan = devDetail.wlanList.firstOrNull { it.index == 5 || it.label.contains("5G", true) }
                        ?: devDetail.wlanList.firstOrNull { it.index == 2 }
                        ?: (if (devDetail.wlanList.size > 1) devDetail.wlanList[1] else null)
                    if (secondWlan != null) {
                        sheetBinding.chipSsid2.text = secondWlan.label
                    }

                    // Populate initial SSID active selection
                    val targetWlan = if (sheetBinding.chipSsid2.isChecked) {
                        secondWlan
                    } else {
                        devDetail.wlanList.firstOrNull { it.index == 1 } ?: devDetail.wlanList.firstOrNull()
                    }
                    if (targetWlan != null) {
                        if (targetWlan.ssid.isNotBlank()) sheetBinding.etWifiSsid.setText(targetWlan.ssid)
                        sheetBinding.etWifiPass.setText(targetWlan.password)
                        val secPos = when {
                            targetWlan.beaconType.contains("None", true) || targetWlan.beaconType.contains("Open", true) || targetWlan.beaconType.contains("Basic", true) -> 3
                            targetWlan.beaconType.contains("WPA2", true) && targetWlan.beaconType.contains("WPA", true) -> 0
                            targetWlan.beaconType.contains("WPA2", true) -> 1
                            targetWlan.beaconType.contains("WPA", true) -> 2
                            else -> if (targetWlan.password.isBlank()) 3 else 0
                        }
                        sheetBinding.spinnerSecurityMode.setSelection(secPos)
                    }
                }
            } catch (_: Exception) {
                sheetBinding.tvWifiOntSn.text = "SN: $sn"
            }
        }

        // Handle SSID Chip Selection (SSID 1, 2, 3, 4)
        sheetBinding.chipGroupWlanIndex.setOnCheckedStateChangeListener { _, checkedIds ->
            val targetWlan = when {
                checkedIds.contains(R.id.chipSsid2) -> {
                    fetchedWlanList.firstOrNull { it.index == 5 || it.label.contains("5G", true) }
                        ?: fetchedWlanList.firstOrNull { it.index == 2 }
                        ?: (if (fetchedWlanList.size > 1) fetchedWlanList[1] else null)
                }
                checkedIds.contains(R.id.chipSsid3) -> {
                    fetchedWlanList.firstOrNull { it.index == 3 }
                        ?: (if (fetchedWlanList.size > 2) fetchedWlanList[2] else null)
                }
                checkedIds.contains(R.id.chipSsid4) -> {
                    fetchedWlanList.firstOrNull { it.index == 4 }
                        ?: (if (fetchedWlanList.size > 3) fetchedWlanList[3] else null)
                }
                else -> fetchedWlanList.firstOrNull { it.index == 1 } ?: fetchedWlanList.firstOrNull()
            }

            if (targetWlan != null) {
                sheetBinding.etWifiSsid.setText(targetWlan.ssid)
                sheetBinding.etWifiPass.setText(targetWlan.password)
                val secPos = when {
                    targetWlan.beaconType.contains("None", true) || targetWlan.beaconType.contains("Open", true) || targetWlan.beaconType.contains("Basic", true) -> 3
                    targetWlan.beaconType.contains("WPA2", true) && targetWlan.beaconType.contains("WPA", true) -> 0
                    targetWlan.beaconType.contains("WPA2", true) -> 1
                    targetWlan.beaconType.contains("WPA", true) -> 2
                    else -> if (targetWlan.password.isBlank()) 3 else 0
                }
                sheetBinding.spinnerSecurityMode.setSelection(secPos)
            } else {
                sheetBinding.etWifiSsid.setText("")
                sheetBinding.etWifiPass.setText("")
            }
        }

        sheetBinding.btnCloseWifiSheet.setOnClickListener { bottomSheet.dismiss() }
        sheetBinding.btnCancelWifiConfig.setOnClickListener { bottomSheet.dismiss() }

        sheetBinding.btnSaveWifiConfig.setOnClickListener {
            val newSsid = sheetBinding.etWifiSsid.text?.toString()?.trim().orEmpty()
            val newPass = sheetBinding.etWifiPass.text?.toString()?.trim().orEmpty()
            val selectedWlanIndex = when {
                sheetBinding.chipSsid2.isChecked -> {
                    fetchedWlanList.firstOrNull { it.index == 5 || it.label.contains("5G", true) }?.index
                        ?: fetchedWlanList.firstOrNull { it.index == 2 }?.index
                        ?: (if (fetchedWlanList.size > 1) fetchedWlanList[1].index else 2)
                }
                sheetBinding.chipSsid3.isChecked -> 3
                sheetBinding.chipSsid4.isChecked -> 4
                else -> 1
            }
            val securityMode = when (sheetBinding.spinnerSecurityMode.selectedItemPosition) {
                1 -> "WPA2"
                2 -> "WPA"
                3 -> "OPEN"
                else -> "WPA_WPA2"
            }

            if (newSsid.length < 2) {
                Toast.makeText(this, "Nama SSID minimal 2 karakter.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (newPass.isNotEmpty() && newPass.length < 8 && securityMode != "OPEN") {
                Toast.makeText(this, "Password Wi-Fi minimal 8 karakter.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            bottomSheet.dismiss()
            executeWifiUpdate(sn, selectedWlanIndex, newSsid, newPass, securityMode)
        }

        bottomSheet.show()
    }

    private fun executeWifiUpdate(sn: String, wlanIndex: Int, ssid: String, pass: String, securityMode: String) {
        lifecycleScope.launch {
            binding.progressSearch.visibility = View.VISIBLE
            val nbiService = com.genieacs.client.data.network.GenieAcsNbiService(prefs.dsBillingUrl, authToken = prefs.dsBillingToken)
            val result = if (pass.isNotBlank() || securityMode == "OPEN") {
                nbiService.setWlanSecurity(
                    deviceId = sn,
                    wlanIndex = wlanIndex,
                    securityMode = securityMode,
                    newPassword = pass,
                    isHidden = false,
                    ssid = ssid,
                    isEnabled = true
                )
            } else {
                nbiService.setWlanSsid(sn, wlanIndex, ssid, isEnabled = true)
            }
            binding.progressSearch.visibility = View.GONE

            result.onSuccess { msg: String ->
                MaterialAlertDialogBuilder(this@DiagnosticActivity)
                    .setTitle("Konfigurasi Wi-Fi SSID $wlanIndex Berhasil Terkirim")
                    .setMessage(msg)
                    .setPositiveButton("OK") { _, _ ->
                        loadDeviceDiagnostics(sn, isRefresh = true)
                    }
                    .show()
            }.onFailure { err: Throwable ->
                MaterialAlertDialogBuilder(this@DiagnosticActivity)
                    .setTitle("Gagal Mengubah Wi-Fi")
                    .setMessage(err.message ?: "Terjadi kesalahan saat memperbarui konfigurasi Wi-Fi.")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
        }
    }

    private fun resetTargetSelection() {
        currentSelectedSn = null
        currentDiagnostics = null
        binding.layoutSelectedOntDetail.visibility = View.GONE
        binding.btnResetTarget.visibility = View.GONE
        binding.etSearchOnt.setText("")
        binding.rvSearchResults.visibility = View.GONE
        binding.tvSearchEmpty.visibility = View.GONE
    }

    private fun showRebootConfirmation(sn: String) {
        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val sheetBinding = com.genieacs.client.databinding.BottomSheetGenericConfirmationBinding.inflate(layoutInflater)
        bottomSheet.setContentView(sheetBinding.root)

        sheetBinding.tvConfirmationTitle.text = "Reboot Perangkat ONT"
        sheetBinding.tvConfirmationMessage.text = "Apakah Anda yakin ingin me-restart perangkat ONT SN '$sn'? Perangkat akan mati sementara selama 1-2 menit."
        sheetBinding.btnConfirmAction.text = "REBOOT SEKARANG"
        sheetBinding.btnConfirmAction.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#E02424"))
        sheetBinding.ivConfirmationIcon.setImageResource(R.drawable.ic_modem)

        sheetBinding.btnDismissConfirm.setOnClickListener { bottomSheet.dismiss() }
        sheetBinding.btnConfirmAction.setOnClickListener {
            bottomSheet.dismiss()
            executeReboot(sn)
        }

        bottomSheet.show()
    }

    private fun executeReboot(sn: String) {
        lifecycleScope.launch {
            binding.progressSearch.visibility = View.VISIBLE
            val result = api.rebootAcsDevice(sn)
            binding.progressSearch.visibility = View.GONE
            result.onSuccess { msg ->
                MaterialAlertDialogBuilder(this@DiagnosticActivity)
                    .setTitle("Perintah Reboot Terkirim")
                    .setMessage(msg)
                    .setPositiveButton("OK", null)
                    .show()
            }.onFailure { err ->
                MaterialAlertDialogBuilder(this@DiagnosticActivity)
                    .setTitle("Gagal Reboot")
                    .setMessage(err.message ?: "Gagal mengirimkan perintah reboot ke ONT.")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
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
            Toast.makeText(this, "Tidak dapat membuka kamera scanner: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        const val EXTRA_SERIAL_NUMBER = "extra_serial_number"
    }
}
