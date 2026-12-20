package com.genieacs.client.ui.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.data.model.DsBillingCustodyItem
import com.genieacs.client.data.model.DsBillingWarehouseItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetInventoryActionBinding
import com.genieacs.client.databinding.BottomSheetInventoryBinding
import com.genieacs.client.databinding.BottomSheetInventoryRequestBinding
import com.genieacs.client.databinding.BottomSheetInventoryReturnBinding
import com.genieacs.client.databinding.BottomSheetInventoryTransferBinding
import com.genieacs.client.ui.adapter.CustodyAdapter
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

class InventoryBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetInventoryBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var adapter: CustodyAdapter
    private var allStock: List<DsBillingCustodyItem> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetInventoryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())

        setupUI()
        setupListeners()
        loadStock()
    }

    private fun setupUI() {
        adapter = CustodyAdapter(
            onTransferClick = { item -> showTransferDialog(item) },
            onReturnClick = { item -> showReturnDialog(item) },
            onItemClick = { item -> showItemDetail(item) }
        )

        binding.rvInventory.layoutManager = LinearLayoutManager(requireContext())
        binding.rvInventory.setHasFixedSize(true)
        binding.rvInventory.adapter = adapter

        binding.swipeRefreshInventory.setOnRefreshListener {
            loadStock()
        }

        val role = prefs.userRole.ifBlank { "Teknisi" }
        binding.tvInventorySubtitle.text = "Stok Pemegang Fisik (Custody) • $role"
    }

    private fun setupListeners() {
        binding.btnCloseInventory.setOnClickListener {
            dismiss()
        }

        binding.btnRequestNewMaterial.setOnClickListener {
            showRequestMaterialDialog()
        }
    }

    private fun loadStock() {
        binding.pbLoadingInventory.visibility = View.VISIBLE
        binding.layoutEmptyInventory.visibility = View.GONE

        val apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        lifecycleScope.launch {
            val res = apiService.getMyStock()
            binding.pbLoadingInventory.visibility = View.GONE
            binding.swipeRefreshInventory.isRefreshing = false

            res.onSuccess { list ->
                allStock = list
                adapter.submitList(list)

                val totalUnits = list.sumOf { it.available_quantity }
                val totalUnitsStr = if (totalUnits % 1.0 == 0.0) totalUnits.toInt().toString() else totalUnits.toString()
                binding.tvSummaryTotalItems.text = "📦 Total: ${list.size} Jenis Barang"
                binding.tvSummaryTotalUnits.text = "Tersedia: $totalUnitsStr Unit/Meter"

                if (list.isEmpty()) {
                    binding.layoutEmptyInventory.visibility = View.VISIBLE
                } else {
                    binding.layoutEmptyInventory.visibility = View.GONE
                }
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal memuat stok: ${err.message}", Toast.LENGTH_LONG).show()
                if (allStock.isEmpty()) {
                    binding.layoutEmptyInventory.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun showItemDetail(item: DsBillingCustodyItem) {
        val qty = if (item.available_quantity % 1.0 == 0.0) item.available_quantity.toInt().toString() else item.available_quantity.toString()
        val bottomSheet = BottomSheetDialog(requireContext())
        val sheetBinding = BottomSheetInventoryActionBinding.inflate(layoutInflater)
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
        val ctx = requireContext()
        val apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        lifecycleScope.launch {
            Toast.makeText(ctx, "Memuat daftar teknisi tujuan...", Toast.LENGTH_SHORT).show()
            val techRes = apiService.getTechnicians()

            techRes.onSuccess { techList ->
                val filteredTechs = techList.filter { it.id != prefs.userId }
                if (filteredTechs.isEmpty()) {
                    Toast.makeText(ctx, "Tidak ada teknisi rekanan di cabang ini", Toast.LENGTH_SHORT).show()
                    return@onSuccess
                }

                val bottomSheet = BottomSheetDialog(ctx)
                val sheetBinding = BottomSheetInventoryTransferBinding.inflate(layoutInflater)
                bottomSheet.setContentView(sheetBinding.root)

                sheetBinding.tvTransferItemName.text = item.item_name
                sheetBinding.tvTransferMaxHint.text = "Maksimal transfer: ${item.available_quantity} ${item.unit}"

                val techNames = filteredTechs.map { "${it.name} (${it.job_title ?: "Teknisi"})" }
                sheetBinding.spinnerTargetTech.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, techNames)

                sheetBinding.btnCloseTransfer.setOnClickListener { bottomSheet.dismiss() }
                sheetBinding.btnCancelTransfer.setOnClickListener { bottomSheet.dismiss() }

                sheetBinding.btnSubmitTransfer.setOnClickListener {
                    val selectedTech = filteredTechs[sheetBinding.spinnerTargetTech.selectedItemPosition]
                    val qty = sheetBinding.etTransferQty.text.toString().toDoubleOrNull() ?: 1.0

                    if (qty <= 0 || qty > item.available_quantity) {
                        Toast.makeText(ctx, "Jumlah tidak valid (maksimal ${item.available_quantity})", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }

                    sheetBinding.btnSubmitTransfer.isEnabled = false
                    sheetBinding.btnSubmitTransfer.text = "Mengirim..."

                    lifecycleScope.launch {
                        val transferRes = apiService.transferCustody(item.id, selectedTech.id, qty, "Serah terima lapangan")
                        transferRes.onSuccess {
                            bottomSheet.dismiss()
                            Toast.makeText(ctx, "Berhasil menyerahkan $qty ${item.unit} kepada ${selectedTech.name}", Toast.LENGTH_SHORT).show()
                            loadStock()
                        }.onFailure { err ->
                            sheetBinding.btnSubmitTransfer.isEnabled = true
                            sheetBinding.btnSubmitTransfer.text = "KIRIM SERAH TERIMA"
                            Toast.makeText(ctx, "Gagal transfer: ${err.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                bottomSheet.show()
            }.onFailure { err ->
                Toast.makeText(ctx, "Gagal memuat teknisi: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showReturnDialog(item: DsBillingCustodyItem) {
        val ctx = requireContext()
        val bottomSheet = BottomSheetDialog(ctx)
        val sheetBinding = BottomSheetInventoryReturnBinding.inflate(layoutInflater)
        bottomSheet.setContentView(sheetBinding.root)

        sheetBinding.tvReturnItemName.text = item.item_name
        sheetBinding.tvReturnMaxHint.text = "Maksimal retur: ${item.available_quantity} ${item.unit}"

        sheetBinding.btnCloseReturn.setOnClickListener { bottomSheet.dismiss() }
        sheetBinding.btnCancelReturn.setOnClickListener { bottomSheet.dismiss() }

        sheetBinding.btnSubmitReturn.setOnClickListener {
            val qty = sheetBinding.etReturnQty.text.toString().toDoubleOrNull() ?: 1.0
            val notes = sheetBinding.etReturnNotes.text.toString().trim()

            if (qty <= 0 || qty > item.available_quantity) {
                Toast.makeText(ctx, "Jumlah tidak valid (maksimal ${item.available_quantity})", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            sheetBinding.btnSubmitReturn.isEnabled = false
            sheetBinding.btnSubmitReturn.text = "Memproses..."

            val apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)
            lifecycleScope.launch {
                val returnRes = apiService.returnMaterial(item.id, qty, "good", notes)
                returnRes.onSuccess {
                    bottomSheet.dismiss()
                    Toast.makeText(ctx, "Pengembalian material berhasil diajukan ke gudang", Toast.LENGTH_SHORT).show()
                    loadStock()
                }.onFailure { err ->
                    sheetBinding.btnSubmitReturn.isEnabled = true
                    sheetBinding.btnSubmitReturn.text = "Retur"
                    Toast.makeText(ctx, "Gagal retur: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        bottomSheet.show()
    }

    private fun showRequestMaterialDialog() {
        val ctx = requireContext()
        val apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        lifecycleScope.launch {
            Toast.makeText(ctx, "Memuat katalog barang gudang...", Toast.LENGTH_SHORT).show()
            val itemsRes = apiService.getWarehouseItems()

            itemsRes.onSuccess { catalog ->
                if (catalog.isEmpty()) {
                    Toast.makeText(ctx, "Tidak ada barang aktif di katalog gudang", Toast.LENGTH_SHORT).show()
                    return@onSuccess
                }

                val bottomSheet = BottomSheetDialog(ctx)
                val sheetBinding = BottomSheetInventoryRequestBinding.inflate(layoutInflater)
                bottomSheet.setContentView(sheetBinding.root)

                val itemLabels = catalog.map {
                    val stkStr = if (it.available_stock % 1.0 == 0.0) it.available_stock.toInt().toString() else it.available_stock.toString()
                    val skuText = if (it.sku.isNotBlank()) " (${it.sku})" else ""
                    if (it.available_stock > 0) {
                        "[READY: $stkStr ${it.unit}] ${it.name}$skuText"
                    } else {
                        "[HABIS: 0 ${it.unit}] ${it.name}$skuText - Restock"
                    }
                }

                var selectedItem: DsBillingWarehouseItem = catalog.first()

                val autocompleteAdapter = ArrayAdapter(
                    ctx,
                    android.R.layout.simple_dropdown_item_1line,
                    itemLabels
                )
                sheetBinding.actvCatalogItem.setAdapter(autocompleteAdapter)

                fun updateFormForSelectedItem(item: DsBillingWarehouseItem) {
                    selectedItem = item
                    val isReady = item.available_stock > 0
                    val stkStr = if (item.available_stock % 1.0 == 0.0) item.available_stock.toInt().toString() else item.available_stock.toString()

                    if (isReady) {
                        sheetBinding.tvRequestSheetTitle.text = "Pengambilan Barang Ready"
                        sheetBinding.tvRequestSheetSubtitle.text = "Ambil fisik barang yang tersedia di gudang cabang"
                        sheetBinding.tvStockStatusHint.text = "🟢 Stok Tersedia: $stkStr ${item.unit} di Gudang Cabang"
                        sheetBinding.tvStockStatusHint.setBackgroundResource(com.genieacs.client.R.drawable.bg_badge_ready)
                        sheetBinding.tvStockStatusHint.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), com.genieacs.client.R.color.badge_success_text))
                        sheetBinding.btnSubmitRequest.text = "Minta Barang"
                        sheetBinding.btnSubmitRequest.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#0284C7"))
                    } else {
                        sheetBinding.tvRequestSheetTitle.text = "Permohonan Pengadaan (Restock)"
                        sheetBinding.tvRequestSheetSubtitle.text = "Stok gudang kosong. Ajukan pembelian baru ke vendor."
                        sheetBinding.tvStockStatusHint.text = "🔴 Stok Gudang Kosong (0 ${item.unit}). Mengajukan Pengadaan Baru."
                        sheetBinding.tvStockStatusHint.setBackgroundResource(com.genieacs.client.R.drawable.bg_badge_warning)
                        sheetBinding.tvStockStatusHint.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(), com.genieacs.client.R.color.badge_warning_text))
                        sheetBinding.btnSubmitRequest.text = "Ajukan Restock"
                        sheetBinding.btnSubmitRequest.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#D97706"))
                    }
                }

                sheetBinding.actvCatalogItem.setText(itemLabels.first(), false)
                updateFormForSelectedItem(selectedItem)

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
                        updateFormForSelectedItem(found)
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
                        Toast.makeText(ctx, "Jumlah permintaan harus lebih dari 0", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }

                    if (!isProcurement && qty > selectedItem.available_stock) {
                        Toast.makeText(ctx, "Jumlah ($qty) melebihi stok yang ada di gudang (${selectedItem.available_stock} ${selectedItem.unit})", Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }

                    sheetBinding.btnSubmitRequest.isEnabled = false
                    sheetBinding.btnSubmitRequest.text = "Mengajukan..."

                    lifecycleScope.launch {
                        val reqRes = apiService.createRequisition(listOf(selectedItem.id to qty), notes, reqType, warehouseId = selectedItem.warehouse_id)
                        reqRes.onSuccess {
                            bottomSheet.dismiss()
                            val successMsg = if (isProcurement) {
                                "Permohonan pengadaan barang (restock) berhasil diajukan ke admin gudang!"
                            } else {
                                "Permintaan pengambilan barang berhasil diajukan ke admin gudang!"
                            }
                            Toast.makeText(ctx, successMsg, Toast.LENGTH_LONG).show()
                            loadStock()
                        }.onFailure { err ->
                            sheetBinding.btnSubmitRequest.isEnabled = true
                            sheetBinding.btnSubmitRequest.text = if (isProcurement) "Ajukan Restock" else "Minta Barang"
                            Toast.makeText(ctx, "Gagal mengajukan permintaan: ${err.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                bottomSheet.show()
            }.onFailure { err ->
                Toast.makeText(ctx, "Gagal memuat katalog: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "InventoryBottomSheet"
    }
}
