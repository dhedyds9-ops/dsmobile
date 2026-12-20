package com.genieacs.client.ui

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import com.genieacs.client.R
import com.genieacs.client.data.model.DeviceItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.network.GenieAcsNbiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityMainBinding
import com.genieacs.client.ui.adapter.CustomerAdapter
import com.genieacs.client.ui.adapter.DeviceAdapter
import com.genieacs.client.data.model.DsBillingCustomerItem
import androidx.activity.OnBackPressedCallback
import com.genieacs.client.ui.dialog.BulkAdminBottomSheet
import com.genieacs.client.ui.dialog.ControlCenterBottomSheet
import com.genieacs.client.ui.dialog.ProfileAndSettingsBottomSheet
import com.genieacs.client.ui.dialog.ServerConfigDialog
import com.genieacs.client.ui.dialog.VoiceAssistBottomSheet
import com.genieacs.client.ui.dialog.WorkOrdersBottomSheet
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: AppPreferences
    private lateinit var nbiService: GenieAcsNbiService
    private lateinit var adapter: DeviceAdapter
    private var customerAdapter: CustomerAdapter? = null
    private var allCustomers: List<DsBillingCustomerItem> = emptyList()
    private var isShiftActive: Boolean = false

    // Guard anti-double-tap saat memverifikasi SPK PSB (pengganti modal ProgressDialog).
    private var isCheckingInstallation: Boolean = false

    private var allDevices: List<DeviceItem> = emptyList()
    private var acsDevicesList: List<DeviceItem> = emptyList()
    private var oltOnuDevicesList: List<DeviceItem> = emptyList()
    private var activeDeviceSource: String = "ACS" // "ACS" (GenieACS) or "OLT" (ONU dari OLT)
    private var currentFilter: FilterType = FilterType.ALL
    private var searchQuery: String = ""
    private var selectedTagFilter: String? = null
    private var remoteDeviceSearchJob: kotlinx.coroutines.Job? = null
    // Cooldown reload daftar perangkat saat onResume agar tidak fetch ulang setiap kembali ke dashboard.
    private var lastDeviceLoadAt: Long = 0L
    // Guard agar dashboard tidak dimuat dua kali beruntun (onCreate lalu onResume pertama).
    private var isFirstResume: Boolean = true
    // Gson di-cache untuk serialisasi cache perangkat (hindari alokasi berulang).
    private val gson = com.google.gson.Gson()

    private companion object {
        // Jeda minimum antar reload daftar perangkat pada onResume (ms).
        const val DEVICE_RELOAD_COOLDOWN_MS = 60_000L
    }

    enum class FilterType {
        ALL, ONLINE, OFFLINE, BAD_RX
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            com.genieacs.client.notification.NotificationPoller.triggerImmediateCheck(this)
        }
    }

    private fun requestNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(
                    this,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        prefs = AppPreferences(this)

        if (!prefs.isLoggedIn) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            try {
                val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
                val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
                val density = resources.displayMetrics.density
                val topInset = if (statusBars.top > 0) statusBars.top else (24 * density).toInt()
                binding.appBarLayout.setPadding(0, topInset, 0, 0)
                binding.bottomNavigation.setPadding(0, 0, 0, navBars.bottom)
                binding.bottomNavigation.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    height = (64 * density).toInt() + navBars.bottom
                }
                binding.containerMain.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    bottomMargin = (64 * density).toInt() + navBars.bottom
                }
            } catch (_: Exception) {}
            insets
        }

        setupRecyclerView()
        setupToolbar()
        setupSearchAndFilter()
        setupDashboardView()
        setupCustomersView()
        setupBottomNavigation()
        applyRolePermissions()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.layoutCustomers.visibility == View.VISIBLE || binding.layoutDevices.visibility == View.VISIBLE) {
                    showDashboardView()
                    binding.bottomNavigation.selectedItemId = R.id.nav_home
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        // Instant rendering from local cache (0.005s startup)
        loadCachedDevices()

        binding.swipeRefresh.setOnRefreshListener {
            loadDevices()
        }

        binding.btnConnectNow.setOnClickListener {
            loadDevices()
        }

        updateServiceInstance()
        loadDevices()
        checkForUpdates(silent = true)

        requestNotificationPermission()
        com.genieacs.client.notification.NotificationPoller.start(this)
        syncFcmToken()
    }

    private fun setupToolbar() {
        val staffName = prefs.userName.ifBlank { prefs.userEmail }
        val role = prefs.userRole
        val host = try { Uri.parse(prefs.dsBillingUrl).host ?: prefs.dsBillingUrl } catch (_: Exception) { prefs.dsBillingUrl }
        binding.tvServerStatus.text = "$staffName • $role ($host)"

        setupHeaderBrandLogo()

        updateThemeToggleIcon()
        binding.btnThemeToggle.setOnClickListener {
            toggleTheme()
        }

        binding.btnServerConfig.setOnClickListener {
            showServerMenu()
        }

        binding.btnNotificationContainer.setOnClickListener {
            showNotificationsDialog()
        }
        binding.btnNotifications.setOnClickListener {
            showNotificationsDialog()
        }
    }

    private fun setupHeaderBrandLogo() {
        val brand = prefs.brandName?.ifBlank { null } ?: "dsBilling"
        binding.tvHeaderBrandName.text = brand

        val logoUrl = prefs.brandLogoUrl?.ifBlank { null }
        if (!logoUrl.isNullOrBlank()) {
            val resolvedUrl = if (logoUrl.startsWith("http://") || logoUrl.startsWith("https://")) {
                logoUrl
            } else {
                val base = prefs.dsBillingUrl.removeSuffix("/")
                val path = "/" + logoUrl.removePrefix("/")
                "$base$path"
            }

            com.genieacs.client.utils.ImageLoader.loadImage(
                context = this,
                url = resolvedUrl,
                target = binding.ivDsBillingBrandLogo,
                placeholder = R.drawable.logo_dsbilling_header,
                onSuccess = {
                    binding.layoutBrandText.visibility = View.GONE
                },
                onError = {
                    binding.ivDsBillingBrandLogo.setImageResource(R.drawable.logo_dsbilling_header)
                    binding.layoutBrandText.visibility = View.GONE
                }
            )
        } else {
            binding.ivDsBillingBrandLogo.setImageResource(R.drawable.logo_dsbilling_header)
            binding.layoutBrandText.visibility = View.GONE
        }
    }

    private fun showDashboardView() {
        binding.layoutDashboard.visibility = View.VISIBLE
        binding.layoutCustomers.visibility = View.GONE
        binding.layoutDevices.visibility = View.GONE
        binding.tvAppTitle.text = "dsBilling"
    }

    private fun showCustomersView() {
        binding.layoutDashboard.visibility = View.GONE
        binding.layoutCustomers.visibility = View.VISIBLE
        binding.layoutDevices.visibility = View.GONE
        binding.tvAppTitle.text = "Data Pelanggan"
        loadCustomers()
    }

    private fun showDevicesView() {
        binding.layoutDashboard.visibility = View.GONE
        binding.layoutCustomers.visibility = View.GONE
        binding.layoutDevices.visibility = View.VISIBLE
        binding.tvAppTitle.text = if (allDevices.isNotEmpty()) "Perangkat (${allDevices.size})" else "Perangkat"
        loadDevices()
    }

    private fun setupCustomersView() {
        binding.rvCustomersList.layoutManager = LinearLayoutManager(this)
        binding.rvCustomersList.setHasFixedSize(true)
        customerAdapter = CustomerAdapter { customer ->
            showCustomerDetail(customer)
        }
        customerAdapter?.submitList(allCustomers)
        binding.rvCustomersList.adapter = customerAdapter

        binding.swipeRefreshCustomers.setOnRefreshListener {
            loadCustomers()
        }

        binding.btnAddNewCustomerTop.setOnClickListener {
            showAddCustomerDialog()
        }

        binding.etCustomerSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterCustomers(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun filterCustomers(query: String) {
        val filtered = if (query.isBlank()) {
            allCustomers
        } else {
            val q = query.lowercase().trim()
            allCustomers.filter {
                (it.name?.lowercase()?.contains(q) == true) ||
                (it.code?.lowercase()?.contains(q) == true) ||
                (it.phone?.contains(q) == true) ||
                (it.service?.username?.lowercase()?.contains(q) == true)
            }
        }
        customerAdapter?.submitList(filtered)
        binding.layoutEmptyCustomers.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun loadCustomers() {
        binding.swipeRefreshCustomers.isRefreshing = true
        val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
        lifecycleScope.launch {
            val result = api.getCustomers()
            binding.swipeRefreshCustomers.isRefreshing = false
            result.onSuccess { list ->
                allCustomers = list
                filterCustomers(binding.etCustomerSearch.text?.toString().orEmpty())
                val activeCount = list.count { it.status.equals("active", true) || it.status.equals("aktif", true) }
                binding.includeHeader.tvCustomerCountMain.text = activeCount.toString()
                binding.includeHeader.tvCustomerGrowth.text = "↑ ${list.size} total terdaftar"
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, "Gagal memuat pelanggan: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showCustomerDetail(c: DsBillingCustomerItem) {
        val sInfo = if (c.service != null) {
            "• Username PPPoE: ${c.service.username ?: "-"}\n• Paket: ${c.service.profile_name ?: "-"}\n• Status Layanan: ${c.service.status?.uppercase() ?: "-"}\n• Serial Number ONT: ${c.service.onu_serial ?: "-"}"
        } else {
            "• Belum ada paket layanan aktif"
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(c.name)
            .setMessage("Kode: ${c.code ?: "-"}\nStatus: ${c.status.uppercase()}\nNo HP / WA: ${c.phone ?: "-"}\nAlamat: ${c.address ?: "-"}\n\nDetail Layanan Internet:\n$sInfo")
            .setPositiveButton("Tutup", null)

        if (!c.phone.isNullOrBlank()) {
            dialog.setNeutralButton("📞 Hubungi") { _, _ ->
                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${c.phone}"))
                startActivity(intent)
            }
        }
        dialog.show()
    }

    private fun setupDashboardView() {
        val staffName = prefs.userName.ifBlank { prefs.userEmail.ifBlank { "Pengguna" } }
        val role = prefs.userRole.uppercase()
        val branchId = prefs.branchId ?: 1

        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val greeting = when (hour) {
            in 4..10 -> "Selamat Pagi 👋"
            in 11..14 -> "Selamat Siang 👋"
            in 15..17 -> "Selamat Sore 👋"
            else -> "Selamat Malam 👋"
        }
        binding.includeHeader.tvGreetingTime.text = greeting
        binding.includeHeader.tvGreetingName.text = staffName

        // Jabatan: Reseller / Technician (data dari Web)
        val rawJob = prefs.jobTitle.ifBlank { null }
        val jabatanDisplay = when (role) {
            "RESELLER" -> rawJob ?: "Reseller"
            "TECHNICIAN" -> rawJob ?: "Technician"
            "ADMINISTRATOR", "SUPERADMIN" -> rawJob ?: "Administrator"
            "NOC" -> rawJob ?: "NOC Engineer"
            "WAREHOUSE", "ADMIN_GUDANG" -> rawJob ?: "Staff Gudang"
            else -> rawJob ?: role.lowercase().replaceFirstChar { it.titlecase() }
        }
        binding.includeHeader.tvRoleBadge.text = jabatanDisplay
        if (role == "RESELLER") {
            binding.includeHeader.ivRoleIcon.setImageResource(R.drawable.ic_user)
        } else {
            binding.includeHeader.ivRoleIcon.setImageResource(R.drawable.ic_work_order)
        }
        
        val wilayahDisplay = prefs.userWilayah?.ifBlank { null } ?: "Wilayah Operasional"
        binding.includeHeader.tvBranchName.text = "$wilayahDisplay  ›"

        when (role) {
            "RESELLER" -> setupResellerDashboard()
            "ADMINISTRATOR", "SUPERADMIN" -> setupAdminDashboard()
            else -> setupTechnicianDashboard()
        }

        binding.tvBtnSeeAllActivities.setOnClickListener {
            showOperationalReportsDialog()
        }

        binding.cardActivity1.setOnClickListener {
            startActivity(Intent(this, OperationalReportsActivity::class.java))
        }

        binding.cardActivity2.setOnClickListener {
            startActivity(Intent(this, OperationalReportsActivity::class.java))
        }

        binding.cardActivity3.setOnClickListener {
            startActivity(Intent(this, OperationalReportsActivity::class.java))
        }

        binding.cardPromoBanner.setOnClickListener {
            startActivity(Intent(this, CustomerActivity::class.java))
        }

        refreshDashboardData()
    }

    private fun setupResellerDashboard() {
        binding.cardPromoBanner.visibility = View.VISIBLE
        binding.includeHeader.layoutResellerHeroRow.visibility = View.VISIBLE
        binding.includeHeader.cardShiftStatus.visibility = View.GONE
        binding.includeQuickActions.layoutTechnicianHome.visibility = View.GONE
        binding.layoutQuickActionsRow4.visibility = View.GONE

        // Kartu Hero: Akun Reseller
        binding.includeHeader.ivHeroCardIcon.setImageResource(R.drawable.ic_trend_up)
        binding.includeHeader.tvCustomerSummaryLabel.text = "Pelanggan Aktif"
        binding.includeHeader.tvCustomerCountMain.text = "0"
        binding.includeHeader.tvCustomerGrowth.text = "0%"
        binding.includeHeader.tvCustomerGrowth.setBackgroundResource(R.drawable.bg_badge_online)
        binding.includeHeader.tvCustomerGrowth.setTextColor(android.graphics.Color.parseColor("#10B981"))

        binding.includeHeader.layoutResellerCustomerSummary.setOnClickListener {
            startActivity(Intent(this, CustomerActivity::class.java))
        }

        binding.includeHeader.layoutResellerIncomeSummary.setOnClickListener {
            startActivity(Intent(this, RevenueReportActivity::class.java))
        }

        // 4 KPI Utama Dashboard Reseller
        // KPI 1: Pelanggan Aktif
        binding.tvKpi1Label.text = "Pelanggan Aktif"
        binding.ivKpi1Icon.setImageResource(R.drawable.ic_nav_customers)
        binding.cardKpi1.setOnClickListener {
            startActivity(Intent(this, CustomerActivity::class.java))
        }

        // KPI 2: Omzet Layanan
        binding.tvKpi2Label.text = "Omzet Layanan"
        binding.ivKpi2Icon.setImageResource(R.drawable.ic_finance)
        binding.cardKpi2.setOnClickListener {
            startActivity(Intent(this, RevenueReportActivity::class.java))
        }

        // KPI 3: Komisi Reseller
        binding.tvKpi3Label.text = "Komisi Reseller"
        binding.ivKpi3Icon.setImageResource(R.drawable.ic_wallet_card)
        binding.cardKpi3.setOnClickListener {
            startActivity(Intent(this, RevenueReportActivity::class.java))
        }

        // KPI 4: Tagihan Belum Lunas
        binding.tvKpi4Label.text = "Tagihan Belum Lunas"
        binding.ivKpi4Icon.setImageResource(R.drawable.ic_billing)
        binding.tvKpi4Count.text = "0 Belum Lunas"
        binding.tvKpi4Growth.visibility = View.GONE
        binding.tvKpi4Sub.text = "Semua Lunas"
        binding.cardKpi4.setOnClickListener {
            val intent = Intent(this, InvoicesActivity::class.java).apply {
                putExtra("filter", "UNPAID")
            }
            startActivity(intent)
        }

        // =========================================================================
        // SUSUNAN MENU RESELLER (12 ITEMS: 3x4 GRID TEPAT, FULL PARITY WEB PORTAL)
        // =========================================================================

        // --- BARIS 1: PELANGGAN, KEUANGAN & SESI ---
        // 1. Pelanggan
        binding.btnQuickAction1.visibility = View.VISIBLE
        binding.ivQuickAction1.setImageResource(R.drawable.ic_nav_customers)
        binding.ivQuickAction1.setColorFilter(Color.parseColor("#0866F5"))
        binding.tvQuickAction1.text = "Pelanggan"
        binding.btnQuickAction1.setOnClickListener {
            startActivity(Intent(this, CustomerActivity::class.java))
        }

        // 2. Tagihan
        binding.btnQuickAction2.visibility = View.VISIBLE
        binding.ivQuickAction2.setImageResource(R.drawable.ic_billing)
        binding.ivQuickAction2.setColorFilter(Color.parseColor("#059669"))
        binding.tvQuickAction2.text = "Tagihan"
        binding.btnQuickAction2.setOnClickListener {
            startActivity(Intent(this, InvoicesActivity::class.java))
        }

        // 3. Voucher WiFi
        binding.btnQuickAction3.visibility = View.VISIBLE
        binding.ivQuickAction3.setImageResource(R.drawable.ic_credit_card)
        binding.ivQuickAction3.setColorFilter(Color.parseColor("#7C3AED"))
        binding.tvQuickAction3.text = "Voucher WiFi"
        binding.btnQuickAction3.setOnClickListener {
            startActivity(Intent(this, VoucherActivity::class.java))
        }

        // 4. User Online (Menggantikan Komisi yang sudah ada di KPI Card)
        binding.btnQuickAction4.visibility = View.VISIBLE
        binding.ivQuickAction4.setImageResource(R.drawable.ic_wifi)
        binding.ivQuickAction4.setColorFilter(Color.parseColor("#2563EB"))
        binding.tvQuickAction4.text = "User Online"
        binding.btnQuickAction4.setOnClickListener {
            startActivity(Intent(this, UserOnlineActivity::class.java))
        }

        // --- BARIS 2: OPERASIONAL, PERANGKAT & STOK ---
        // 5. Stok Tangan
        binding.btnQuickAction5.visibility = View.VISIBLE
        binding.ivQuickAction5.setImageResource(R.drawable.ic_nav_inventory)
        binding.ivQuickAction5.setColorFilter(Color.parseColor("#0D9488"))
        binding.tvQuickAction5.text = "Stok Tangan"
        binding.btnQuickAction5.setOnClickListener {
            startActivity(Intent(this, InventoryActivity::class.java))
        }

        // 6. Permintaan PSB
        binding.btnQuickAction6.visibility = View.VISIBLE
        binding.ivQuickAction6.setImageResource(R.drawable.ic_menu_instalasi)
        binding.ivQuickAction6.setColorFilter(Color.parseColor("#0866F5"))
        binding.tvQuickAction6.text = "Permintaan PSB"
        binding.btnQuickAction6.setOnClickListener {
            checkAndLaunchInstallation()
        }

        // 7. Tiket Gangguan
        binding.btnQuickAction7.visibility = View.VISIBLE
        binding.ivQuickAction7.setImageResource(R.drawable.ic_work_order)
        binding.ivQuickAction7.setColorFilter(Color.parseColor("#DC2626"))
        binding.tvQuickAction7.text = "Tiket Gangguan"
        binding.btnQuickAction7.setOnClickListener {
            startActivity(Intent(this, TicketsActivity::class.java))
        }

        // 8. Perangkat ONT
        binding.btnQuickAction8.visibility = View.VISIBLE
        binding.ivQuickAction8.setImageResource(R.drawable.ic_gauge)
        binding.ivQuickAction8.setColorFilter(Color.parseColor("#0284C7"))
        binding.tvQuickAction8.text = "Perangkat ONT"
        binding.btnQuickAction8.setOnClickListener {
            switchToDevicesTab()
        }

        // --- BARIS 3: TOOLS, UTILITIES & WEB PORTAL (PARITAS PENUH WEB PORTAL RESELLER) ---
        binding.layoutQuickActionsRow3.visibility = View.VISIBLE

        // 9. Peta Jaringan
        binding.btnQuickActionGenieAcs.visibility = View.VISIBLE
        binding.ivQuickActionGenieAcs.setImageResource(R.drawable.ic_map)
        binding.ivQuickActionGenieAcs.setColorFilter(Color.parseColor("#16A34A"))
        binding.tvQuickActionGenieAcs.text = "Peta Jaringan"
        binding.btnQuickActionGenieAcs.setOnClickListener {
            startActivity(Intent(this, NetworkMapActivity::class.java))
        }

        // 10. Sensus Area (Audit Fisik Lapangan, Cek Port ODP, Validasi GPS)
        binding.btnQuickActionUserOnline.visibility = View.VISIBLE
        binding.ivQuickActionUserOnline.setImageResource(R.drawable.ic_sensor_users)
        binding.ivQuickActionUserOnline.setColorFilter(Color.parseColor("#EA580C"))
        binding.tvQuickActionUserOnline.text = "Sensus Area"
        binding.btnQuickActionUserOnline.setOnClickListener {
            startActivity(Intent(this, CensusActivity::class.java))
        }

        // 11. SpeedTest
        binding.btnQuickActionSpeedtest.visibility = View.VISIBLE
        binding.ivQuickActionSpeedtest.setImageResource(R.drawable.ic_gauge)
        binding.ivQuickActionSpeedtest.setColorFilter(Color.parseColor("#D97706"))
        binding.tvQuickActionSpeedtest.text = "SpeedTest"
        binding.btnQuickActionSpeedtest.setOnClickListener {
            startActivity(Intent(this, SpeedtestActivity::class.java))
        }

        // 12. Web Portal (1-Klik SSO Auto-Login ke Portal Web Reseller)
        binding.btnQuickActionMap.visibility = View.VISIBLE
        binding.ivQuickActionMap.setImageResource(R.drawable.ic_open_in_browser)
        binding.ivQuickActionMap.setColorFilter(Color.parseColor("#6366F1"))
        binding.tvQuickActionMap.text = "Web Portal"
        binding.btnQuickActionMap.setOnClickListener {
            openWebPortal()
        }

        binding.layoutQuickActionsRow4.visibility = View.GONE
    }

    private fun setupTechnicianDashboard() {
        binding.cardPromoBanner.visibility = View.GONE
        binding.includeHeader.layoutResellerCustomerSummary.visibility = View.VISIBLE
        binding.layoutQuickActionsRow4.visibility = View.GONE

        // Kartu Hero: Akun Teknisi
        binding.includeHeader.ivHeroCardIcon.setImageResource(R.drawable.ic_work_order)
        binding.includeHeader.tvCustomerSummaryLabel.text = "Tugas Lapangan"
        binding.includeHeader.tvCustomerCountMain.text = "0 Tugas"
        binding.includeHeader.tvCustomerGrowth.text = "0 Selesai"
        binding.includeHeader.tvCustomerGrowth.setBackgroundResource(R.drawable.bg_badge_info)
        binding.includeHeader.tvCustomerGrowth.setTextColor(android.graphics.Color.parseColor("#38BDF8"))

        binding.includeHeader.layoutResellerCustomerSummary.setOnClickListener {
            requireActiveAttendance("Tugas Lapangan") {
                startActivity(Intent(this, WorkOrderActivity::class.java))
            }
        }

        // Kartu Shift Absensi: DITAMPILKAN (Buka BottomSheet Absensi)
        binding.includeHeader.cardShiftStatus.visibility = View.VISIBLE
        binding.includeHeader.cardShiftStatus.setOnClickListener { showAttendanceDialog() }
        binding.includeHeader.btnShiftAction.setOnClickListener { showAttendanceDialog() }

        // Clean Architecture: Hide redundant 6-grid to eliminate duplication
        binding.includeQuickActions.layoutTechnicianHome.visibility = View.GONE

        // Single Unified Summary: "Ringkasan Operasional Hari Ini"
        binding.tvOperationalSummaryTitle.text = "Ringkasan Operasional Hari Ini"

        // KPI 1: Tugas Instalasi (PSB)
        binding.tvKpi1Label.text = "Tugas Instalasi"
        binding.tvKpi1Count.text = "0"
        binding.ivKpi1Icon.setImageResource(R.drawable.ic_menu_instalasi)
        binding.tvKpi1Growth.visibility = View.VISIBLE
        binding.tvKpi1Growth.setTextColor(Color.parseColor("#0866F5"))
        binding.tvKpi1Sub.text = "Pemasangan Baru (PSB)"
        binding.cardKpi1.setOnClickListener {
            requireActiveAttendance("Tugas Instalasi") {
                val intent = Intent(this, WorkOrderActivity::class.java).apply {
                    putExtra("initial_tab", "PSB")
                }
                startActivity(intent)
            }
        }

        // KPI 2: Tiket Gangguan (Perbaikan)
        binding.tvKpi2Label.text = "Tiket Gangguan"
        binding.tvKpi2Count.text = "0"
        binding.ivKpi2Icon.setImageResource(R.drawable.ic_work_order)
        binding.ivKpi2Badge.visibility = View.VISIBLE
        binding.tvKpi2Sub.text = "Penanganan Gangguan"
        binding.cardKpi2.setOnClickListener {
            requireActiveAttendance("Tiket Gangguan") {
                val intent = Intent(this, WorkOrderActivity::class.java).apply {
                    putExtra("initial_tab", "GANGGUAN")
                }
                startActivity(intent)
            }
        }

        // KPI 3: Perangkat ONT
        binding.tvKpi3Label.text = "Perangkat ONT"
        binding.tvKpi3Growth.visibility = View.GONE
        binding.tvKpi3Sub.text = "ONT Terhubung ACS"
        binding.cardKpi3.setOnClickListener { showDevicesView() }

        // KPI 4: Stok Tangan (Material & Perangkat Teknisi)
        binding.tvKpi4Label.text = "Stok Tangan"
        binding.tvKpi4Count.text = "0 Item"
        binding.tvKpi4Growth.visibility = View.GONE
        binding.tvKpi4Sub.text = "Material di Tangan"
        binding.cardKpi4.setOnClickListener {
            requireActiveAttendance("Stok Tangan") {
                startActivity(Intent(this, InventoryActivity::class.java))
            }
        }

        // =========================================================================
        // SUSUNAN MENU WAJIB TECHNICIAN (12 ITEMS: 3x4 GRID TEPAT, ZERO DUPLIKAT)
        // =========================================================================

        // --- BARIS 1: OPERASIONAL LAPANGAN & PERANGKAT ---
        // 1. Instalasi (PSB)
        binding.btnQuickAction1.visibility = View.VISIBLE
        binding.ivQuickAction1.setImageResource(R.drawable.ic_menu_instalasi)
        binding.ivQuickAction1.setColorFilter(Color.parseColor("#0866F5"))
        binding.tvQuickAction1.text = "Instalasi (PSB)"
        binding.btnQuickAction1.setOnClickListener {
            checkAndLaunchInstallation()
        }

        // 2. Ganti ONT (Swap)
        binding.btnQuickAction2.visibility = View.VISIBLE
        binding.ivQuickAction2.setImageResource(R.drawable.ic_action_swap)
        binding.ivQuickAction2.setColorFilter(Color.parseColor("#0D9488"))
        binding.tvQuickAction2.text = "Ganti ONT"
        binding.btnQuickAction2.setOnClickListener {
            requireActiveAttendance("Ganti ONT") {
                startActivity(Intent(this, SwapOntActivity::class.java))
            }
        }

        // 3. Cabut ONT (Dismantle)
        binding.btnQuickAction3.visibility = View.VISIBLE
        binding.ivQuickAction3.setImageResource(R.drawable.ic_action_dismantle)
        binding.ivQuickAction3.setColorFilter(Color.parseColor("#EF4444"))
        binding.tvQuickAction3.text = "Cabut ONT"
        binding.btnQuickAction3.setOnClickListener {
            requireActiveAttendance("Cabut ONT") {
                startActivity(Intent(this, DismantleActivity::class.java))
            }
        }

        // 4. Diagnosa ONT (TR-069 & Sinyal Optik)
        binding.btnQuickAction4.visibility = View.VISIBLE
        binding.ivQuickAction4.setImageResource(R.drawable.ic_diagnosa_pulse)
        binding.ivQuickAction4.setColorFilter(Color.parseColor("#8B5CF6"))
        binding.tvQuickAction4.text = "Diagnosa ONT"
        binding.btnQuickAction4.setOnClickListener {
            requireActiveAttendance("Diagnosa ONT") {
                startActivity(Intent(this, DiagnosticActivity::class.java))
            }
        }

        // --- BARIS 2: PEKERJAAN HARIAN & MATERIAL ---
        // 5. Semua Tugas
        binding.btnQuickAction5.visibility = View.VISIBLE
        binding.ivQuickAction5.setImageResource(R.drawable.ic_work_order)
        binding.ivQuickAction5.setColorFilter(Color.parseColor("#2563EB"))
        binding.tvQuickAction5.text = "Semua Tugas"
        binding.btnQuickAction5.setOnClickListener {
            requireActiveAttendance("Semua Tugas") {
                startActivity(Intent(this, WorkOrderActivity::class.java))
            }
        }

        // 6. Tiket Gangguan
        binding.btnQuickAction6.visibility = View.VISIBLE
        binding.ivQuickAction6.setImageResource(R.drawable.ic_work_order)
        binding.ivQuickAction6.setColorFilter(Color.parseColor("#DC2626"))
        binding.tvQuickAction6.text = "Tiket Gangguan"
        binding.btnQuickAction6.setOnClickListener {
            requireActiveAttendance("Tiket Gangguan") {
                startActivity(Intent(this, TicketsActivity::class.java))
            }
        }

        // 7. Stok Tangan (Custody Teknisi)
        binding.btnQuickAction7.visibility = View.VISIBLE
        binding.ivQuickAction7.setImageResource(R.drawable.ic_nav_inventory)
        binding.ivQuickAction7.setColorFilter(Color.parseColor("#0284C7"))
        binding.tvQuickAction7.text = "Stok Tangan"
        binding.btnQuickAction7.setOnClickListener {
            requireActiveAttendance("Stok Tangan") {
                startActivity(Intent(this, InventoryActivity::class.java))
            }
        }

        // 8. Sensus Area
        binding.btnQuickAction8.visibility = View.VISIBLE
        binding.ivQuickAction8.setImageResource(R.drawable.ic_sensor_users)
        binding.ivQuickAction8.setColorFilter(Color.parseColor("#D97706"))
        binding.tvQuickAction8.text = "Sensus Area"
        binding.btnQuickAction8.setOnClickListener {
            requireActiveAttendance("Sensus Area") {
                startActivity(Intent(this, CensusActivity::class.java))
            }
        }

        // --- BARIS 3: TOOLS, UTILITIES & ADMIN ---
        binding.layoutQuickActionsRow3.visibility = View.VISIBLE

        // 9. Peta Jaringan (Jalur Fiber, ODC & ODP)
        binding.btnQuickActionGenieAcs.visibility = View.VISIBLE
        binding.ivQuickActionGenieAcs.setImageResource(R.drawable.ic_map)
        binding.ivQuickActionGenieAcs.setColorFilter(Color.parseColor("#16A34A"))
        binding.tvQuickActionGenieAcs.text = "Peta Jaringan"
        binding.btnQuickActionGenieAcs.setOnClickListener {
            requireActiveAttendance("Peta Jaringan") {
                startActivity(Intent(this, NetworkMapActivity::class.java))
            }
        }

        // 10. SpeedTest (WiFiMan Style)
        binding.btnQuickActionUserOnline.visibility = View.VISIBLE
        binding.ivQuickActionUserOnline.setImageResource(R.drawable.ic_gauge)
        binding.ivQuickActionUserOnline.setColorFilter(Color.parseColor("#D97706"))
        binding.tvQuickActionUserOnline.text = "SpeedTest"
        binding.btnQuickActionUserOnline.setOnClickListener {
            startActivity(Intent(this, SpeedtestActivity::class.java))
        }

        // 11. Slip Gaji (Payroll)
        binding.btnQuickActionSpeedtest.visibility = View.VISIBLE
        binding.ivQuickActionSpeedtest.setImageResource(R.drawable.ic_action_payroll)
        binding.ivQuickActionSpeedtest.setColorFilter(Color.parseColor("#059669"))
        binding.tvQuickActionSpeedtest.text = "Slip Gaji"
        binding.btnQuickActionSpeedtest.setOnClickListener {
            startActivity(Intent(this, PayrollActivity::class.java))
        }

        // 12. Web Portal (1-Klik SSO Auto-Login ke Web Portal)
        binding.btnQuickActionMap.visibility = View.VISIBLE
        binding.ivQuickActionMap.setImageResource(R.drawable.ic_open_in_browser)
        binding.ivQuickActionMap.setColorFilter(Color.parseColor("#6366F1"))
        binding.tvQuickActionMap.text = "Web Portal"
        binding.btnQuickActionMap.setOnClickListener {
            openWebPortal()
        }
    }

    private fun setupAdminDashboard() {
        binding.cardPromoBanner.visibility = View.GONE
        binding.includeHeader.layoutResellerCustomerSummary.visibility = View.VISIBLE
        binding.includeHeader.cardShiftStatus.visibility = View.GONE
        binding.includeQuickActions.layoutTechnicianHome.visibility = View.GONE
        binding.layoutQuickActionsRow4.visibility = View.GONE

        // Kartu Hero: Administrator / Superadmin -> Buka Operational Control Center (OCC Phase 4.4)
        binding.includeHeader.ivHeroCardIcon.setImageResource(R.drawable.ic_bar_chart)
        binding.includeHeader.tvCustomerSummaryLabel.text = "Control Center Lapangan"
        binding.includeHeader.tvCustomerCountMain.text = "Live Monitoring"
        binding.includeHeader.tvCustomerGrowth.text = "Buka OCC"
        binding.includeHeader.tvCustomerGrowth.setBackgroundResource(R.drawable.bg_badge_online)
        binding.includeHeader.tvCustomerGrowth.setTextColor(android.graphics.Color.parseColor("#10B981"))

        binding.includeHeader.layoutResellerCustomerSummary.setOnClickListener {
            ControlCenterBottomSheet().show(supportFragmentManager, "ControlCenterBottomSheet")
        }

        // Single Unified Summary Title
        binding.tvOperationalSummaryTitle.text = "Ringkasan Eksekutif Administrator"

        // KPI 1: Tugas Lapangan
        binding.tvKpi1Label.text = "Tugas Lapangan"
        binding.tvKpi1Count.text = "0"
        binding.tvKpi1Growth.visibility = View.VISIBLE
        binding.tvKpi1Growth.setTextColor(Color.parseColor("#0866F5"))
        binding.tvKpi1Sub.text = "SPK Berjalan"
        binding.cardKpi1.setOnClickListener {
            startActivity(Intent(this, WorkOrderActivity::class.java))
        }

        // KPI 2: Total Pelanggan
        binding.tvKpi2Label.text = "Pelanggan"
        binding.tvKpi2Count.text = "0"
        binding.ivKpi2Badge.visibility = View.VISIBLE
        binding.tvKpi2Sub.text = "Pelanggan Terdaftar"
        binding.cardKpi2.setOnClickListener {
            startActivity(Intent(this, CustomerActivity::class.java))
        }

        // KPI 3: Modem ONT
        binding.tvKpi3Label.text = "Perangkat ONT"
        binding.tvKpi3Count.text = "0 Online"
        binding.tvKpi3Growth.visibility = View.GONE
        binding.tvKpi3Sub.text = "ONT Terhubung ACS"
        binding.cardKpi3.setOnClickListener { showDevicesView() }

        // KPI 4: Laporan Omset / Keuangan
        binding.tvKpi4Label.text = "Keuangan"
        binding.tvKpi4Count.text = "Rp 0"
        binding.tvKpi4Growth.visibility = View.GONE
        binding.tvKpi4Sub.text = "Pendapatan Lunas"
        binding.cardKpi4.setOnClickListener {
            startActivity(Intent(this, RevenueReportActivity::class.java))
        }

        // =========================================================================
        // SUSUNAN MENU LENGKAP ADMINISTRATOR (12 ITEMS: 3x4 GRID)
        // =========================================================================

        // --- BARIS 1: MANAJEMEN PELANGGAN, KASIR, OMSET & VOUCHER ---
        // 1. Data Pelanggan
        binding.btnQuickAction1.visibility = View.VISIBLE
        binding.ivQuickAction1.setImageResource(R.drawable.ic_nav_customers)
        binding.ivQuickAction1.setColorFilter(Color.parseColor("#0866F5"))
        binding.tvQuickAction1.text = "Pelanggan"
        binding.btnQuickAction1.setOnClickListener {
            startActivity(Intent(this, CustomerActivity::class.java))
        }

        // 2. Tagihan & Kasir Invoice
        binding.btnQuickAction2.visibility = View.VISIBLE
        binding.ivQuickAction2.setImageResource(R.drawable.ic_billing)
        binding.ivQuickAction2.setColorFilter(Color.parseColor("#059669"))
        binding.tvQuickAction2.text = "Tagihan / Kasir"
        binding.btnQuickAction2.setOnClickListener {
            startActivity(Intent(this, InvoicesActivity::class.java))
        }

        // 3. Laporan Omset & Keuangan
        binding.btnQuickAction3.visibility = View.VISIBLE
        binding.ivQuickAction3.setImageResource(R.drawable.ic_finance)
        binding.ivQuickAction3.setColorFilter(Color.parseColor("#D97706"))
        binding.tvQuickAction3.text = "Laporan Omset"
        binding.btnQuickAction3.setOnClickListener {
            startActivity(Intent(this, RevenueReportActivity::class.java))
        }

        // 4. Voucher WiFi
        binding.btnQuickAction4.visibility = View.VISIBLE
        binding.ivQuickAction4.setImageResource(R.drawable.ic_credit_card)
        binding.ivQuickAction4.setColorFilter(Color.parseColor("#7C3AED"))
        binding.tvQuickAction4.text = "Voucher WiFi"
        binding.btnQuickAction4.setOnClickListener {
            startActivity(Intent(this, VoucherActivity::class.java))
        }

        // --- BARIS 2: OPERASIONAL SISTEM, TIKET, PETA & USER ONLINE ---
        // 5. Semua Tugas
        binding.btnQuickAction5.visibility = View.VISIBLE
        binding.ivQuickAction5.setImageResource(R.drawable.ic_work_order)
        binding.ivQuickAction5.setColorFilter(Color.parseColor("#2563EB"))
        binding.tvQuickAction5.text = "Semua Tugas"
        binding.btnQuickAction5.setOnClickListener {
            startActivity(Intent(this, WorkOrderActivity::class.java))
        }

        // 6. Tiket Gangguan
        binding.btnQuickAction6.visibility = View.VISIBLE
        binding.ivQuickAction6.setImageResource(R.drawable.ic_work_order)
        binding.ivQuickAction6.setColorFilter(Color.parseColor("#DC2626"))
        binding.tvQuickAction6.text = "Tiket Gangguan"
        binding.btnQuickAction6.setOnClickListener {
            startActivity(Intent(this, TicketsActivity::class.java))
        }

        // 7. Peta Jaringan GIS
        binding.btnQuickAction7.visibility = View.VISIBLE
        binding.ivQuickAction7.setImageResource(R.drawable.ic_map)
        binding.ivQuickAction7.setColorFilter(Color.parseColor("#16A34A"))
        binding.tvQuickAction7.text = "Peta Jaringan"
        binding.btnQuickAction7.setOnClickListener {
            startActivity(Intent(this, NetworkMapActivity::class.java))
        }

        // 8. User Online (PPPoE / Hotspot Active)
        binding.btnQuickAction8.visibility = View.VISIBLE
        binding.ivQuickAction8.setImageResource(R.drawable.ic_user)
        binding.ivQuickAction8.setColorFilter(Color.parseColor("#0284C7"))
        binding.tvQuickAction8.text = "User Online"
        binding.btnQuickAction8.setOnClickListener {
            startActivity(Intent(this, UserOnlineActivity::class.java))
        }

        // --- BARIS 3: MONITORING, STOK & UTILITIES ---
        // 9. Sensus Area
        binding.btnQuickActionGenieAcs.visibility = View.VISIBLE
        binding.ivQuickActionGenieAcs.setImageResource(R.drawable.ic_sensor_users)
        binding.ivQuickActionGenieAcs.setColorFilter(Color.parseColor("#EA580C"))
        binding.tvQuickActionGenieAcs.text = "Sensus Area"
        binding.btnQuickActionGenieAcs.setOnClickListener {
            startActivity(Intent(this, CensusActivity::class.java))
        }

        // 10. Stok Material Gudang
        binding.btnQuickActionUserOnline.visibility = View.VISIBLE
        binding.ivQuickActionUserOnline.setImageResource(R.drawable.ic_nav_inventory)
        binding.ivQuickActionUserOnline.setColorFilter(Color.parseColor("#0D9488"))
        binding.tvQuickActionUserOnline.text = "Stok Gudang"
        binding.btnQuickActionUserOnline.setOnClickListener {
            startActivity(Intent(this, InventoryActivity::class.java))
        }

        // 11. Laporan Staf
        binding.btnQuickActionSpeedtest.visibility = View.VISIBLE
        binding.ivQuickActionSpeedtest.setImageResource(R.drawable.ic_action_payroll)
        binding.ivQuickActionSpeedtest.setColorFilter(Color.parseColor("#059669"))
        binding.tvQuickActionSpeedtest.text = "Laporan Staf"
        binding.btnQuickActionSpeedtest.setOnClickListener {
            startActivity(Intent(this, OperationalReportsActivity::class.java))
        }

        // 12. Web Portal SSO
        binding.btnQuickActionMap.visibility = View.VISIBLE
        binding.ivQuickActionMap.setImageResource(R.drawable.ic_open_in_browser)
        binding.ivQuickActionMap.setColorFilter(Color.parseColor("#6366F1"))
        binding.tvQuickActionMap.text = "Web Portal"
        binding.btnQuickActionMap.setOnClickListener {
            openWebPortal()
        }
    }

    private fun requireActiveAttendance(actionName: String, onAllowed: () -> Unit) {
        val role = prefs.userRole.uppercase()
        if (role == "RESELLER" || role == "ADMINISTRATOR" || role == "SUPERADMIN") {
            onAllowed()
            return
        }

        if (isShiftActive) {
            onAllowed()
        } else {
            MaterialAlertDialogBuilder(this)
                .setTitle("Absen Masuk Diperlukan")
                .setMessage("Akses operasional '$actionName' memerlukan absensi masuk yang aktif. Silakan lakukan Absen Masuk terlebih dahulu untuk memulai pekerjaan operasional.")
                .setIcon(R.drawable.ic_pending_circle)
                .setPositiveButton("Absen Sekarang") { _, _ ->
                    showAttendanceDialog()
                }
                .setNegativeButton("Batal", null)
                .show()
        }
    }

    private fun formatCompactRupiah(amount: Double): String {
        if (amount <= 0.0) return "Rp 0"
        val indLocale = java.util.Locale("id", "ID")
        return when {
            amount >= 1_000_000_000 -> {
                val valInM = amount / 1_000_000_000.0
                if (valInM % 1.0 == 0.0) "Rp ${valInM.toInt()} Miliar" else String.format(indLocale, "Rp %.1f Miliar", valInM)
            }
            amount >= 1_000_000 -> {
                val valInJt = amount / 1_000_000.0
                if (valInJt % 1.0 == 0.0) "Rp ${valInJt.toInt()} Jt" else String.format(indLocale, "Rp %.1f Jt", valInJt)
            }
            amount >= 1_000 -> {
                val valInRb = amount / 1_000.0
                if (valInRb % 1.0 == 0.0) "Rp ${valInRb.toInt()} Rb" else String.format(indLocale, "Rp %.0f Rb", valInRb)
            }
            else -> "Rp " + java.text.NumberFormat.getIntegerInstance(indLocale).format(amount.toLong())
        }
    }

    private fun showBillingSummaryDialog() {
        startActivity(Intent(this, CustomerActivity::class.java))
    }

    private fun refreshDashboardData() {
        val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
        val role = prefs.userRole.uppercase()

        lifecycleScope.launch {
            // Jalankan semua request independen secara PARALEL agar total waktu = request terlama,
            // bukan penjumlahan latensi tiap endpoint (dashboard terasa jauh lebih cepat).
            val woDeferred = async { api.getWorkOrders() }
            val stockDeferred = async { api.getMyStock() }
            val profileDeferred = async { api.getProfile() }
            val customersDeferred = async { api.getCustomers() }
            val logsDeferred = async { api.getActivityLogs(limit = 3) }
            val revenueDeferred = if (role == "RESELLER") async { api.getRevenueSummary("this_month") } else null
            val invoicesDeferred = if (role == "RESELLER") async { api.getInvoices() } else null

            if (role == "RESELLER") {
                // Reseller: Kartu Shift Absensi DISEMBUNYIKAN
                isShiftActive = true
                binding.includeHeader.cardShiftStatus.visibility = View.GONE
            } else if (role == "ADMINISTRATOR" || role == "SUPERADMIN") {
                isShiftActive = true
                binding.includeHeader.cardShiftStatus.visibility = View.GONE
            } else {
                // Teknisi: Kartu Shift Absensi DITAMPILKAN
                binding.includeHeader.cardShiftStatus.visibility = View.VISIBLE
                val attResult = api.getTodayAttendance()
                attResult.onSuccess { data ->
                    isShiftActive = data.is_active_shift
                    val onlineBg = androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.status_online_bg)
                    val onlineBorder = androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.badge_success_border)
                    val onlineText = androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.badge_success_text)
                    val warningBg = androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.status_warning_bg)
                    val warningBorder = androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.badge_warning_border)
                    val warningText = androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.badge_warning_text)

                    if (data.is_active_shift) {
                        binding.includeHeader.cardShiftStatus.setCardBackgroundColor(onlineBg)
                        binding.includeHeader.cardShiftStatus.strokeColor = onlineBorder
                        binding.includeHeader.ivShiftStatusIcon.setImageResource(R.drawable.ic_check_circle)
                        binding.includeHeader.tvShiftStatusBadge.text = "Sudah Absen"
                        binding.includeHeader.tvShiftStatusBadge.setTextColor(onlineText)
                        val checkInTime = data.attendance?.checked_in_time ?: "-"
                        binding.includeHeader.tvShiftTime.text = "Hari ini, $checkInTime WIB"
                        binding.includeHeader.tvShiftTime.setTextColor(onlineText)
                        binding.includeHeader.btnShiftAction.text = "Lihat Detail"
                        binding.includeHeader.btnShiftAction.setTextColor(onlineText)
                        binding.includeHeader.btnShiftAction.backgroundTintList = android.content.res.ColorStateList.valueOf(onlineBorder)
                        binding.includeHeader.btnShiftAction.iconTint = android.content.res.ColorStateList.valueOf(onlineText)
                    } else if (data.has_checked_out) {
                        isShiftActive = false
                        binding.includeHeader.cardShiftStatus.setCardBackgroundColor(onlineBg)
                        binding.includeHeader.cardShiftStatus.strokeColor = onlineBorder
                        binding.includeHeader.ivShiftStatusIcon.setImageResource(R.drawable.ic_check_circle)
                        binding.includeHeader.tvShiftStatusBadge.text = "Shift Selesai"
                        binding.includeHeader.tvShiftStatusBadge.setTextColor(onlineText)
                        val checkInTime = data.attendance?.checked_in_time ?: "-"
                        val checkOutTime = data.attendance?.checked_out_time ?: "-"
                        binding.includeHeader.tvShiftTime.text = "$checkInTime - $checkOutTime WIB"
                        binding.includeHeader.tvShiftTime.setTextColor(onlineText)
                        binding.includeHeader.btnShiftAction.text = "Detail Shift"
                        binding.includeHeader.btnShiftAction.setTextColor(onlineText)
                        binding.includeHeader.btnShiftAction.backgroundTintList = android.content.res.ColorStateList.valueOf(onlineBorder)
                        binding.includeHeader.btnShiftAction.iconTint = android.content.res.ColorStateList.valueOf(onlineText)
                    } else {
                        isShiftActive = false
                        binding.includeHeader.cardShiftStatus.setCardBackgroundColor(warningBg)
                        binding.includeHeader.cardShiftStatus.strokeColor = warningBorder
                        binding.includeHeader.ivShiftStatusIcon.setImageResource(R.drawable.ic_pending_circle)
                        binding.includeHeader.tvShiftStatusBadge.text = "Belum Absen"
                        binding.includeHeader.tvShiftStatusBadge.setTextColor(warningText)
                        binding.includeHeader.tvShiftTime.text = "Belum check-in shift hari ini"
                        binding.includeHeader.tvShiftTime.setTextColor(warningText)
                        binding.includeHeader.btnShiftAction.text = "Absen Sekarang"
                        binding.includeHeader.btnShiftAction.setTextColor(warningText)
                        binding.includeHeader.btnShiftAction.backgroundTintList = android.content.res.ColorStateList.valueOf(warningBg)
                        binding.includeHeader.btnShiftAction.iconTint = android.content.res.ColorStateList.valueOf(warningText)
                    }
                }.onFailure {
                    isShiftActive = false
                }
            }

            // Work orders summary count
            val woResult = woDeferred.await()
            var activeWo = 0
            var completedWo = 0
            var totalWo = 0
            var activePsb = 0
            var activeTrouble = 0
            woResult.onSuccess { list ->
                activeWo = list.count { it.status == "in_progress" || it.status == "assigned" || it.status == "pending" || it.status == "scheduled" }
                completedWo = list.count { it.status == "completed" || it.status == "closed" || it.status == "resolved" }
                totalWo = list.size
                activePsb = list.count {
                    (it.status == "in_progress" || it.status == "assigned" || it.status == "pending" || it.status == "scheduled") &&
                    (it.type?.contains("install", true) == true || it.type?.contains("psb", true) == true || it.title?.contains("psb", true) == true || it.title?.contains("instal", true) == true)
                }
                activeTrouble = list.count {
                    (it.status == "in_progress" || it.status == "assigned" || it.status == "pending" || it.status == "scheduled") &&
                    (it.type?.contains("repair", true) == true || it.type?.contains("trouble", true) == true || it.type?.contains("maint", true) == true || it.type?.contains("ticket", true) == true)
                }
                if (role != "RESELLER") {
                    if (role == "ADMINISTRATOR" || role == "SUPERADMIN") {
                        // Admin: KPI 1 Semua Tugas Lapangan
                        binding.tvKpi1Label.text = "Tugas Lapangan"
                        binding.tvKpi1Count.text = "$activeWo"
                        binding.tvKpi1Growth.visibility = View.VISIBLE
                        binding.tvKpi1Growth.text = "$activeWo Berjalan"
                        binding.tvKpi1Growth.setTextColor(Color.parseColor("#0866F5"))
                        binding.tvKpi1Sub.text = "Semua SPK Aktif"

                        // Admin: KPI 2 Pelanggan
                        binding.tvKpi2Label.text = "Pelanggan"
                        binding.tvKpi2Sub.text = "Pelanggan Terdaftar"

                        binding.includeHeader.ivHeroCardIcon.setImageResource(R.drawable.ic_bar_chart)
                        binding.includeHeader.tvCustomerSummaryLabel.text = "Total Pelanggan ISP"
                        val custCount = allCustomers.size
                        binding.includeHeader.tvCustomerCountMain.text = if (custCount > 0) "$custCount Pelanggan" else "0 Pelanggan"
                        binding.includeHeader.tvCustomerGrowth.text = "$activeWo Tugas Aktif"
                        binding.includeHeader.tvCustomerGrowth.setBackgroundResource(R.drawable.bg_badge_online)
                        binding.includeHeader.tvCustomerGrowth.setTextColor(android.graphics.Color.parseColor("#10B981"))
                    } else {
                        // Technician: 2 Pilar Tugas Operasional (Tugas Instalasi vs Tiket Gangguan)
                        // KPI 1: Tugas Instalasi (PSB)
                        binding.tvKpi1Label.text = "Tugas Instalasi"
                        binding.tvKpi1Count.text = "$activePsb"
                        binding.tvKpi1Growth.visibility = View.VISIBLE
                        binding.tvKpi1Growth.text = if (activePsb > 0) "$activePsb PSB Baru" else "Tidak Ada PSB"
                        binding.tvKpi1Growth.setTextColor(Color.parseColor("#0866F5"))
                        binding.tvKpi1Sub.text = "Pemasangan Baru (PSB)"

                        // KPI 2: Tiket Gangguan
                        binding.tvKpi2Label.text = "Tiket Gangguan"
                        binding.tvKpi2Count.text = "$activeTrouble"
                        binding.ivKpi2Badge.visibility = View.VISIBLE
                        binding.tvKpi2Sub.text = if (activeTrouble > 0) "$activeTrouble Perbaikan" else "Nihil Gangguan ✓"

                        // Hero Header
                        binding.includeHeader.ivHeroCardIcon.setImageResource(R.drawable.ic_work_order)
                        binding.includeHeader.tvCustomerSummaryLabel.text = "Tugas Lapangan"
                        binding.includeHeader.tvCustomerCountMain.text = if (activeWo > 0) "$activeWo Tugas Berjalan" else "Semua Tugas Tuntas ✓"
                        binding.includeHeader.tvCustomerGrowth.text = "$completedWo Selesai"
                        binding.includeHeader.tvCustomerGrowth.setBackgroundResource(R.drawable.bg_badge_info)
                        binding.includeHeader.tvCustomerGrowth.setTextColor(android.graphics.Color.parseColor("#38BDF8"))
                    }

                    // Update Screen 1 Ringkasan Hari Ini
                    binding.includeQuickActions.tvSummaryTotalWo.text = "$totalWo"
                    binding.includeQuickActions.tvSummaryCompletedWo.text = "$completedWo"
                    binding.includeQuickActions.tvSummaryActiveWo.text = "$activeWo"

                    if (activeWo > 0) {
                        binding.includeQuickActions.tvBadgeWoCount.visibility = View.VISIBLE
                        binding.includeQuickActions.tvBadgeWoCount.text = "$activeWo"
                    } else {
                        binding.includeQuickActions.tvBadgeWoCount.visibility = View.GONE
                    }
                }
            }.onFailure {
                if (role != "RESELLER") {
                    if (role == "ADMINISTRATOR" || role == "SUPERADMIN") {
                        binding.tvKpi1Count.text = "--"
                        binding.tvKpi1Growth.text = "Data tidak tersedia"
                    } else {
                        binding.tvKpi1Count.text = "--"
                        binding.tvKpi1Growth.text = "Data tidak tersedia"
                        binding.tvKpi2Count.text = "--"
                        binding.tvKpi2Sub.text = "Data tidak tersedia"
                        binding.includeHeader.tvCustomerCountMain.text = "Data tidak tersedia"
                        binding.includeHeader.tvCustomerGrowth.text = "--"
                    }
                }
            }

            // Custody items summary count
            val custResult = stockDeferred.await()
            var stockCount = 0
            custResult.onSuccess { list ->
                stockCount = list.size
                if (role != "RESELLER") {
                    binding.tvKpi4Count.text = "$stockCount Item"
                    binding.tvKpi4Growth.visibility = View.GONE
                    binding.tvKpi4Sub.text = "Material di Tangan"
                }
            }.onFailure {
                if (role != "RESELLER") {
                    binding.tvKpi4Count.text = "--"
                    binding.tvKpi4Sub.text = "Data tidak tersedia"
                }
            }

            // Refresh User Wilayah, Branch, Profile & Web ISP Branding dynamically
            val profileRes = profileDeferred.await()
            profileRes.onSuccess { u ->
                if (!u.name.isNullOrBlank()) {
                    prefs.userName = u.name
                    binding.includeHeader.tvGreetingName.text = u.name
                }
                if (!u.wilayah.isNullOrBlank()) prefs.userWilayah = u.wilayah
                if (!u.branch_name.isNullOrBlank()) prefs.branchName = u.branch_name
                if (!u.brand_name.isNullOrBlank()) prefs.brandName = u.brand_name
                if (!u.logo_url.isNullOrBlank()) prefs.brandLogoUrl = u.logo_url
                if (!u.job_title.isNullOrBlank()) prefs.jobTitle = u.job_title
                if (!u.role.isNullOrBlank()) prefs.userRole = u.role

                val currentRole = (u.role ?: prefs.userRole).uppercase()
                val updatedJabatan = u.job_title?.ifBlank { null } ?: when (currentRole) {
                    "RESELLER" -> "Reseller"
                    "TECHNICIAN" -> "Technician"
                    else -> currentRole
                }
                binding.includeHeader.tvRoleBadge.text = updatedJabatan
                if (currentRole == "RESELLER") {
                    binding.includeHeader.ivRoleIcon.setImageResource(R.drawable.ic_user)
                } else {
                    binding.includeHeader.ivRoleIcon.setImageResource(R.drawable.ic_work_order)
                }

                val wilayahDisplay = prefs.userWilayah?.ifBlank { null } ?: "Wilayah Operasional"
                binding.includeHeader.tvBranchName.text = "$wilayahDisplay  ›"
                setupHeaderBrandLogo()
            }

            // Customers count
            val custsResult = customersDeferred.await()
            custsResult.onSuccess { list ->
                allCustomers = list
                val activeCustomers = list.count { it.status.equals("active", true) || it.status.equals("aktif", true) }
                val realIsolatedCount = list.count {
                    val s = it.status.lowercase()
                    s == "isolated" || s == "isolir" || s == "suspend" || s == "suspended"
                }

                if (role == "RESELLER") {
                    val countDisplay = if (activeCustomers > 0) activeCustomers.toString() else list.size.toString()
                    binding.includeHeader.ivHeroCardIcon.setImageResource(R.drawable.ic_trend_up)
                    binding.includeHeader.tvCustomerSummaryLabel.text = "Pelanggan Aktif"
                    binding.includeHeader.tvCustomerCountMain.text = countDisplay

                    // KPI 1: Pelanggan Aktif
                    binding.tvKpi1Label.text = "Pelanggan Aktif"
                    binding.ivKpi1Icon.setImageResource(R.drawable.ic_nav_customers)
                    binding.tvKpi1Count.text = "$activeCustomers Aktif"
                    binding.tvKpi1Growth.visibility = View.GONE
                    binding.tvKpi1Sub.text = "Isolir: $realIsolatedCount • Total: ${list.size}"
                }
            }

            // Reseller Revenue, KPI Cards & Live User Sessions (ZERO DUMMY)
            if (role == "RESELLER") {
                val revResult = revenueDeferred!!.await()
                revResult.onSuccess { rev ->
                    val formatId = java.text.NumberFormat.getIntegerInstance(java.util.Locale("id", "ID"))
                    val todayFormatted = "Rp " + formatId.format(rev.today_income.toLong())
                    val monthFormatted = "Rp " + formatId.format(rev.month_income.toLong())
                    binding.includeHeader.tvIncomeToday.text = todayFormatted
                    binding.includeHeader.tvIncomeMonth.text = "$monthFormatted bulan ini"

                    // Dynamic growth badge from backend
                    val growthVal = rev.growth_percentage
                    val growthStr = if (growthVal > 0) "↑ +${growthVal}%" else if (growthVal < 0) "↓ ${growthVal}%" else "0%"
                    binding.includeHeader.tvCustomerGrowth.text = growthStr

                    // KPI 2: Omzet Layanan (PPPoE + Hotspot + Voucher)
                    val omzetLayanan = when {
                        rev.gross_revenue > 0 -> rev.gross_revenue
                        rev.month_income > 0 -> rev.month_income
                        rev.pppoe_hotspot_total > 0 -> rev.pppoe_hotspot_total
                        (rev.pppoe_income + rev.hotspot_income) > 0 -> (rev.pppoe_income + rev.hotspot_income)
                        rev.paid_total > 0 -> rev.paid_total
                        else -> 0.0
                    }
                    val voucherIncomeVal = if (rev.voucher_revenue > 0) rev.voucher_revenue else rev.voucher_income

                    binding.tvKpi2Label.text = "Omzet Layanan"
                    binding.ivKpi2Icon.setImageResource(R.drawable.ic_finance)
                    binding.tvKpi2Count.text = formatCompactRupiah(omzetLayanan)
                    binding.tvKpi2Sub.text = if (voucherIncomeVal > 0) {
                        "Voucher: ${formatCompactRupiah(voucherIncomeVal)}"
                    } else {
                        "PPPoE & Hotspot"
                    }

                    // KPI 3: Komisi Reseller
                    val komisiReseller = when {
                        rev.net_margin > 0 -> rev.net_margin
                        rev.reseller_commission > 0 -> rev.reseller_commission
                        else -> 0.0
                    }
                    binding.tvKpi3Label.text = "Komisi Reseller"
                    binding.ivKpi3Icon.setImageResource(R.drawable.ic_wallet_card)
                    binding.tvKpi3Count.text = formatCompactRupiah(komisiReseller)
                    binding.tvKpi3Growth.visibility = View.GONE
                    binding.tvKpi3Sub.text = if (rev.margin_percentage > 0) {
                        "Margin ${rev.margin_percentage.toInt()}% • Bulan Ini"
                    } else {
                        "Komisi Bulan Ini"
                    }
                }

                // Sync Tagihan Belum Lunas KPI 4 with live non-guest invoices
                val invResult = invoicesDeferred!!.await()
                invResult.onSuccess { invList ->
                    val realUnpaidInvoices = invList.filter { !isGuestVoucherInvoice(it) && !it.isPaid }
                    val unpaidCount = realUnpaidInvoices.size
                    val unpaidTotal = realUnpaidInvoices.sumOf { it.amount }

                    binding.tvKpi4Label.text = "Tagihan Belum Lunas"
                    binding.ivKpi4Icon.setImageResource(R.drawable.ic_billing)
                    binding.tvKpi4Count.text = "$unpaidCount Belum Lunas"
                    binding.tvKpi4Growth.visibility = View.GONE
                    binding.tvKpi4Sub.text = if (unpaidTotal > 0) {
                        "${formatCompactRupiah(unpaidTotal)} Tertunda"
                    } else {
                        "Semua Lunas"
                    }
                }
            } else {
                if (role == "TECHNICIAN") {
                    val devCount = allDevices.count { it.isOnline }
                    binding.tvKpi3Count.text = "$devCount Online"
                    binding.tvKpi3Growth.visibility = View.GONE
                }
            }

            // Activity Logs (Real from database, ZERO DUMMY)
            val logsRes = logsDeferred.await()
            logsRes.onSuccess { logs ->
                if (logs.isNotEmpty()) {
                    val l1 = logs.getOrNull(0)
                    if (l1 != null) {
                        binding.cardActivity1.visibility = View.VISIBLE
                        binding.tvActivity1Title.text = l1.title
                        binding.tvActivity1Subtitle.text = l1.description
                        binding.tvActivity1Badge.text = l1.badge.uppercase()
                    }
                    val l2 = logs.getOrNull(1)
                    if (l2 != null) {
                        binding.dividerActivity1.visibility = View.VISIBLE
                        binding.cardActivity2.visibility = View.VISIBLE
                        binding.tvActivity2Title.text = l2.title
                        binding.tvActivity2Subtitle.text = l2.description
                        binding.tvActivity2Badge.text = if (l2.timestamp.length >= 5) l2.timestamp.takeLast(5) else l2.badge
                    } else {
                        binding.dividerActivity1.visibility = View.GONE
                        binding.cardActivity2.visibility = View.GONE
                    }
                    val l3 = logs.getOrNull(2)
                    if (l3 != null) {
                        binding.dividerActivity2.visibility = View.VISIBLE
                        binding.cardActivity3.visibility = View.VISIBLE
                        binding.tvActivity3Title.text = l3.title
                        binding.tvActivity3Subtitle.text = l3.description
                        binding.tvActivity3Badge.text = l3.badge.uppercase()
                    } else {
                        binding.dividerActivity2.visibility = View.GONE
                        binding.cardActivity3.visibility = View.GONE
                    }
                } else {
                    binding.cardActivity1.visibility = View.VISIBLE
                    binding.tvActivity1Title.text = "Belum Ada Aktivitas"
                    binding.tvActivity1Subtitle.text = "Tidak ada riwayat aktivitas terbaru saat ini."
                    binding.tvActivity1Badge.text = "-"
                    binding.dividerActivity1.visibility = View.GONE
                    binding.cardActivity2.visibility = View.GONE
                    binding.dividerActivity2.visibility = View.GONE
                    binding.cardActivity3.visibility = View.GONE
                }
            }
        }
    }

    private fun switchToDevicesTab() {
        binding.bottomNavigation.selectedItemId = R.id.nav_devices
        showDevicesView()
    }

    private fun setupBottomNavigation() {
        binding.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> {
                    showDashboardView()
                    refreshDashboardData()
                    true
                }
                R.id.nav_devices -> {
                    showDevicesView()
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

    private fun applyRolePermissions() {
        val role = prefs.userRole.uppercase()
        val canAccessAcs = prefs.hasPermission("acs.view") || role == "ADMINISTRATOR" || role == "NOC" || role == "TECHNICIAN" || role == "MANAGER"
        val canAccessWorkOrders = prefs.hasPermission("workforce.view") || role == "ADMINISTRATOR" || role == "MANAGER" || role == "TECHNICIAN"
        val canAccessBulk = prefs.hasPermission("acs.manage") || role == "ADMINISTRATOR" || role == "NOC"

        binding.includeQuickActions.layoutTechnicianHome.visibility = View.GONE

        // Dynamic Quick Actions based on Role & SSOT Web Mapping
        when (role) {
            "RESELLER" -> {
                binding.includeHeader.cardShiftStatus.visibility = View.GONE
                binding.btnActionAttendance.visibility = View.GONE
                binding.btnActionSwap.visibility = View.VISIBLE
                binding.btnActionSwap.setOnClickListener { startActivity(Intent(this, SwapOntActivity::class.java)) }
                binding.btnActionDismantle.visibility = View.VISIBLE
                binding.btnActionDismantle.setOnClickListener { startActivity(Intent(this, DismantleActivity::class.java)) }
                binding.btnActionPayroll.visibility = View.GONE
                binding.btnActionCustomers.visibility = View.VISIBLE
                binding.btnActionCustomers.setOnClickListener { startActivity(Intent(this, CustomerActivity::class.java)) }
                binding.btnActionProvision.visibility = View.VISIBLE
                binding.btnActionProvision.setOnClickListener { startActivity(Intent(this, ManageOnuActivity::class.java)) }
                binding.btnActionMap.visibility = View.VISIBLE
                binding.btnActionInventory.visibility = View.VISIBLE
                binding.btnActionInventory.setOnClickListener { startActivity(Intent(this, InventoryActivity::class.java)) }
                binding.btnActionReports.visibility = View.VISIBLE
                binding.btnActionReports.setOnClickListener { startActivity(Intent(this, OperationalReportsActivity::class.java)) }
            }
            "WAREHOUSE", "ADMIN_GUDANG" -> {
                binding.includeHeader.cardShiftStatus.visibility = View.VISIBLE
                binding.btnActionAttendance.visibility = View.VISIBLE
                binding.btnActionProvision.visibility = View.GONE
                binding.btnActionSwap.visibility = View.GONE
                binding.btnActionDismantle.visibility = View.VISIBLE // Used for Retur
                binding.btnActionCustomers.visibility = View.GONE
                binding.btnActionMap.visibility = View.GONE
                binding.btnActionPayroll.visibility = View.GONE
                binding.btnActionWorkOrders.visibility = View.VISIBLE
                binding.btnActionInventory.visibility = View.VISIBLE
            }
            "NOC" -> {
                binding.includeHeader.cardShiftStatus.visibility = View.VISIBLE
                binding.btnActionAttendance.visibility = View.VISIBLE
                binding.btnActionProvision.visibility = View.GONE
                binding.btnActionCustomers.visibility = View.GONE
                binding.btnActionInventory.visibility = View.GONE
                binding.btnActionPayroll.visibility = View.GONE
                binding.btnActionMap.visibility = View.VISIBLE
                binding.btnActionReports.visibility = View.VISIBLE
                binding.btnActionWorkOrders.visibility = View.VISIBLE
            }
            else -> {
                // TECHNICIAN, MANAGER, ADMINISTRATOR: full operational tools
                binding.includeHeader.cardShiftStatus.visibility = View.VISIBLE
                binding.btnActionAttendance.visibility = View.VISIBLE
                binding.btnActionWorkOrders.visibility = View.VISIBLE
                binding.btnActionProvision.visibility = View.VISIBLE
                binding.btnActionSwap.visibility = View.VISIBLE
                binding.btnActionDismantle.visibility = View.VISIBLE
                binding.btnActionCustomers.visibility = View.VISIBLE
                binding.btnActionMap.visibility = View.VISIBLE
                binding.btnActionInventory.visibility = View.VISIBLE
                binding.btnActionPayroll.visibility = View.VISIBLE
                binding.btnActionReports.visibility = View.VISIBLE
            }
        }

        // For non-technical roles without ACS access
        if (!canAccessAcs && role != "ADMINISTRATOR" && role != "NOC" && role != "TECHNICIAN" && role != "MANAGER" && role != "RESELLER") {
            binding.rvDevices.visibility = View.GONE
            binding.layoutEmpty.visibility = View.VISIBLE
            binding.tvEmptyMessage.text = "Portal Staf: $role. Anda masuk sebagai $role. Gunakan menu navigasi di atas untuk tugas dan operasional Anda."
            binding.btnConnectNow.visibility = View.GONE
        }
    }

    private fun toggleTheme() {
        val newTheme = if (prefs.themeMode == AppPreferences.THEME_DARK) {
            AppPreferences.THEME_LIGHT
        } else {
            AppPreferences.THEME_DARK
        }
        prefs.themeMode = newTheme
        com.genieacs.client.GenieAcsApp.applyTheme(newTheme)
        updateThemeToggleIcon()
        val themeName = if (newTheme == AppPreferences.THEME_DARK) "Mode Gelap (Dark Mode)" else "Mode Terang (Light Mode)"
        Toast.makeText(this, "Tema diubah ke $themeName", Toast.LENGTH_SHORT).show()
    }

    private fun updateThemeToggleIcon() {
        if (prefs.themeMode == AppPreferences.THEME_DARK) {
            binding.btnThemeToggle.setImageResource(R.drawable.ic_theme_light)
        } else {
            binding.btnThemeToggle.setImageResource(R.drawable.ic_theme_dark)
        }
    }

    private fun showServerMenu() {
        val sheet = ProfileAndSettingsBottomSheet()
        sheet.onThemeChangedListener = {
            updateThemeToggleIcon()
        }
        sheet.onLogoutListener = {
            executeLogout()
        }
        sheet.show(supportFragmentManager, ProfileAndSettingsBottomSheet.TAG)
    }

    private fun showInventoryDialog() {
        startActivity(Intent(this, InventoryActivity::class.java))
    }

    private fun showInventoryBottomSheet() {
        val bottomSheet = com.genieacs.client.ui.dialog.InventoryBottomSheet()
        bottomSheet.show(supportFragmentManager, com.genieacs.client.ui.dialog.InventoryBottomSheet.TAG)
    }

    private fun checkAndLaunchInstallation() {
        if (isCheckingInstallation) return
        val role = prefs.userRole.uppercase()
        val isReseller = role == "RESELLER" || prefs.isReseller
        val isAdminOrManager = role == "ADMINISTRATOR" || role == "SUPERADMIN" || role == "MANAGER"

        // 1. RESELLER: Pendaftaran & aktivasi PSB mandiri secara instan TANPA aturan SPK & absensi
        if (isReseller) {
            startActivity(Intent(this, ProvisionOntActivity::class.java))
            return
        }

        // 2. ADMINISTRATOR / MANAGER: Bebas instalasi mandiri kapan saja
        if (isAdminOrManager) {
            startActivity(Intent(this, ProvisionOntActivity::class.java))
            return
        }

        // 3. TEKNISI LAPANGAN: Wajib memiliki Absensi Masuk (Shift Aktif) & Wajib memiliki SPK aktif dari Dispatcher
        requireActiveAttendance("Pasang ONT") {
            isCheckingInstallation = true
            binding.progressBarHeader.visibility = View.VISIBLE
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

            lifecycleScope.launch {
                val result = api.getWorkOrders(status = "assigned,in_progress,pending")
                isCheckingInstallation = false
                if (isFinishing || isDestroyed) return@launch
                binding.progressBarHeader.visibility = View.GONE

                result.onSuccess { allOrders ->
                    // Filter hanya SPK bertipe PSB / Instalasi (Parity 100% dengan Wizard.php)
                    val psbOrders = allOrders.filter { wo ->
                        val t = wo.type?.lowercase().orEmpty()
                        val title = wo.title?.lowercase().orEmpty()
                        t.contains("psb") || t.contains("instal") || title.contains("psb") || title.contains("pasang baru") || title.contains("instalasi")
                    }

                    if (psbOrders.isEmpty()) {
                        // 🛡️ KEAMANAN: AKSES INSTALASI TEKNISI DITUTUP JIKA TIDAK ADA TUGAS RESMI
                        MaterialAlertDialogBuilder(this@MainActivity)
                            .setTitle("🛡️ Akses Instalasi Ditutup")
                            .setMessage("Tidak ditemukan Surat Perintah Kerja (SPK) atau Tiket Tugas Pemasangan Baru (PSB) aktif yang ditugaskan kepada Anda saat ini.\n\nSesuai kebijakan keamanan jaringan dsBilling, teknisi lapangan hanya dapat mengaktivasi ONT jika terdapat penugasan resmi dari Admin / Dispatcher.")
                            .setPositiveButton("Lihat Semua SPK") { _, _ ->
                                startActivity(Intent(this@MainActivity, WorkOrderActivity::class.java))
                            }
                            .setNegativeButton("Tutup", null)
                            .show()
                    } else if (psbOrders.size == 1) {
                        // Hanya ada 1 SPK PSB: langsung buka form pemasangan dengan SPK terkunci!
                        val wo = psbOrders[0]
                        val sanitized = com.genieacs.client.utils.CustomerFieldSanitizer.sanitize(wo)
                        val intent = Intent(this@MainActivity, ProvisionOntActivity::class.java).apply {
                            putExtra(ProvisionOntActivity.EXTRA_WORK_ORDER_ID, wo.id)
                            putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_ID, wo.customer_id ?: -1L)
                            putExtra(ProvisionOntActivity.EXTRA_WO_TITLE, wo.title ?: "SPK PSB #${wo.id}")
                            putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_NAME, sanitized.name)
                            putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_PHONE, sanitized.phone ?: "")
                            putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_ADDRESS, sanitized.address ?: "")
                            sanitized.latitude?.let { putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_LATITUDE, it) }
                            sanitized.longitude?.let { putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_LONGITUDE, it) }
                        }
                        startActivity(intent)
                    } else {
                        // Ada lebih dari 1 SPK PSB: Teknisi WAJIB memilih SPK sebelum memulai wizard
                        showSelectPsbWorkOrderDialog(psbOrders)
                    }
                }.onFailure { err ->
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle("Gagal Memuat SPK")
                        .setMessage("Gagal memverifikasi tiket tugas PSB: ${err.message}")
                        .setPositiveButton("Coba Lagi") { _, _ -> checkAndLaunchInstallation() }
                        .setNegativeButton("Batal", null)
                        .show()
                }
            }
        }
    }

    private fun showSelectPsbWorkOrderDialog(orders: List<com.genieacs.client.data.model.DsBillingWorkOrder>) {
        com.genieacs.client.ui.dialog.SelectPsbWorkOrderDialog.show(
            supportFragmentManager,
            orders
        ) { wo ->
            val sanitized = com.genieacs.client.utils.CustomerFieldSanitizer.sanitize(wo)
            val intent = Intent(this, ProvisionOntActivity::class.java).apply {
                putExtra(ProvisionOntActivity.EXTRA_WORK_ORDER_ID, wo.id)
                putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_ID, wo.customer_id ?: -1L)
                putExtra(ProvisionOntActivity.EXTRA_WO_TITLE, wo.title ?: "SPK PSB #${wo.id}")
                putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_NAME, sanitized.name)
                putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_PHONE, sanitized.phone ?: "")
                putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_ADDRESS, sanitized.address ?: "")
                sanitized.latitude?.let { putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_LATITUDE, it) }
                sanitized.longitude?.let { putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_LONGITUDE, it) }
            }
            startActivity(intent)
        }
    }

    private fun showOntProvisioningDialog() {
        checkAndLaunchInstallation()
    }

    private fun openNetworkMap() {
        val intent = Intent(this, NetworkMapActivity::class.java)
        startActivity(intent)
    }

    private fun openWebPortal() {
        val intent = Intent(this, WebPortalActivity::class.java)
        startActivity(intent)
    }

    private fun showResellerNetworkBottomSheet() {
        val bottomSheet = com.genieacs.client.ui.dialog.ResellerNetworkBottomSheet()
        bottomSheet.show(supportFragmentManager, com.genieacs.client.ui.dialog.ResellerNetworkBottomSheet.TAG)
    }

    private fun showNotificationsDialog() {
        val bottomSheet = com.genieacs.client.ui.dialog.NotificationsBottomSheet {
            updateNotificationBadge()
        }
        bottomSheet.show(supportFragmentManager, com.genieacs.client.ui.dialog.NotificationsBottomSheet.TAG)
    }

    private fun updateNotificationBadge() {
        if (!prefs.isLoggedIn) return
        lifecycleScope.launch {
            try {
                val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                api.getNotifications().onSuccess { (unreadCount, _) ->
                    if (unreadCount > 0) {
                        binding.tvNotificationBadge.visibility = View.VISIBLE
                        binding.tvNotificationBadge.text = if (unreadCount > 9) "9+" else unreadCount.toString()
                    } else {
                        binding.tvNotificationBadge.visibility = View.GONE
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun showOfflineSyncDialog() {
        val bottomSheet = com.genieacs.client.ui.dialog.OfflineSyncBottomSheet()
        bottomSheet.show(supportFragmentManager, com.genieacs.client.ui.dialog.OfflineSyncBottomSheet.TAG)
    }

    private fun showOperationalReportsDialog() {
        startActivity(Intent(this, OperationalReportsActivity::class.java))
    }

    private fun showAttendanceDialog() {
        val sheet = com.genieacs.client.ui.dialog.AttendanceBottomSheet()
        sheet.onAttendanceUpdated = {
            refreshDashboardData()
        }
        sheet.show(supportFragmentManager, com.genieacs.client.ui.dialog.AttendanceBottomSheet.TAG)
    }

    private fun showPayrollDialog() {
        val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
        lifecycleScope.launch {
            val res = api.getPayrollHistory()
            res.onSuccess { list ->
                if (list.isEmpty()) {
                    Toast.makeText(this@MainActivity, "Belum ada riwayat slip gaji tercatat.", Toast.LENGTH_SHORT).show()
                    return@onSuccess
                }
                val items = list.map { p ->
                    "${p.period_label}: ${p.net_salary_formatted} [${p.status.uppercase()}] (${p.present_days} hr kerja)"
                }.toTypedArray()

                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle("💵 Riwayat Slip Gaji (Payroll)")
                    .setItems(items) { _, which ->
                        val selected = list[which]
                        MaterialAlertDialogBuilder(this@MainActivity)
                            .setTitle("Slip Gaji: ${selected.period_label}")
                            .setMessage("Gaji Pokok: Rp ${String.format("%,.0f", selected.base_salary)}\nTunjangan: Rp ${String.format("%,.0f", selected.allowances)}\nPotongan: Rp ${String.format("%,.0f", selected.deductions)}\n\nTake Home Pay: ${selected.net_salary_formatted}\nStatus: ${selected.status.uppercase()}\nHari Kerja: ${selected.present_days} hari")
                            .setPositiveButton("Tutup", null)
                            .show()
                    }
                    .setNegativeButton("Tutup", null)
                    .show()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, "Gagal memuat slip gaji: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showCustomersDialog() {
        showCustomersView()
    }

    private fun showAddCustomerDialog() {
        val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
        lifecycleScope.launch {
            val profilesRes = api.getServiceProfiles()
            val profiles = profilesRes.getOrNull() ?: emptyList()
            if (profiles.isEmpty()) {
                Toast.makeText(this@MainActivity, "Tidak ada paket layanan tersedia.", Toast.LENGTH_SHORT).show()
                return@launch
            }

            val layout = android.widget.LinearLayout(this@MainActivity).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(50, 40, 50, 20)
            }
            val etName = android.widget.EditText(this@MainActivity).apply { hint = "Nama Pelanggan *" }
            val etPhone = android.widget.EditText(this@MainActivity).apply { hint = "Nomor WhatsApp/HP *" }
            val etAddress = android.widget.EditText(this@MainActivity).apply { hint = "Alamat Pemasangan" }
            val etUsername = android.widget.EditText(this@MainActivity).apply { hint = "Username PPPoE *" }
            val etPassword = android.widget.EditText(this@MainActivity).apply { hint = "Password PPPoE *" }

            val profileNames = profiles.map {
                val priceFormatted = if (it.isFreePackage) "Gratis" else "Rp ${String.format(java.util.Locale.US, "%,.0f", it.price)}"
                "${it.name} - $priceFormatted"
            }.toTypedArray()
            var selectedProfileIdx = 0
            val spProfile = android.widget.Spinner(this@MainActivity).apply {
                adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, profileNames)
                onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: android.widget.AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                        selectedProfileIdx = pos
                    }
                    override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
                }
            }

            layout.addView(etName)
            layout.addView(etPhone)
            layout.addView(etAddress)
            layout.addView(etUsername)
            layout.addView(etPassword)
            val tvProfile = android.widget.TextView(this@MainActivity).apply {
                text = "Pilih Paket Layanan:"
                setPadding(0, 20, 0, 10)
            }
            layout.addView(tvProfile)
            layout.addView(spProfile)

            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle("➕ Tambah Pelanggan Baru")
                .setView(layout)
                .setPositiveButton("Simpan & Aktifkan") { _, _ ->
                    val name = etName.text.toString().trim()
                    val phone = etPhone.text.toString().trim()
                    val address = etAddress.text.toString().trim()
                    val user = etUsername.text.toString().trim()
                    val pass = etPassword.text.toString().trim()

                    if (name.isBlank() || phone.isBlank() || user.isBlank() || pass.isBlank()) {
                        Toast.makeText(this@MainActivity, "Harap lengkapi semua kolom bertanda *", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }

                    val chosenProfile = profiles[selectedProfileIdx]
                    val req = com.genieacs.client.data.model.DsBillingCreateCustomerRequest(
                        name = name,
                        phone = phone,
                        address = address.ifBlank { null },
                        username = user,
                        password = pass,
                        service_profile_id = chosenProfile.id
                    )

                    lifecycleScope.launch {
                        val createRes = api.createCustomer(req)
                        createRes.onSuccess { msg ->
                            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                            loadCustomers()
                        }.onFailure { err ->
                            Toast.makeText(this@MainActivity, "Gagal simpan: ${err.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .setNegativeButton("Batal", null)
                .show()
        }
    }

    private fun syncFcmToken() {
        if (!prefs.isLoggedIn) return
        val token = prefs.fcmToken
        if (token.isNotBlank()) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                    api.registerDeviceToken(
                        deviceId = prefs.deviceId,
                        fcmToken = token,
                        deviceName = "Android ${android.os.Build.MODEL}",
                        appVersion = com.genieacs.client.BuildConfig.VERSION_NAME
                    )
                } catch (_: Exception) {}
            }
        }
    }

    private fun executeLogout() {
        lifecycleScope.launch {
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            try {
                api.unregisterDeviceToken(prefs.deviceId, prefs.fcmToken)
            } catch (_: Exception) {}
            api.logout()
            com.genieacs.client.notification.NotificationPoller.stop()
            prefs.clearSession()
            val intent = Intent(this@MainActivity, LoginActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            startActivity(intent)
            finish()
        }
    }

    private fun confirmLogout() {
        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val sheetBinding = com.genieacs.client.databinding.BottomSheetGenericConfirmationBinding.inflate(layoutInflater)
        bottomSheet.setContentView(sheetBinding.root)

        sheetBinding.tvConfirmationTitle.text = "Keluar Akun"
        sheetBinding.tvConfirmationMessage.text = "Apakah Anda yakin ingin keluar dari dsBilling Staff? Sesi login Anda akan diakhiri."
        sheetBinding.btnConfirmAction.text = "YA, KELUAR"
        sheetBinding.btnConfirmAction.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#E02424"))
        sheetBinding.ivConfirmationIcon.setImageResource(R.drawable.ic_logout)

        sheetBinding.btnDismissConfirm.setOnClickListener { bottomSheet.dismiss() }
        sheetBinding.btnConfirmAction.setOnClickListener {
            bottomSheet.dismiss()
            executeLogout()
        }

        bottomSheet.show()
    }

    private fun showWorkOrdersDialog() {
        startActivity(Intent(this, WorkOrderActivity::class.java))
    }

    private fun showWorkOrdersBottomSheet() {
        val bottomSheet = WorkOrdersBottomSheet { selectedOrder ->
            val query = selectedOrder.customer?.name
                ?: selectedOrder.customer?.phone
                ?: selectedOrder.title
                ?: ""
            if (query.isNotBlank()) {
                binding.etSearch.setText(query)
                Toast.makeText(this, "Mencari modem untuk: $query", Toast.LENGTH_SHORT).show()
            }
        }
        bottomSheet.show(supportFragmentManager, WorkOrdersBottomSheet.TAG)
    }

    private fun showLanguageDialog() {
        val langs = arrayOf(
            getString(R.string.lang_system),
            getString(R.string.lang_en),
            getString(R.string.lang_id)
        )
        val currentIndex = when (prefs.language) {
            AppPreferences.LANG_EN -> 1
            AppPreferences.LANG_ID -> 2
            else -> 0
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.app_language_label))
            .setSingleChoiceItems(langs, currentIndex) { dialog, which ->
                val selectedLang = when (which) {
                    1 -> AppPreferences.LANG_EN
                    2 -> AppPreferences.LANG_ID
                    else -> AppPreferences.LANG_SYSTEM
                }
                prefs.language = selectedLang
                com.genieacs.client.GenieAcsApp.applyLanguage(selectedLang)
                dialog.dismiss()
            }
            .show()
    }

    private fun showBulkAdminDialog() {
        if (allDevices.isEmpty()) {
            Toast.makeText(this, "Memuat daftar modem, silakan tunggu...", Toast.LENGTH_SHORT).show()
            return
        }
        val sheet = BulkAdminBottomSheet(allDevices) {
            loadDevices()
        }
        sheet.show(supportFragmentManager, BulkAdminBottomSheet.TAG)
    }

    private fun setupRecyclerView() {
        adapter = DeviceAdapter(
            onItemClick = { device ->
                val modelName = if (device.manufacturer != "Unknown") "${device.manufacturer} ${device.productClass}" else device.productClass
                val intent = Intent(this, DeviceDetailActivity::class.java).apply {
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_ID, device.id)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_MODEL, modelName)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_MANUFACTURER, device.manufacturer)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_SERIAL, device.serialNumber)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_PPPOE, device.pppoeUsername)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_CUSTOMER, device.customerName)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_SSID, device.ssid)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_RX, device.rxPower ?: 0.0)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_HAS_RX, device.rxPower != null)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_ONLINE, device.isOnline)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_LAST_INFORM, device.lastInform)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_ODP, device.odpName)
                }
                startActivity(intent)
            },
            onSummonClick = { device, button ->
                button.isEnabled = false
                button.text = "⏳..."
                lifecycleScope.launch {
                    val res = nbiService.summonDevice(device.id)
                    res.onSuccess {
                        Toast.makeText(this@MainActivity, "⚡ Mengirim Summon ke ${device.serialNumber}...", Toast.LENGTH_SHORT).show()
                        delay(2000)
                        loadDevices(silent = true)
                        Toast.makeText(this@MainActivity, "Data ${device.serialNumber} berhasil diperbarui!", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(this@MainActivity, err.localizedMessage ?: "Gagal mengirim summon ke ${device.serialNumber}", Toast.LENGTH_LONG).show()
                        delay(1000)
                        loadDevices(silent = true)
                    }
                    button.isEnabled = true
                    button.text = "⚡ Summon"
                }
            },
            onTagClick = { tag ->
                selectTag(tag)
            }
        )
        binding.rvDevices.layoutManager = LinearLayoutManager(this)
        binding.rvDevices.setHasFixedSize(true)
        binding.rvDevices.adapter = adapter
    }

    private fun setupSearchAndFilter() {
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                searchQuery = s?.toString()?.trim() ?: ""
                applyFilterAndSearch()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.tabSourceGenieAcs.setOnClickListener {
            switchDeviceSourceTab("ACS")
        }
        binding.tabSourceOltOnu.setOnClickListener {
            switchDeviceSourceTab("OLT")
        }

        binding.cardTotal.setOnClickListener {
            selectDeviceStatusFilter(FilterType.ALL)
        }
        binding.cardOnline.setOnClickListener {
            selectDeviceStatusFilter(if (currentFilter == FilterType.ONLINE) FilterType.ALL else FilterType.ONLINE)
        }
        binding.cardOffline.setOnClickListener {
            selectDeviceStatusFilter(if (currentFilter == FilterType.OFFLINE) FilterType.ALL else FilterType.OFFLINE)
        }
        binding.cardBadRx.setOnClickListener {
            selectDeviceStatusFilter(if (currentFilter == FilterType.BAD_RX) FilterType.ALL else FilterType.BAD_RX)
        }
        updateFilterCardStates()

        // Sort / Filter Button
        binding.btnSortFilter.setOnClickListener {
            val sortOptions = arrayOf(
                "Nama Pelanggan (A-Z)",
                "Status (Online Terlebih Dahulu)",
                "Redaman Sinyal (Paling Kritis)",
                "Inform TR-069 Terbaru"
            )
            MaterialAlertDialogBuilder(this)
                .setTitle("Urutkan & Filter Perangkat")
                .setItems(sortOptions) { _, which ->
                    when (which) {
                        0 -> allDevices = allDevices.sortedBy { (it.customerName ?: it.pppoeUsername).lowercase() }
                        1 -> allDevices = allDevices.sortedByDescending { it.isOnline }
                        2 -> allDevices = allDevices.sortedBy { it.rxPower ?: -999.0 }
                        3 -> allDevices = allDevices.sortedByDescending { it.lastInform ?: "" }
                    }
                    applyFilterAndSearch()
                }
                .show()
        }
    }

    private fun updateServiceInstance() {
        val staffName = prefs.userName.ifBlank { prefs.userEmail }
        val role = prefs.userRole
        val host = try { Uri.parse(prefs.dsBillingUrl).host ?: prefs.dsBillingUrl } catch (_: Exception) { prefs.dsBillingUrl }
        binding.tvServerStatus.text = "$staffName • $role ($host)"
        nbiService = GenieAcsNbiService(
            baseUrl = prefs.dsBillingUrl,
            authToken = prefs.dsBillingToken
        )
    }

    override fun onResume() {
        super.onResume()
        com.genieacs.client.utils.AppUpdateHelper.resumePendingInstallIfAllowed(this)
        if (prefs.isLoggedIn) {
            // onCreate sudah memuat dashboard; lewati pemuatan ganda pada onResume pertama.
            if (isFirstResume) {
                isFirstResume = false
            } else {
                refreshDashboardData()
            }
            updateNotificationBadge()
            com.genieacs.client.notification.NotificationPoller.triggerImmediateCheck(this)
            if (allDevices.isNotEmpty() &&
                System.currentTimeMillis() - lastDeviceLoadAt > DEVICE_RELOAD_COOLDOWN_MS
            ) {
                loadDevices(silent = true)
            }
        }
    }

    private fun loadCachedDevices() {
        // Clear any old stale cache to ensure 100% live server data sync
        prefs.cachedDevicesJson = ""
    }

    private fun switchDeviceSourceTab(source: String) {
        activeDeviceSource = source
        selectedTagFilter = null
        updateDeviceSourceTabs()
        allDevices = if (activeDeviceSource == "OLT") oltOnuDevicesList else acsDevicesList
        updateStats(allDevices)
        setupTagChips(allDevices)
        applyFilterAndSearch()
    }

    private fun updateDeviceSourceTabs() {
        val activeColor = getColor(R.color.white)
        val inactiveColor = android.graphics.Color.parseColor("#BFDBFE")

        val isAcs = activeDeviceSource != "OLT"
        binding.tabSourceGenieAcs.setBackgroundResource(if (isAcs) R.drawable.bg_active_pill else R.drawable.bg_glass_card)
        binding.tabSourceGenieAcs.setTextColor(if (isAcs) activeColor else inactiveColor)
        binding.tabSourceGenieAcs.text = "GenieACS (${acsDevicesList.size})"

        binding.tabSourceOltOnu.setBackgroundResource(if (!isAcs) R.drawable.bg_active_pill else R.drawable.bg_glass_card)
        binding.tabSourceOltOnu.setTextColor(if (!isAcs) activeColor else inactiveColor)
        binding.tabSourceOltOnu.text = "ONU OLT (${oltOnuDevicesList.size})"

        binding.etSearch.hint = if (isAcs) {
            "Cari SN, pelanggan, PPPoE (GenieACS)..."
        } else {
            "Cari SN, pelanggan, OLT / PON (ONU OLT)..."
        }
    }

    private fun mapOltOnuToDeviceItem(onu: com.genieacs.client.data.model.DsBillingOnuDevice): DeviceItem {
        val isDevOnline = onu.is_online == true
            || onu.management_status.equals("ONLINE", true)
            || onu.management_status.equals("LOW_RX", true)
            || onu.status_label.equals("ONLINE", true)
            || onu.status_label.equals("LOW_RX", true)

        val pppoeVal = onu.pppoe_username?.takeIf { it.isNotBlank() && it != "-" }
            ?: onu.customer_code?.takeIf { it.isNotBlank() && it != "-" }
            ?: "-"
        val ssidVal = onu.primary_ssid?.takeIf { it.isNotBlank() }
            ?: onu.wifi_ssid?.takeIf { it.isNotBlank() && it != "dsBilling_WiFi" }
            ?: "Wi-Fi Utama"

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

        return DeviceItem(
            id = onu.serial_number,
            serialNumber = onu.serial_number,
            productClass = cleanModel,
            manufacturer = cleanMfg,
            pppoeUsername = pppoeVal,
            customerName = onu.customer_name,
            ssid = ssidVal,
            rxPower = onu.rx_power ?: onu.rx_power_dbm,
            lastInform = onu.last_seen_at ?: "-",
            isOnline = isDevOnline,
            tags = listOfNotNull(onu.odp_name, onu.olt_name),
            odpName = onu.odp_name ?: onu.odp_code,
            onuId = onu.id,
            statusLabel = onu.management_status ?: onu.status_label ?: if (isDevOnline) "ONLINE" else "OFFLINE",
            macAddress = onu.mac_address,
            ipAddress = onu.ip_address,
            oltPon = onu.olt_pon,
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
            primarySsid = ssidVal,
            ssids = onu.ssids ?: emptyList(),
            dataSource = "olt"
        )
    }

    private fun loadDevices(silent: Boolean = false) {
        lastDeviceLoadAt = System.currentTimeMillis()
        if (!silent) {
            binding.swipeRefresh.isRefreshing = true
            binding.progressBar.visibility = if (allDevices.isEmpty()) View.VISIBLE else View.GONE
        }
        binding.layoutEmpty.visibility = View.GONE

        lifecycleScope.launch {
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

            // Fetch GenieACS (/acs/devices) dan OLT ONUs (/noc/onus) secara PARALEL agar
            // total waktu = request terlama, bukan penjumlahan keduanya.
            val acsDeferred = async { nbiService.getDevices() }
            val oltDeferred = async { api.searchNetworkDevices("", source = "olt") }
            val acsRes = acsDeferred.await()
            val oltRes = oltDeferred.await()

            binding.swipeRefresh.isRefreshing = false
            binding.progressBar.visibility = View.GONE

            acsRes.onSuccess { list ->
                acsDevicesList = list
                    .filter { !it.serialNumber.contains("_dup_", ignoreCase = true) }
                    .map { it.copy(dataSource = "genieacs") }
            }

            oltRes.onSuccess { backendList ->
                oltOnuDevicesList = backendList
                    .filter { !it.serial_number.contains("_dup_", ignoreCase = true) }
                    .map { mapOltOnuToDeviceItem(it) }
            }

            updateDeviceSourceTabs()
            allDevices = if (activeDeviceSource == "OLT") oltOnuDevicesList else acsDevicesList

            val activeError = if (activeDeviceSource == "OLT") oltRes.exceptionOrNull() else acsRes.exceptionOrNull()
            if (activeError != null && allDevices.isEmpty()) {
                handleDeviceLoadFailure(activeError, silent)
            } else {
                updateStats(allDevices)
                setupTagChips(allDevices)
                applyFilterAndSearch()
                try {
                    val json = withContext(Dispatchers.IO) { gson.toJson(allDevices) }
                    prefs.cachedDevicesJson = json
                } catch (_: Exception) {}
            }
        }
    }

    private fun handleDeviceLoadFailure(err: Throwable, silent: Boolean) {
        val reason = err.localizedMessage ?: "Gagal memuat data perangkat"
        if (!silent) {
            Toast.makeText(this@MainActivity, "GenieACS/NBI: $reason", Toast.LENGTH_LONG).show()
        }
        if (allDevices.isEmpty()) {
            binding.layoutEmpty.visibility = View.VISIBLE
            binding.tvEmptyMessage.text = "Gagal memuat data (${prefs.serverUrl}):\n$reason\n\nPastikan layanan GenieACS / proxy dsBilling aktif dan akun Anda memiliki hak akses."
        }
    }

    private fun updateStats(devices: List<DeviceItem>) {
        val total = devices.size
        val online = devices.count { it.isOnline }
        val offline = total - online
        val badRx = devices.count { it.rxPower != null && it.rxPower < -27.0 }

        binding.tvTotalCount.text = total.toString()
        binding.tvOnlineCount.text = online.toString()
        binding.tvOfflineCount.text = offline.toString()
        binding.tvBadRxCount.text = badRx.toString()
        binding.tvStatOntsCount.text = "$online / $total Online"

        // Live sync top summary KPI cards on dashboard
        val role = prefs.userRole.uppercase()
        if (role != "RESELLER") {
            val acsOnline = acsDevicesList.count { it.isOnline }
            binding.tvKpi3Count.text = "$acsOnline Online"
            binding.tvKpi3Growth.visibility = View.GONE
            binding.tvKpi3Sub.text = "ONT Terhubung ACS"
            // DO NOT overwrite tvKpi4Count! tvKpi4 is reserved for Stok Tangan.
        }

        if (binding.layoutDevices.visibility == View.VISIBLE) {
            val label = if (activeDeviceSource == "OLT") "ONU OLT" else "GenieACS"
            binding.tvAppTitle.text = "$label ($total)"
        }

        updateFilterCardStates()
        checkOdpOutages(devices)
    }

    private fun selectDeviceStatusFilter(filter: FilterType) {
        currentFilter = filter
        updateFilterCardStates()
        applyFilterAndSearch()
    }

    private fun updateFilterCardStates() {
        val states = mapOf(
            binding.cardTotal to (currentFilter == FilterType.ALL),
            binding.cardOnline to (currentFilter == FilterType.ONLINE),
            binding.cardOffline to (currentFilter == FilterType.OFFLINE),
            binding.cardBadRx to (currentFilter == FilterType.BAD_RX)
        )
        for ((card, isSelected) in states) {
            card.alpha = if (isSelected) 1.0f else 0.58f
            card.scaleX = if (isSelected) 1.0f else 0.96f
            card.scaleY = if (isSelected) 1.0f else 0.96f
        }
    }

    private fun checkOdpOutages(devices: List<DeviceItem>) {
        val devicesWithOdp = devices.filter { !it.odpName.isNullOrBlank() }
        val groupedByOdp = devicesWithOdp.groupBy { it.odpName!! }

        val outageOdps = mutableListOf<com.genieacs.client.data.model.OdpOutageAlert>()
        for ((odpName, devs) in groupedByOdp) {
            val totalOdp = devs.size
            val offlineOdp = devs.count { !it.isOnline }
            // Gangguan massal: minimal 2 modem terhubung dan semuanya mati (100% offline)
            if (totalOdp >= 2 && offlineOdp == totalOdp) {
                outageOdps.add(
                    com.genieacs.client.data.model.OdpOutageAlert(
                        odpName = odpName,
                        totalModems = totalOdp,
                        offlineModems = offlineOdp,
                        affectedUsernames = devs.map { it.pppoeUsername }.filter { it != "-" }
                    )
                )
            }
        }

        if (outageOdps.isNotEmpty()) {
            binding.cardOdpOutageAlert.visibility = View.VISIBLE
            val first = outageOdps.first()
            val extraCount = outageOdps.size - 1
            val extraText = if (extraCount > 0) " (+$extraCount ODP lainnya)" else ""

            binding.tvOutageTitle.text = "🚨 Gangguan Massal Terdeteksi$extraText"
            binding.tvOutageDesc.text = "${first.odpName}: Semua modem (${first.offlineModems}/${first.totalModems}) offline bersamaan. Indikasi kabel distribusi/dropcore putus."

            binding.btnFilterOutage.setOnClickListener {
                binding.etSearch.setText(first.odpName)
            }
            binding.cardOdpOutageAlert.setOnClickListener {
                binding.etSearch.setText(first.odpName)
            }
        } else {
            binding.cardOdpOutageAlert.visibility = View.GONE
        }
    }

    private fun setupTagChips(devices: List<DeviceItem>) {
        val userTags = devices.flatMap { it.tags }
            .filterNot { it.startsWith("LOC:", true) || it.startsWith("LOC_", true) || it.startsWith("LOC-", true) }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()

        if (userTags.isEmpty()) {
            binding.scrollTagsFilter.visibility = View.GONE
            selectedTagFilter = null
            return
        }

        binding.scrollTagsFilter.visibility = View.VISIBLE
        binding.chipGroupTags.removeAllViews()

        // 1. Chip "🏷️ Semua Tag"
        val allTagsChip = Chip(this, null, com.google.android.material.R.style.Widget_MaterialComponents_Chip_Choice).apply {
            id = View.generateViewId()
            text = "🏷️ Semua Tag"
            isCheckable = true
            isChecked = (selectedTagFilter == null)
            setOnClickListener {
                selectedTagFilter = null
                applyFilterAndSearch()
            }
        }
        binding.chipGroupTags.addView(allTagsChip)

        // 2. Dynamic Tag Chips from GenieACS _tags
        for (tag in userTags) {
            val count = devices.count { dev -> dev.tags.any { it.equals(tag, ignoreCase = true) } }
            val chip = Chip(this, null, com.google.android.material.R.style.Widget_MaterialComponents_Chip_Choice).apply {
                id = View.generateViewId()
                text = "🏷️ $tag ($count)"
                isCheckable = true
                isChecked = selectedTagFilter.equals(tag, ignoreCase = true)
                setOnClickListener {
                    selectedTagFilter = if (isChecked) tag else null
                    if (selectedTagFilter == null) {
                        allTagsChip.isChecked = true
                    }
                    applyFilterAndSearch()
                }
            }
            binding.chipGroupTags.addView(chip)
        }
    }

    private fun selectTag(tag: String) {
        selectedTagFilter = tag
        for (i in 0 until binding.chipGroupTags.childCount) {
            val child = binding.chipGroupTags.getChildAt(i) as? Chip ?: continue
            val chipText = child.text.toString()
            if (chipText.contains(tag, ignoreCase = true) && !chipText.contains("Semua Tag", ignoreCase = true)) {
                child.isChecked = true
            } else {
                child.isChecked = false
            }
        }
        applyFilterAndSearch()
    }

    private fun applyFilterAndSearch() {
        var filtered = allDevices

        // 1. Status Filter (All, Online, Offline, Bad Rx)
        filtered = when (currentFilter) {
            FilterType.ALL -> filtered
            FilterType.ONLINE -> filtered.filter { it.isOnline }
            FilterType.OFFLINE -> filtered.filter { !it.isOnline }
            FilterType.BAD_RX -> filtered.filter { it.rxPower != null && it.rxPower < -27.0 }
        }

        // 2. Tag Filter Chip
        if (!selectedTagFilter.isNullOrBlank()) {
            val targetTag = selectedTagFilter!!
            filtered = filtered.filter { dev ->
                dev.tags.any { it.equals(targetTag, ignoreCase = true) }
            }
        }

        // 3. Search Query (PPPoE, SN, Product, Manufacturer, SSID, ID, ODP, and Tags)
        if (searchQuery.isNotBlank()) {
            val q = searchQuery.lowercase()
            val isTagOnlySearch = q.startsWith("tag:") || q.startsWith("#")
            val cleanTagQuery = when {
                q.startsWith("tag:") -> q.removePrefix("tag:").trim()
                q.startsWith("#") -> q.removePrefix("#").trim()
                else -> ""
            }

            filtered = filtered.filter { dev ->
                if (isTagOnlySearch && cleanTagQuery.isNotEmpty()) {
                    dev.tags.any { it.lowercase().contains(cleanTagQuery) }
                } else {
                    (dev.customerName != null && dev.customerName.lowercase().contains(q)) ||
                    dev.pppoeUsername.lowercase().contains(q) ||
                    dev.serialNumber.lowercase().contains(q) ||
                    dev.productClass.lowercase().contains(q) ||
                    dev.manufacturer.lowercase().contains(q) ||
                    dev.ssid.lowercase().contains(q) ||
                    dev.id.lowercase().contains(q) ||
                    (dev.odpName != null && dev.odpName.lowercase().contains(q)) ||
                    dev.tags.any { it.lowercase().contains(q) }
                }
            }
        }

        adapter.submitList(filtered)

        if (filtered.isEmpty() && searchQuery.length >= 3) {
            remoteDeviceSearchJob?.cancel()
            remoteDeviceSearchJob = lifecycleScope.launch {
                // Debounce: tunggu jeda singkat; jika pengguna mengetik lagi, job ini dibatalkan
                // sebelum sempat memanggil backend (mencegah 1 request per keystroke).
                delay(350)
                val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                val res = api.searchNetworkDevices(searchQuery)
                res.onSuccess { backendList ->
                    if (backendList.isNotEmpty()) {
                        val mapped = backendList.map { onu ->
                            val isDevOnline = onu.status.equals("active", true) || onu.status.equals("online", true) || (onu.rx_power_dbm != null && onu.rx_power_dbm != 0.0)
                            val pppoeVal = onu.pppoe_username?.takeIf { it.isNotBlank() && it != "-" }
                                ?: onu.customer_code?.takeIf { it.isNotBlank() && it != "-" }
                                ?: "-"
                            val ssidVal = onu.wifi_ssid?.takeIf { it.isNotBlank() && it != "dsBilling_WiFi" }
                                ?: "Wi-Fi Utama"

                            com.genieacs.client.data.model.DeviceItem(
                                id = onu.serial_number,
                                serialNumber = onu.serial_number,
                                productClass = onu.model ?: "ONT",
                                manufacturer = onu.name ?: "ONT",
                                pppoeUsername = pppoeVal,
                                customerName = onu.customer_name,
                                ssid = ssidVal,
                                rxPower = onu.rx_power_dbm,
                                lastInform = onu.last_seen_at,
                                isOnline = isDevOnline,
                                tags = listOfNotNull(onu.olt_name, onu.odp_name),
                                odpName = onu.odp_name ?: onu.odp_code
                            )
                        }
                        adapter.submitList(mapped)
                        binding.layoutEmpty.visibility = View.GONE

                        // Real-Time TR-069 Live Enrichment for Searched Devices
                        mapped.forEach { item ->
                            lifecycleScope.launch {
                                try {
                                    val diagRes = api.getDeviceDiagnostics(item.serialNumber)
                                    diagRes.onSuccess { diag ->
                                        val realPppoe = diag.pppoe_username?.takeIf { it.isNotBlank() && it != "-" } ?: item.pppoeUsername
                                        val realSsid = diag.wifi_ssid?.takeIf { it.isNotBlank() && it != "dsBilling_WiFi" } ?: item.ssid
                                        val realCust = diag.customer_name ?: item.customerName
                                        val enrichedItem = item.copy(
                                            pppoeUsername = realPppoe,
                                            ssid = realSsid,
                                            customerName = realCust
                                        )
                                        val currentList = adapter.currentList.toMutableList()
                                        val idx = currentList.indexOfFirst { it.serialNumber == item.serialNumber }
                                        if (idx != -1) {
                                            currentList[idx] = enrichedItem
                                            adapter.submitList(currentList)
                                        }
                                    }
                                } catch (_: Exception) {}
                            }
                        }
                    }
                }
            }
        }

        if (filtered.isEmpty() && allDevices.isNotEmpty()) {
            binding.layoutEmpty.visibility = View.VISIBLE
            val filterReason = buildString {
                if (!selectedTagFilter.isNullOrBlank()) append("tag '$selectedTagFilter'")
                if (searchQuery.isNotBlank()) {
                    if (isNotEmpty()) append(" & ")
                    append("pencarian '$searchQuery'")
                }
                if (isEmpty()) append("filter yang dipilih")
            }
            binding.tvEmptyMessage.text = "Tidak ada perangkat yang cocok dengan $filterReason."
            binding.btnConnectNow.visibility = View.GONE
        } else if (allDevices.isEmpty()) {
            binding.layoutEmpty.visibility = View.VISIBLE
            binding.btnConnectNow.visibility = View.VISIBLE
        } else {
            binding.layoutEmpty.visibility = View.GONE
        }
    }

    private fun isGuestVoucherInvoice(inv: com.genieacs.client.data.model.DsBillingInvoiceItem): Boolean {
        val name = inv.customer_name?.trim()?.lowercase().orEmpty()
        val code = inv.customer_code?.trim()?.lowercase().orEmpty()
        val uname = inv.pppoe_username?.trim()?.lowercase().orEmpty()
        val num = inv.invoice_number?.trim()?.lowercase().orEmpty()
        return name.startsWith("guest") || name.startsWith("tamu") || name.startsWith("voucher") ||
               code.startsWith("gst-") || code.startsWith("vcr-") || code.startsWith("guest-") ||
               uname.startsWith("gst-") || uname.startsWith("vcr-") || uname.startsWith("guest-") ||
               num.startsWith("inv-vcr") || num.startsWith("inv-gst")
    }

    private fun showServerDialog() {
        val dialog = ServerConfigDialog {
            updateServiceInstance()
            loadDevices()
        }
        dialog.show(supportFragmentManager, ServerConfigDialog.TAG)
    }

    private fun showVoiceAssistant() {
        val bottomSheet = VoiceAssistBottomSheet(allDevices) {
            loadDevices()
        }
        bottomSheet.show(supportFragmentManager, VoiceAssistBottomSheet.TAG)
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
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val result = api.checkUpdate(currentVersionCode)
            result.onSuccess { updateInfo ->
                if (updateInfo.update_available) {
                    showUpdateDialog(updateInfo)
                } else if (!silent) {
                    Toast.makeText(this@MainActivity, "dsBilling versi terbaru (v${updateInfo.latest_version_name})", Toast.LENGTH_SHORT).show()
                }
            }.onFailure {
                if (!silent) {
                    Toast.makeText(this@MainActivity, "Gagal memeriksa pembaruan: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showUpdateDialog(info: com.genieacs.client.data.model.DsBillingAppUpdateInfo) {
        com.genieacs.client.utils.AppUpdateHelper.showUpdateDialog(this, info)
    }
}
