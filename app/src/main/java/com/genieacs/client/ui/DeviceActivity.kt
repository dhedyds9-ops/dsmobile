package com.genieacs.client.ui

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.R
import com.genieacs.client.data.model.DeviceItem
import com.genieacs.client.data.model.DsBillingCustomerItem
import com.genieacs.client.data.model.DsBillingOlt
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.network.GenieAcsNbiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityDeviceBinding
import com.genieacs.client.ui.adapter.DeviceAdapter
import com.genieacs.client.ui.adapter.OltAdapter
import com.genieacs.client.ui.dialog.SelectCustomerDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

class DeviceActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDeviceBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService
    private lateinit var nbiService: GenieAcsNbiService

    private lateinit var oltAdapter: OltAdapter
    private lateinit var deviceAdapter: DeviceAdapter

    private var allOlts: List<DsBillingOlt> = emptyList()
    private var allAcsDevices: List<DeviceItem> = emptyList()
    private var allOltOnuDevices: List<DeviceItem> = emptyList()
    private var selectedOltFilter: DsBillingOlt? = null
    private var activeTab: String = "ACS" // ACS (GenieACS), OLT_ONU (ONU dari OLT), OLT (Core)

    // Guard anti-double-tap untuk aksi ONU (pengganti modal ProgressDialog yang dulu memblokir input).
    private var onuActionInProgress = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDeviceBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
        nbiService = GenieAcsNbiService(prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        setupToolbar()
        setupTabs()
        switchTab("ACS")
        setupRecyclerViews()
        setupBottomNavigation()

        loadDevices()
        loadOlts()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnTopSyncAll.setOnClickListener {
            syncAllOltsAndDevices()
        }

        binding.btnFilterDevices.setOnClickListener {
            showFilterOrSyncDialog()
        }
    }

    private fun setupTabs() {
        binding.tabOnu.setOnClickListener {
            switchTab("ACS")
        }

        binding.tabOnuOlt.setOnClickListener {
            switchTab("OLT_ONU")
        }

        binding.tabOlt.setOnClickListener {
            switchTab("OLT")
        }

        binding.tabDiagnosa.setOnClickListener {
            // Tab 4: Launches DiagnosticActivity
            startActivity(Intent(this, DiagnosticActivity::class.java))
        }
    }

    private fun switchTab(tab: String) {
        activeTab = tab

        val inactiveText = android.graphics.Color.parseColor("#BFDBFE")
        val activeText = getColor(R.color.white)

        binding.tabOnu.setBackgroundResource(if (tab == "ACS") R.drawable.bg_active_pill else R.drawable.bg_glass_card)
        binding.tabOnu.setTextColor(if (tab == "ACS") activeText else inactiveText)

        binding.tabOnuOlt.setBackgroundResource(if (tab == "OLT_ONU") R.drawable.bg_active_pill else R.drawable.bg_glass_card)
        binding.tabOnuOlt.setTextColor(if (tab == "OLT_ONU") activeText else inactiveText)

        binding.tabOlt.setBackgroundResource(if (tab == "OLT") R.drawable.bg_active_pill else R.drawable.bg_glass_card)
        binding.tabOlt.setTextColor(if (tab == "OLT") activeText else inactiveText)

        binding.tabDiagnosa.setBackgroundResource(R.drawable.bg_glass_card)
        binding.tabDiagnosa.setTextColor(inactiveText)

        if (tab == "OLT") {
            binding.layoutOltView.visibility = View.VISIBLE
            binding.layoutOnuView.visibility = View.GONE
        } else {
            binding.layoutOltView.visibility = View.GONE
            binding.layoutOnuView.visibility = View.VISIBLE
            binding.etOnuSearch.hint = if (tab == "ACS") {
                "Cari SN, Pelanggan, PPPoE (GenieACS)..."
            } else {
                "Cari SN, Pelanggan, OLT / PON (ONU OLT)..."
            }
            if (::deviceAdapter.isInitialized) {
                filterOnus(binding.etOnuSearch.text?.toString().orEmpty())
            }
        }
    }

    private fun updateTabCounts() {
        binding.tabOnu.text = if (allAcsDevices.isNotEmpty()) "ACS (${allAcsDevices.size})" else "GenieACS"
        binding.tabOnuOlt.text = if (allOltOnuDevices.isNotEmpty()) "OLT ONU (${allOltOnuDevices.size})" else "ONU OLT"
    }

    private fun setupRecyclerViews() {
        // 1. OLT Adapter: Klik OLT langsung pindah ke tab ONU OLT dan filter sesuai OLT
        oltAdapter = OltAdapter { olt ->
            selectedOltFilter = olt
            switchTab("OLT_ONU")
            Toast.makeText(this, "Filter OLT: ${olt.name}", Toast.LENGTH_SHORT).show()
            filterOnus(binding.etOnuSearch.text?.toString().orEmpty())
        }
        binding.rvOlts.apply {
            layoutManager = LinearLayoutManager(this@DeviceActivity)
            adapter = oltAdapter
        }

        binding.btnClearOltFilter.setOnClickListener {
            selectedOltFilter = null
            filterOnus(binding.etOnuSearch.text?.toString().orEmpty())
        }

        binding.btnSyncFilteredOlt.setOnClickListener {
            val targetOlt = selectedOltFilter
            if (targetOlt != null) {
                syncOltDevice(targetOlt)
            } else {
                syncAllOltsAndDevices()
            }
        }

        binding.btnSyncAllOnus.setOnClickListener {
            if (activeTab == "ACS") {
                loadDevices()
            } else {
                val targetOlt = selectedOltFilter
                if (targetOlt != null) {
                    syncOltDevice(targetOlt)
                } else {
                    syncAllOltsAndDevices()
                }
            }
        }

        binding.swipeRefreshOlt.setOnRefreshListener {
            loadOlts()
        }

        binding.btnOltDetail.setOnClickListener {
            showOltSummaryDialog()
        }

        binding.btnSeeAllOlts.setOnClickListener {
            Toast.makeText(this, "Menampilkan ${allOlts.size} OLT terdaftar", Toast.LENGTH_SHORT).show()
        }

        // 2. ONU Adapter
        deviceAdapter = DeviceAdapter(
            onItemClick = { dev ->
                val intent = Intent(this, DeviceDetailActivity::class.java).apply {
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_ID, dev.id)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_MODEL, dev.productClass)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_MANUFACTURER, dev.manufacturer)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_SERIAL, dev.serialNumber)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_PPPOE, dev.pppoeUsername)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_CUSTOMER, dev.customerName)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_SSID, dev.ssid)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_RX, dev.rxPower ?: 0.0)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_HAS_RX, dev.rxPower != null)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_ONLINE, dev.isOnline)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_LAST_INFORM, dev.lastInform)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_ODP, dev.odpName)
                }
                startActivity(intent)
            },
            onDiagnosaClick = { dev ->
                val intent = Intent(this, DeviceDetailActivity::class.java).apply {
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_ID, dev.id)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_MODEL, dev.productClass)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_MANUFACTURER, dev.manufacturer)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_SERIAL, dev.serialNumber)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_PPPOE, dev.pppoeUsername)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_CUSTOMER, dev.customerName)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_SSID, dev.ssid)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_RX, dev.rxPower ?: 0.0)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_HAS_RX, dev.rxPower != null)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_ONLINE, dev.isOnline)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_LAST_INFORM, dev.lastInform)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_ODP, dev.odpName)
                }
                startActivity(intent)
            },
            onSwapClick = { dev ->
                val intent = Intent(this, SwapOntActivity::class.java).apply {
                    putExtra(SwapOntActivity.EXTRA_OLD_SN, dev.serialNumber)
                    dev.onuId?.let { putExtra(SwapOntActivity.EXTRA_OLD_ONU_ID, it) }
                }
                startActivity(intent)
            },
            onEditNameClick = { dev ->
                showEditOnuNameDialog(dev)
            },
            onDeleteClick = { dev ->
                confirmDeleteDevice(dev)
            }
        )
        binding.rvOnus.apply {
            layoutManager = LinearLayoutManager(this@DeviceActivity)
            adapter = deviceAdapter
        }

        binding.swipeRefreshOnu.setOnRefreshListener {
            loadDevices()
        }

        binding.etOnuSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterOnus(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun setupBottomNavigation() {
        binding.bottomNavigation.selectedItemId = R.id.nav_devices
        binding.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> {
                    finish() // Return to dashboard
                    true
                }
                R.id.nav_devices -> {
                    // Already here
                    true
                }
                R.id.nav_map -> {
                    startActivity(Intent(this, NetworkMapActivity::class.java))
                    false
                }
                R.id.nav_settings -> {
                    startActivity(Intent(this, SettingsActivity::class.java))
                    false
                }
                else -> false
            }
        }
    }

    private fun loadOlts() {
        binding.swipeRefreshOlt.isRefreshing = true

        lifecycleScope.launch {
            val res = api.getOlts()
            binding.swipeRefreshOlt.isRefreshing = false

            res.onSuccess { olts ->
                allOlts = olts
                oltAdapter.updateData(olts)
                updateOltHeroCard(olts)
                binding.layoutEmptyOlt.visibility = if (olts.isEmpty()) View.VISIBLE else View.GONE
            }.onFailure { err ->
                Toast.makeText(this@DeviceActivity, "Gagal memuat OLT: ${err.message}", Toast.LENGTH_SHORT).show()
                binding.layoutEmptyOlt.visibility = if (allOlts.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun updateOltHeroCard(olts: List<DsBillingOlt>) {
        val total = olts.size
        // Parity Web NOC /noc/olts summary: online = aktif & ter-polling (ONLINE/WARNING).
        val onlineCount = olts.count { it.isOnline }
        val displayText = if (total > 0) "$onlineCount / $total Online" else "0 / 0 Online"
        binding.tvOltOnlineRatio.text = displayText
    }

    private fun loadDevices() {
        binding.swipeRefreshOnu.isRefreshing = true

        lifecycleScope.launch {
            // Load both GenieACS (/acs/devices) and OLT ONUs (/noc/onus) strictly separated
            val acsResult = nbiService.getDevices()
            val dbResult = api.searchDevices(limit = 5000, source = "olt")

            binding.swipeRefreshOnu.isRefreshing = false

            // 1. GenieACS devices (100% parity with Web /acs/devices)
            allAcsDevices = acsResult.getOrNull().orEmpty()
                .filter { !it.serialNumber.contains("_dup_", ignoreCase = true) }
                .map { it.copy(dataSource = "genieacs") }

            // 2. OLT ONUs (100% parity with Web /noc/onus)
            allOltOnuDevices = dbResult.getOrNull().orEmpty()
                .filter { !it.serial_number.contains("_dup_", ignoreCase = true) }
                .map { onu ->
                    val isOnline = onu.is_online == true
                        || onu.management_status.equals("ONLINE", true)
                        || onu.management_status.equals("LOW_RX", true)
                        || onu.status_label.equals("ONLINE", true)
                        || onu.status_label.equals("LOW_RX", true)

                    val snUpper = onu.serial_number.uppercase().trim()
                    val cleanMfg = onu.vendor?.takeIf { it.isNotBlank() && !it.equals("ONT", true) && !it.equals("Modem", true) && !it.equals("Modem ONU", true) }
                        ?: onu.manufacturer?.takeIf { it.isNotBlank() && !it.equals("ONT", true) && !it.equals("Modem", true) && !it.equals("Modem ONU", true) }
                        ?: when {
                            snUpper.startsWith("HWTC") || snUpper.startsWith("48575443") -> "Huawei"
                            snUpper.startsWith("ZTEG") || snUpper.startsWith("5A544547") || snUpper.startsWith("ZICG") -> "ZTE"
                            snUpper.startsWith("FHTT") || snUpper.startsWith("46485454") -> "FiberHome"
                            snUpper.startsWith("VSOL") || snUpper.startsWith("56534F4C") -> "V-SOL"
                            snUpper.startsWith("CDAT") || snUpper.startsWith("43444154") -> "C-Data"
                            snUpper.startsWith("ALCL") || snUpper.startsWith("414C434C") -> "Alcatel-Lucent"
                            else -> "ONT"
                        }

                    val cleanModel = onu.model?.takeIf { it.isNotBlank() && !it.equals("ONT", true) && !it.equals("Modem ONU", true) }
                        ?: onu.product_class?.takeIf { it.isNotBlank() && !it.equals("ONT", true) && !it.equals("Modem ONU", true) }
                        ?: "ONT"

                    DeviceItem(
                        id = onu.serial_number,
                        serialNumber = onu.serial_number,
                        productClass = cleanModel,
                        manufacturer = cleanMfg,
                        pppoeUsername = onu.pppoe_username ?: "-",
                        customerName = onu.customer_name ?: "Belum Terikat",
                        ssid = onu.primary_ssid ?: (onu.wifi_ssid ?: "Wi-Fi"),
                        rxPower = onu.rx_power ?: onu.rx_power_dbm,
                        lastInform = onu.last_seen_at ?: "-",
                        isOnline = isOnline,
                        odpName = onu.odp_name ?: onu.odp_code,
                        onuId = onu.id,
                        statusLabel = onu.management_status ?: onu.status_label ?: if (isOnline) "ONLINE" else "OFFLINE",
                        macAddress = onu.mac_address,
                        ipAddress = onu.ip_address,
                        oltPon = onu.olt_pon ?: "${onu.olt_name ?: "OLT"} / PON ${onu.pon_port_number ?: "-"}",
                        branchName = onu.branch_name,
                        txPower = onu.tx_power ?: onu.tx_power_dbm,
                        rxTxPowerFormatted = onu.rx_tx_power,
                        oltId = onu.olt_id,
                        oltName = onu.olt_name,
                        ponStatus = onu.pon_status,
                        tr069Status = onu.tr069_status,
                        managementStatus = onu.management_status ?: onu.status_label,
                        rxPowerSource = onu.rx_power_source,
                        txPowerStatus = onu.tx_power_status,
                        opticalQuality = onu.optical_quality,
                        primarySsid = onu.primary_ssid ?: onu.wifi_ssid,
                        ssids = onu.ssids ?: emptyList(),
                        dataSource = "olt"
                    )
                }

            updateTabCounts()
            filterOnus(binding.etOnuSearch.text?.toString().orEmpty())
        }
    }

    private fun filterOnus(query: String) {
        if (selectedOltFilter != null && activeTab == "OLT_ONU") {
            binding.layoutOltFilterBadge.visibility = View.VISIBLE
            binding.tvActiveOltFilter.text = "Filter OLT: ${selectedOltFilter?.name ?: "-"}"
        } else {
            binding.layoutOltFilterBadge.visibility = View.GONE
        }

        val sourceList = if (activeTab == "OLT_ONU") allOltOnuDevices else allAcsDevices
        val q = query.lowercase().trim()
        val filtered = sourceList.filter { dev ->
            val matchesOlt = (activeTab != "OLT_ONU") || selectedOltFilter == null ||
                (dev.oltId != null && dev.oltId == selectedOltFilter?.id) ||
                (dev.oltName != null && dev.oltName.equals(selectedOltFilter?.name, true)) ||
                (dev.oltPon?.contains(selectedOltFilter?.name ?: "", ignoreCase = true) == true)

            val matchesQuery = q.isBlank() ||
                (dev.serialNumber.lowercase().contains(q)) ||
                (dev.productClass.lowercase().contains(q)) ||
                (dev.manufacturer.lowercase().contains(q)) ||
                (dev.pppoeUsername.lowercase().contains(q)) ||
                (dev.customerName?.lowercase()?.contains(q) == true) ||
                (dev.oltPon?.lowercase()?.contains(q) == true)

            matchesOlt && matchesQuery
        }
        deviceAdapter.submitList(filtered)
        binding.layoutEmptyOnu.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showOltDetailDialog(olt: DsBillingOlt) {
        val brand = olt.brandName ?: "OLT"
        val model = olt.model ?: "EPON/GPON"
        val ip = olt.ip_address ?: "-"
        val ports = olt.pon_ports_count
        val onus = if (olt.total_onus_count > 0) olt.total_onus_count else olt.online_onus_count
        // SSOT status badge parity Web NOC /noc/olts.
        val status = when (olt.resolvedStatus) {
            "ONLINE" -> "🟢 Online"
            "WARNING" -> "🟡 Warning (Suhu Tinggi)"
            "UNKNOWN" -> "⚪ Unknown (Belum Polling)"
            else -> "🔴 Offline"
        }

        val msg = buildString {
            append("• Nama OLT   : ${olt.name}\n")
            append("• Brand/Model: $brand $model\n")
            append("• IP Address : $ip\n")
            append("• Port PON   : $ports PON\n")
            append("• Total ONU  : $onus unit\n")
            append("• Status     : $status\n")
            olt.temperature?.let { append("• Suhu       : ${"%.1f".format(it)}°C\n") }
            olt.last_polled_at?.takeIf { it.isNotBlank() }?.let {
                append("• Polling    : ${it.replace('T', ' ').take(16)}\n")
            }
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("📡 Informasi ${olt.name}")
            .setMessage(msg)
            .setPositiveButton("🔄 Sinkronisasi OLT") { _, _ ->
                syncOltDevice(olt)
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun syncOltDevice(olt: DsBillingOlt) {
        lifecycleScope.launch {
            binding.swipeRefreshOlt.isRefreshing = true
            binding.swipeRefreshOnu.isRefreshing = true
            val res = api.syncOlt(olt.id)
            binding.swipeRefreshOlt.isRefreshing = false
            binding.swipeRefreshOnu.isRefreshing = false

            res.onSuccess { msg ->
                Toast.makeText(this@DeviceActivity, "✅ $msg", Toast.LENGTH_LONG).show()
                loadOlts()
                loadDevices()
            }.onFailure { err ->
                Toast.makeText(this@DeviceActivity, "❌ Gagal sinkronisasi: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showOltSummaryDialog() {
        val total = allOlts.size
        // Parity Web NOC /noc/olts summary: online = aktif & ter-polling (ONLINE/WARNING).
        val online = allOlts.count { it.isOnline }
        val offline = total - online
        val totalOnus = allOlts.sumOf { if (it.total_onus_count > 0) it.total_onus_count else it.online_onus_count }

        val msg = buildString {
            append("Ringkasan Infrastruktur OLT Cabang:\n\n")
            append("• Total Unit OLT : $total unit\n")
            append("• OLT Online     : $online unit\n")
            append("• OLT Offline    : $offline unit\n")
            append("• Total ONU Aktif: $totalOnus unit\n")
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("📊 Status OLT Network")
            .setMessage(msg)
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun showFilterOrSyncDialog() {
        val actions = arrayOf(
            "🔄 Sinkronisasi Semua OLT & ONU",
            "🔍 Filter OLT Online",
            "🔍 Filter OLT Offline",
            "📋 Tampilkan Semua",
            "🗑️ Bersihkan Semua Modem Offline"
        )

        MaterialAlertDialogBuilder(this)
            .setTitle("Opsi Perangkat Jaringan")
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> {
                        syncAllOltsAndDevices()
                    }
                    1 -> {
                        val onlineList = allOlts.filter { !it.status.equals("offline", true) }
                        oltAdapter.updateData(onlineList)
                    }
                    2 -> {
                        val offlineList = allOlts.filter { it.status.equals("offline", true) }
                        oltAdapter.updateData(offlineList)
                    }
                    3 -> {
                        selectedOltFilter = null
                        oltAdapter.updateData(allOlts)
                        filterOnus(binding.etOnuSearch.text?.toString().orEmpty())
                    }
                    4 -> {
                        confirmPurgeOfflineDevices()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun syncAllOltsAndDevices() {
        Toast.makeText(this, "Menyinkronkan data dari seluruh server OLT...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            binding.swipeRefreshOlt.isRefreshing = true
            binding.swipeRefreshOnu.isRefreshing = true

            var syncedCount = 0
            allOlts.forEach { olt ->
                val res = api.syncOlt(olt.id)
                if (res.isSuccess) syncedCount++
            }

            binding.swipeRefreshOlt.isRefreshing = false
            binding.swipeRefreshOnu.isRefreshing = false

            Toast.makeText(this@DeviceActivity, "✅ Sinkronisasi selesai ($syncedCount OLT berhasil)", Toast.LENGTH_LONG).show()
            loadOlts()
            loadDevices()
        }
    }

    private fun showEditOnuNameDialog(dev: DeviceItem) {
        val targetIdentifier = dev.onuId?.toString() ?: dev.serialNumber.ifBlank { dev.id }
        if (targetIdentifier.isBlank()) {
            Toast.makeText(this, "Identitas perangkat tidak valid.", Toast.LENGTH_SHORT).show()
            return
        }

        val currentCust = dev.customerName?.takeIf { it != "Belum Terikat" && it.isNotBlank() }
        val options = mutableListOf<String>()
        options.add("👤 Pilih / Cari Pelanggan Reseller")
        if (currentCust != null) {
            options.add("❌ Lepas Tautan Pelanggan ($currentCust)")
        }
        options.add("✏️ Ubah Nama Bebas (Custom)")

        MaterialAlertDialogBuilder(this)
            .setTitle("Tautkan Pelanggan / Ubah Nama")
            .setItems(options.toTypedArray()) { _, which ->
                val selectedOpt = options[which]
                when {
                    selectedOpt.startsWith("👤") -> {
                        openCustomerPickerForOnu(targetIdentifier, dev)
                    }
                    selectedOpt.startsWith("❌") -> {
                        unlinkCustomerFromOnu(targetIdentifier, dev)
                    }
                    selectedOpt.startsWith("✏️") -> {
                        showManualRenameDialog(targetIdentifier, dev)
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun openCustomerPickerForOnu(targetIdentifier: String, dev: DeviceItem) {
        if (onuActionInProgress) return
        onuActionInProgress = true
        binding.swipeRefreshOnu.isRefreshing = true

        lifecycleScope.launch {
            val res = api.getCustomers()
            binding.swipeRefreshOnu.isRefreshing = false
            onuActionInProgress = false
            if (isFinishing || isDestroyed) return@launch

            res.onSuccess { rawCustomers ->
                val customers = SelectCustomerDialog.sanitizeCustomers(rawCustomers)
                if (customers.isEmpty()) {
                    Toast.makeText(this@DeviceActivity, "Belum ada data pelanggan reseller terdaftar.", Toast.LENGTH_SHORT).show()
                    return@launch
                }

                SelectCustomerDialog.show(
                    fragmentManager = supportFragmentManager,
                    customers = customers
                ) { chosenCustomer ->
                    assignCustomerToOnu(targetIdentifier, dev, chosenCustomer)
                }
            }.onFailure { err ->
                Toast.makeText(this@DeviceActivity, "Gagal memuat pelanggan: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun assignCustomerToOnu(targetIdentifier: String, dev: DeviceItem, customer: DsBillingCustomerItem) {
        if (onuActionInProgress) return
        onuActionInProgress = true
        binding.swipeRefreshOnu.isRefreshing = true

        lifecycleScope.launch {
            val res = api.updateOnuName(targetIdentifier, customer.name ?: "Pelanggan #${customer.id}", customer.id)
            binding.swipeRefreshOnu.isRefreshing = false
            onuActionInProgress = false
            if (isFinishing || isDestroyed) return@launch

            res.onSuccess { msg ->
                Toast.makeText(this@DeviceActivity, "✅ $msg", Toast.LENGTH_SHORT).show()
                loadDevices()
            }.onFailure { err ->
                Toast.makeText(this@DeviceActivity, "❌ Gagal: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun unlinkCustomerFromOnu(targetIdentifier: String, dev: DeviceItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Lepas Tautan Pelanggan")
            .setMessage("Yakin ingin melepas tautan pelanggan ${dev.customerName} dari ONU ${dev.serialNumber}?")
            .setPositiveButton("Ya, Lepas") { _, _ ->
                lifecycleScope.launch {
                    val res = api.updateOnuName(targetIdentifier, "Belum Terikat", customerId = 0L)
                    res.onSuccess { msg ->
                        Toast.makeText(this@DeviceActivity, "✅ Tautan pelanggan dilepas.", Toast.LENGTH_SHORT).show()
                        loadDevices()
                    }.onFailure { err ->
                        Toast.makeText(this@DeviceActivity, "❌ Gagal: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showManualRenameDialog(targetIdentifier: String, dev: DeviceItem) {
        val input = android.widget.EditText(this).apply {
            val initial = dev.productClass.takeIf { it != "Modem ONU" && it != "Modem Fiber" } ?: (dev.manufacturer.takeIf { it != "ONT" } ?: "")
            setText(initial)
            setSelection(text.length)
        }

        val container = android.widget.FrameLayout(this).apply {
            val pad = (18 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
            addView(input)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Ubah Nama Bebas (${dev.serialNumber})")
            .setView(container)
            .setPositiveButton("Simpan") { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isNotBlank()) {
                    lifecycleScope.launch {
                        val res = api.updateOnuName(targetIdentifier, newName)
                        res.onSuccess { msg ->
                            Toast.makeText(this@DeviceActivity, "✅ $msg", Toast.LENGTH_SHORT).show()
                            loadDevices()
                        }.onFailure { err ->
                            Toast.makeText(this@DeviceActivity, "❌ Gagal: ${err.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmDeleteDevice(dev: DeviceItem) {
        val targetIdentifier = dev.onuId?.toString() ?: dev.serialNumber.ifBlank { dev.id }
        val custInfo = dev.customerName?.takeIf { it != "Belum Terikat" } ?: "Tanpa Pelanggan"

        MaterialAlertDialogBuilder(this)
            .setTitle("Hapus ONU / Modem?")
            .setMessage("Apakah Anda yakin ingin menghapus modem ${dev.serialNumber} ($custInfo)? Data di dsBilling dan registrasi di perangkat fisik OLT akan dihapus bersamaan.")
            .setPositiveButton("Hapus") { _, _ ->
                binding.swipeRefreshOnu.isRefreshing = true
                lifecycleScope.launch {
                    val res = if (dev.dataSource == "genieacs") {
                        api.deleteAcsDevice(dev.id.ifBlank { dev.serialNumber })
                    } else if (dev.onuId != null || dev.serialNumber.isNotBlank()) {
                        api.deleteOnu(targetIdentifier)
                    } else {
                        api.deleteAcsDevice(dev.id)
                    }
                    binding.swipeRefreshOnu.isRefreshing = false
                    res.onSuccess { msg ->
                        Toast.makeText(this@DeviceActivity, "✅ $msg", Toast.LENGTH_SHORT).show()
                        allAcsDevices = allAcsDevices.filterNot { it.id == dev.id || (dev.serialNumber.isNotBlank() && it.serialNumber == dev.serialNumber) }
                        allOltOnuDevices = allOltOnuDevices.filterNot { it.id == dev.id || (dev.serialNumber.isNotBlank() && it.serialNumber == dev.serialNumber) }
                        updateTabCounts()
                        filterOnus(binding.etOnuSearch.text?.toString().orEmpty())
                        loadDevices()
                    }.onFailure { err ->
                        Toast.makeText(this@DeviceActivity, "❌ Gagal: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmPurgeOfflineDevices() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Bersihkan Semua Modem Offline?")
            .setMessage("Sistem akan menghapus semua perangkat yang tidak aktif/offline dari server GenieACS TR-069.")
            .setPositiveButton("Bersihkan Sekarang") { _, _ ->
                binding.swipeRefreshOnu.isRefreshing = true
                lifecycleScope.launch {
                    val res = api.purgeOfflineAcsDevices()
                    binding.swipeRefreshOnu.isRefreshing = false
                    res.onSuccess { count ->
                        Toast.makeText(this@DeviceActivity, "✅ Berhasil menghapus $count modem offline.", Toast.LENGTH_LONG).show()
                        loadDevices()
                    }.onFailure { err ->
                        Toast.makeText(this@DeviceActivity, "❌ Gagal: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }
}
