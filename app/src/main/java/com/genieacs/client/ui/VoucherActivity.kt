package com.genieacs.client.ui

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
import com.genieacs.client.data.model.DsBillingVoucherItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityVoucherBinding
import com.genieacs.client.ui.adapter.VoucherAdapter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

class VoucherActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVoucherBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService
    private lateinit var adapter: VoucherAdapter

    private var allVouchers: List<DsBillingVoucherItem> = emptyList()
    private var activeFilter: String = "all"
    private var currentSearch: String = ""
    private var searchJob: Job? = null
    private val currencyFormat = NumberFormat.getIntegerInstance(Locale("id", "ID"))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVoucherBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupToolbar()
        setupRecyclerView()
        setupFilters()
        setupRequestActions()
        loadVouchers()
    }

    private fun setupRequestActions() {
        binding.btnRequestVoucherPill.setOnClickListener {
            showCreateRequestDialog()
        }
        binding.btnRequestHistoryPill.setOnClickListener {
            showRequestHistoryDialog()
        }
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener { finish() }
        binding.btnRefreshVouchers.setOnClickListener { loadVouchers() }
    }

    private fun setupRecyclerView() {
        adapter = VoucherAdapter { voucher ->
            showVoucherDetailDialog(voucher)
        }
        binding.rvVouchers.layoutManager = LinearLayoutManager(this)
        binding.rvVouchers.setHasFixedSize(true)
        binding.rvVouchers.adapter = adapter

        binding.swipeRefreshVouchers.setOnRefreshListener {
            loadVouchers()
        }
    }

    private fun setupFilters() {
        binding.chipGroupStatus.setOnCheckedStateChangeListener { _, checkedIds ->
            if (checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            activeFilter = when (checkedIds.first()) {
                R.id.chipFilterAvailable -> "available"
                R.id.chipFilterUsed -> "used"
                R.id.chipFilterExpired -> "expired"
                else -> "all"
            }
            loadVouchers()
        }

        binding.etSearchVoucher.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim().orEmpty()
                binding.btnClearSearch.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE

                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    delay(350)
                    currentSearch = q
                    loadVouchers()
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnClearSearch.setOnClickListener {
            binding.etSearchVoucher.setText("")
            currentSearch = ""
            loadVouchers()
        }
    }

    private fun loadVouchers() {
        binding.swipeRefreshVouchers.isRefreshing = true

        lifecycleScope.launch {
            val res = api.getVouchers(status = activeFilter, search = currentSearch.ifBlank { null })
            binding.swipeRefreshVouchers.isRefreshing = false

            res.onSuccess { resp ->
                allVouchers = resp.data
                adapter.submitList(resp.data)

                val summary = resp.summary
                binding.tvTotalVoucherRevenue.text = "Rp " + currencyFormat.format(summary.total_commission.toLong())
                binding.tvStatTotalCount.text = "${summary.total_vouchers}"
                binding.tvStatAvailableCount.text = "${summary.available_count}"
                binding.tvStatUsedCount.text = "${summary.used_count}"
                binding.tvStatExpiredCount.text = "${summary.expired_count}"

                binding.layoutEmptyVouchers.visibility = if (resp.data.isEmpty()) View.VISIBLE else View.GONE
            }.onFailure { err ->
                allVouchers = emptyList()
                adapter.submitList(emptyList())
                binding.tvTotalVoucherRevenue.text = "Rp 0"
                binding.tvStatTotalCount.text = "0"
                binding.tvStatAvailableCount.text = "0"
                binding.tvStatUsedCount.text = "0"
                binding.tvStatExpiredCount.text = "0"
                binding.layoutEmptyVouchers.visibility = View.VISIBLE
                Toast.makeText(this@VoucherActivity, "Gagal memuat voucher: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun voucherStatusLabel(raw: String): String = when (raw.lowercase()) {
        "used" -> "Terpakai"
        "expired" -> "Kedaluwarsa"
        else -> "Tersedia"
    }

    private fun showVoucherDetailDialog(voucher: DsBillingVoucherItem) {
        val message = StringBuilder().apply {
            append("• Kode Voucher: ${voucher.code}\n")
            append("• Paket Layanan: ${voucher.service_profile_name}\n")
            append("• Harga Jual: Rp ${currencyFormat.format(voucher.price.toLong())}\n")
            append("• Komisi Reseller: Rp ${currencyFormat.format(voucher.fee_seller.toLong())}\n")
            append("• Status: ${voucherStatusLabel(voucher.status)}\n")
            append("• Masa Aktif: ${voucher.validity_days} Hari\n")
            if (!voucher.activated_at.isNullOrBlank()) append("• Tanggal Aktivasi: ${voucher.activated_at}\n")
            if (!voucher.expires_at.isNullOrBlank()) append("• Kadaluarsa: ${voucher.expires_at}\n")
            if (!voucher.notes.isNullOrBlank()) append("• Catatan: ${voucher.notes}")
        }.toString()

        MaterialAlertDialogBuilder(this)
            .setTitle("Rincian Voucher")
            .setMessage(message)
            .setPositiveButton("Salin Kode") { _, _ ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = android.content.ClipData.newPlainText("Kode Voucher", voucher.code)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(this, "Kode ${voucher.code} disalin ke clipboard", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun showCreateRequestDialog() {
        val loadingDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Memuat Paket Voucher...")
            .setMessage("Sedang mengambil katalog paket voucher aktif...")
            .setCancelable(false)
            .create()
        loadingDialog.show()

        lifecycleScope.launch {
            val res = api.getVoucherPackages()
            loadingDialog.dismiss()

            res.onSuccess { resp ->
                val packages = resp.data
                if (packages.isEmpty()) {
                    MaterialAlertDialogBuilder(this@VoucherActivity)
                        .setTitle("Paket Tidak Tersedia")
                        .setMessage("Saat ini belum ada paket voucher aktif yang tersedia untuk diajukan.")
                        .setPositiveButton("OK", null)
                        .show()
                    return@launch
                }

                val sheet = com.genieacs.client.ui.dialog.CreateVoucherRequestBottomSheet(
                    packages = packages,
                    onRequestSubmitted = {
                        loadVouchers()
                    }
                )
                sheet.show(supportFragmentManager, com.genieacs.client.ui.dialog.CreateVoucherRequestBottomSheet.TAG)
            }.onFailure { err ->
                Toast.makeText(this@VoucherActivity, "Gagal memuat paket: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun submitRequestToServer(packageId: Long, qty: Int, deliveryType: String) {
        val progressDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Mengirim Permintaan...")
            .setMessage("Mohon tunggu sebentar...")
            .setCancelable(false)
            .create()
        progressDialog.show()

        lifecycleScope.launch {
            val res = api.submitVoucherRequest(
                serviceProfileId = packageId,
                quantity = qty,
                deliveryType = deliveryType,
                paymentMethod = "deposit",
                notes = "Diajukan via dsBilling Mobile App"
            )
            progressDialog.dismiss()

            res.onSuccess { resp ->
                val req = resp.data
                MaterialAlertDialogBuilder(this@VoucherActivity)
                    .setTitle("Permintaan Terkirim! 🎉")
                    .setMessage("No. Permintaan: ${req?.request_no ?: "-"}\nJumlah: ${req?.quantity ?: qty} Pcs\nStatus: ${req?.status_label ?: "Menunggu Review"}\n\nAdmin akan segera memproses cetak voucher Anda.")
                    .setPositiveButton("Lihat Riwayat") { _, _ ->
                        showRequestHistoryDialog()
                    }
                    .setNegativeButton("Tutup", null)
                    .show()
            }.onFailure { err ->
                MaterialAlertDialogBuilder(this@VoucherActivity)
                    .setTitle("Gagal Mengajukan")
                    .setMessage(err.message ?: "Terjadi kesalahan pada server.")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
        }
    }

    private fun showRequestHistoryDialog() {
        val loadingDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Memuat Riwayat...")
            .setMessage("Sedang mengambil riwayat permintaan voucher...")
            .setCancelable(false)
            .create()
        loadingDialog.show()

        lifecycleScope.launch {
            val res = api.getVoucherRequests()
            loadingDialog.dismiss()

            res.onSuccess { resp ->
                val requests = resp.data
                if (requests.isEmpty()) {
                    MaterialAlertDialogBuilder(this@VoucherActivity)
                        .setTitle("Riwayat Permintaan")
                        .setMessage("Belum ada riwayat permintaan voucher yang diajukan.")
                        .setPositiveButton("Buat Permintaan") { _, _ ->
                            showCreateRequestDialog()
                        }
                        .setNegativeButton("Tutup", null)
                        .show()
                    return@launch
                }

                val itemsText = requests.map { r ->
                    "• ${r.request_no} (${r.status_label})\n  Paket: ${r.service_profile_name} (${r.quantity} Pcs)\n  Total: Rp ${currencyFormat.format(r.total_amount.toLong())} | ${r.delivery_type_label}\n  Tgl: ${r.created_at ?: "-"}"
                }.toTypedArray()

                MaterialAlertDialogBuilder(this@VoucherActivity)
                    .setTitle("Riwayat Permintaan (${requests.size})")
                    .setItems(itemsText) { _, which ->
                        val selected = requests[which]
                        val detailMsg = StringBuilder().apply {
                            append("No. Request: ${selected.request_no}\n")
                            append("Paket: ${selected.service_profile_name}\n")
                            append("Jumlah: ${selected.quantity} Pcs\n")
                            append("Total Modal: Rp ${currencyFormat.format(selected.total_amount.toLong())}\n")
                            append("Estimasi Margin: Rp ${currencyFormat.format(selected.estimated_profit.toLong())}\n")
                            append("Status: ${selected.status_label.uppercase()}\n")
                            append("Jenis: ${selected.delivery_type_label}\n")
                            append("Metode: ${selected.payment_method.uppercase()}\n")
                            if (!selected.created_at.isNullOrBlank()) append("Diajukan: ${selected.created_at}\n")
                            if (!selected.approved_at.isNullOrBlank()) append("Disetujui: ${selected.approved_at}\n")
                            if (!selected.rejection_reason.isNullOrBlank()) append("Alasan Tolak: ${selected.rejection_reason}\n")
                            if (!selected.notes.isNullOrBlank()) append("Catatan: ${selected.notes}")
                        }.toString()

                        MaterialAlertDialogBuilder(this@VoucherActivity)
                            .setTitle("Rincian Permintaan")
                            .setMessage(detailMsg)
                            .setPositiveButton("Tutup", null)
                            .show()
                    }
                    .setPositiveButton("Tutup", null)
                    .setNeutralButton("+ Minta Baru") { _, _ ->
                        showCreateRequestDialog()
                    }
                    .show()
            }.onFailure { err ->
                Toast.makeText(this@VoucherActivity, "Gagal memuat riwayat: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
