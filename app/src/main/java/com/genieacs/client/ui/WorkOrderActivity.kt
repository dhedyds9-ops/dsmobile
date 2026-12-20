package com.genieacs.client.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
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
import com.genieacs.client.data.model.DsBillingWorkOrder
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityWorkOrderBinding
import com.genieacs.client.ui.adapter.WorkOrderM3Adapter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

class WorkOrderActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWorkOrderBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService
    private lateinit var adapter: WorkOrderM3Adapter

    private var allOrders: List<DsBillingWorkOrder> = emptyList()
    private var activeTab: String = TAB_AKTIF
    private var searchQuery: String = ""
    private var selectedTypeFilter: String = "ALL"
    private var selectedPriorityFilter: String = "ALL"
    // onCreate sudah memuat daftar; lewati pemuatan ganda pada onResume pertama.
    private var isFirstResume: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWorkOrderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupToolbar()
        setupTabs()
        setupRecyclerView()
        setupSearch()

        val initTab = intent.getStringExtra("initial_tab")
        val initType = intent.getStringExtra("initial_type")
        if (!initType.isNullOrBlank()) {
            selectedTypeFilter = initType.uppercase()
        }
        if (!initTab.isNullOrBlank()) {
            when (initTab.uppercase()) {
                "PSB" -> selectTab(TAB_PSB)
                "GANGGUAN" -> selectTab(TAB_GANGGUAN)
                "MENUNGGU" -> selectTab(TAB_MENUNGGU)
                "SELESAI" -> selectTab(TAB_SELESAI)
                "MAINTENANCE", "PEMELIHARAAN" -> {
                    selectedTypeFilter = "MAINTENANCE"
                    selectTab(TAB_AKTIF)
                }
                "SURVEY" -> {
                    selectedTypeFilter = "SURVEY"
                    selectTab(TAB_AKTIF)
                }
                else -> selectTab(TAB_AKTIF)
            }
        }

        loadWorkOrders()
    }

    override fun onResume() {
        super.onResume()
        // Auto refresh saat kembali dari layar detail, tapi hindari pemuatan ganda pada resume pertama.
        if (isFirstResume) {
            isFirstResume = false
        } else {
            loadWorkOrders()
        }
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnSearchToggle.setOnClickListener {
            val isVisible = binding.layoutSearchBar.visibility == View.VISIBLE
            binding.layoutSearchBar.visibility = if (isVisible) View.GONE else View.VISIBLE
            if (!isVisible) {
                binding.etSearchQuery.requestFocus()
            } else {
                binding.etSearchQuery.setText("")
            }
        }

        binding.btnFilterToggle.setOnClickListener {
            showFilterDialog()
        }
    }

    private fun setupTabs() {
        binding.tabAktif.setOnClickListener {
            selectTab(TAB_AKTIF)
        }

        binding.tabPsb.setOnClickListener {
            selectTab(TAB_PSB)
        }

        binding.tabGangguan.setOnClickListener {
            selectTab(TAB_GANGGUAN)
        }

        binding.tabMenunggu.setOnClickListener {
            selectTab(TAB_MENUNGGU)
        }

        binding.tabSelesai.setOnClickListener {
            selectTab(TAB_SELESAI)
        }
    }

    private fun selectTab(tab: String) {
        activeTab = tab

        val purpleColor = androidx.core.content.ContextCompat.getColor(this, R.color.brand_purple)
        val slateBg = androidx.core.content.ContextCompat.getColor(this, R.color.ds_surface_variant)
        val whiteColor = Color.WHITE
        val slateText = androidx.core.content.ContextCompat.getColor(this, R.color.genie_text_secondary)

        // Reset all tabs
        binding.tabAktif.backgroundTintList = ColorStateList.valueOf(if (tab == TAB_AKTIF) purpleColor else slateBg)
        binding.tabAktif.setTextColor(if (tab == TAB_AKTIF) whiteColor else slateText)

        binding.tabPsb.backgroundTintList = ColorStateList.valueOf(if (tab == TAB_PSB) purpleColor else slateBg)
        binding.tabPsb.setTextColor(if (tab == TAB_PSB) whiteColor else slateText)

        binding.tabGangguan.backgroundTintList = ColorStateList.valueOf(if (tab == TAB_GANGGUAN) purpleColor else slateBg)
        binding.tabGangguan.setTextColor(if (tab == TAB_GANGGUAN) whiteColor else slateText)

        binding.tabMenunggu.backgroundTintList = ColorStateList.valueOf(if (tab == TAB_MENUNGGU) purpleColor else slateBg)
        binding.tabMenunggu.setTextColor(if (tab == TAB_MENUNGGU) whiteColor else slateText)

        binding.tabSelesai.backgroundTintList = ColorStateList.valueOf(if (tab == TAB_SELESAI) purpleColor else slateBg)
        binding.tabSelesai.setTextColor(if (tab == TAB_SELESAI) whiteColor else slateText)

        applyFilters()
    }

    private fun setupRecyclerView() {
        adapter = WorkOrderM3Adapter { order ->
            val intent = Intent(this, WorkOrderDetailActivity::class.java).apply {
                putExtra(WorkOrderDetailActivity.EXTRA_WORK_ORDER_ID, order.id)
            }
            startActivity(intent)
        }

        binding.rvWorkOrders.layoutManager = LinearLayoutManager(this)
        binding.rvWorkOrders.setHasFixedSize(true)
        binding.rvWorkOrders.adapter = adapter

        binding.swipeRefresh.setOnRefreshListener {
            loadWorkOrders()
        }
    }

    private fun setupSearch() {
        binding.etSearchQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim().orEmpty()
                applyFilters()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun loadWorkOrders() {
        binding.swipeRefresh.isRefreshing = true

        lifecycleScope.launch {
            val res = api.getWorkOrders()
            binding.swipeRefresh.isRefreshing = false

            res.onSuccess { orders ->
                allOrders = orders
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        val file = java.io.File(filesDir, "offline_work_orders.json")
                        file.writeText(com.google.gson.Gson().toJson(orders))
                    } catch (_: Exception) {}
                }
                updateTabCounters()
                applyFilters()
            }.onFailure { err ->
                val cached = com.genieacs.client.data.offline.OfflineSyncManager(this@WorkOrderActivity).getCachedWorkOrders()
                if (cached.isNotEmpty()) {
                    allOrders = cached
                    Toast.makeText(this@WorkOrderActivity, "Server Error (${err.message}). Memuat ${cached.size} SPK dari cache lokal.", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this@WorkOrderActivity, "Gagal memuat SPK: ${err.message}", Toast.LENGTH_LONG).show()
                }
                updateTabCounters()
                applyFilters()
            }
        }
    }

    private fun updateTabCounters() {
        val isActiveOrder: (DsBillingWorkOrder) -> Boolean = {
            it.isInProgress || it.isAssigned || it.isPending || it.isRevision || it.status.equals("scheduled", true)
        }
        val aktifCount = allOrders.count(isActiveOrder)
        val psbCount = allOrders.count { isActiveOrder(it) && it.isPsbJob }
        val gangguanCount = allOrders.count { isActiveOrder(it) && it.isTicketOrGangguanJob }
        val menungguCount = allOrders.count { it.isPending }
        val selesaiCount = allOrders.count { it.isCompleted || it.isPendingApproval }

        binding.tabAktif.text = "Semua Tugas ($aktifCount)"
        binding.tabPsb.text = "Instalasi PSB ($psbCount)"
        binding.tabGangguan.text = "Tiket Gangguan ($gangguanCount)"
        binding.tabMenunggu.text = "Menunggu ($menungguCount)"
        binding.tabSelesai.text = "Selesai ($selesaiCount)"
    }

    private fun applyFilters() {
        val isActiveOrder: (DsBillingWorkOrder) -> Boolean = {
            it.isInProgress || it.isAssigned || it.isPending || it.isRevision || it.status.equals("scheduled", true)
        }
        var filtered = allOrders.filter { order ->
            when (activeTab) {
                TAB_AKTIF -> isActiveOrder(order)
                TAB_PSB -> isActiveOrder(order) && order.isPsbJob
                TAB_GANGGUAN -> isActiveOrder(order) && order.isTicketOrGangguanJob
                TAB_MENUNGGU -> order.isPending
                TAB_SELESAI -> order.isCompleted || order.isPendingApproval
                else -> true
            }
        }

        // Type filter
        if (selectedTypeFilter != "ALL") {
            filtered = filtered.filter { order ->
                when (selectedTypeFilter.uppercase()) {
                    "PSB" -> order.isPsbJob
                    "GANGGUAN" -> order.isTicketOrGangguanJob
                    "MAINTENANCE" -> order.isMaintenanceJob
                    "SWAP" -> order.isSwapJob
                    "DISMANTLE" -> order.isDismantleJob
                    "SURVEY" -> order.isSurveyJob
                    else -> order.type?.equals(selectedTypeFilter, ignoreCase = true) == true
                }
            }
        }

        // Priority filter
        if (selectedPriorityFilter != "ALL") {
            filtered = filtered.filter { it.priority?.equals(selectedPriorityFilter, ignoreCase = true) == true }
        }

        // Search query
        if (searchQuery.isNotBlank()) {
            val query = searchQuery.lowercase()
            filtered = filtered.filter { order ->
                order.id.toString().contains(query) ||
                    (order.title?.lowercase()?.contains(query) == true) ||
                    (order.customer?.name?.lowercase()?.contains(query) == true) ||
                    (order.customer?.address?.lowercase()?.contains(query) == true) ||
                    (order.customer?.phone?.contains(query) == true)
            }
        }

        adapter.submitList(filtered)

        if (filtered.isEmpty()) {
            binding.rvWorkOrders.visibility = View.GONE
            binding.layoutEmpty.visibility = View.VISIBLE
            when (activeTab) {
                TAB_AKTIF -> {
                    binding.tvEmptyTitle.text = "Tidak Ada Tugas Aktif"
                    binding.tvEmptySubtitle.text = "Saat ini tidak ada tugas lapangan yang sedang dalam pengerjaan atau ditugaskan."
                }
                TAB_PSB -> {
                    binding.tvEmptyTitle.text = "Tidak Ada Tugas Instalasi"
                    binding.tvEmptySubtitle.text = "Tidak ada tugas Pasang Baru yang aktif untuk Anda saat ini."
                }
                TAB_GANGGUAN -> {
                    binding.tvEmptyTitle.text = "Tidak Ada Tiket Gangguan"
                    binding.tvEmptySubtitle.text = "Tidak ada laporan tiket gangguan pelanggan saat ini."
                }
                TAB_MENUNGGU -> {
                    binding.tvEmptyTitle.text = "Tidak Ada Tugas Menunggu"
                    binding.tvEmptySubtitle.text = "Semua tugas baru sudah ditugaskan ke teknisi."
                }
                TAB_SELESAI -> {
                    binding.tvEmptyTitle.text = "Belum Ada Tugas Selesai"
                    binding.tvEmptySubtitle.text = "Tugas yang telah diselesaikan akan tercatat di sini."
                }
            }
        } else {
            binding.rvWorkOrders.visibility = View.VISIBLE
            binding.layoutEmpty.visibility = View.GONE
        }
    }

    private fun showFilterDialog() {
        val options = arrayOf(
            "Semua Tugas (Tanpa Filter)",
            "📌 Instalasi (PSB) Saja",
            "⚠️ Tiket Gangguan Saja",
            "🔧 Pemeliharaan Saja",
            "🔄 Ganti ONT Saja",
            "🔌 Cabut ONT Saja",
            "🗺️ Survey Coveran Saja",
            "🚨 Prioritas Tinggi / Urgent Saja",
            "⏱️ Prioritas Normal / Rendah"
        )

        MaterialAlertDialogBuilder(this)
            .setTitle("Filter Tugas Lapangan")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        selectedTypeFilter = "ALL"
                        selectedPriorityFilter = "ALL"
                    }
                    1 -> {
                        selectedTypeFilter = "PSB"
                        selectedPriorityFilter = "ALL"
                    }
                    2 -> {
                        selectedTypeFilter = "GANGGUAN"
                        selectedPriorityFilter = "ALL"
                    }
                    3 -> {
                        selectedTypeFilter = "MAINTENANCE"
                        selectedPriorityFilter = "ALL"
                    }
                    4 -> {
                        selectedTypeFilter = "SWAP"
                        selectedPriorityFilter = "ALL"
                    }
                    5 -> {
                        selectedTypeFilter = "DISMANTLE"
                        selectedPriorityFilter = "ALL"
                    }
                    6 -> {
                        selectedTypeFilter = "SURVEY"
                        selectedPriorityFilter = "ALL"
                    }
                    7 -> {
                        selectedPriorityFilter = "urgent"
                    }
                    8 -> {
                        selectedPriorityFilter = "medium"
                    }
                }
                applyFilters()
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    companion object {
        const val TAB_AKTIF = "AKTIF"
        const val TAB_PSB = "PSB"
        const val TAB_GANGGUAN = "GANGGUAN"
        const val TAB_MENUNGGU = "MENUNGGU"
        const val TAB_SELESAI = "SELESAI"
    }
}
