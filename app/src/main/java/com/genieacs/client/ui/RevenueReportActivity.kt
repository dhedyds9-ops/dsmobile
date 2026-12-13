package com.genieacs.client.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.util.Pair
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingRevenuePayment
import com.genieacs.client.data.model.DsBillingRevenueSummary
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityRevenueReportBinding
import com.genieacs.client.ui.adapter.TransactionAdapter
import com.google.android.material.button.MaterialButton
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RevenueReportActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRevenueReportBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService
    private lateinit var adapter: TransactionAdapter

    private var currentPeriod: String = "this_month"
    private var currentFilterType: String = "all"
    private var startDate: String? = null
    private var endDate: String? = null
    private var currentSummary: DsBillingRevenueSummary? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRevenueReportBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupToolbar()
        setupFilterChips()
        setupRecyclerView()
        setupCardClicks()
        setupBottomNavigation()
        loadRevenueReport()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnCalendarFilter.setOnClickListener {
            showPeriodFilterDialog()
        }

        binding.swipeRefresh.setOnRefreshListener {
            loadRevenueReport()
        }
    }

    private fun setupFilterChips() {
        binding.chipGroupPeriod.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            when (checkedId) {
                R.id.chipThisMonth -> {
                    currentPeriod = "this_month"
                    startDate = null
                    endDate = null
                    loadRevenueReport()
                }
                R.id.chipToday -> {
                    currentPeriod = "today"
                    startDate = null
                    endDate = null
                    loadRevenueReport()
                }
                R.id.chipThisWeek -> {
                    currentPeriod = "this_week"
                    startDate = null
                    endDate = null
                    loadRevenueReport()
                }
                R.id.chipCustomRange -> {
                    showDateRangePicker()
                }
            }
        }

        binding.chipGroupCategory.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            when (checkedId) {
                R.id.chipFilterAll -> {
                    currentFilterType = "all"
                    loadRevenueReport()
                }
                R.id.chipFilterPelanggan -> {
                    currentFilterType = "pelanggan"
                    loadRevenueReport()
                }
                R.id.chipFilterVoucher -> {
                    currentFilterType = "voucher"
                    loadRevenueReport()
                }
            }
        }
    }

    private fun setupRecyclerView() {
        adapter = TransactionAdapter(
            items = emptyList(),
            onItemClick = { item ->
                showTransactionDetailDialog(item)
            }
        )

        binding.rvTransactions.apply {
            layoutManager = LinearLayoutManager(this@RevenueReportActivity)
            adapter = this@RevenueReportActivity.adapter
        }
    }

    private fun setupCardClicks() {
        binding.cardGrossRevenue.setOnClickListener {
            showGrossRevenueDetailDialog()
        }

        binding.cardNetCommission.setOnClickListener {
            showCommissionDetailDialog()
        }

        binding.cardSetorPusat.setOnClickListener {
            showSetorPusatDetailDialog()
        }

        binding.cardMarginRatio.setOnClickListener {
            showMarginRatioDetailDialog()
        }
    }

    private fun showPeriodFilterDialog() {
        val options = arrayOf(
            "Bulan Ini",
            "Hari Ini",
            "Minggu Ini",
            "Pilih Rentang Tanggal..."
        )

        MaterialAlertDialogBuilder(this)
            .setTitle("📅 Filter Periode")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        binding.chipThisMonth.isChecked = true
                        currentPeriod = "this_month"
                        startDate = null
                        endDate = null
                        loadRevenueReport()
                    }
                    1 -> {
                        binding.chipToday.isChecked = true
                        currentPeriod = "today"
                        startDate = null
                        endDate = null
                        loadRevenueReport()
                    }
                    2 -> {
                        binding.chipThisWeek.isChecked = true
                        currentPeriod = "this_week"
                        startDate = null
                        endDate = null
                        loadRevenueReport()
                    }
                    3 -> {
                        binding.chipCustomRange.isChecked = true
                        showDateRangePicker()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showDateRangePicker() {
        val picker = MaterialDatePicker.Builder.dateRangePicker()
            .setTitleText("Pilih Rentang Tanggal Transaksi")
            .build()

        picker.addOnPositiveButtonClickListener { selection: Pair<Long, Long>? ->
            if (selection != null && selection.first != null && selection.second != null) {
                val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                val start = sdf.format(Date(selection.first!!))
                val end = sdf.format(Date(selection.second!!))
                startDate = start
                endDate = end
                currentPeriod = "custom"
                binding.chipCustomRange.text = "📅 $start s/d $end"
                loadRevenueReport()
            }
        }
        picker.show(supportFragmentManager, "DATE_RANGE_PICKER")
    }

    private fun loadRevenueReport() {
        binding.swipeRefresh.isRefreshing = true

        lifecycleScope.launch {
            val result = api.getRevenueSummary(
                period = currentPeriod,
                filterType = currentFilterType,
                startDate = startDate,
                endDate = endDate
            )
            binding.swipeRefresh.isRefreshing = false

            result.onSuccess { summary ->
                currentSummary = summary
                bindSummaryData(summary)
            }.onFailure { err ->
                Toast.makeText(
                    this@RevenueReportActivity,
                    err.message ?: "Gagal memuat laporan komisi reseller",
                    Toast.LENGTH_SHORT
                ).show()
                binding.layoutEmpty.visibility = View.VISIBLE
            }
        }
    }

    private fun bindSummaryData(summary: DsBillingRevenueSummary) {
        val formatId = NumberFormat.getIntegerInstance(Locale("id", "ID"))

        // 1. Total Penjualan (Omzet)
        val gross = when {
            summary.gross_revenue > 0 -> summary.gross_revenue
            summary.month_income > 0 -> summary.month_income
            else -> summary.paid_total
        }
        binding.tvGrossRevenueAmount.text = "Rp " + formatId.format(gross.toLong())
        binding.tvGrossRevenueSub.text = if (summary.pelanggan_revenue > 0 || summary.voucher_revenue > 0) {
            "Pelanggan: ${formatCompactRupiah(summary.pelanggan_revenue)} • Voucher: ${formatCompactRupiah(summary.voucher_revenue)}"
        } else {
            "Omzet Layanan & Voucher"
        }

        // 2. Komisi Reseller
        val commission = when {
            summary.net_margin > 0 -> summary.net_margin
            summary.reseller_commission > 0 -> summary.reseller_commission
            else -> 0.0
        }
        binding.tvNetCommissionAmount.text = "Rp " + formatId.format(commission.toLong())
        binding.tvNetCommissionSub.text = if (summary.pelanggan_commission > 0 || summary.voucher_commission > 0) {
            "Pelanggan: ${formatCompactRupiah(summary.pelanggan_commission)} • Voucher: ${formatCompactRupiah(summary.voucher_commission)}"
        } else {
            "Hak Bersih Reseller"
        }

        // 3. Setoran Pusat (HPP Pokok)
        val cost = when {
            summary.total_cost > 0 -> summary.total_cost
            summary.setor_pusat > 0 -> summary.setor_pusat
            gross > commission -> gross - commission
            else -> 0.0
        }
        binding.tvSetorPusatAmount.text = "Rp " + formatId.format(cost.toLong())
        binding.tvSetorPusatSub.text = "HPP / Modal Pokok ISP"

        // 4. Rasio Margin & Jumlah Transaksi
        val marginPct = when {
            summary.margin_percentage > 0 -> summary.margin_percentage
            gross > 0 -> (commission / gross) * 100
            else -> 0.0
        }
        binding.tvMarginRatioAmount.text = "${String.format(Locale.US, "%.1f", marginPct)}%"
        binding.tvMarginRatioSub.text = "${summary.paid_count} Transaksi Berhasil"

        // Update Transactions List
        val txList = if (summary.transactions.isNotEmpty()) {
            summary.transactions
        } else {
            summary.recent_payments
        }
        adapter.updateData(txList)
        binding.tvTransactionCountBadge.text = "${txList.size} Transaksi"
        binding.layoutEmpty.visibility = if (txList.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun formatCompactRupiah(amount: Double): String {
        val formatId = NumberFormat.getIntegerInstance(Locale("id", "ID"))
        return when {
            amount >= 1_000_000_000 -> String.format(Locale.US, "Rp %.1f M", amount / 1_000_000_000.0)
            amount >= 1_000_000 -> String.format(Locale.US, "Rp %.1f jt", amount / 1_000_000.0)
            amount >= 1_000 -> String.format(Locale.US, "Rp %.0f rb", amount / 1_000.0)
            else -> "Rp " + formatId.format(amount.toLong())
        }
    }

    private fun showGrossRevenueDetailDialog() {
        val summary = currentSummary ?: return
        val formatId = NumberFormat.getIntegerInstance(Locale("id", "ID"))

        val gross = when {
            summary.gross_revenue > 0 -> summary.gross_revenue
            summary.month_income > 0 -> summary.month_income
            else -> summary.paid_total
        }
        val msg = buildString {
            append("Rincian Total Penjualan / Omzet:\n\n")
            append("• Total Omzet Kotor : Rp ${formatId.format(gross.toLong())}\n")
            append("• Tagihan Pelanggan : Rp ${formatId.format(summary.pelanggan_revenue.toLong())}\n")
            append("• Penjualan Voucher : Rp ${formatId.format(summary.voucher_revenue.toLong())}\n")
            append("• Jumlah Transaksi  : ${summary.paid_count} transaksi lunas\n")
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("💰 Total Penjualan (Omzet)")
            .setMessage(msg)
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun showCommissionDetailDialog() {
        val summary = currentSummary ?: return
        val formatId = NumberFormat.getIntegerInstance(Locale("id", "ID"))

        val commission = when {
            summary.net_margin > 0 -> summary.net_margin
            summary.reseller_commission > 0 -> summary.reseller_commission
            else -> 0.0
        }
        val msg = buildString {
            append("Rincian Komisi Bersih Reseller:\n\n")
            append("• Total Komisi Reseller : Rp ${formatId.format(commission.toLong())}\n")
            append("• Komisi Pelanggan      : Rp ${formatId.format(summary.pelanggan_commission.toLong())}\n")
            append("• Komisi Voucher WiFi   : Rp ${formatId.format(summary.voucher_commission.toLong())}\n")
            append("• Margin Persentase     : ${String.format(Locale.US, "%.1f", summary.margin_percentage)}%\n")
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("💼 Komisi Reseller")
            .setMessage(msg)
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun showSetorPusatDetailDialog() {
        val summary = currentSummary ?: return
        val formatId = NumberFormat.getIntegerInstance(Locale("id", "ID"))

        val cost = when {
            summary.total_cost > 0 -> summary.total_cost
            summary.setor_pusat > 0 -> summary.setor_pusat
            else -> 0.0
        }
        val msg = buildString {
            append("Rincian Setoran ke Kantor Pusat:\n\n")
            append("• Setoran ke Pusat (HPP) : Rp ${formatId.format(cost.toLong())}\n")
            append("• Formula Perhitungan    : Omzet Penjualan dikurangi Komisi Reseller\n")
            append("• Status Settlement       : Otomatis tercatat di ledger sistem pusat dsBilling\n")
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("🏢 Setoran ke Pusat (HPP)")
            .setMessage(msg)
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun showMarginRatioDetailDialog() {
        val summary = currentSummary ?: return
        val msg = buildString {
            append("Rincian Rasio Margin:\n\n")
            append("• Rasio Margin Rata-rata : ${String.format(Locale.US, "%.1f", summary.margin_percentage)}%\n")
            append("• Transaksi Berhasil    : ${summary.paid_count} transaksi\n")
            append("• Pertumbuhan Periode   : ${summary.growth_percentage}%\n")
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("📊 Rasio Margin & Pertumbuhan")
            .setMessage(msg)
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun showTransactionDetailDialog(item: DsBillingRevenuePayment) {
        val formatId = NumberFormat.getIntegerInstance(Locale("id", "ID"))
        val isExpense = item.type.equals("expense", true)
        val transactionAmount = if (item.harga_ppn != null && item.harga_ppn > 0) item.harga_ppn else item.amount
        val nominalFormatted = (if (isExpense) "- Rp " else "+ Rp ") + formatId.format(transactionAmount.toLong())

        val customerName = item.customer_name?.takeIf { it.isNotBlank() }
            ?: item.title?.takeIf { it.isNotBlank() }
            ?: if (isExpense) "Biaya Operasional" else "Pembayaran Pelanggan"
        val refNo = item.reference_number?.takeIf { it.isNotBlank() } ?: "INV-${item.id ?: "-"}"
        val sType = item.service_type?.uppercase() ?: if (item.package_name?.contains("voucher", true) == true) "VOUCHER" else "PPPOE"
        val pkg = item.package_name ?: item.subtitle ?: "Layanan Internet"

        val dialogView = layoutInflater.inflate(R.layout.dialog_revenue_receipt_detail, null)
        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(dialogView)
            window?.setBackgroundDrawableResource(android.R.color.transparent)
            window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.92).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val tvDetailTitle = dialogView.findViewById<TextView>(R.id.tvDetailTitle)
        val badgeDetailStatus = dialogView.findViewById<FrameLayout>(R.id.badgeDetailStatus)
        val ivDetailStatusIcon = dialogView.findViewById<ImageView>(R.id.ivDetailStatusIcon)
        val btnCloseReceiptDetail = dialogView.findViewById<FrameLayout>(R.id.btnCloseReceiptDetail)
        val tvDetailCategory = dialogView.findViewById<TextView>(R.id.tvDetailCategory)
        val tvDetailDescription = dialogView.findViewById<TextView>(R.id.tvDetailDescription)
        val tvDetailReferenceNo = dialogView.findViewById<TextView>(R.id.tvDetailReferenceNo)
        val tvDetailAmount = dialogView.findViewById<TextView>(R.id.tvDetailAmount)
        val tvDetailMethod = dialogView.findViewById<TextView>(R.id.tvDetailMethod)
        val tvDetailDate = dialogView.findViewById<TextView>(R.id.tvDetailDate)
        val tvDetailStatusBadge = dialogView.findViewById<TextView>(R.id.tvDetailStatusBadge)
        val tvDetailInfoNotice = dialogView.findViewById<TextView>(R.id.tvDetailInfoNotice)
        val btnDetailClose = dialogView.findViewById<MaterialButton>(R.id.btnDetailClose)

        if (isExpense) {
            tvDetailTitle.text = "Detail Pengeluaran"
            badgeDetailStatus.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#EF4444"))
            ivDetailStatusIcon.setImageResource(R.drawable.ic_trend_up)
            ivDetailStatusIcon.rotation = 180f
            tvDetailStatusBadge.text = "✔ PENGELUARAN SAH"
            tvDetailStatusBadge.setBackgroundResource(R.drawable.bg_pill_danger)
            tvDetailStatusBadge.setTextColor(Color.parseColor("#991B1B"))
            tvDetailInfoNotice.text = "Pengeluaran kas operasional telah tercatat di ledger."
        } else {
            tvDetailTitle.text = "Rincian Transaksi Komisi"
            badgeDetailStatus.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#22C55E"))
            ivDetailStatusIcon.setImageResource(R.drawable.ic_check_circle)
            ivDetailStatusIcon.rotation = 0f
            tvDetailStatusBadge.text = "✔ LUNAS (PAID)"
            tvDetailStatusBadge.setBackgroundResource(R.drawable.bg_pill_success)
            tvDetailStatusBadge.setTextColor(Color.parseColor("#166534"))

            val feeVal = item.fee_seller ?: 0.0
            val profitVal = item.profit ?: (transactionAmount - feeVal)
            tvDetailInfoNotice.text = "• Nilai Omzet: Rp ${formatId.format(transactionAmount.toLong())}\n• Komisi Reseller: Rp ${formatId.format(feeVal.toLong())}\n• Setor ke Pusat: Rp ${formatId.format(profitVal.toLong())}"
        }

        tvDetailCategory.text = "$sType • $pkg"
        tvDetailDescription.text = if (!item.customer_id.isNullOrBlank()) "$customerName (ID: ${item.customer_id})" else customerName
        tvDetailReferenceNo.text = refNo
        tvDetailAmount.text = nominalFormatted
        tvDetailMethod.text = item.method?.uppercase() ?: "CASH / KASIR"
        tvDetailDate.text = item.paid_at ?: "Hari ini"

        btnCloseReceiptDetail.setOnClickListener { dialog.dismiss() }
        btnDetailClose.setOnClickListener { dialog.dismiss() }

        dialog.show()
    }

    private fun setupBottomNavigation() {
        binding.bottomNavigation.selectedItemId = R.id.nav_home
        binding.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> {
                    finish()
                    true
                }
                R.id.nav_devices -> {
                    startActivity(Intent(this, DeviceActivity::class.java))
                    false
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
}
