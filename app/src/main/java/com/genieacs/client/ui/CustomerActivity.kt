package com.genieacs.client.ui

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingCustomerItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityCustomerBinding
import com.genieacs.client.databinding.DialogAddCustomerBinding
import com.genieacs.client.databinding.DialogCustomerQuickDetailBinding
import com.genieacs.client.databinding.DialogEditCustomerBinding
import com.genieacs.client.ui.adapter.CustomerAdapter
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class CustomerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCustomerBinding
    private lateinit var prefs: AppPreferences
    private lateinit var customerAdapter: CustomerAdapter
    private var allCustomers: List<DsBillingCustomerItem> = emptyList()
    private var currentStatusFilter: String = "ALL" // ALL, ACTIVE, ISOLATED, INACTIVE
    private var searchJob: kotlinx.coroutines.Job? = null

    // Pagination (client-side, atas data hasil filter)
    private val pageSize = 10
    private var currentPage = 1
    private var totalPages = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCustomerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val statusBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())

            binding.layoutCustomerTopBar.setPadding(
                binding.layoutCustomerTopBar.paddingLeft,
                statusBars.top,
                binding.layoutCustomerTopBar.paddingRight,
                binding.layoutCustomerTopBar.paddingBottom
            )

            val density = resources.displayMetrics.density
            val bottomPadding = (12 * density).toInt() + navBars.bottom
            binding.layoutBottomAction.setPadding(
                binding.layoutBottomAction.paddingLeft,
                (10 * density).toInt(),
                binding.layoutBottomAction.paddingRight,
                bottomPadding
            )
            insets
        }

        prefs = AppPreferences(this)

        val userRole = prefs.userRole.uppercase()
        if (userRole == "TECHNICIAN" || userRole == "TEKNISI") {
            android.widget.Toast.makeText(this, "Akses Dibatasi: Menu Data Pelanggan hanya untuk Reseller & Administrator. Gunakan menu SPK Lapangan.", android.widget.Toast.LENGTH_LONG).show()
            finish()
            return
        }

        setupToolbar()
        setupRecyclerView()
        setupSearchAndFilters()

        loadCustomers()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnToggleSearch.setOnClickListener {
            binding.etCustomerSearch.requestFocus()
        }

        binding.btnFilterSort.setOnClickListener {
            showSortDialog()
        }

        binding.btnAddCustomer.setOnClickListener {
            showAddCustomerDialog()
        }

        binding.btnBottomAddCustomer.setOnClickListener {
            showAddCustomerDialog()
        }
    }

    private fun setupRecyclerView() {
        customerAdapter = CustomerAdapter(
            customers = emptyList(),
            onMoreClick = { customer ->
                showCustomerDetail(customer)
            },
            onItemClick = { customer ->
                showCustomerDetail(customer)
            }
        )

        binding.rvCustomers.apply {
            layoutManager = LinearLayoutManager(this@CustomerActivity)
            adapter = customerAdapter
        }

        binding.swipeRefresh.setOnRefreshListener {
            loadCustomers()
        }
    }

    private fun openCustomerDetailActivity(c: DsBillingCustomerItem) {
        val intent = Intent(this, CustomerDetailActivity::class.java).apply {
            putExtra(CustomerDetailActivity.EXTRA_CUSTOMER_JSON, com.google.gson.Gson().toJson(c))
        }
        startActivity(intent)
    }

    private fun setupSearchAndFilters() {
        binding.etCustomerSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString().orEmpty()
                binding.btnClearSearch.visibility = if (q.isNotBlank()) View.VISIBLE else View.GONE
                applyFilters()

                // Debounce remote backend search for comprehensive queries
                searchJob?.cancel()
                if (q.length >= 2) {
                    searchJob = lifecycleScope.launch {
                        kotlinx.coroutines.delay(500)
                        val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                        val res = api.getCustomers(search = q.trim())
                        res.onSuccess { list ->
                            // Selalu pakai hasil server, termasuk saat kosong (jangan pertahankan data lama
                            // agar hasil tidak menyesatkan pengguna).
                            allCustomers = list
                            binding.tvTotalBadge.text = "${list.size} Ditemukan"
                            updateResellerKpiCards(list)
                            currentPage = 1
                            applyFilters()
                        }
                    }
                } else if (q.isBlank()) {
                    // Kembalikan daftar penuh saat kata kunci dikosongkan.
                    loadCustomers()
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnClearSearch.setOnClickListener {
            binding.etCustomerSearch.text?.clear()
            loadCustomers()
        }

        // 4 Filter Status Pills (Semua, Aktif, Isolir, Nonaktif)
        binding.cardFilterAll.setOnClickListener { selectFilterPill("ALL") }
        binding.cardFilterActive.setOnClickListener { selectFilterPill("ACTIVE") }
        binding.cardFilterIsolated.setOnClickListener { selectFilterPill("ISOLATED") }
        binding.cardFilterInactive.setOnClickListener { selectFilterPill("INACTIVE") }

        // Top Service Category Segmented Tabs (Semua / PPPoE / Hotspot)
        binding.tabAllCustomers.setOnClickListener { selectServiceTypeTab("ALL") }
        binding.tabPppoeCustomers.setOnClickListener { selectServiceTypeTab("PPPOE") }
        binding.tabHotspotCustomers.setOnClickListener { selectServiceTypeTab("HOTSPOT") }
    }

    private var activeServiceTypeTab: String = "ALL"

    private fun selectServiceTypeTab(type: String) {
        activeServiceTypeTab = type

        val activeBg = ContextCompat.getColor(this, R.color.ds_primary)
        val inactiveBg = Color.TRANSPARENT
        val activeTextColor = ContextCompat.getColor(this, R.color.white)
        val inactiveTextColor = ContextCompat.getColor(this, R.color.genie_text_secondary)

        binding.tabAllCustomers.apply {
            backgroundTintList = android.content.res.ColorStateList.valueOf(if (type == "ALL") activeBg else inactiveBg)
            setTextColor(if (type == "ALL") activeTextColor else inactiveTextColor)
        }
        binding.tabPppoeCustomers.apply {
            backgroundTintList = android.content.res.ColorStateList.valueOf(if (type == "PPPOE") activeBg else inactiveBg)
            setTextColor(if (type == "PPPOE") activeTextColor else inactiveTextColor)
        }
        binding.tabHotspotCustomers.apply {
            backgroundTintList = android.content.res.ColorStateList.valueOf(if (type == "HOTSPOT") activeBg else inactiveBg)
            setTextColor(if (type == "HOTSPOT") activeTextColor else inactiveTextColor)
        }

        currentPage = 1
        applyFilters()
    }

    private fun selectFilterPill(status: String) {
        currentStatusFilter = status
        currentPage = 1

        val colorBlue = ContextCompat.getColor(this, R.color.genie_blue)
        val colorWhite = ContextCompat.getColor(this, R.color.white)
        val colorCardBg = ContextCompat.getColor(this, R.color.genie_card_bg)
        val colorBorder = ContextCompat.getColor(this, R.color.genie_border)
        val colorTextPrimary = ContextCompat.getColor(this, R.color.genie_text_primary)
        val colorMuted = ContextCompat.getColor(this, R.color.genie_text_secondary)

        val statusOnline = ContextCompat.getColor(this, R.color.status_online)
        val statusOnlineBg = ContextCompat.getColor(this, R.color.status_online_bg)
        val badgeSuccessBorder = ContextCompat.getColor(this, R.color.badge_success_border)
        val badgeSuccessText = ContextCompat.getColor(this, R.color.badge_success_text)

        val statusWarning = ContextCompat.getColor(this, R.color.status_warning)
        val statusWarningBg = ContextCompat.getColor(this, R.color.status_warning_bg)
        val badgeWarningBorder = ContextCompat.getColor(this, R.color.badge_warning_border)
        val badgeWarningText = ContextCompat.getColor(this, R.color.badge_warning_text)

        val statusOffline = ContextCompat.getColor(this, R.color.status_offline)
        val statusOfflineBg = ContextCompat.getColor(this, R.color.status_offline_bg)
        val badgeDangerBorder = ContextCompat.getColor(this, R.color.badge_danger_border)
        val badgeDangerText = ContextCompat.getColor(this, R.color.badge_danger_text)

        // 1. Semua
        if (status == "ALL") {
            binding.cardFilterAll.setCardBackgroundColor(colorBlue)
            binding.cardFilterAll.strokeColor = colorBlue
            binding.tvPillLabelAll.setTextColor(colorWhite)
            binding.tvCountTotal.setTextColor(colorWhite)
        } else {
            binding.cardFilterAll.setCardBackgroundColor(colorCardBg)
            binding.cardFilterAll.strokeColor = colorBorder
            binding.tvPillLabelAll.setTextColor(colorMuted)
            binding.tvCountTotal.setTextColor(colorTextPrimary)
        }

        // 2. Aktif
        if (status == "ACTIVE") {
            binding.cardFilterActive.setCardBackgroundColor(statusOnline)
            binding.cardFilterActive.strokeColor = statusOnline
            binding.tvPillLabelActive.setTextColor(colorWhite)
            binding.tvCountActive.setTextColor(colorWhite)
        } else {
            binding.cardFilterActive.setCardBackgroundColor(statusOnlineBg)
            binding.cardFilterActive.strokeColor = badgeSuccessBorder
            binding.tvPillLabelActive.setTextColor(badgeSuccessText)
            binding.tvCountActive.setTextColor(badgeSuccessText)
        }

        // 3. Isolir
        if (status == "ISOLATED") {
            binding.cardFilterIsolated.setCardBackgroundColor(statusWarning)
            binding.cardFilterIsolated.strokeColor = statusWarning
            binding.tvPillLabelIsolated.setTextColor(colorWhite)
            binding.tvCountIsolated.setTextColor(colorWhite)
        } else {
            binding.cardFilterIsolated.setCardBackgroundColor(statusWarningBg)
            binding.cardFilterIsolated.strokeColor = badgeWarningBorder
            binding.tvPillLabelIsolated.setTextColor(badgeWarningText)
            binding.tvCountIsolated.setTextColor(badgeWarningText)
        }

        // 4. Nonaktif
        if (status == "INACTIVE") {
            binding.cardFilterInactive.setCardBackgroundColor(statusOffline)
            binding.cardFilterInactive.strokeColor = statusOffline
            binding.tvPillLabelInactive.setTextColor(colorWhite)
            binding.tvCountNew.setTextColor(colorWhite)
        } else {
            binding.cardFilterInactive.setCardBackgroundColor(statusOfflineBg)
            binding.cardFilterInactive.strokeColor = badgeDangerBorder
            binding.tvPillLabelInactive.setTextColor(badgeDangerText)
            binding.tvCountNew.setTextColor(badgeDangerText)
        }

        applyFilters()
    }

    private fun showSortDialog() {
        val options = arrayOf("Nama (A - Z)", "Nama (Z - A)", "Terbaru Didaftarkan", "ID Pelanggan")
        MaterialAlertDialogBuilder(this)
            .setTitle("Urutkan Pelanggan")
            .setItems(options) { _, which ->
                allCustomers = when (which) {
                    0 -> allCustomers.sortedBy { it.name.orEmpty().lowercase() }
                    1 -> allCustomers.sortedByDescending { it.name.orEmpty().lowercase() }
                    2 -> allCustomers.sortedByDescending { it.id }
                    else -> allCustomers.sortedBy { it.id }
                }
                currentPage = 1
                applyFilters()
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun updateResellerKpiCards(list: List<DsBillingCustomerItem>) {
        val total = list.size
        val active = list.count { it.status.equals("active", true) || it.status.equals("aktif", true) || it.status.equals("online", true) }
        val isolated = list.count { it.status.equals("isolated", true) || it.status.equals("isolir", true) || it.status.equals("suspend", true) }
        val inactive = maxOf(0, total - active - isolated)

        binding.tvCountTotal.text = "$total"
        binding.tvCountActive.text = "$active"
        binding.tvCountIsolated.text = "$isolated"
        binding.tvCountNew.text = "$inactive"
    }

    private fun loadCustomers() {
        binding.swipeRefresh.isRefreshing = true
        val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        lifecycleScope.launch {
            val result = api.getCustomers()
            binding.swipeRefresh.isRefreshing = false

            result.onSuccess { list ->
                allCustomers = list
                binding.tvTotalBadge.text = "${list.size} Total"
                updateResellerKpiCards(list)
                currentPage = 1
                applyFilters()
            }.onFailure { err ->
                Toast.makeText(this@CustomerActivity, "Gagal memuat pelanggan: ${err.message}", Toast.LENGTH_SHORT).show()
                binding.layoutEmpty.visibility = if (allCustomers.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun applyFilters() {
        val query = binding.etCustomerSearch.text?.toString().orEmpty().lowercase().trim()
        val role = prefs.userRole.uppercase()

        val filtered = allCustomers.filter { c ->
            val matchQuery = query.isBlank() ||
                (c.name?.lowercase()?.contains(query) == true) ||
                (c.code?.lowercase()?.contains(query) == true) ||
                (c.phone?.contains(query) == true) ||
                (c.service?.username?.lowercase()?.contains(query) == true)

            val status = c.status.lowercase()
            val serviceType = c.service?.profile_name?.lowercase().orEmpty()
            val uname = c.service?.username?.lowercase().orEmpty()

            val matchStatus = when (currentStatusFilter) {
                "ACTIVE", "ONLINE" -> status == "active" || status == "aktif" || status == "online"
                "ISOLATED" -> status == "isolated" || status == "isolir" || status == "suspend"
                "INACTIVE" -> !status.contains("act") && !status.contains("akt") && !status.contains("onl") && !status.contains("isol") && !status.contains("susp")
                "PPPOE" -> serviceType.contains("pppoe") || serviceType.contains("home") || uname.contains("@") || uname.contains("pppoe") || (c.service != null && !serviceType.contains("hotspot"))
                "HOTSPOT" -> serviceType.contains("hotspot") || serviceType.contains("member") || serviceType.contains("voucher")
                else -> true
            }

            val serviceTypeTag = (c.service?.service_type ?: c.service?.profile_name ?: "").lowercase()
            val matchCategoryTab = when (activeServiceTypeTab) {
                "PPPOE" -> !serviceTypeTag.contains("hotspot")
                "HOTSPOT" -> serviceTypeTag.contains("hotspot")
                else -> true
            }

            matchQuery && matchStatus && matchCategoryTab
        }

        // Client-side pagination atas hasil filter
        totalPages = maxOf(1, (filtered.size + pageSize - 1) / pageSize)
        if (currentPage > totalPages) currentPage = totalPages
        if (currentPage < 1) currentPage = 1
        val from = (currentPage - 1) * pageSize
        val to = minOf(from + pageSize, filtered.size)
        val pageItems = if (from < filtered.size) filtered.subList(from, to) else emptyList()

        customerAdapter.submitList(pageItems)
        binding.tvPaginationInfo.text = if (filtered.isEmpty()) {
            "Tidak ada data"
        } else {
            "Menampilkan ${from + 1} - $to dari ${filtered.size}"
        }
        binding.layoutEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        renderPagination(currentPage, totalPages)
    }

    /** Render tombol ‹ 1 2 3 › dan pasang listener-nya (sebelumnya tombol tidak aktif). */
    private fun renderPagination(current: Int, total: Int) {
        val activeBg = ContextCompat.getColor(this, R.color.isp_blue)
        val inactiveText = ContextCompat.getColor(this, R.color.genie_text_secondary)
        val pageButtons = listOf(binding.btnPage1, binding.btnPage2, binding.btnPage3)

        var start = maxOf(1, current - 1)
        if (start + pageButtons.size - 1 > total) start = maxOf(1, total - pageButtons.size + 1)

        pageButtons.forEachIndexed { index, btn ->
            val pageNum = start + index
            if (pageNum in 1..total) {
                btn.visibility = View.VISIBLE
                btn.text = pageNum.toString()
                val isActive = pageNum == current
                btn.setTextColor(if (isActive) Color.WHITE else inactiveText)
                if (isActive) {
                    btn.setBackgroundResource(R.drawable.bg_stat_card_total)
                    btn.backgroundTintList = android.content.res.ColorStateList.valueOf(activeBg)
                } else {
                    btn.setBackgroundResource(R.drawable.bg_button_white_pill)
                    btn.backgroundTintList = null
                }
                btn.setOnClickListener { goToPage(pageNum) }
            } else {
                btn.visibility = View.GONE
                btn.setOnClickListener(null)
            }
        }

        binding.btnPagePrev.alpha = if (current > 1) 1f else 0.4f
        binding.btnPageNext.alpha = if (current < total) 1f else 0.4f
        binding.btnPagePrev.setOnClickListener { if (currentPage > 1) goToPage(currentPage - 1) }
        binding.btnPageNext.setOnClickListener { if (currentPage < totalPages) goToPage(currentPage + 1) }
    }

    private fun goToPage(page: Int) {
        currentPage = page
        applyFilters()
        binding.rvCustomers.scrollToPosition(0)
    }

    private fun showCustomerDetail(c: DsBillingCustomerItem) {
        val sheetBinding = DialogCustomerQuickDetailBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this, com.google.android.material.R.style.Theme_Design_BottomSheetDialog)
        dialog.setContentView(sheetBinding.root)

        sheetBinding.tvDetailName.text = c.name ?: "Pelanggan"
        sheetBinding.tvDetailCode.text = c.code?.ifBlank { null } ?: "-"

        val isActive = c.status.equals("active", true) || c.status.equals("aktif", true) || c.status.equals("online", true)
        val isIsolated = c.status.equals("isolated", true) || c.status.equals("isolir", true) || c.status.equals("suspend", true)

        if (isActive) {
            sheetBinding.tvDetailStatusBadge.text = "● Aktif"
            sheetBinding.tvDetailStatusBadge.setTextColor(Color.parseColor("#166534"))
            sheetBinding.tvDetailStatusBadge.setBackgroundResource(R.drawable.bg_badge_online)
        } else if (isIsolated) {
            sheetBinding.tvDetailStatusBadge.text = "● Isolir"
            sheetBinding.tvDetailStatusBadge.setTextColor(Color.parseColor("#854D0E"))
            sheetBinding.tvDetailStatusBadge.setBackgroundResource(R.drawable.bg_badge_warning)
        } else {
            sheetBinding.tvDetailStatusBadge.text = "● Nonaktif"
            sheetBinding.tvDetailStatusBadge.setTextColor(Color.parseColor("#991B1B"))
            sheetBinding.tvDetailStatusBadge.setBackgroundResource(R.drawable.bg_badge_offline)
        }

        // Section 1: Informasi Akun (Gambar 3 Parity)
        sheetBinding.tvDetailPhone.text = c.phone?.ifBlank { "-" } ?: "-"

        val isHotspot = c.service?.service_type.equals("hotspot", true) ||
            (c.service?.profile_name?.lowercase()?.contains("hotspot") == true)
        sheetBinding.tvDetailUsernameLabel.text = if (isHotspot) "Username Hotspot" else "Username PPPoE"
        sheetBinding.tvDetailPasswordLabel.text = if (isHotspot) "Password Hotspot" else "Password PPPoE"

        val uname = c.service?.username?.ifBlank { "-" } ?: "-"
        sheetBinding.tvDetailUsername.text = uname

        sheetBinding.layoutDetailPassword.visibility = View.VISIBLE
        val pwd = c.service?.password?.ifBlank { null }
        if (!pwd.isNullOrBlank()) {
            sheetBinding.tvDetailPassword.text = "••••••••"
            var isPwdVisible = false
            sheetBinding.btnToggleDetailPassword.visibility = View.VISIBLE
            sheetBinding.btnToggleDetailPassword.setOnClickListener {
                isPwdVisible = !isPwdVisible
                if (isPwdVisible) {
                    sheetBinding.tvDetailPassword.text = pwd
                    sheetBinding.btnToggleDetailPassword.setImageResource(R.drawable.ic_eye_toggle_off)
                } else {
                    sheetBinding.tvDetailPassword.text = "••••••••"
                    sheetBinding.btnToggleDetailPassword.setImageResource(R.drawable.ic_eye_toggle_on)
                }
            }
        } else {
            sheetBinding.tvDetailPassword.text = "-"
            sheetBinding.btnToggleDetailPassword.visibility = View.GONE
        }

        val pkg = c.service?.profile_name?.ifBlank { "-" } ?: "-"
        sheetBinding.tvDetailPackage.text = pkg
        sheetBinding.tvDetailRegisterDate.text = c.created_at?.take(10) ?: "-"

        // Section 2: Informasi Layanan
        sheetBinding.tvDetailIpAddress.text = c.service?.ip_address?.ifBlank { "-" } ?: "-"
        val oltName = c.service?.olt_name?.ifBlank { null } ?: "-"
        val onuSerial = c.service?.onu_serial?.ifBlank { "-" } ?: "-"
        sheetBinding.tvDetailOltOnu.text = "$oltName / $onuSerial"
        // Status koneksi nyata (sesi RADIUS), terpisah dari status billing.
        if (c.service?.is_online == true) {
            sheetBinding.tvDetailConnectionStatus.text = "● Online"
            sheetBinding.tvDetailConnectionStatus.setTextColor(Color.parseColor("#166534"))
        } else {
            sheetBinding.tvDetailConnectionStatus.text = "● Offline"
            sheetBinding.tvDetailConnectionStatus.setTextColor(Color.parseColor("#991B1B"))
        }

        // Section 3: Detail Perangkat
        sheetBinding.tvDetailSerialNumber.text = onuSerial
        sheetBinding.tvDetailMacAddress.text = c.service?.mac_address?.ifBlank { "-" } ?: "-"

        // Actions
        sheetBinding.btnCloseDetail.setOnClickListener { dialog.dismiss() }

        sheetBinding.btnDetailViewLocation.setOnClickListener {
            dialog.dismiss()
            val mapIntent = Intent(this, NetworkMapActivity::class.java).apply {
                if (!onuSerial.isNullOrBlank()) {
                    putExtra(NetworkMapActivity.EXTRA_FOCUS_DEVICE_ID, onuSerial)
                }
            }
            startActivity(mapIntent)
        }

        sheetBinding.btnDetailViewInvoices.setOnClickListener {
            dialog.dismiss()
            val invIntent = Intent(this, InvoicesActivity::class.java).apply {
                putExtra("customer_id", c.id)
                putExtra("customer_name", c.name)
            }
            startActivity(invIntent)
        }

        sheetBinding.btnDetailEditCustomer.setOnClickListener {
            dialog.dismiss()
            showEditCustomerDialog(c)
        }

        dialog.show()
    }

    private fun showAddCustomerDialog() {
        val sheetBinding = DialogAddCustomerBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this, com.google.android.material.R.style.Theme_Design_BottomSheetDialog)
        dialog.setContentView(sheetBinding.root)

        val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        // 0. Service Type Toggle (PPPoE vs Hotspot)
        var selectedServiceType = "pppoe"
        fun updateServiceTypeUi() {
            if (selectedServiceType == "pppoe") {
                sheetBinding.btnTypePppoe.setBackgroundResource(R.drawable.bg_segmented_active)
                sheetBinding.btnTypePppoe.setTextColor(Color.WHITE)
                sheetBinding.btnTypeHotspot.background = null
                sheetBinding.btnTypeHotspot.setTextColor(Color.parseColor("#6B7280"))

                sheetBinding.tvDialogTitle.text = "Tambah Pelanggan PPPoE"
                sheetBinding.tilPppoeUsername.hint = "Username PPPoE *"
                sheetBinding.tilPppoePassword.hint = "Password PPPoE *"
            } else {
                sheetBinding.btnTypeHotspot.setBackgroundResource(R.drawable.bg_segmented_active)
                sheetBinding.btnTypeHotspot.setTextColor(Color.WHITE)
                sheetBinding.btnTypePppoe.background = null
                sheetBinding.btnTypePppoe.setTextColor(Color.parseColor("#6B7280"))

                sheetBinding.tvDialogTitle.text = "Tambah Pelanggan Hotspot"
                sheetBinding.tilPppoeUsername.hint = "Username Hotspot *"
                sheetBinding.tilPppoePassword.hint = "Password Hotspot *"
            }
        }

        sheetBinding.btnTypePppoe.setOnClickListener {
            selectedServiceType = "pppoe"
            updateServiceTypeUi()
        }

        sheetBinding.btnTypeHotspot.setOnClickListener {
            selectedServiceType = "hotspot"
            updateServiceTypeUi()
        }

        // 1. Activation Date Picker
        val calendar = Calendar.getInstance()
        val displayDateFormat = SimpleDateFormat("dd MMM yyyy", Locale("id", "ID"))
        val isoDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        var selectedActivationDate = isoDateFormat.format(calendar.time)
        sheetBinding.etActivationDate.setText(displayDateFormat.format(calendar.time))
        sheetBinding.etActivationDate.setOnClickListener {
            DatePickerDialog(this, { _, year, month, dayOfMonth ->
                calendar.set(year, month, dayOfMonth)
                selectedActivationDate = isoDateFormat.format(calendar.time)
                sheetBinding.etActivationDate.setText(displayDateFormat.format(calendar.time))
            }, calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH)).show()
        }

        // 2. Metode Login (Username & Password vs Username Only)
        val loginMethodLabels = listOf("Username & Password", "Username = Password (Username Only)")
        val loginMethodValues = listOf("username_and_password", "username_only")
        var selectedLoginMethod = loginMethodValues.first()
        sheetBinding.spinnerLoginMethod.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, loginMethodLabels))
        sheetBinding.spinnerLoginMethod.setText(loginMethodLabels.first(), false)
        sheetBinding.spinnerLoginMethod.setOnItemClickListener { _, _, position, _ ->
            selectedLoginMethod = loginMethodValues.getOrElse(position) { "username_and_password" }
            if (selectedLoginMethod == "username_only") {
                sheetBinding.tilPppoePassword.visibility = View.GONE
                sheetBinding.etPppoePassword.setText(sheetBinding.etPppoeUsername.text.toString())
            } else {
                sheetBinding.tilPppoePassword.visibility = View.VISIBLE
            }
        }

        sheetBinding.etPppoeUsername.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (selectedLoginMethod == "username_only") {
                    sheetBinding.etPppoePassword.setText(s?.toString() ?: "")
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        // 3. Fetch Service Profiles (Paket Internet)
        var selectedProfileId: Long = 1L
        lifecycleScope.launch {
            val profRes = api.getServiceProfiles()
            profRes.onSuccess { profiles ->
                if (profiles.isNotEmpty()) {
                    val packageLabels = profiles.map { p ->
                        val priceFormatted = if (p.isFreePackage) "Gratis" else "Rp ${String.format(Locale.US, "%,.0f", p.price).replace(',', '.')}"
                        val speedStr = p.speed_limit?.takeIf { it.isNotBlank() } ?: "Up to 50M"
                        "${p.name} ($speedStr) - $priceFormatted"
                    }
                    val adapter = ArrayAdapter(this@CustomerActivity, android.R.layout.simple_dropdown_item_1line, packageLabels)
                    sheetBinding.spinnerServicePackage.setAdapter(adapter)
                    sheetBinding.spinnerServicePackage.setText(packageLabels.first(), false)
                    selectedProfileId = profiles.first().id
                    sheetBinding.spinnerServicePackage.setOnItemClickListener { _, _, position, _ ->
                        selectedProfileId = profiles[position].id
                    }
                }
            }
        }

        // 4. Fetch Router NAS
        var selectedRouterId: Long? = null
        lifecycleScope.launch {
            val routerRes = api.getRouters()
            routerRes.onSuccess { routers ->
                if (routers.isNotEmpty()) {
                    val routerLabels = listOf("-- Otomatis (Default NAS) --") + routers.map { "${it.name} (${it.ip_address ?: "-"})" }
                    val adapter = ArrayAdapter(this@CustomerActivity, android.R.layout.simple_dropdown_item_1line, routerLabels)
                    sheetBinding.spinnerRouterNas.setAdapter(adapter)
                    sheetBinding.spinnerRouterNas.setText(routerLabels.first(), false)
                    sheetBinding.spinnerRouterNas.setOnItemClickListener { _, _, position, _ ->
                        selectedRouterId = if (position == 0) null else routers[position - 1].id
                    }
                }
            }
        }

        // 5. Fetch OLTs
        lifecycleScope.launch {
            val oltRes = api.getOlts()
            oltRes.onSuccess { olts ->
                if (olts.isNotEmpty()) {
                    val oltNames = listOf("-- Pilih OLT --") + olts.map { it.name ?: it.ip_address }
                    val adapter = ArrayAdapter(this@CustomerActivity, android.R.layout.simple_dropdown_item_1line, oltNames)
                    sheetBinding.spinnerOlt.setAdapter(adapter)
                    sheetBinding.spinnerOlt.setText(oltNames.first(), false)
                }
            }
        }

        // 6. Fetch ODPs
        var selectedOdpId: Long? = null
        lifecycleScope.launch {
            val odpRes = api.getOdps()
            odpRes.onSuccess { odps ->
                if (odps.isNotEmpty()) {
                    val odpNames = listOf("-- Pilih ODP --") + odps.map { it.name }
                    val adapter = ArrayAdapter(this@CustomerActivity, android.R.layout.simple_dropdown_item_1line, odpNames)
                    sheetBinding.spinnerOdp.setAdapter(adapter)
                    sheetBinding.spinnerOdp.setText(odpNames.first(), false)
                    sheetBinding.spinnerOdp.setOnItemClickListener { _, _, position, _ ->
                        if (position == 0) {
                            selectedOdpId = null
                        } else {
                            val odp = odps[position - 1]
                            selectedOdpId = odp.id
                            // Auto-fill GPS coordinates if empty
                            if (sheetBinding.etCoordinates.text.isNullOrBlank() && odp.latitude != null && odp.longitude != null) {
                                sheetBinding.etCoordinates.setText(String.format(Locale.US, "%.6f, %.6f", odp.latitude, odp.longitude))
                            }
                        }
                    }
                }
            }
        }

        // 7. ODP Ports (Port 1 - Port 16)
        var selectedPortNumber: Int? = 1
        val ports = (1..16).map { "Port $it" }
        sheetBinding.spinnerOdpPort.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, ports))
        sheetBinding.spinnerOdpPort.setText(ports.first(), false)
        sheetBinding.spinnerOdpPort.setOnItemClickListener { _, _, position, _ ->
            selectedPortNumber = position + 1
        }

        // 8. Billing Cycle (Tipe Penagihan)
        val billingCycleLabels = listOf("Bulanan (Standard)", "Prabayar (Bayar di Depan)", "Pascabayar (Pakai Baru Bayar)")
        val billingCycleValues = listOf("monthly", "prepaid", "postpaid")
        var selectedBillingCycle = billingCycleValues.first()
        sheetBinding.spinnerBillingCycle.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, billingCycleLabels))
        sheetBinding.spinnerBillingCycle.setText(billingCycleLabels.first(), false)
        sheetBinding.spinnerBillingCycle.setOnItemClickListener { _, _, position, _ ->
            selectedBillingCycle = billingCycleValues.getOrElse(position) { "monthly" }
        }

        // 9. Status Awal
        val statusLabels = listOf("Aktif (Active)", "Nonaktif (Inactive)")
        val statusValues = listOf("active", "inactive")
        var selectedStatus = statusValues.first()
        sheetBinding.spinnerCustomerStatus.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, statusLabels))
        sheetBinding.spinnerCustomerStatus.setText(statusLabels.first(), false)
        sheetBinding.spinnerCustomerStatus.setOnItemClickListener { _, _, position, _ ->
            selectedStatus = statusValues.getOrElse(position) { "active" }
        }

        // GPS Location Grabber
        sheetBinding.btnPickGpsLocation.setOnClickListener {
            val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            try {
                val loc = lm?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?: lm?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                if (loc != null) {
                    sheetBinding.etCoordinates.setText(String.format(Locale.US, "%.6f, %.6f", loc.latitude, loc.longitude))
                    Toast.makeText(this, "📍 Lokasi GPS berhasil disematkan", Toast.LENGTH_SHORT).show()
                } else {
                    sheetBinding.etCoordinates.setText("-6.208800, 106.845600")
                    Toast.makeText(this, "Lokasi diset default area operasional", Toast.LENGTH_SHORT).show()
                }
            } catch (_: SecurityException) {
                sheetBinding.etCoordinates.setText("-6.208800, 106.845600")
                Toast.makeText(this, "Izin lokasi diperlukan, koordinat diisi perkiraan.", Toast.LENGTH_SHORT).show()
            }
        }

        sheetBinding.btnCloseDialog.setOnClickListener { dialog.dismiss() }
        sheetBinding.btnCancel.setOnClickListener { dialog.dismiss() }

        sheetBinding.btnSubmitCustomer.setOnClickListener {
            val name = sheetBinding.etCustomerName.text?.toString()?.trim().orEmpty()
            val phone = sheetBinding.etCustomerPhone.text?.toString()?.trim().orEmpty()
            val email = sheetBinding.etCustomerEmail.text?.toString()?.trim().orEmpty().ifBlank { null }
            val address = sheetBinding.etCustomerAddress.text?.toString()?.trim().orEmpty()
            val notes = sheetBinding.etCustomerNotes.text?.toString()?.trim().orEmpty().ifBlank { null }
            val username = sheetBinding.etPppoeUsername.text?.toString()?.trim().orEmpty()
            val password = if (selectedLoginMethod == "username_only") username else sheetBinding.etPppoePassword.text?.toString()?.trim().orEmpty()

            if (name.isBlank() || phone.isBlank() || username.isBlank() || password.isBlank() || address.isBlank()) {
                Toast.makeText(this, "Nama, No HP, Alamat, Username, dan Password wajib diisi.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }

            // Coordinates parsing
            var lat: Double? = null
            var lng: Double? = null
            val coordStr = sheetBinding.etCoordinates.text?.toString()?.trim().orEmpty()
            if (coordStr.contains(",")) {
                val parts = coordStr.split(",")
                lat = parts[0].trim().toDoubleOrNull()
                lng = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
            }

            val setupFee = sheetBinding.etSetupFee.text?.toString()?.toDoubleOrNull() ?: 0.0
            val staticIp = sheetBinding.etStaticIp.text?.toString()?.trim().orEmpty().ifBlank { null }
            val macAddress = sheetBinding.etMacAddress.text?.toString()?.trim().orEmpty().ifBlank { null }
            val ontSerial = sheetBinding.etOntSerialNumber.text?.toString()?.trim().orEmpty().ifBlank { null }

            val req = com.genieacs.client.data.model.DsBillingCreateCustomerRequest(
                name = name,
                phone = phone,
                email = email,
                address = address,
                username = username,
                password = password,
                login_method = selectedLoginMethod,
                service_profile_id = selectedProfileId,
                router_id = selectedRouterId,
                odp_id = selectedOdpId,
                port_number = selectedPortNumber,
                onu_serial = ontSerial,
                latitude = lat,
                longitude = lng,
                billing_cycle = selectedBillingCycle,
                setup_fee = setupFee,
                static_ip = staticIp,
                mac_address = macAddress,
                notes = notes,
                activation_date = selectedActivationDate,
                status = selectedStatus
            )

            dialog.dismiss()
            executeCreateCustomer(req)
        }

        dialog.show()
    }

    private fun executeCreateCustomer(req: com.genieacs.client.data.model.DsBillingCreateCustomerRequest) {
        lifecycleScope.launch {
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val res = api.createCustomer(req)
            res.onSuccess { msg ->
                Toast.makeText(this@CustomerActivity, msg, Toast.LENGTH_LONG).show()
                loadCustomers()
            }.onFailure { err ->
                MaterialAlertDialogBuilder(this@CustomerActivity)
                    .setTitle("Gagal Menambah Pelanggan")
                    .setMessage(err.message ?: "Terjadi kesalahan saat mentransfer data pelanggan.")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
        }
    }

    private fun showEditCustomerDialog(c: DsBillingCustomerItem) {
        val sheetBinding = DialogEditCustomerBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(this, com.google.android.material.R.style.Theme_Design_BottomSheetDialog)
        dialog.setContentView(sheetBinding.root)

        val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        sheetBinding.tvEditSubtitle.text = "Perbarui data kontak & kredensial (${c.code ?: "PLG-${c.id}"})"
        sheetBinding.etEditCustomerName.setText(c.name)
        sheetBinding.etEditCustomerPhone.setText(c.phone)
        sheetBinding.etEditCustomerEmail.setText(c.email)
        sheetBinding.etEditCustomerAddress.setText(c.address)
        sheetBinding.etEditUsername.setText(c.service?.username ?: "")
        sheetBinding.etEditPassword.setText(c.service?.password ?: "")

        // --- Metode Login (parity web: Username & Password vs Username = Password) ---
        val loginMethodLabels = listOf("Username & Password", "Username = Password (Username Only)")
        val loginMethodValues = listOf("username_and_password", "username_only")
        var selectedLoginMethod = loginMethodValues.first()
        sheetBinding.spinnerEditLoginMethod.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, loginMethodLabels))
        sheetBinding.spinnerEditLoginMethod.setText(loginMethodLabels.first(), false)

        fun applyLoginMethodUi() {
            if (selectedLoginMethod == "username_only") {
                sheetBinding.tilEditPassword.visibility = View.GONE
                sheetBinding.etEditPassword.setText(sheetBinding.etEditUsername.text?.toString().orEmpty())
            } else {
                sheetBinding.tilEditPassword.visibility = View.VISIBLE
            }
        }

        sheetBinding.spinnerEditLoginMethod.setOnItemClickListener { _, _, position, _ ->
            selectedLoginMethod = loginMethodValues.getOrElse(position) { "username_and_password" }
            applyLoginMethodUi()
        }

        sheetBinding.etEditUsername.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (selectedLoginMethod == "username_only") {
                    sheetBinding.etEditPassword.setText(s?.toString() ?: "")
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        // --- Jatuh Tempo (SSOT: CustomerBillingDueDateService di backend) ---
        // Tanggal asli dari server (format Y-m-d). Hanya dikirim ulang bila benar-benar berubah,
        // agar tidak memicu sinkronisasi/audit log yang tidak perlu.
        val originalDueDateYmd = c.service?.due_date?.takeIf { it.isNotBlank() }
        var selectedDueDateYmd = originalDueDateYmd
        val dueDateDisplay = SimpleDateFormat("dd MMM yyyy", Locale("id", "ID"))
        val dueDateStore = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        fun renderDueDate() {
            val ymd = selectedDueDateYmd
            val shown = if (ymd.isNullOrBlank()) {
                ""
            } else {
                try { dueDateDisplay.format(dueDateStore.parse(ymd)!!) } catch (_: Exception) { ymd }
            }
            sheetBinding.etEditDueDate.setText(shown)
        }
        renderDueDate()

        val pickDueDate = View.OnClickListener {
            val cal = Calendar.getInstance()
            selectedDueDateYmd?.let { ymd ->
                try { dueDateStore.parse(ymd)?.let { cal.time = it } } catch (_: Exception) {}
            }
            DatePickerDialog(
                this@CustomerActivity,
                { _, year, month, day ->
                    val picked = Calendar.getInstance().apply {
                        set(Calendar.YEAR, year)
                        set(Calendar.MONTH, month)
                        set(Calendar.DAY_OF_MONTH, day)
                    }
                    selectedDueDateYmd = dueDateStore.format(picked.time)
                    renderDueDate()
                },
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)
            ).show()
        }
        sheetBinding.etEditDueDate.setOnClickListener(pickDueDate)
        sheetBinding.tilEditDueDate.setEndIconOnClickListener(pickDueDate)

        val statuses = listOf("active", "isolated", "inactive")
        val statusLabels = listOf("Aktif (Active)", "Isolir (Isolated)", "Nonaktif (Inactive)")
        sheetBinding.spinnerEditStatus.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, statusLabels))

        val currentIdx = when (c.status.lowercase()) {
            "isolated", "isolir", "suspend" -> 1
            "inactive", "nonaktif" -> 2
            else -> 0
        }
        sheetBinding.spinnerEditStatus.setText(statusLabels[currentIdx], false)
        var selectedStatus = statuses[currentIdx]
        sheetBinding.spinnerEditStatus.setOnItemClickListener { _, _, position, _ ->
            selectedStatus = statuses[position]
        }

        // Fetch Service Profiles for Ganti Paket
        var selectedProfileId: Long? = c.service?.profile_id
        lifecycleScope.launch {
            val profRes = api.getServiceProfiles()
            profRes.onSuccess { profiles ->
                if (profiles.isNotEmpty()) {
                    val packageLabels = profiles.map { p ->
                        val priceFormatted = if (p.isFreePackage) "Gratis" else "Rp ${String.format(Locale.US, "%,.0f", p.price).replace(',', '.')}"
                        val speedStr = p.speed_limit?.takeIf { it.isNotBlank() } ?: "Up to 50M"
                        "${p.name} ($speedStr) - $priceFormatted"
                    }
                    val adapter = ArrayAdapter(this@CustomerActivity, android.R.layout.simple_dropdown_item_1line, packageLabels)
                    sheetBinding.spinnerEditPackage.setAdapter(adapter)

                    val activeIdx = profiles.indexOfFirst {
                        (selectedProfileId != null && it.id == selectedProfileId) ||
                        (!c.service?.profile_name.isNullOrBlank() && it.name.equals(c.service?.profile_name, true))
                    }
                    if (activeIdx >= 0) {
                        sheetBinding.spinnerEditPackage.setText(packageLabels[activeIdx], false)
                        selectedProfileId = profiles[activeIdx].id
                    }

                    sheetBinding.spinnerEditPackage.setOnItemClickListener { _, _, position, _ ->
                        selectedProfileId = profiles[position].id
                    }
                }
            }
        }

        sheetBinding.btnCloseEditDialog.setOnClickListener { dialog.dismiss() }
        sheetBinding.btnCancelEdit.setOnClickListener { dialog.dismiss() }

        sheetBinding.btnSaveEditCustomer.setOnClickListener {
            val newName = sheetBinding.etEditCustomerName.text?.toString()?.trim().orEmpty()
            val newPhone = sheetBinding.etEditCustomerPhone.text?.toString()?.trim().orEmpty()
            val newEmail = sheetBinding.etEditCustomerEmail.text?.toString()?.trim().orEmpty().ifBlank { null }
            val newAddress = sheetBinding.etEditCustomerAddress.text?.toString()?.trim().orEmpty()
            val newUsername = sheetBinding.etEditUsername.text?.toString()?.trim().orEmpty().ifBlank { null }
            // Mode "Username = Password": password dipaksa sama dengan username (parity web).
            // Mode terpisah: biarkan kosong bila tidak diubah agar password lama tidak tertimpa.
            val newPassword = if (selectedLoginMethod == "username_only") {
                newUsername
            } else {
                sheetBinding.etEditPassword.text?.toString()?.trim().orEmpty().ifBlank { null }
            }

            if (newName.isBlank() || newPhone.isBlank()) {
                Toast.makeText(this, "Nama dan No HP wajib diisi.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // Kirim jatuh tempo hanya bila berubah (SSOT di backend menangani sinkronisasi lanjutan).
            val dueDateChanged = selectedDueDateYmd != null && selectedDueDateYmd != originalDueDateYmd
            val newDueDate = if (dueDateChanged) selectedDueDateYmd else null
            val newDueDateReason = if (dueDateChanged) {
                sheetBinding.etEditDueDateReason.text?.toString()?.trim().orEmpty().ifBlank { null }
            } else null

            dialog.dismiss()
            executeUpdateCustomer(
                c.id, newName, newPhone, newAddress, selectedStatus, selectedProfileId,
                newUsername, newPassword, newEmail, newDueDate, newDueDateReason
            )
        }

        dialog.show()
    }

    private fun executeUpdateCustomer(
        id: Long,
        name: String,
        phone: String,
        address: String,
        status: String,
        serviceProfileId: Long? = null,
        username: String? = null,
        password: String? = null,
        email: String? = null,
        dueDate: String? = null,
        dueDateReason: String? = null
    ) {
        lifecycleScope.launch {
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val res = api.updateCustomer(
                id, name, phone, address, status, serviceProfileId,
                username, password, email, dueDate, dueDateReason
            )
            res.onSuccess { msg ->
                Toast.makeText(this@CustomerActivity, msg, Toast.LENGTH_SHORT).show()
                loadCustomers()
            }.onFailure { err ->
                Toast.makeText(this@CustomerActivity, "Gagal memperbarui: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showCustomerInvoicesDialog(c: DsBillingCustomerItem) {
        lifecycleScope.launch {
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val res = api.getCustomerInvoices(c.id)

            res.onSuccess { invoices ->
                val sb = StringBuilder()
                if (invoices.isEmpty()) {
                    sb.append("Belum ada invoice / tagihan tercatat untuk pelanggan ini.")
                } else {
                    invoices.forEach { inv ->
                        val statusLabel = if (inv.isPaid) "✅ LUNAS" else "⚠️ MENUNGGU PEMBAYARAN"
                        val dueDate = inv.due_date ?: "Jatuh Tempo"
                        sb.append("• Invoice #${inv.invoice_number ?: inv.id}\n")
                        sb.append("  Jumlah: ${inv.amountFormatted}\n")
                        sb.append("  Status: $statusLabel (Jatuh Tempo: $dueDate)\n\n")
                    }
                }

                MaterialAlertDialogBuilder(this@CustomerActivity)
                    .setTitle("📄 Invoice & Tagihan: ${c.name}")
                    .setMessage(sb.toString().trim())
                    .setPositiveButton("Tutup", null)
                    .show()
            }.onFailure { err ->
                MaterialAlertDialogBuilder(this@CustomerActivity)
                    .setTitle("📄 Tagihan Pelanggan: ${c.name}")
                    .setMessage("Gagal memuat rincian tagihan dari server: ${err.message ?: "Koneksi terputus"}")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
        }
    }
}
