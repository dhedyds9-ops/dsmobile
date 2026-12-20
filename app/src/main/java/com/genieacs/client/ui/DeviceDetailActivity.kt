package com.genieacs.client.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.model.DeviceDetail
import com.genieacs.client.data.model.DeviceTask
import com.genieacs.client.data.model.DsBillingOdp
import com.genieacs.client.data.model.SecurityMode
import com.genieacs.client.data.model.WlanInstance
import com.genieacs.client.data.model.WanItem
import com.genieacs.client.data.network.GenieAcsNbiService
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityDeviceDetailBinding
import com.genieacs.client.databinding.ItemConnectedDeviceBinding
import com.google.android.material.chip.Chip
import com.google.android.material.snackbar.Snackbar
import com.genieacs.client.ui.dialog.AddWanBottomSheet
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.util.Locale

class DeviceDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDeviceDetailBinding
    private lateinit var prefs: AppPreferences
    private lateinit var nbiService: GenieAcsNbiService

    private var deviceId: String = ""
    private var initialModel: String = "Modem"
    private var initialManufacturer: String = ""
    private var initialSn: String = ""
    private var initialPppoe: String = ""
    private var initialCustomer: String = ""
    private var hasRx: Boolean = false
    private var initialRx: Double = 0.0
    private var currentDetail: DeviceDetail? = null
    private var activeWlanIndex: Int = 1
    private var currentTasks: List<DeviceTask> = emptyList()

    private var currentLat: Double? = null
    private var gpsLocationManager: LocationManager? = null
    private var gpsLocationListener: LocationListener? = null
    private var currentLng: Double? = null
    private var selectedOdpId: Long? = null
    private var selectedOdpName: String? = null
    private var availableOdps: List<DsBillingOdp> = emptyList()

    private val securityModeOptions = listOf(
        "🛡️ WPA/WPA2-PSK Mixed (Rekomendasi)" to "WPA_WPA2",
        "🛡️ WPA2-PSK (AES)" to "WPA2",
        "🔑 WPA-PSK (TKIP)" to "WPA",
        "🔓 Open System (Tanpa Sandi)" to "OPEN"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDeviceDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            try {
                val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
                val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
                val density = resources.displayMetrics.density
                binding.appBarLayout.setPadding(0, statusBars.top, 0, 0)
                binding.bottomNavigation.setPadding(0, 0, 0, navBars.bottom)
                binding.bottomNavigation.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    height = (64 * density).toInt() + navBars.bottom
                }
                binding.scrollDeviceDetail.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    bottomMargin = (64 * density).toInt() + navBars.bottom
                }
                binding.snackbarAnchor.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    bottomMargin = (68 * density).toInt() + navBars.bottom
                }
            } catch (_: Exception) {}
            insets
        }

        prefs = AppPreferences(this)
        nbiService = GenieAcsNbiService(prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        deviceId = intent.getStringExtra(EXTRA_DEVICE_ID) ?: ""
        initialModel = intent.getStringExtra(EXTRA_DEVICE_MODEL) ?: "Modem"
        initialManufacturer = intent.getStringExtra(EXTRA_DEVICE_MANUFACTURER) ?: ""
        initialSn = intent.getStringExtra(EXTRA_DEVICE_SERIAL)
            ?: (if (deviceId.contains("-")) deviceId.substringAfterLast("-") else deviceId)
        initialPppoe = intent.getStringExtra(EXTRA_DEVICE_PPPOE) ?: ""
        initialCustomer = intent.getStringExtra(EXTRA_DEVICE_CUSTOMER) ?: ""
        val initialSsid = intent.getStringExtra(EXTRA_DEVICE_SSID)?.takeIf { it.isNotBlank() && !it.equals("dsBilling_WiFi", ignoreCase = true) }
        hasRx = intent.getBooleanExtra(EXTRA_DEVICE_HAS_RX, false)
        initialRx = intent.getDoubleExtra(EXTRA_DEVICE_RX, 0.0)
        val initialIsOnline = intent.getBooleanExtra(EXTRA_DEVICE_ONLINE, false)
        val initialLastInform = intent.getStringExtra(EXTRA_DEVICE_LAST_INFORM)
        val initialOdp = intent.getStringExtra(EXTRA_DEVICE_ODP)

        // Set immediate real initial data (ZERO DUMMY)
        val titleDisplay = initialCustomer.takeIf { it.isNotBlank() } ?: initialPppoe.takeIf { it.isNotBlank() && it != "-" } ?: initialSn
        binding.tvDetailTitle.text = titleDisplay.uppercase()
        binding.tvDetailSubtitle.text = initialModel
        binding.tvDetailModel.text = initialModel
        val productTag = if (initialModel.contains(" ")) initialModel.substringAfterLast(" ") else initialModel
        binding.tvDetailModelTag.text = productTag
        binding.tvDetailSerial.text = initialSn
        binding.tvHeaderCustomerName.text = "Pelanggan: ${if (initialCustomer.isNotBlank()) initialCustomer else "Umum"}"
        binding.tvDetailCustomerName.text = if (initialCustomer.isNotBlank()) initialCustomer else "-"
        binding.tvDetailPppoe.text = if (initialPppoe.isNotBlank() && initialPppoe != "-") initialPppoe else "-"
        binding.tvDetailIp.text = "-"
        binding.tvDetailIpTr069.text = "-"
        binding.tvDetailMac.text = "-"
        binding.tvDetailLastInform.text = initialLastInform ?: "-"
        binding.tvDetailOdp.text = initialOdp ?: "-"
        if (!initialSsid.isNullOrBlank()) {
            binding.etSsid.setText(initialSsid)
        } else {
            binding.etSsid.setText("")
        }

        if (hasRx) {
            binding.tvDetailRxPower.text = String.format(Locale.US, "Rx: %.2f dBm", initialRx)
        } else {
            binding.tvDetailRxPower.text = "Rx: -"
        }
        binding.tvDetailTxPower.text = "Tx: -"

        if (initialIsOnline) {
            binding.tvDetailStatusBadge.text = "● Online"
            binding.tvDetailStatusBadge.setBackgroundResource(R.drawable.bg_badge_online)
            binding.tvDetailStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_online))
        } else {
            binding.tvDetailStatusBadge.text = "● Offline"
            binding.tvDetailStatusBadge.setBackgroundResource(R.drawable.bg_badge_offline)
            binding.tvDetailStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_offline))
        }

        binding.toolbar.setNavigationOnClickListener {
            finish()
        }

        updateThemeToggleIcon()
        binding.btnThemeToggle.setOnClickListener {
            val newTheme = if (prefs.themeMode == AppPreferences.THEME_DARK) {
                AppPreferences.THEME_LIGHT
            } else {
                AppPreferences.THEME_DARK
            }
            prefs.themeMode = newTheme
            com.genieacs.client.GenieAcsApp.applyTheme(newTheme)
            updateThemeToggleIcon()
        }

        // Accordion Expand / Collapse Handlers (7 Unified Panels matching Reference UI)
        binding.headerWan.setOnClickListener {
            val isExpanded = binding.layoutExpandableWan.visibility == View.VISIBLE
            binding.layoutExpandableWan.visibility = if (isExpanded) View.GONE else View.VISIBLE
            binding.ivChevronWan.setImageResource(if (isExpanded) R.drawable.ic_expand_more else R.drawable.ic_expand_less)
        }

        binding.headerWifi.setOnClickListener {
            val isExpanded = binding.layoutExpandableWifi.visibility == View.VISIBLE
            binding.layoutExpandableWifi.visibility = if (isExpanded) View.GONE else View.VISIBLE
            binding.ivChevronWifi.setImageResource(if (isExpanded) R.drawable.ic_expand_more else R.drawable.ic_expand_less)
        }

        binding.headerMap.setOnClickListener {
            val isExpanded = binding.layoutExpandableMap.visibility == View.VISIBLE
            binding.layoutExpandableMap.visibility = if (isExpanded) View.GONE else View.VISIBLE
            binding.ivChevronMap.setImageResource(if (isExpanded) R.drawable.ic_expand_more else R.drawable.ic_expand_less)
        }

        binding.headerClients.setOnClickListener {
            val isExpanded = binding.layoutExpandableClients.visibility == View.VISIBLE
            binding.layoutExpandableClients.visibility = if (isExpanded) View.GONE else View.VISIBLE
            binding.ivChevronClients.setImageResource(if (isExpanded) R.drawable.ic_expand_more else R.drawable.ic_expand_less)
        }

        binding.headerAdmin.setOnClickListener {
            val isExpanded = binding.layoutExpandableAdmin.visibility == View.VISIBLE
            binding.layoutExpandableAdmin.visibility = if (isExpanded) View.GONE else View.VISIBLE
            binding.ivChevronAdmin.setImageResource(if (isExpanded) R.drawable.ic_expand_more else R.drawable.ic_expand_less)
        }

        binding.headerDiagnostic.setOnClickListener {
            val isExpanded = binding.layoutExpandableDiagnostic.visibility == View.VISIBLE
            binding.layoutExpandableDiagnostic.visibility = if (isExpanded) View.GONE else View.VISIBLE
            binding.ivChevronDiagnostic.setImageResource(if (isExpanded) R.drawable.ic_expand_more else R.drawable.ic_expand_less)
        }

        binding.headerHistory.setOnClickListener {
            val isExpanded = binding.layoutExpandableHistory.visibility == View.VISIBLE
            binding.layoutExpandableHistory.visibility = if (isExpanded) View.GONE else View.VISIBLE
            binding.ivChevronHistory.setImageResource(if (isExpanded) R.drawable.ic_expand_more else R.drawable.ic_expand_less)
        }

        // Bottom Navigation Bar Setup (Unified 4-tab bar)
        binding.bottomNavigation.selectedItemId = R.id.nav_devices
        binding.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> {
                    finish()
                    true
                }
                R.id.nav_devices -> {
                    finish()
                    true
                }
                R.id.nav_map -> {
                    val intent = Intent(this, NetworkMapActivity::class.java).apply {
                        putExtra(NetworkMapActivity.EXTRA_FOCUS_DEVICE_ID, deviceId)
                    }
                    startActivity(intent)
                    false
                }
                R.id.nav_settings -> {
                    finish()
                    false
                }
                else -> false
            }
        }

        binding.btnRefreshDevice.setOnClickListener {
            loadDeviceDetail()
        }

        binding.btnDetailSummon.setOnClickListener {
            summonLiveDevice()
        }

        binding.btnSaveSsid.setOnClickListener {
            commitSsidOnly()
        }

        binding.btnSavePassword.setOnClickListener {
            commitPasswordOnly()
        }

        val modeAdapter = android.widget.ArrayAdapter(
            this,
            android.R.layout.simple_dropdown_item_1line,
            securityModeOptions.map { it.first }
        )
        binding.actvSecurityMode.setAdapter(modeAdapter)
        binding.actvSecurityMode.setOnItemClickListener { _, _, position, _ ->
            val selectedKey = securityModeOptions[position].second
            updateSecurityFormVisibility(selectedKey)
        }

        binding.switchWlanEnable.setOnCheckedChangeListener { buttonView, isChecked ->
            if (buttonView.isPressed) {
                toggleWlanStatus(isChecked)
            }
        }

        binding.btnReboot.setOnClickListener {
            confirmReboot()
        }

        binding.btnRefreshParams.setOnClickListener {
            summonLiveDevice()
        }

        binding.btnSwapDevice.setOnClickListener {
            val intent = Intent(this, SwapOntActivity::class.java).apply {
                putExtra(SwapOntActivity.EXTRA_OLD_SN, initialSn)
            }
            startActivity(intent)
        }

        binding.btnDeleteFromAcs.setOnClickListener {
            confirmDeleteThisDevice()
        }

        binding.btnViewOnMap.setOnClickListener {
            val intent = Intent(this, NetworkMapActivity::class.java).apply {
                putExtra(NetworkMapActivity.EXTRA_FOCUS_DEVICE_ID, deviceId)
            }
            startActivity(intent)
        }

        binding.btnOpenAddWan.setOnClickListener {
            openAddWanDialog()
        }

        binding.btnOpenAddWanCard1.setOnClickListener {
            openAddWanDialog()
        }

        binding.btnCopyAdminPassword.setOnClickListener {
            val pass = binding.etDetailAdminPassword.text.toString()
            if (pass.isNotBlank()) {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Admin Password", pass)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(this, "Password admin disalin ke clipboard", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnSaveAdminAccount.setOnClickListener {
            commitAdminAccount()
        }

        binding.btnEditCustomerName.setOnClickListener {
            showEditCustomerNameDialog()
        }

        binding.btnAddTag.setOnClickListener {
            showAddTagDialog()
        }

        binding.btnClearAllTasks.setOnClickListener {
            confirmClearAllTasks()
        }

        // Serial Number Copy Listeners
        binding.btnCopySerial.setOnClickListener {
            copySerialNumberToClipboard()
        }
        binding.tvDetailSerial.setOnClickListener {
            copySerialNumberToClipboard()
        }

        // Location & ODP Mapping Listeners
        binding.btnDetailPickMap.setOnClickListener {
            checkAndRequestGps()
        }
        binding.btnDetailOpenGmaps.setOnClickListener {
            openLocationInMaps()
        }
        binding.btnDetailChangeOdp.setOnClickListener {
            pickOdpDialog()
        }
        binding.btnSaveMapLocation.setOnClickListener {
            saveMapLocationAndOdp()
        }

        // Ping Diagnostics Controls
        binding.chipPing8888.setOnClickListener { binding.etPingHost.setText("8.8.8.8") }
        binding.chipPing1111.setOnClickListener { binding.etPingHost.setText("1.1.1.1") }
        binding.chipPingGateway.setOnClickListener {
            val gateway = currentDetail?.wanIp?.substringBeforeLast(".")?.let { "$it.1" } ?: "192.168.1.1"
            binding.etPingHost.setText(gateway)
        }

        binding.btnRunPing.setOnClickListener {
            executePingDiagnostics()
        }

        if (deviceId.isNotBlank()) {
            loadDeviceDetail()
        } else {
            Toast.makeText(this, "ID Modem tidak valid", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun loadDeviceDetail() {
        binding.progressBarDetail.visibility = View.VISIBLE

        lifecycleScope.launch {
            val res = nbiService.getDeviceDetail(deviceId)

            res.onSuccess { detail ->
                binding.progressBarDetail.visibility = View.GONE
                currentDetail = detail
                displayDeviceDetail(detail)
            }.onFailure { err ->
                // Smart Fallback: Try dsBilling Network Diagnostics API by Serial Number / Device ID
                val fallbackSn = initialSn.ifBlank { deviceId }
                if (fallbackSn.isNotBlank()) {
                    val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                    val diagRes = api.getDeviceDiagnostics(fallbackSn)
                    binding.progressBarDetail.visibility = View.GONE

                    diagRes.onSuccess { diag ->
                        val fallbackDetail = convertDiagToDetail(diag)
                        currentDetail = fallbackDetail
                        displayDeviceDetail(fallbackDetail)
                    }.onFailure { diagErr ->
                        val msg = diagErr.message ?: err.localizedMessage ?: "Perangkat tidak ditemukan"
                        Toast.makeText(this@DeviceDetailActivity, "Gagal memuat detail modem: $msg", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    binding.progressBarDetail.visibility = View.GONE
                    Toast.makeText(this@DeviceDetailActivity, "Gagal memuat detail: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
            loadDeviceTasks()
        }
    }

    private fun convertDiagToDetail(diag: com.genieacs.client.data.model.DsBillingDeviceDiagnostics): com.genieacs.client.data.model.DeviceDetail {
        // SSOT: utamakan management_status (ONLINE/LOW_RX/LOS/OFFLINE) bila tersedia.
        val mgmt = diag.management_status ?: diag.status_label
        val isOnline = if (!mgmt.isNullOrBlank()) {
            mgmt.equals("ONLINE", true) || mgmt.equals("LOW_RX", true)
        } else {
            diag.is_online
                || diag.status.equals("online", true)
                || diag.status.equals("up", true)
                || (diag.rx_power_dbm != null && diag.rx_power_dbm != 0.0 && diag.rx_power_dbm > -35.0)
        }

        val clients = diag.connected_clients?.map { c ->
            com.genieacs.client.data.model.ConnectedClient(
                hostName = c.host_name ?: "Perangkat",
                ipAddress = c.ip_address ?: "-",
                macAddress = c.mac_address ?: "-",
                interfaceType = c.interface_type ?: "Wi-Fi"
            )
        } ?: emptyList()

        val snUpper = diag.serial_number.uppercase().trim()
        val mfg = diag.vendor?.takeIf { it.isNotBlank() && it != "ONT" && it != "Modem" && it != "Modem ONU" }
            ?: diag.manufacturer?.takeIf { it.isNotBlank() && it != "ONT" && it != "Modem" && it != "Modem ONU" }
            ?: initialManufacturer.takeIf { it.isNotBlank() && it != "ONT" && it != "Modem" && it != "Modem ONU" }
            ?: when {
                snUpper.startsWith("HWTC") || snUpper.startsWith("48575443") -> "Huawei"
                snUpper.startsWith("ZTEG") || snUpper.startsWith("5A544547") || snUpper.startsWith("ZICG") -> "ZTE"
                snUpper.startsWith("FHTT") || snUpper.startsWith("46485454") -> "FiberHome"
                snUpper.startsWith("VSOL") || snUpper.startsWith("56534F4C") -> "V-SOL"
                snUpper.startsWith("CDAT") -> "C-Data"
                else -> "ZTE"
            }

        return com.genieacs.client.data.model.DeviceDetail(
            id = diag.serial_number,
            serialNumber = diag.serial_number,
            productClass = diag.model ?: initialModel,
            manufacturer = mfg,
            lastInform = diag.last_seen_at ?: "Baru saja",
            isOnline = isOnline,
            statusLabel = mgmt,
            ssid24 = diag.wifi_ssid ?: "-",
            password24 = "••••••••",
            ssid5 = "-",
            password5 = "",
            has5G = false,
            rxPower = diag.rx_power_dbm,
            txPower = diag.tx_power_dbm,
            cpuUsage = diag.cpu_usage,
            ramUsage = diag.ram_usage,
            temperature = diag.temperature,
            pppoeUsername = diag.pppoe_username ?: initialPppoe,
            customerName = diag.customer_name ?: diag.customer?.name ?: initialCustomer,
            wanIp = diag.wan_ip ?: diag.pppoe_ip ?: "-",
            macAddress = diag.mac_address ?: "-",
            odpName = diag.odp?.name ?: diag.odp?.code,
            connectedClients = clients
        )
    }

    private fun updateThemeToggleIcon() {
        if (prefs.themeMode == AppPreferences.THEME_DARK) {
            binding.btnThemeToggle.setImageResource(R.drawable.ic_theme_light)
        } else {
            binding.btnThemeToggle.setImageResource(R.drawable.ic_theme_dark)
        }
    }

    private fun displayDeviceDetail(detail: DeviceDetail) {
        // Header (Matching Reference 1: PPPoE User as title, Manufacturer - Model as subtitle)
        val titleDisplay = detail.pppoeUsername.takeIf { it.isNotBlank() && it != "-" }
            ?: detail.customerName?.takeIf { it.isNotBlank() }
            ?: initialPppoe.takeIf { it.isNotBlank() && it != "-" }
            ?: initialCustomer.takeIf { it.isNotBlank() }
            ?: detail.serialNumber.takeIf { it.isNotBlank() && it != "Unknown" }
            ?: initialSn
        binding.tvDetailTitle.text = titleDisplay

        val modelText = if (detail.manufacturer != "Unknown" && detail.productClass.isNotBlank()) {
            "${detail.manufacturer} - ${detail.productClass}"
        } else {
            initialModel
        }
        binding.tvDetailSubtitle.text = modelText
        binding.tvDetailModel.text = modelText
        val tagText = detail.productClass.takeIf { it.isNotBlank() && it != "Modem" }
            ?: (if (initialModel.contains(" ")) initialModel.substringAfterLast(" ") else initialModel)
        binding.tvDetailModelTag.text = tagText
        
        // EPON / GPON Tag
        val techMode = if (detail.manufacturer.contains("ZTE", true) || detail.productClass.contains("F663", true)) "EPON" else "GPON"
        binding.tvDetailTechBadge.text = techMode

        val snText = detail.serialNumber.takeIf { it.isNotBlank() && it != "Unknown" } ?: initialSn
        binding.tvDetailSerial.text = snText

        val custText = detail.customerName?.takeIf { it.isNotBlank() }
            ?: initialCustomer.takeIf { it.isNotBlank() }
            ?: "Pelanggan Umum"
        binding.tvHeaderCustomerName.text = "Pelanggan: $custText"
        binding.tvDetailCustomerName.text = if (custText != "Pelanggan Umum") custText else "-"

        // Status Badge (SSOT: ONLINE / LOW_RX / LOS / OFFLINE)
        val canonicalStatus = detail.statusLabel?.uppercase()?.takeIf { it.isNotBlank() }
            ?: if (detail.isOnline) "ONLINE" else "OFFLINE"
        when (canonicalStatus) {
            "ONLINE" -> {
                binding.tvDetailStatusBadge.text = "● Online"
                binding.tvDetailStatusBadge.setBackgroundResource(R.drawable.bg_badge_online)
                binding.tvDetailStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_online))
            }
            "LOW_RX" -> {
                binding.tvDetailStatusBadge.text = "● Sinyal Lemah"
                binding.tvDetailStatusBadge.setBackgroundResource(R.drawable.bg_badge_warning)
                binding.tvDetailStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.badge_warning_text))
            }
            "LOS" -> {
                binding.tvDetailStatusBadge.text = "● LOS"
                binding.tvDetailStatusBadge.setBackgroundResource(R.drawable.bg_badge_offline)
                binding.tvDetailStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.badge_danger_text))
            }
            else -> {
                binding.tvDetailStatusBadge.text = "● Offline"
                binding.tvDetailStatusBadge.setBackgroundResource(R.drawable.bg_badge_offline)
                binding.tvDetailStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_offline))
            }
        }

        binding.tvDetailLastInform.text = detail.lastInform?.takeIf { it.isNotBlank() } ?: "-"

        // Multi-SSID Settings Setup
        setupWlanSelector(detail.wlanList)

        // Optical & Modem Condition Metrics (Real data from GenieACS TR-069)
        val cpuClean = detail.cpuUsage?.trim() ?: ""
        val cpuVal = when {
            cpuClean.isBlank() || cpuClean.contains("Tidak", true) || cpuClean == "-" -> "CPU: 0%"
            cpuClean.endsWith("%") -> "CPU: $cpuClean"
            else -> "CPU: $cpuClean%"
        }
        val ramClean = detail.ramUsage?.trim() ?: ""
        val ramVal = when {
            ramClean.isBlank() || ramClean.contains("Tidak", true) || ramClean == "-" -> "RAM: 0%"
            ramClean.endsWith("%") -> "RAM: $ramClean"
            else -> "RAM: $ramClean%"
        }
        binding.tvModemCpu.text = cpuVal
        binding.tvModemRam.text = ramVal

        val tempClean = detail.temperature?.trim() ?: ""
        if (tempClean.isBlank() || tempClean.contains("Tidak", true) || tempClean == "-") {
            binding.tvModemDividerTemp.visibility = View.GONE
            binding.tvModemTemp.visibility = View.GONE
        } else {
            binding.tvModemDividerTemp.visibility = View.VISIBLE
            binding.tvModemTemp.visibility = View.VISIBLE
            binding.tvModemTemp.text = if (tempClean.endsWith("°C", true) || tempClean.endsWith("C", true)) tempClean else "$tempClean °C"
        }

        if (detail.rxPower != null) {
            val rxVal = detail.rxPower
            binding.tvDetailRxPower.text = String.format(Locale.US, "RX: %.2f dBm", rxVal)
        } else if (hasRx) {
            binding.tvDetailRxPower.text = String.format(Locale.US, "RX: %.2f dBm", initialRx)
        } else {
            binding.tvDetailRxPower.text = "RX: -"
        }

        if (detail.txPower != null) {
            binding.tvDetailTxPower.text = String.format(Locale.US, "TX: %.2f dBm", detail.txPower)
        } else {
            binding.tvDetailTxPower.text = "TX: -"
        }

        // Network
        val pppText = detail.pppoeUsername.takeIf { it.isNotBlank() && it != "-" }
            ?: initialPppoe.takeIf { it.isNotBlank() && it != "-" }
            ?: "-"
        binding.tvDetailPppoe.text = pppText
        binding.tvDetailIp.text = detail.wanIp.takeIf { it.isNotBlank() && it != "-" } ?: "-"
        binding.tvDetailIpTr069.text = if (detail.wanIp.isNotBlank() && detail.wanIp != "-") detail.wanIp else "-"
        binding.tvDetailMac.text = detail.macAddress.takeIf { it.isNotBlank() && it != "-" } ?: "-"

        // Render Active WAN Connections into Expandable Panel
        displayWanConnections(detail.wanList, pppText, detail.wanIp)
        val activeSsid = detail.ssid24.ifBlank { "Wi-Fi" }
        binding.tvWifiBadge.text = "SSID 1: $activeSsid"
        binding.tvOdpBadge.text = if (!detail.odpName.isNullOrBlank()) detail.odpName else "⚠️ Belum"
        binding.tvClientBadge.text = "${detail.connectedClients.size} Host Aktif"

        // Location & ODP Panel Values
        if (currentLat == null) currentLat = detail.lat
        if (currentLng == null) currentLng = detail.lng
        if (selectedOdpName == null) selectedOdpName = detail.odpName

        val displayLat = currentLat ?: detail.lat
        val displayLng = currentLng ?: detail.lng
        val displayOdp = selectedOdpName ?: detail.odpName

        binding.tvDetailLat.text = if (displayLat != null) String.format(Locale.US, "%.6f", displayLat) else "-"
        binding.tvDetailLng.text = if (displayLng != null) String.format(Locale.US, "%.6f", displayLng) else "-"
        binding.tvDetailOdp.text = displayOdp ?: "-"

        if (displayLat != null && displayLng != null) {
            binding.tvDetailMapStatus.text = "✓ Terpetakan"
            binding.tvDetailMapStatus.setBackgroundResource(R.drawable.bg_badge_mapped)
            binding.tvDetailMapStatus.setTextColor(ContextCompat.getColor(this, R.color.status_info))
            binding.tvDetailCoords.text = String.format(Locale.US, "%.6f, %.6f", displayLat, displayLng)
            binding.btnViewOnMap.text = "🗺️ Lihat Titik di Peta"
        } else {
            binding.tvDetailMapStatus.text = "⚠️ Belum"
            binding.tvDetailMapStatus.setBackgroundResource(R.drawable.bg_badge_warning_pill)
            binding.tvDetailMapStatus.setTextColor(android.graphics.Color.parseColor("#D97706"))
            binding.tvDetailCoords.text = "Belum ada titik koordinat"
            binding.btnViewOnMap.text = "🗺️ Pasang Titik Lokasi di Peta"
        }

        // Tags from GenieACS _tags
        val userTags = detail.tags.filterNot {
            it.startsWith("LOC:", true) || it.startsWith("LOC_", true) || it.startsWith("LOC-", true)
        }.map { it.trim() }.filter { it.isNotEmpty() }

        binding.chipGroupDeviceTags.removeAllViews()
        if (userTags.isNotEmpty()) {
            binding.tvDetailTags.visibility = View.GONE
            binding.chipGroupDeviceTags.visibility = View.VISIBLE
            for (tag in userTags) {
                val chip = Chip(this).apply {
                    text = "🏷️ $tag"
                    isCloseIconVisible = true
                    setChipBackgroundColorResource(R.color.genie_bg)
                    setTextColor(ContextCompat.getColor(context, R.color.genie_blue))
                    setCloseIconTintResource(R.color.genie_text_muted)
                    setOnCloseIconClickListener {
                        confirmRemoveTag(tag)
                    }
                }
                binding.chipGroupDeviceTags.addView(chip)
            }
        } else {
            binding.tvDetailTags.visibility = View.VISIBLE
            binding.tvDetailTags.text = "Belum ada tag khusus"
            binding.chipGroupDeviceTags.visibility = View.GONE
        }

        // Admin Account (Web GUI)
        binding.tvAdminBadge.text = detail.adminUser.ifBlank { "admin" }
        binding.etDetailAdminUser.setText(detail.adminUser)
        binding.etDetailAdminPassword.setText(detail.adminPassword)

        // Connected Clients
        binding.layoutConnectedClients.removeAllViews()
        val clients = detail.connectedClients
        binding.tvConnectedBadge.text = "${clients.size} Host"
        binding.tvConnectedTitle.text = "Perangkat Klien Terhubung (${clients.size})"

        if (clients.isNotEmpty()) {
            binding.tvNoClients.visibility = View.GONE
            for (c in clients) {
                val itemBinding = ItemConnectedDeviceBinding.inflate(
                    LayoutInflater.from(this),
                    binding.layoutConnectedClients,
                    false
                )
                itemBinding.tvHostName.text = c.hostName
                itemBinding.tvHostMac.text = "MAC: ${c.macAddress}"
                itemBinding.tvHostIp.text = c.ipAddress

                // Display RSSI badge if available
                if (c.rssi != null) {
                    itemBinding.tvClientRssi.visibility = View.VISIBLE
                    itemBinding.tvClientRssi.text = "${c.rssi} dBm"
                    val (badgeBg, textColor) = when {
                        c.rssi >= -65 -> Pair(R.drawable.bg_badge_online, R.color.status_online)
                        c.rssi >= -78 -> Pair(R.drawable.bg_badge_tag, R.color.status_warning)
                        else -> Pair(R.drawable.bg_badge_offline, R.color.status_offline)
                    }
                    itemBinding.tvClientRssi.setBackgroundResource(badgeBg)
                    itemBinding.tvClientRssi.setTextColor(ContextCompat.getColor(this, textColor))
                } else {
                    itemBinding.tvClientRssi.visibility = View.GONE
                }

                // Display connection interface type
                if (!c.interfaceType.isNullOrBlank()) {
                    itemBinding.tvClientInterface.visibility = View.VISIBLE
                    itemBinding.tvClientInterface.text = c.interfaceType
                } else {
                    itemBinding.tvClientInterface.visibility = View.GONE
                }

                binding.layoutConnectedClients.addView(itemBinding.root)
            }
        } else {
            binding.tvNoClients.visibility = View.VISIBLE
        }

        // Ping Diagnostics Result Display
        val ping = detail.pingResult
        if (ping != null && (ping.state.isNotBlank() && !ping.state.equals("None", true) || ping.host != "-")) {
            binding.layoutPingResult.visibility = View.VISIBLE
            binding.tvPingHostStatus.text = "Target: ${ping.host}"
            binding.tvPingStateBadge.text = ping.state

            val total = ping.successCount + ping.failureCount
            val lossPercent = if (total > 0) (ping.failureCount * 100) / total else 0
            binding.tvPingPackets.text = "Paket: Sukses ${ping.successCount}, Gagal ${ping.failureCount} (Loss: $lossPercent%)"

            if (ping.avgResponseTime != null) {
                binding.tvPingLatency.text = "Latensi RTT: Rata-rata ${ping.avgResponseTime}ms (Min ${ping.minResponseTime ?: 0}ms / Max ${ping.maxResponseTime ?: 0}ms)"
                binding.tvPingLatency.visibility = View.VISIBLE
            } else {
                binding.tvPingLatency.visibility = View.GONE
            }

            val badgeColor = when {
                ping.state.contains("Complete", true) && ping.failureCount == 0 -> R.color.status_online
                ping.state.contains("Complete", true) -> R.color.status_warning
                ping.state.contains("Requested", true) -> R.color.genie_blue
                else -> R.color.status_offline
            }
            binding.tvPingStateBadge.setTextColor(ContextCompat.getColor(this, badgeColor))
        } else {
            binding.layoutPingResult.visibility = View.GONE
        }
    }

    private fun ensureWlanListHas4Ssids(wlanList: List<WlanInstance>): List<WlanInstance> {
        val mutable = wlanList.toMutableList()

        // 1. Ensure 2.4GHz slots 1..4 exist
        for (i in 1..4) {
            if (mutable.none { it.index == i }) {
                val ssidVal = if (i == 1) currentDetail?.ssid24?.takeIf { it.isNotBlank() && it != "Wi-Fi" && it != "-" } ?: "" else ""
                val passVal = if (i == 1) currentDetail?.password24?.takeIf { it.isNotBlank() } ?: "" else ""
                mutable.add(
                    WlanInstance(
                        index = i,
                        label = "SSID $i (2.4G)",
                        ssid = ssidVal,
                        password = passVal,
                        isEnabled = (i == 1 && ssidVal.isNotBlank()),
                        beaconType = "WPA_WPA2"
                    )
                )
            }
        }

        // 2. Dual band: If 5GHz is supported by hardware or present in list, ensure 5G slots (5..8) exist
        val has5GInList = mutable.any { it.index >= 5 || it.label.contains("5G", true) }
        val deviceHas5G = has5GInList || currentDetail?.has5G == true || !currentDetail?.ssid5.isNullOrBlank()

        if (deviceHas5G) {
            for (i in 5..8) {
                if (mutable.none { it.index == i }) {
                    val ssid5Val = if (i == 5) currentDetail?.ssid5?.takeIf { it.isNotBlank() && it != "-" } ?: "" else ""
                    val pass5Val = if (i == 5) currentDetail?.password5?.takeIf { it.isNotBlank() } ?: "" else ""
                    mutable.add(
                        WlanInstance(
                            index = i,
                            label = "SSID $i (5G)",
                            ssid = ssid5Val,
                            password = pass5Val,
                            isEnabled = (i == 5 && ssid5Val.isNotBlank()),
                            beaconType = "WPA_WPA2"
                        )
                    )
                }
            }
        }

        return mutable.distinctBy { it.index }.sortedBy { it.index }
    }

    private fun setupWlanSelector(rawWlanList: List<WlanInstance>) {
        val wlanList = ensureWlanListHas4Ssids(rawWlanList)
        binding.chipGroupWlan.removeAllViews()

        // If currently active index not in list, default to first
        if (wlanList.none { it.index == activeWlanIndex }) {
            activeWlanIndex = wlanList.first().index
        }

        for (w in wlanList) {
            val chip = Chip(this).apply {
                id = View.generateViewId()
                val statusDot = if (w.isEnabled) "🟢" else "⚪"
                text = "${w.label} $statusDot"
                isCheckable = true
                isChecked = (w.index == activeWlanIndex)

                setChipBackgroundColorResource(
                    if (w.index == activeWlanIndex) R.color.genie_blue else R.color.genie_card_bg
                )
                setTextColor(
                    if (w.index == activeWlanIndex) ContextCompat.getColor(context, R.color.white) else ContextCompat.getColor(context, R.color.genie_text_primary)
                )

                setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked && activeWlanIndex != w.index) {
                        activeWlanIndex = w.index
                        setupWlanSelector(wlanList) // Re-render chip active states
                    }
                }
            }
            binding.chipGroupWlan.addView(chip)
        }

        val currentWlan = wlanList.find { it.index == activeWlanIndex } ?: wlanList.first()
        loadWlanForm(currentWlan)
    }

    private fun updateSecurityFormVisibility(modeKey: String) {
        if (modeKey == "OPEN") {
            binding.layoutWlanPassword.visibility = View.GONE
            binding.tvOpenSystemNote.visibility = View.VISIBLE
        } else {
            binding.layoutWlanPassword.visibility = View.VISIBLE
            binding.tvOpenSystemNote.visibility = View.GONE
        }
    }

    private fun loadWlanForm(wlan: WlanInstance) {
        binding.tvWlanStatusTitle.text = "Status ${wlan.label}"
        binding.switchWlanEnable.isChecked = wlan.isEnabled
        binding.switchWlanHide.isChecked = wlan.isHidden

        val actualSsid = if (wlan.ssid.isNotBlank()) {
            wlan.ssid
        } else if (wlan.index == 1) {
            currentDetail?.ssid24?.takeIf { it.isNotBlank() && it != "Wi-Fi" } ?: ""
        } else {
            ""
        }
        binding.etSsid.setText(actualSsid)
        binding.etPassword.setText(wlan.password)

        val canonicalMode = SecurityMode.canonical(wlan.beaconType)
        val modePair = securityModeOptions.find { it.second == canonicalMode } ?: securityModeOptions[0]

        binding.actvSecurityMode.setText(modePair.first, false)
        updateSecurityFormVisibility(modePair.second)
    }

    private fun commitSsidOnly() {
        val newSsid = binding.etSsid.text.toString().trim()
        if (newSsid.isBlank()) {
            Toast.makeText(this, "Nama WiFi (SSID) tidak boleh kosong", Toast.LENGTH_SHORT).show()
            return
        }

        val currentEnabled = if (binding.switchWlanEnable.isChecked) true else null
        binding.progressBarDetail.visibility = View.VISIBLE
        binding.btnSaveSsid.isEnabled = false

        lifecycleScope.launch {
            val res = nbiService.setWlanSsid(deviceId, activeWlanIndex, newSsid, isEnabled = currentEnabled)
            binding.progressBarDetail.visibility = View.GONE
            binding.btnSaveSsid.isEnabled = true

            res.onSuccess { msg ->
                showFeedbackSnackbar(msg, R.color.genie_blue)
                currentDetail?.wlanList?.find { it.index == activeWlanIndex }?.ssid = newSsid
                loadDeviceTasks()
            }.onFailure { err ->
                showFeedbackSnackbar("Gagal: ${err.localizedMessage}", R.color.status_offline)
            }
        }
    }

    private fun commitPasswordOnly() {
        val selectedModeText = binding.actvSecurityMode.text.toString()
        val selectedMode = securityModeOptions.find { it.first == selectedModeText }?.second ?: "WPA_WPA2"
        val isHidden = binding.switchWlanHide.isChecked
        val newPass = binding.etPassword.text.toString()
        val currentSsid = binding.etSsid.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val currentEnabled = if (binding.switchWlanEnable.isChecked) true else null

        if (selectedMode != "OPEN" && newPass.length < 8) {
            Toast.makeText(this, "Password minimal 8 karakter untuk mode keamanan ini", Toast.LENGTH_SHORT).show()
            return
        }

        binding.progressBarDetail.visibility = View.VISIBLE
        binding.btnSavePassword.isEnabled = false

        lifecycleScope.launch {
            val res = nbiService.setWlanSecurity(
                deviceId = deviceId,
                wlanIndex = activeWlanIndex,
                securityMode = selectedMode,
                newPassword = newPass,
                isHidden = isHidden,
                ssid = currentSsid,
                isEnabled = currentEnabled
            )
            binding.progressBarDetail.visibility = View.GONE
            binding.btnSavePassword.isEnabled = true

            res.onSuccess { msg ->
                showFeedbackSnackbar(msg, R.color.status_online)
                currentDetail?.wlanList?.find { it.index == activeWlanIndex }?.let { w ->
                    w.password = if (selectedMode == "OPEN") "" else newPass
                    w.isHidden = isHidden
                    w.beaconType = selectedMode
                }
                loadDeviceTasks()
            }.onFailure { err ->
                showFeedbackSnackbar("Gagal: ${err.localizedMessage}", R.color.status_offline)
            }
        }
    }

    private fun toggleWlanStatus(isEnabled: Boolean) {
        val actionText = if (isEnabled) "mengaktifkan" else "menonaktifkan"
        val typedSsid = binding.etSsid.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val existingSlot = currentDetail?.wlanList?.find { it.index == activeWlanIndex }
        val resolvedSsid = if (isEnabled) {
            typedSsid ?: existingSlot?.ssid?.takeIf { it.isNotBlank() } ?: run {
                val baseSsid = currentDetail?.ssid24?.takeIf { it.isNotBlank() && it != "Wi-Fi" } ?: "WiFi"
                baseSsid.take(29) + "-$activeWlanIndex"
            }
        } else {
            null
        }

        AlertDialog.Builder(this)
            .setTitle("Konfirmasi Status WiFi")
            .setMessage("Apakah Anda yakin ingin $actionText pemancaran SSID $activeWlanIndex?")
            .setPositiveButton("Ya, Terapkan") { _, _ ->
                binding.progressBarDetail.visibility = View.VISIBLE

                lifecycleScope.launch {
                    val res = nbiService.setWlanEnable(
                        deviceId = deviceId,
                        wlanIndex = activeWlanIndex,
                        isEnabled = isEnabled,
                        ssid = resolvedSsid
                    )
                    binding.progressBarDetail.visibility = View.GONE

                    res.onSuccess { msg ->
                        showFeedbackSnackbar(msg, R.color.genie_blue)
                        currentDetail?.wlanList?.find { it.index == activeWlanIndex }?.let { slot ->
                            slot.isEnabled = isEnabled
                            if (isEnabled && !resolvedSsid.isNullOrBlank() && slot.ssid.isBlank()) {
                                slot.ssid = resolvedSsid
                                binding.etSsid.setText(resolvedSsid)
                            }
                        }
                        currentDetail?.wlanList?.let { setupWlanSelector(it) }
                        loadDeviceTasks()
                    }.onFailure { err ->
                        binding.switchWlanEnable.isChecked = !isEnabled // Revert switch
                        showFeedbackSnackbar("Gagal: ${err.localizedMessage}", R.color.status_offline)
                    }
                }
            }
            .setNegativeButton("Batal") { _, _ ->
                binding.switchWlanEnable.isChecked = !isEnabled // Revert switch
            }
            .setOnCancelListener {
                binding.switchWlanEnable.isChecked = !isEnabled // Revert switch
            }
            .show()
    }

    private fun commitAdminAccount() {
        val newUser = binding.etDetailAdminUser.text.toString().trim()
        val newPass = binding.etDetailAdminPassword.text.toString().trim()

        if (newUser.isBlank()) {
            Toast.makeText(this, "Username admin tidak boleh kosong", Toast.LENGTH_SHORT).show()
            return
        }
        if (newPass.isBlank()) {
            Toast.makeText(this, "Password admin tidak boleh kosong", Toast.LENGTH_SHORT).show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Simpan Akun Administrator")
            .setMessage("Perbarui akun login web GUI modem ini menjadi:\n\n• Username: $newUser\n• Password: $newPass\n\nKirim ke modem sekarang via TR-069?")
            .setPositiveButton("Ya, Simpan") { _, _ ->
                binding.progressBarDetail.visibility = View.VISIBLE
                binding.btnSaveAdminAccount.isEnabled = false

                lifecycleScope.launch {
                    val mfr = currentDetail?.manufacturer ?: ""
                    val res = nbiService.setAdminAccount(deviceId, newUser, newPass, mfr)
                    binding.progressBarDetail.visibility = View.GONE
                    binding.btnSaveAdminAccount.isEnabled = true

                    res.onSuccess { msg ->
                        showFeedbackSnackbar(msg, R.color.genie_blue)
                        currentDetail?.adminUser = newUser
                        currentDetail?.adminPassword = newPass
                        loadDeviceTasks()
                    }.onFailure { err ->
                        showFeedbackSnackbar("Gagal: ${err.localizedMessage}", R.color.status_offline)
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmReboot() {
        AlertDialog.Builder(this)
            .setTitle("Restart Modem")
            .setMessage("Apakah Anda yakin ingin me-restart modem ini?\nModem akan offline selama 1-2 menit hingga proses booting selesai.")
            .setPositiveButton("Restart Sekarang") { _, _ ->
                executeReboot()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun executeReboot() {
        binding.progressBarDetail.visibility = View.VISIBLE

        lifecycleScope.launch {
            val res = nbiService.rebootDevice(deviceId)
            binding.progressBarDetail.visibility = View.GONE

            res.onSuccess { msg ->
                showFeedbackSnackbar(msg, R.color.genie_dark)
                loadDeviceTasks()
            }.onFailure { err ->
                showFeedbackSnackbar("Gagal: ${err.localizedMessage}", R.color.status_offline)
            }
        }
    }

    private fun refreshParameters() {
        binding.progressBarDetail.visibility = View.VISIBLE

        lifecycleScope.launch {
            val res = nbiService.refreshDevice(deviceId)
            binding.progressBarDetail.visibility = View.GONE

            res.onSuccess { msg ->
                showFeedbackSnackbar(msg, R.color.genie_blue)
                loadDeviceTasks()
            }.onFailure { err ->
                showFeedbackSnackbar("Gagal: ${err.localizedMessage}", R.color.status_offline)
            }
        }
    }

    private fun showEditCustomerNameDialog() {
        val input = EditText(this).apply {
            hint = "Contoh: Budi Santoso"
            setText(currentDetail?.customerName ?: "")
            setPadding(48, 32, 48, 32)
        }

        val builder = AlertDialog.Builder(this)
            .setTitle("Nama Pelanggan")
            .setMessage("Simpan nama pelanggan pada tag GenieACS (NAMA_...):")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val newName = input.text.toString().trim()
                updateCustomerName(newName)
            }
            .setNegativeButton("Batal", null)

        if (prefs.isDsBillingConnected) {
            builder.setNeutralButton("📋 Dari SPK") { _, _ ->
                showPickCustomerFromSpkDialog { pickedName ->
                    updateCustomerName(pickedName)
                }
            }
        }
        builder.show()
    }

    private fun updateCustomerName(newName: String) {
        binding.progressBarDetail.visibility = View.VISIBLE
        lifecycleScope.launch {
            val tags = currentDetail?.tags ?: emptyList()
            // 1. Tulis tag GenieACS (visibilitas TR-069)
            nbiService.setCustomerName(deviceId, tags, newName)

            // 2. SSOT: simpan nama pada data dsBilling agar konsisten di daftar perangkat
            val identifier = currentDetail?.serialNumber?.takeIf { it.isNotBlank() }
                ?: initialSn.takeIf { it.isNotBlank() }
            val apiService = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val res = if (identifier != null) {
                apiService.updateOnuName(identifier, newName)
            } else {
                Result.failure(Exception("Serial Number ONU tidak diketahui"))
            }
            binding.progressBarDetail.visibility = View.GONE
            res.onSuccess {
                showFeedbackSnackbar("Nama pelanggan berhasil diperbarui: $newName", R.color.status_online, Snackbar.LENGTH_SHORT)
                loadDeviceDetail()
            }.onFailure { err ->
                Toast.makeText(this@DeviceDetailActivity, "Gagal: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showPickCustomerFromSpkDialog(onPicked: (String) -> Unit) {
        val apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)
        binding.progressBarDetail.visibility = View.VISIBLE
        lifecycleScope.launch {
            val res = apiService.getWorkOrders()
            binding.progressBarDetail.visibility = View.GONE
            res.onSuccess { list ->
                val customerNames = list.mapNotNull { it.customer?.name }.distinct().filter { it.isNotBlank() }
                if (customerNames.isEmpty()) {
                    Toast.makeText(this@DeviceDetailActivity, "Tidak ada data nama pelanggan di daftar SPK aktif", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                AlertDialog.Builder(this@DeviceDetailActivity)
                    .setTitle("Pilih Pelanggan dari SPK DSBilling")
                    .setItems(customerNames.toTypedArray()) { _, idx ->
                        onPicked(customerNames[idx])
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }.onFailure { err ->
                Toast.makeText(this@DeviceDetailActivity, "Gagal mengambil SPK: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun confirmDeleteThisDevice() {
        val targetId = deviceId.ifBlank {
            binding.tvDetailSerial.text.toString().trim().takeIf { it.isNotBlank() && it != "-" }
                ?: initialSn.ifBlank { "" }
        }
        AlertDialog.Builder(this)
            .setTitle("Hapus Perangkat dari GenieACS?")
            .setMessage("Apakah Anda yakin ingin menghapus perangkat $targetId dari GenieACS TR-069?")
            .setPositiveButton("Hapus") { _, _ ->
                binding.progressBarDetail.visibility = View.VISIBLE
                lifecycleScope.launch {
                    val apiService = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                    val res = apiService.deleteAcsDevice(targetId)
                    binding.progressBarDetail.visibility = View.GONE
                    res.onSuccess { msg ->
                        Toast.makeText(this@DeviceDetailActivity, "✅ $msg", Toast.LENGTH_SHORT).show()
                        finish()
                    }.onFailure { err ->
                        Toast.makeText(this@DeviceDetailActivity, "❌ Gagal: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showAddTagDialog() {
        val input = EditText(this).apply {
            hint = "Contoh: VIP, ODP-04, Nunggak"
            setPadding(48, 32, 48, 32)
        }

        AlertDialog.Builder(this)
            .setTitle("Tambah Tag GenieACS")
            .setMessage("Masukkan nama tag untuk perangkat ini (spasi otomatis diubah ke tanda hubung):")
            .setView(input)
            .setPositiveButton("Tambah") { _, _ ->
                val rawTag = input.text.toString().trim()
                    .replace(Regex("\\s+"), "-")
                    .replace(Regex("[^a-zA-Z0-9\\-_]"), "")
                if (rawTag.isBlank()) {
                    Toast.makeText(this, "Tag tidak valid", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                binding.progressBarDetail.visibility = View.VISIBLE
                lifecycleScope.launch {
                    val res = nbiService.addTag(deviceId, rawTag)
                    binding.progressBarDetail.visibility = View.GONE
                    res.onSuccess {
                        showFeedbackSnackbar("Tag '$rawTag' berhasil ditambahkan!", R.color.genie_blue, Snackbar.LENGTH_SHORT)
                        loadDeviceDetail()
                    }.onFailure { err ->
                        Toast.makeText(this@DeviceDetailActivity, "Gagal: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmRemoveTag(tag: String) {
        AlertDialog.Builder(this)
            .setTitle("Hapus Tag")
            .setMessage("Hapus tag '$tag' dari perangkat ini?")
            .setPositiveButton("Hapus") { _, _ ->
                binding.progressBarDetail.visibility = View.VISIBLE
                lifecycleScope.launch {
                    val res = nbiService.removeTag(deviceId, tag)
                    binding.progressBarDetail.visibility = View.GONE
                    res.onSuccess {
                        showFeedbackSnackbar("Tag '$tag' dihapus", R.color.genie_dark, Snackbar.LENGTH_SHORT)
                        loadDeviceDetail()
                    }.onFailure { err ->
                        Toast.makeText(this@DeviceDetailActivity, "Gagal: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun loadDeviceTasks() {
        lifecycleScope.launch {
            val res = nbiService.getDeviceTasks(deviceId)
            res.onSuccess { tasks ->
                currentTasks = tasks
                displayDeviceTasks(tasks)
            }
        }
    }

    private fun displayDeviceTasks(tasks: List<DeviceTask>) {
        binding.tvTaskQueueTitle.text = "Antrean Tugas TR-069 (${tasks.size})"
        binding.layoutTaskQueue.removeAllViews()

        if (tasks.isEmpty()) {
            binding.tvNoTasks.visibility = View.VISIBLE
            binding.btnClearAllTasks.visibility = View.GONE
            return
        }

        binding.tvNoTasks.visibility = View.GONE
        binding.btnClearAllTasks.visibility = View.VISIBLE

        val density = resources.displayMetrics.density
        val pad = (12 * density).toInt()
        val marginBtm = (8 * density).toInt()

        for (task in tasks) {
            val itemLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(if (task.hasFault) R.drawable.bg_badge_offline else R.drawable.bg_badge_tag)
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = marginBtm
                }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val titleTv = TextView(this).apply {
                text = "${task.detail} (${task.timestamp ?: "-"})"
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@DeviceDetailActivity, R.color.genie_text_primary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            topRow.addView(titleTv)

            if (task.hasFault) {
                val retryBtn = com.google.android.material.button.MaterialButton(
                    this,
                    null,
                    com.google.android.material.R.attr.borderlessButtonStyle
                ).apply {
                    text = "↻ Retry"
                    textSize = 11f
                    isAllCaps = false
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = 0
                    setPadding(16, 4, 16, 4)
                    setTextColor(ContextCompat.getColor(this@DeviceDetailActivity, R.color.genie_blue))
                    setOnClickListener {
                        retrySingleTask(task)
                    }
                }
                topRow.addView(retryBtn)
            }

            val deleteBtn = com.google.android.material.button.MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.borderlessButtonStyle
            ).apply {
                text = "✕ Hapus"
                textSize = 11f
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                setPadding(16, 4, 16, 4)
                setTextColor(ContextCompat.getColor(this@DeviceDetailActivity, R.color.status_offline))
                setOnClickListener {
                    deleteSingleTask(task)
                }
            }
            topRow.addView(deleteBtn)
            itemLayout.addView(topRow)

            val statusTv = TextView(this).apply {
                text = if (task.hasFault) {
                    "⚠️ Error ${task.faultCode ?: ""}: ${task.faultMessage ?: "Fault CWMP"}"
                } else {
                    "⏳ Menunggu respon inform dari modem..."
                }
                textSize = 11f
                setTextColor(
                    ContextCompat.getColor(
                        this@DeviceDetailActivity,
                        if (task.hasFault) R.color.status_offline else R.color.genie_text_muted
                    )
                )
            }
            itemLayout.addView(statusTv)

            binding.layoutTaskQueue.addView(itemLayout)
        }
    }

    private fun retrySingleTask(task: DeviceTask) {
        binding.progressBarDetail.visibility = View.VISIBLE
        lifecycleScope.launch {
            val res = nbiService.retryTask(task.id)
            binding.progressBarDetail.visibility = View.GONE
            res.onSuccess {
                Toast.makeText(this@DeviceDetailActivity, "Tugas dijadwalkan ulang", Toast.LENGTH_SHORT).show()
                loadDeviceTasks()
            }.onFailure { err ->
                Toast.makeText(this@DeviceDetailActivity, "Gagal retry: ${err.localizedMessage}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun deleteSingleTask(task: DeviceTask) {
        binding.progressBarDetail.visibility = View.VISIBLE
        lifecycleScope.launch {
            val res = nbiService.deleteTask(task.id)
            binding.progressBarDetail.visibility = View.GONE
            res.onSuccess {
                Toast.makeText(this@DeviceDetailActivity, "Tugas dihapus dari antrean", Toast.LENGTH_SHORT).show()
                loadDeviceTasks()
            }.onFailure { err ->
                Toast.makeText(this@DeviceDetailActivity, "Gagal menghapus tugas: ${err.localizedMessage}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun confirmClearAllTasks() {
        if (currentTasks.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Bersihkan Antrean Tugas")
            .setMessage("Hapus semua (${currentTasks.size}) tugas yang tertunda/macet pada modem ini?")
            .setPositiveButton("Ya, Bersihkan") { _, _ ->
                binding.progressBarDetail.visibility = View.VISIBLE
                lifecycleScope.launch {
                    for (t in currentTasks) {
                        nbiService.deleteTask(t.id)
                    }
                    binding.progressBarDetail.visibility = View.GONE
                    showFeedbackSnackbar("Antrean tugas berhasil dibersihkan!", R.color.status_online, Snackbar.LENGTH_SHORT)
                    loadDeviceTasks()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun executePingDiagnostics() {
        val target = binding.etPingHost.text.toString().trim()
        if (target.isBlank()) {
            Toast.makeText(this, "Masukkan alamat IP atau host tujuan", Toast.LENGTH_SHORT).show()
            return
        }

        binding.btnRunPing.isEnabled = false
        binding.btnRunPing.text = "⏳ Diagnosa Ping TR-069..."
        binding.progressBarDetail.visibility = View.VISIBLE
        binding.layoutPingResult.visibility = View.VISIBLE
        binding.tvPingHostStatus.text = "Target: $target"
        binding.tvPingStateBadge.visibility = View.VISIBLE
        binding.tvPingStateBadge.text = "Requested"
        binding.tvPingPackets.text = "Mengirim perintah ping dari ONT ke $target..."
        binding.tvPingLatency.visibility = View.GONE

        lifecycleScope.launch {
            val res = nbiService.runPingDiagnostics(deviceId, target)
            res.onSuccess { msg ->
                showFeedbackSnackbar("🚀 $msg", R.color.genie_blue)
                loadDeviceTasks()

                // Poll TR-069 Ping Diagnostics result from GenieACS
                repeat(4) {
                    delay(2000)
                    val detailRes = nbiService.getDeviceDetail(deviceId)
                    detailRes.onSuccess { newDetail ->
                        val pingRes = newDetail.pingResult
                        if (pingRes != null && pingRes.state.contains("Complete", ignoreCase = true)) {
                            currentDetail = newDetail
                            binding.progressBarDetail.visibility = View.GONE
                            displayDeviceDetail(newDetail)
                            binding.btnRunPing.isEnabled = true
                            binding.btnRunPing.text = "⚡ Mulai Diagnosa Ping"
                            return@launch
                        }
                    }
                }
                binding.progressBarDetail.visibility = View.GONE
                loadDeviceDetail()
            }.onFailure { err ->
                binding.progressBarDetail.visibility = View.GONE
                Toast.makeText(this@DeviceDetailActivity, "Gagal menjalankan ping: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
            }
            binding.btnRunPing.isEnabled = true
            binding.btnRunPing.text = "⚡ Mulai Diagnosa Ping"
        }
    }

    private fun displayWanConnections(wanList: List<WanItem>, defaultPppoe: String, defaultIp: String) {
        binding.layoutWanListContainer.removeAllViews()

        // Jika wanList kosong tetapi ada pppoe / ip, buat 1 default item
        val effectiveWanList = if (wanList.isNotEmpty()) {
            wanList
        } else if (defaultPppoe.isNotBlank() && defaultPppoe != "-") {
            listOf(
                WanItem(
                    instanceIndex = 1,
                    name = "WAN 1 (Default Internet)",
                    connectionType = "PPPoE_Routed",
                    username = defaultPppoe,
                    isEnabled = true,
                    ipAddress = if (defaultIp.isNotBlank() && defaultIp != "-") defaultIp else "0.0.0.0",
                    status = "Connected",
                    vlanId = null
                )
            )
        } else {
            emptyList()
        }

        val count = effectiveWanList.size
        binding.tvWanBadge.text = if (count > 0) "$count Connection / Slot" else "0 Connection"

        if (effectiveWanList.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "Belum ada koneksi WAN aktif yang terdeteksi pada modem ini."
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@DeviceDetailActivity, R.color.genie_text_secondary))
                setPadding(0, 8, 0, 16)
            }
            binding.layoutWanListContainer.addView(emptyTv)
            return
        }

        val density = resources.displayMetrics.density
        val pad = (12 * density).toInt()
        val mb = (8 * density).toInt()

        effectiveWanList.forEach { wan ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_stat_card_total)
                backgroundTintList = ColorStateList.valueOf(Color.parseColor("#F8FAFC"))
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = mb
                }
            }

            // Top row: [WAN 1: Name] [Status Pill]
            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val titleTv = TextView(this).apply {
                text = "WAN ${wan.instanceIndex}: ${wan.name.ifBlank { wan.connectionType }}"
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@DeviceDetailActivity, R.color.genie_text_primary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            topRow.addView(titleTv)

            val isOnline = wan.status.contains("Up", true) || wan.status.contains("Connect", true)
            val statusBadge = TextView(this).apply {
                text = if (isOnline) "🟢 Aktif" else "⚪ Nonaktif"
                textSize = 10f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (isOnline) Color.parseColor("#15803D") else Color.parseColor("#64748B"))
                setBackgroundResource(if (isOnline) R.drawable.bg_badge_online else R.drawable.bg_badge_offline)
                setPadding((6 * density).toInt(), (2 * density).toInt(), (6 * density).toInt(), (2 * density).toInt())
            }
            topRow.addView(statusBadge)
            card.addView(topRow)

            // Middle info: Tipe, Username & IP Address
            val infoTv = TextView(this).apply {
                val vlanStr = if (wan.vlanId != null && wan.vlanId > 0) " • VLAN ${wan.vlanId}" else ""
                val userStr = if (wan.username.isNotBlank()) "\nUser PPPoE: ${wan.username}" else ""
                val ipStr = if (wan.ipAddress.isNotBlank() && wan.ipAddress != "0.0.0.0") "\nIP WAN: ${wan.ipAddress}" else ""
                text = "Tipe: ${wan.connectionType}$vlanStr$userStr$ipStr"
                textSize = 11f
                setTextColor(ContextCompat.getColor(this@DeviceDetailActivity, R.color.genie_text_secondary))
                setPadding(0, (4 * density).toInt(), 0, 0)
                setLineSpacing(2f, 1f)
            }
            card.addView(infoTv)

            binding.layoutWanListContainer.addView(card)
        }
    }

    private fun openAddWanDialog() {
        val currentPpp = currentDetail?.pppoeUsername ?: ""
        val wanList = currentDetail?.wanList ?: emptyList()
        val wlans = currentDetail?.wlanList ?: emptyList()
        val brandModel = "${currentDetail?.manufacturer ?: ""} ${currentDetail?.productClass ?: ""}".trim()
        val bottomSheet = AddWanBottomSheet(
            deviceId = deviceId,
            deviceModel = if (brandModel.isNotBlank()) brandModel else "Modem",
            currentPppoeUser = currentPpp,
            existingWanList = wanList,
            wlanList = wlans,
            onWanConfigured = {
                loadDeviceDetail()
            }
        )
        bottomSheet.show(supportFragmentManager, AddWanBottomSheet.TAG)
    }

    private fun summonLiveDevice() {
        val targetId = deviceId.ifBlank {
            binding.tvDetailSerial.text.toString().trim().takeIf { it.isNotBlank() && it != "-" }
                ?: initialSn.ifBlank { "" }
        }
        if (targetId.isBlank()) {
            Toast.makeText(this, "ID perangkat tidak ditemukan untuk summon", Toast.LENGTH_SHORT).show()
            return
        }

        binding.btnDetailSummon.isEnabled = false
        binding.btnDetailSummon.text = "⏳ Menghubungi..."
        binding.progressBarDetail.visibility = View.VISIBLE

        lifecycleScope.launch {
            val res = nbiService.summonDevice(targetId)
            res.onSuccess { msg ->
                showFeedbackSnackbar("⚡ $msg", R.color.genie_blue, Snackbar.LENGTH_SHORT)
                // Tunggu 2.5 detik agar sesi TR-069 Inform selesai diproses
                delay(2500)
                loadDeviceDetail()
                showFeedbackSnackbar("Data live modem berhasil diperbarui!", R.color.status_online, Snackbar.LENGTH_SHORT)
            }.onFailure { err ->
                binding.progressBarDetail.visibility = View.GONE
                showFeedbackSnackbar(err.localizedMessage ?: "Gagal menghubungi perangkat", R.color.status_offline)
                delay(1000)
                loadDeviceDetail()
            }
            binding.btnDetailSummon.isEnabled = true
            binding.btnDetailSummon.text = "⚡ Summon Live"
        }
    }

    private fun copySerialNumberToClipboard() {
        val sn = binding.tvDetailSerial.text.toString().trim().takeIf { it.isNotBlank() && it != "-" }
            ?: initialSn.takeIf { it.isNotBlank() }
            ?: deviceId
        if (sn.isNotBlank()) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("Serial Number", sn)
            clipboard.setPrimaryClip(clip)
            Toast.makeText(this, "Serial Number berhasil disalin: $sn", Toast.LENGTH_SHORT).show()
        }
    }

    private fun checkAndRequestGps() {
        val fineGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        if (!fineGranted && !coarseGranted) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQUEST_CODE_LOCATION
            )
            return
        }

        acquireCurrentGps()
    }

    private fun acquireCurrentGps() {
        try {
            val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            gpsLocationManager = locationManager
            val isGpsEnabled = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
            val isNetworkEnabled = locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)

            if (!isGpsEnabled && !isNetworkEnabled) {
                Toast.makeText(this, "GPS / Lokasi tidak aktif di perangkat ini. Silakan aktifkan terlebih dahulu.", Toast.LENGTH_LONG).show()
                return
            }

            var bestLocation: Location? = null
            if (isGpsEnabled) {
                try {
                    val loc = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    if (loc != null) bestLocation = loc
                } catch (_: SecurityException) {}
            }
            if (bestLocation == null && isNetworkEnabled) {
                try {
                    val loc = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                    if (loc != null) bestLocation = loc
                } catch (_: SecurityException) {}
            }

            if (bestLocation != null) {
                applyGpsCoordinates(bestLocation.latitude, bestLocation.longitude)
                Toast.makeText(this, "✓ Koordinat GPS berhasil diperoleh: ${String.format(Locale.US, "%.6f, %.6f", bestLocation.latitude, bestLocation.longitude)}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Mengunci sinyal GPS aktif...", Toast.LENGTH_SHORT).show()
                gpsLocationListener?.let {
                    try { locationManager.removeUpdates(it) } catch (_: Throwable) {}
                }
                val listener = object : LocationListener {
                    override fun onLocationChanged(loc: Location) {
                        if (isFinishing || isDestroyed) {
                            try { locationManager.removeUpdates(this) } catch (_: Throwable) {}
                            return
                        }
                        applyGpsCoordinates(loc.latitude, loc.longitude)
                        Toast.makeText(this@DeviceDetailActivity, "✓ Koordinat GPS terkunci: ${String.format(Locale.US, "%.6f, %.6f", loc.latitude, loc.longitude)}", Toast.LENGTH_SHORT).show()
                        try {
                            locationManager.removeUpdates(this)
                        } catch (_: SecurityException) {}
                        if (gpsLocationListener === this) {
                            gpsLocationListener = null
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }
                gpsLocationListener = listener

                try {
                    val mainLooper = android.os.Looper.getMainLooper()
                    if (isGpsEnabled) {
                        locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, mainLooper)
                    }
                    if (isNetworkEnabled) {
                        locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1000L, 0f, listener, mainLooper)
                    }
                } catch (e: SecurityException) {
                    Toast.makeText(this, "Gagal mengakses sinyal GPS: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal mengambil GPS: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyGpsCoordinates(lat: Double, lng: Double) {
        currentLat = lat
        currentLng = lng
        binding.tvDetailLat.text = String.format(Locale.US, "%.6f", lat)
        binding.tvDetailLng.text = String.format(Locale.US, "%.6f", lng)
        binding.tvDetailCoords.text = String.format(Locale.US, "%.6f, %.6f", lat, lng)
        binding.tvDetailMapStatus.text = "✓ Terpetakan"
        binding.tvDetailMapStatus.setBackgroundResource(R.drawable.bg_badge_mapped)
        binding.tvDetailMapStatus.setTextColor(ContextCompat.getColor(this, R.color.status_info))
        binding.btnViewOnMap.text = "🗺️ Lihat Titik di Peta"
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_LOCATION) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                acquireCurrentGps()
            } else {
                Toast.makeText(this, "Izin lokasi diperlukan untuk mengambil koordinat GPS", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openLocationInMaps() {
        val lat = currentLat ?: currentDetail?.lat
        val lng = currentLng ?: currentDetail?.lng
        if (lat == null || lng == null) {
            // Jika koordinat belum terpetakan, alihkan ke NetworkMapActivity untuk eksplorasi peta jaringan & ODP
            Toast.makeText(this, "Membuka Peta Jaringan dsBilling...", Toast.LENGTH_SHORT).show()
            val mapIntent = Intent(this, NetworkMapActivity::class.java)
            startActivity(mapIntent)
            return
        }
        val label = initialCustomer.takeIf { it.isNotBlank() } ?: initialSn.ifBlank { deviceId }
        val uri = Uri.parse("geo:$lat,$lng?q=$lat,$lng(${Uri.encode(label)})")
        val mapIntent = Intent(Intent.ACTION_VIEW, uri)
        try {
            startActivity(mapIntent)
        } catch (e: Exception) {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=$lat,$lng"))
            try {
                startActivity(webIntent)
            } catch (ex: Exception) {
                Toast.makeText(this, "Aplikasi peta tidak ditemukan: ${ex.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun pickOdpDialog() {
        binding.progressBarDetail.visibility = View.VISIBLE
        lifecycleScope.launch {
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val res = api.getOdps(latitude = currentLat, longitude = currentLng)
            binding.progressBarDetail.visibility = View.GONE
            res.onSuccess { odps ->
                availableOdps = odps
                if (odps.isEmpty()) {
                    Toast.makeText(this@DeviceDetailActivity, "Tidak ada data ODP yang ditemukan.", Toast.LENGTH_SHORT).show()
                    return@onSuccess
                }

                val odpDisplayList = odps.map { odp ->
                    val distStr = if (odp.distance_meters != null) " (${odp.distance_meters}m)" else ""
                    val portStr = "[${odp.available_ports}/${odp.port_count} free]"
                    "${odp.code} - ${odp.name} $portStr$distStr"
                }.toTypedArray()

                var chosenIndex = -1
                AlertDialog.Builder(this@DeviceDetailActivity)
                    .setTitle("Pilih ODP Terdekat / Terhubung")
                    .setSingleChoiceItems(odpDisplayList, -1) { _, which ->
                        chosenIndex = which
                    }
                    .setPositiveButton("Pilih") { _, _ ->
                        if (chosenIndex >= 0 && chosenIndex < odps.size) {
                            val selected = odps[chosenIndex]
                            selectedOdpId = selected.id
                            selectedOdpName = "${selected.code} - ${selected.name}"
                            binding.tvDetailOdp.text = selectedOdpName
                            binding.tvOdpBadge.text = selected.name.ifBlank { selected.code }
                            Toast.makeText(this@DeviceDetailActivity, "ODP dipilih: $selectedOdpName. Klik Simpan ODP untuk menerapkan.", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }.onFailure { err ->
                Toast.makeText(this@DeviceDetailActivity, "Gagal memuat daftar ODP: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun saveMapLocationAndOdp() {
        val lat = currentLat ?: currentDetail?.lat
        val lng = currentLng ?: currentDetail?.lng

        if (lat == null && lng == null && selectedOdpId == null) {
            Toast.makeText(this, "Silakan klik 'Ambil GPS' atau pilih 'Hubungkan ODP' terlebih dahulu.", Toast.LENGTH_SHORT).show()
            return
        }

        binding.progressBarDetail.visibility = View.VISIBLE
        lifecycleScope.launch {
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val targetDevice = initialSn.ifBlank { deviceId }
            val res = api.updateDeviceLocation(
                deviceId = targetDevice,
                latitude = lat,
                longitude = lng,
                odpId = selectedOdpId,
                odpName = selectedOdpName
            )
            binding.progressBarDetail.visibility = View.GONE
            res.onSuccess {
                Toast.makeText(this@DeviceDetailActivity, "✓ Lokasi & ODP berhasil disimpan ke server dsBilling!", Toast.LENGTH_LONG).show()
                if (lat != null && lng != null) {
                    binding.tvDetailMapStatus.text = "✓ Terpetakan"
                    binding.tvDetailMapStatus.setBackgroundResource(R.drawable.bg_badge_mapped)
                    binding.tvDetailMapStatus.setTextColor(ContextCompat.getColor(this@DeviceDetailActivity, R.color.status_info))
                    binding.tvDetailCoords.text = String.format(Locale.US, "%.6f, %.6f", lat, lng)
                }
            }.onFailure { err ->
                Toast.makeText(this@DeviceDetailActivity, "Gagal menyimpan lokasi: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showFeedbackSnackbar(
        message: String,
        @androidx.annotation.ColorRes bgColorRes: Int,
        duration: Int = Snackbar.LENGTH_LONG
    ) {
        val snackbar = Snackbar.make(binding.root, message, duration)
            .setAnchorView(binding.bottomNavigation)
            .setBackgroundTint(ContextCompat.getColor(this, bgColorRes))
        snackbar.view.translationZ = 24f
        val textView = snackbar.view.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
        textView?.maxLines = 4
        snackbar.show()
    }

    override fun onDestroy() {
        gpsLocationListener?.let {
            try { gpsLocationManager?.removeUpdates(it) } catch (_: Throwable) {}
        }
        gpsLocationListener = null
        gpsLocationManager = null
        super.onDestroy()
    }

    companion object {
        const val REQUEST_CODE_LOCATION = 1002
        const val EXTRA_DEVICE_ID = "extra_device_id"
        const val EXTRA_DEVICE_MODEL = "extra_device_model"
        const val EXTRA_DEVICE_MANUFACTURER = "extra_device_manufacturer"
        const val EXTRA_DEVICE_SERIAL = "extra_device_serial"
        const val EXTRA_DEVICE_PPPOE = "extra_device_pppoe"
        const val EXTRA_DEVICE_CUSTOMER = "extra_device_customer"
        const val EXTRA_DEVICE_SSID = "extra_device_ssid"
        const val EXTRA_DEVICE_RX = "extra_device_rx"
        const val EXTRA_DEVICE_HAS_RX = "extra_device_has_rx"
        const val EXTRA_DEVICE_ONLINE = "extra_device_online"
        const val EXTRA_DEVICE_LAST_INFORM = "extra_device_last_inform"
        const val EXTRA_DEVICE_ODP = "extra_device_odp"
    }
}
