package com.genieacs.client.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingCustodyItem
import com.genieacs.client.data.model.DsBillingWarehouseItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityInventoryBinding
import com.genieacs.client.databinding.BottomSheetInventoryActionBinding
import com.genieacs.client.databinding.BottomSheetInventoryRequestBinding
import com.genieacs.client.databinding.BottomSheetInventoryReturnBinding
import com.genieacs.client.databinding.BottomSheetInventoryTransferBinding
import com.genieacs.client.ui.adapter.InventoryM3Adapter
import com.genieacs.client.ui.adapter.WarehouseCatalogAdapter
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.launch

class InventoryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityInventoryBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService
    private lateinit var custodyAdapter: InventoryM3Adapter
    private lateinit var warehouseAdapter: WarehouseCatalogAdapter

    private var allStock: List<DsBillingCustodyItem> = emptyList()
    private var warehouseCatalog: List<DsBillingWarehouseItem> = emptyList()
    private var activeTab: String = TAB_STOK_SAYA

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityInventoryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val statusBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            binding.root.setPadding(0, statusBars.top, 0, 0)
            val density = resources.displayMetrics.density
            val basePadding = (16 * density).toInt()
            binding.layoutBottomAction.setPadding(basePadding, basePadding, basePadding, basePadding + navBars.bottom)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupToolbar()
        setupTabs()
        setupSearch()
        setupRecyclerViews()
        loadStock()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnPengambilanBarang.setOnClickListener {
            showRequestMaterialDialog()
        }
    }

    private fun setupTabs() {
        binding.tabStokSaya.setOnClickListener {
            selectTab(TAB_STOK_SAYA)
        }

        binding.tabPermintaan.setOnClickListener {
            selectTab(TAB_PERMINTAAN)
        }
    }

    private fun setupSearch() {
        binding.etSearchInventory.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim() ?: ""
                binding.btnClearSearch.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
                applyFilter(query)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnClearSearch.setOnClickListener {
            binding.etSearchInventory.text?.clear()
        }
    }

    private fun setupRecyclerViews() {
        custodyAdapter = InventoryM3Adapter { item ->
            showItemActionDialog(item)
        }

        warehouseAdapter = WarehouseCatalogAdapter { item ->
            showRequestMaterialDialog(item)
        }

        binding.rvInventory.layoutManager = LinearLayoutManager(this)
        binding.rvInventory.setHasFixedSize(true)
        binding.rvInventory.adapter = custodyAdapter

        binding.swipeRefresh.setOnRefreshListener {
            if (activeTab == TAB_STOK_SAYA) {
                loadStock()
            } else {
                loadWarehouseCatalog()
            }
        }
    }

    private fun selectTab(tab: String) {
        activeTab = tab

        val primaryBlue = Color.parseColor("#0284C7")
        val slateBg = Color.parseColor("#F1F5F9")
        val whiteColor = Color.WHITE
        val slateText = Color.parseColor("#475569")

        binding.tabStokSaya.backgroundTintList = ColorStateList.valueOf(if (tab == TAB_STOK_SAYA) primaryBlue else slateBg)
        binding.tabStokSaya.setTextColor(if (tab == TAB_STOK_SAYA) whiteColor else slateText)

        binding.tabPermintaan.backgroundTintList = ColorStateList.valueOf(if (tab == TAB_PERMINTAAN) primaryBlue else slateBg)
        binding.tabPermintaan.setTextColor(if (tab == TAB_PERMINTAAN) whiteColor else slateText)

        val query = binding.etSearchInventory.text?.toString()?.trim() ?: ""

        if (tab == TAB_STOK_SAYA) {
            binding.rvInventory.adapter = custodyAdapter
            binding.tvSectionTitle.text = "Stok Tangan Teknisi"
            binding.btnPengambilanBarang.text = "Permintaan Material"
            if (allStock.isEmpty()) {
                loadStock()
            } else {
                applyFilter(query)
            }
        } else {
            binding.rvInventory.adapter = warehouseAdapter
            binding.tvSectionTitle.text = "Katalog Material (Gudang Cabang)"
            binding.btnPengambilanBarang.text = "Permintaan Material"
            if (warehouseCatalog.isEmpty()) {
                loadWarehouseCatalog()
            } else {
                applyFilter(query)
            }
        }
    }

    private fun applyFilter(query: String) {
        if (activeTab == TAB_STOK_SAYA) {
            val filtered = if (query.isEmpty()) {
                allStock
            } else {
                allStock.filter {
                    it.item_name.contains(query, ignoreCase = true) ||
                    it.sku.contains(query, ignoreCase = true) ||
                    it.category.contains(query, ignoreCase = true)
                }
            }
            custodyAdapter.submitList(filtered)
            binding.tvSectionCount.text = "${filtered.size} item"

            if (filtered.isEmpty()) {
                binding.rvInventory.visibility = View.GONE
                binding.layoutEmpty.visibility = View.VISIBLE
                binding.tvEmptyTitle.text = if (query.isEmpty()) "Belum Ada Stok Tangan" else "Material Tidak Ditemukan"
                binding.tvEmptySubtitle.text = if (query.isEmpty()) {
                    "Gunakan tombol Permintaan Material di bawah untuk mengajukan permohonan material ke gudang cabang."
                } else {
                    "Tidak ada stok tangan yang cocok dengan kata kunci '$query'."
                }
            } else {
                binding.rvInventory.visibility = View.VISIBLE
                binding.layoutEmpty.visibility = View.GONE
            }
        } else {
            val filtered = if (query.isEmpty()) {
                warehouseCatalog
            } else {
                warehouseCatalog.filter {
                    it.name.contains(query, ignoreCase = true) ||
                    it.sku.contains(query, ignoreCase = true) ||
                    it.category.contains(query, ignoreCase = true)
                }
            }
            warehouseAdapter.submitList(filtered)
            binding.tvSectionCount.text = "${filtered.size} item"

            if (filtered.isEmpty()) {
                binding.rvInventory.visibility = View.GONE
                binding.layoutEmpty.visibility = View.VISIBLE
                binding.tvEmptyTitle.text = if (query.isEmpty()) "Katalog Material Kosong" else "Barang Tidak Ditemukan"
                binding.tvEmptySubtitle.text = if (query.isEmpty()) {
                    "Belum ada data barang di katalog material gudang cabang."
                } else {
                    "Tidak ada barang katalog material yang cocok dengan kata kunci '$query'."
                }
            } else {
                binding.rvInventory.visibility = View.VISIBLE
                binding.layoutEmpty.visibility = View.GONE
            }
        }
    }

    private fun loadStock() {
        binding.swipeRefresh.isRefreshing = true

        lifecycleScope.launch {
            val res = api.getMyStock()
            binding.swipeRefresh.isRefreshing = false

            res.onSuccess { stockList ->
                allStock = stockList
                if (activeTab == TAB_STOK_SAYA) {
                    val query = binding.etSearchInventory.text?.toString()?.trim() ?: ""
                    applyFilter(query)
                }
            }.onFailure { err ->
                allStock = emptyList()
                if (activeTab == TAB_STOK_SAYA) {
                    applyFilter("")
                }
                Toast.makeText(this@InventoryActivity, "Gagal memuat inventaris: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadWarehouseCatalog() {
        binding.swipeRefresh.isRefreshing = true

        lifecycleScope.launch {
            val res = api.getWarehouseItems()
            binding.swipeRefresh.isRefreshing = false

            res.onSuccess { catalog ->
                warehouseCatalog = catalog
                if (activeTab == TAB_PERMINTAAN) {
                    val query = binding.etSearchInventory.text?.toString()?.trim() ?: ""
                    applyFilter(query)
                }
            }.onFailure { err ->
                warehouseCatalog = emptyList()
                if (activeTab == TAB_PERMINTAAN) {
                    applyFilter("")
                }
                Toast.makeText(this@InventoryActivity, "Gagal memuat katalog gudang: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showItemActionDialog(item: DsBillingCustodyItem) {
        val qty = if (item.available_quantity % 1.0 == 0.0) item.available_quantity.toInt().toString() else item.available_quantity.toString()
        val bottomSheet = BottomSheetDialog(this)
        val sheetBinding = BottomSheetInventoryActionBinding.inflate(LayoutInflater.from(this))
        bottomSheet.setContentView(sheetBinding.root)

        sheetBinding.tvItemName.text = item.item_name
        sheetBinding.tvStockAvailable.text = "$qty ${item.unit}"
        sheetBinding.tvSku.text = item.sku.ifBlank { "-" }
        sheetBinding.tvCategory.text = item.category.ifBlank { "Material Operasional" }

        sheetBinding.btnCloseSheet.setOnClickListener {
            bottomSheet.dismiss()
        }
        sheetBinding.btnDismissSheet.setOnClickListener {
            bottomSheet.dismiss()
        }

        sheetBinding.btnTransferMaterial.setOnClickListener {
            bottomSheet.dismiss()
            showTransferDialog(item)
        }

        sheetBinding.btnReturnMaterial.setOnClickListener {
            bottomSheet.dismiss()
            showReturnDialog(item)
        }

        bottomSheet.show()
    }

    private fun showTransferDialog(item: DsBillingCustodyItem) {
        lifecycleScope.launch {
            val techRes = api.getTechnicians()
            techRes.onSuccess { techList ->
                val filteredTechs = techList.filter { it.id != prefs.userId }
                if (filteredTechs.isEmpty()) {
                    Toast.makeText(this@InventoryActivity, "Tidak ada rekan teknisi lain di cabang ini", Toast.LENGTH_SHORT).show()
                    return@onSuccess
                }

                val bottomSheet = BottomSheetDialog(this@InventoryActivity)
                val sheetBinding = BottomSheetInventoryTransferBinding.inflate(LayoutInflater.from(this@InventoryActivity))
                bottomSheet.setContentView(sheetBinding.root)

                sheetBinding.tvTransferItemName.text = item.item_name
                sheetBinding.tvTransferMaxHint.text = "Maksimal transfer: ${item.available_quantity} ${item.unit}"

                val techNames = filteredTechs.map { "${it.name} (${it.job_title ?: "Teknisi"})" }
                sheetBinding.spinnerTargetTech.adapter = ArrayAdapter(this@InventoryActivity, android.R.layout.simple_spinner_dropdown_item, techNames)

                sheetBinding.btnCloseTransfer.setOnClickListener { bottomSheet.dismiss() }
                sheetBinding.btnCancelTransfer.setOnClickListener { bottomSheet.dismiss() }

                sheetBinding.btnSubmitTransfer.setOnClickListener {
                    val selectedTech = filteredTechs[sheetBinding.spinnerTargetTech.selectedItemPosition]
                    val qty = sheetBinding.etTransferQty.text.toString().toDoubleOrNull() ?: 1.0

                    if (qty <= 0 || qty > item.available_quantity) {
                        Toast.makeText(this@InventoryActivity, "Jumlah tidak valid (maksimal ${item.available_quantity})", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }

                    sheetBinding.btnSubmitTransfer.isEnabled = false
                    sheetBinding.btnSubmitTransfer.text = "Mengirim..."

                    lifecycleScope.launch {
                        val res = api.transferCustody(item.id, selectedTech.id, qty, "Serah terima lapangan")
                        res.onSuccess {
                            bottomSheet.dismiss()
                            Toast.makeText(this@InventoryActivity, "Berhasil menyerahkan material ke ${selectedTech.name}", Toast.LENGTH_SHORT).show()
                            loadStock()
                        }.onFailure { err ->
                            sheetBinding.btnSubmitTransfer.isEnabled = true
                            sheetBinding.btnSubmitTransfer.text = "KIRIM SERAH TERIMA"
                            Toast.makeText(this@InventoryActivity, "Gagal: ${err.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                bottomSheet.show()
            }.onFailure { err ->
                Toast.makeText(this@InventoryActivity, "Gagal memuat teknisi: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showReturnDialog(item: DsBillingCustodyItem) {
        val bottomSheet = BottomSheetDialog(this)
        val sheetBinding = BottomSheetInventoryReturnBinding.inflate(LayoutInflater.from(this))
        bottomSheet.setContentView(sheetBinding.root)

        sheetBinding.tvReturnItemName.text = item.item_name
        sheetBinding.tvReturnMaxHint.text = "Maksimal retur: ${item.available_quantity} ${item.unit}"

        sheetBinding.btnCloseReturn.setOnClickListener { bottomSheet.dismiss() }
        sheetBinding.btnCancelReturn.setOnClickListener { bottomSheet.dismiss() }

        sheetBinding.btnSubmitReturn.setOnClickListener {
            val qty = sheetBinding.etReturnQty.text.toString().toDoubleOrNull() ?: 1.0
            val notes = sheetBinding.etReturnNotes.text.toString().trim()

            if (qty <= 0 || qty > item.available_quantity) {
                Toast.makeText(this@InventoryActivity, "Jumlah tidak valid (maksimal ${item.available_quantity})", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            sheetBinding.btnSubmitReturn.isEnabled = false
            sheetBinding.btnSubmitReturn.text = "Memproses..."

            lifecycleScope.launch {
                val res = api.returnMaterial(item.id, qty, "good", notes)
                res.onSuccess {
                    bottomSheet.dismiss()
                    Toast.makeText(this@InventoryActivity, "Pengembalian material berhasil diajukan ke gudang!", Toast.LENGTH_SHORT).show()
                    loadStock()
                }.onFailure { err ->
                    sheetBinding.btnSubmitReturn.isEnabled = true
                    sheetBinding.btnSubmitReturn.text = "Retur"
                    Toast.makeText(this@InventoryActivity, "Gagal retur: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        bottomSheet.show()
    }

    fun showRequestMaterialDialog(preselectedItem: DsBillingWarehouseItem? = null) {
        lifecycleScope.launch {
            val catalog = if (warehouseCatalog.isNotEmpty()) {
                warehouseCatalog
            } else {
                val itemsRes = api.getWarehouseItems()
                itemsRes.getOrNull() ?: emptyList()
            }

            if (catalog.isEmpty()) {
                Toast.makeText(this@InventoryActivity, "Tidak ada stok barang di katalog gudang", Toast.LENGTH_SHORT).show()
                return@launch
            }
            warehouseCatalog = catalog

            val bottomSheet = BottomSheetDialog(this@InventoryActivity)
            val sheetBinding = BottomSheetInventoryRequestBinding.inflate(LayoutInflater.from(this@InventoryActivity))
            bottomSheet.setContentView(sheetBinding.root)

            var selectedItem: DsBillingWarehouseItem = preselectedItem ?: catalog.first()

            val itemLabels = catalog.map {
                val stkStr = if (it.available_stock % 1.0 == 0.0) it.available_stock.toInt().toString() else it.available_stock.toString()
                val skuText = if (it.sku.isNotBlank()) " (${it.sku})" else ""
                if (it.available_stock > 0) {
                    "[READY: $stkStr ${it.unit}] ${it.name}$skuText"
                } else {
                    "[HABIS: 0 ${it.unit}] ${it.name}$skuText - Restock"
                }
            }

            val autocompleteAdapter = ArrayAdapter(
                this@InventoryActivity,
                android.R.layout.simple_dropdown_item_1line,
                itemLabels
            )
            sheetBinding.actvCatalogItem.setAdapter(autocompleteAdapter)

            fun updateForm(item: DsBillingWarehouseItem) {
                selectedItem = item
                val isReady = item.available_stock > 0
                val stkStr = if (item.available_stock % 1.0 == 0.0) item.available_stock.toInt().toString() else item.available_stock.toString()

                if (isReady) {
                    sheetBinding.tvRequestSheetTitle.text = "Pengambilan Barang Ready"
                    sheetBinding.tvRequestSheetSubtitle.text = "Ambil fisik barang yang tersedia di gudang cabang"
                    sheetBinding.tvStockStatusHint.text = "🟢 Stok Tersedia: $stkStr ${item.unit} di Gudang Cabang"
                    sheetBinding.tvStockStatusHint.setBackgroundResource(R.drawable.bg_badge_ready)
                    sheetBinding.tvStockStatusHint.setTextColor(Color.parseColor("#065F46"))
                    sheetBinding.btnSubmitRequest.text = "Minta Barang"
                    sheetBinding.btnSubmitRequest.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#0284C7"))
                } else {
                    sheetBinding.tvRequestSheetTitle.text = "Permohonan Pengadaan (Restock)"
                    sheetBinding.tvRequestSheetSubtitle.text = "Stok gudang kosong. Ajukan pembelian baru ke vendor."
                    sheetBinding.tvStockStatusHint.text = "🔴 Stok Gudang Kosong (0 ${item.unit}). Mengajukan Pengadaan Baru."
                    sheetBinding.tvStockStatusHint.setBackgroundResource(R.drawable.bg_badge_warning)
                    sheetBinding.tvStockStatusHint.setTextColor(Color.parseColor("#92400E"))
                    sheetBinding.btnSubmitRequest.text = "Ajukan Restock"
                    sheetBinding.btnSubmitRequest.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#D97706"))
                }
            }

            val initialIdx = catalog.indexOfFirst { it.id == selectedItem.id }.coerceAtLeast(0)
            sheetBinding.actvCatalogItem.setText(itemLabels[initialIdx], false)
            updateForm(catalog[initialIdx])

            sheetBinding.actvCatalogItem.setOnItemClickListener { _, _, position, _ ->
                val clickedLabel = sheetBinding.actvCatalogItem.adapter.getItem(position) as? String
                val found = catalog.find {
                    val stkStr = if (it.available_stock % 1.0 == 0.0) it.available_stock.toInt().toString() else it.available_stock.toString()
                    val skuText = if (it.sku.isNotBlank()) " (${it.sku})" else ""
                    val expectedReady = "[READY: $stkStr ${it.unit}] ${it.name}$skuText"
                    val expectedHabis = "[HABIS: 0 ${it.unit}] ${it.name}$skuText - Restock"
                    clickedLabel == expectedReady || clickedLabel == expectedHabis || clickedLabel == it.name
                }
                if (found != null) {
                    updateForm(found)
                }
            }

            sheetBinding.actvCatalogItem.setOnClickListener {
                sheetBinding.actvCatalogItem.showDropDown()
            }

            sheetBinding.btnCloseRequest.setOnClickListener { bottomSheet.dismiss() }
            sheetBinding.btnCancelRequest.setOnClickListener { bottomSheet.dismiss() }

            sheetBinding.btnSubmitRequest.setOnClickListener {
                val qty = sheetBinding.etRequestQty.text.toString().toDoubleOrNull() ?: 1.0
                val notes = sheetBinding.etRequestNotes.text.toString().trim()
                val isProcurement = selectedItem.available_stock <= 0
                val reqType = if (isProcurement) "procurement_request" else "dispatch_request"

                if (qty <= 0) {
                    Toast.makeText(this@InventoryActivity, "Jumlah permintaan tidak valid", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                if (!isProcurement && qty > selectedItem.available_stock) {
                    Toast.makeText(
                        this@InventoryActivity,
                        "Jumlah ($qty) melebihi stok yang ada di gudang (${selectedItem.available_stock} ${selectedItem.unit})",
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnClickListener
                }

                sheetBinding.btnSubmitRequest.isEnabled = false
                sheetBinding.btnSubmitRequest.text = "Mengirim..."

                lifecycleScope.launch {
                    val reqRes = api.createRequisition(listOf(selectedItem.id to qty), notes, reqType, warehouseId = selectedItem.warehouse_id)
                    reqRes.onSuccess {
                        bottomSheet.dismiss()
                        val successMsg = if (isProcurement) {
                            "Permohonan pengadaan barang (restock) berhasil diajukan ke admin gudang!"
                        } else {
                            "Permintaan pengambilan barang berhasil dikirim ke admin gudang!"
                        }
                        Toast.makeText(this@InventoryActivity, successMsg, Toast.LENGTH_LONG).show()
                        if (activeTab == TAB_STOK_SAYA) {
                            loadStock()
                        } else {
                            loadWarehouseCatalog()
                        }
                    }.onFailure { err ->
                        sheetBinding.btnSubmitRequest.isEnabled = true
                        sheetBinding.btnSubmitRequest.text = if (isProcurement) "Ajukan Restock" else "Minta Barang"
                        Toast.makeText(this@InventoryActivity, "Gagal: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            bottomSheet.show()
        }
    }

    companion object {
        const val TAB_STOK_SAYA = "STOK_SAYA"
        const val TAB_PERMINTAAN = "PERMINTAAN"
    }
}
