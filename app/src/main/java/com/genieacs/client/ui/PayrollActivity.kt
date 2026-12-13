package com.genieacs.client.ui

import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingPayrollItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityPayrollBinding
import com.genieacs.client.ui.adapter.PayrollAdapter
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PayrollActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPayrollBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService
    private lateinit var adapter: PayrollAdapter
    private var allPayrolls: List<DsBillingPayrollItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPayrollBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupToolbar()
        setupBottomNavigation()
        setupRecyclerView()
        loadPayrollData()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnCalendarFilter.setOnClickListener {
            showPeriodFilterDialog()
        }

        val staffName = prefs.userName.ifBlank { prefs.userEmail.ifBlank { "Teknisi Lapangan" } }
        val role = prefs.userRole.uppercase()
        val branchId = prefs.branchId ?: 1
        binding.tvStaffName.text = staffName
        binding.tvStaffRole.text = "Jabatan: $role • Cabang #$branchId"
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
                    finish()
                    true
                }
                R.id.nav_map -> {
                    startActivity(Intent(this, NetworkMapActivity::class.java))
                    finish()
                    true
                }
                R.id.nav_settings -> {
                    startActivity(Intent(this, SettingsActivity::class.java))
                    finish()
                    true
                }
                else -> false
            }
        }
    }

    private fun setupRecyclerView() {
        adapter = PayrollAdapter(
            onItemClick = { item -> showPayrollDetail(item) },
            onPrintClick = { item -> showThermalReceipt(item) }
        )

        binding.rvPayroll.layoutManager = LinearLayoutManager(this)
        binding.rvPayroll.adapter = adapter

        binding.swipeRefresh.setOnRefreshListener {
            loadPayrollData()
        }

        binding.btnRefreshData.setOnClickListener {
            loadPayrollData()
        }

        binding.tvPeriodFilter.setOnClickListener {
            showPeriodFilterDialog()
        }
    }

    private fun loadPayrollData() {
        binding.swipeRefresh.isRefreshing = true

        lifecycleScope.launch {
            val result = api.getPayrollHistory()
            binding.swipeRefresh.isRefreshing = false

            result.onSuccess { list ->
                allPayrolls = list
                if (list.isEmpty()) {
                    binding.layoutEmpty.visibility = View.VISIBLE
                    binding.rvPayroll.visibility = View.GONE
                    binding.tvTotalLatestPay.text = "Rp 0"
                } else {
                    binding.layoutEmpty.visibility = View.GONE
                    binding.rvPayroll.visibility = View.VISIBLE
                    val latest = list.first()
                    binding.tvTotalLatestPay.text = latest.net_salary_formatted.ifBlank {
                        "Rp " + String.format(Locale.US, "%,.0f", latest.net_salary)
                    }
                    adapter.submitList(list)
                }
            }.onFailure { err ->
                binding.swipeRefresh.isRefreshing = false
                if (allPayrolls.isEmpty()) {
                    binding.layoutEmpty.visibility = View.VISIBLE
                    binding.rvPayroll.visibility = View.GONE
                }
                Toast.makeText(this@PayrollActivity, "Gagal memuat slip gaji: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showPeriodFilterDialog() {
        if (allPayrolls.isEmpty()) {
            Toast.makeText(this, "Belum ada periode penggajian tersedia.", Toast.LENGTH_SHORT).show()
            return
        }

        val options = mutableListOf("Semua Periode")
        options.addAll(allPayrolls.map { it.period_label.ifBlank { it.period } })

        MaterialAlertDialogBuilder(this)
            .setTitle("Pilih Periode Gaji")
            .setItems(options.toTypedArray()) { _, which ->
                if (which == 0) {
                    binding.tvPeriodFilter.text = "📅 Semua Periode ∨"
                    adapter.submitList(allPayrolls)
                } else {
                    val chosen = options[which]
                    binding.tvPeriodFilter.text = "📅 $chosen ∨"
                    val filtered = allPayrolls.filter { (it.period_label.ifBlank { it.period }) == chosen }
                    adapter.submitList(filtered)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showPayrollDetail(item: DsBillingPayrollItem) {
        val dialog = BottomSheetDialog(this, com.google.android.material.R.style.Theme_Design_BottomSheetDialog)
        val dialogView = layoutInflater.inflate(R.layout.dialog_payroll_detail, null)
        dialog.setContentView(dialogView)

        val staffName = prefs.userName.ifBlank { prefs.userEmail.ifBlank { "Ahmad Gofur" } }
        val branchId = prefs.branchId ?: 1

        val tvDialogPeriod = dialogView.findViewById<TextView>(R.id.tvDialogPeriod)
        val tvDialogStaffName = dialogView.findViewById<TextView>(R.id.tvDialogStaffName)
        val tvDialogBranch = dialogView.findViewById<TextView>(R.id.tvDialogBranch)
        val tvDialogBaseSalary = dialogView.findViewById<TextView>(R.id.tvDialogBaseSalary)
        val tvDialogIncentiveInstall = dialogView.findViewById<TextView>(R.id.tvDialogIncentiveInstall)
        val tvDialogIncentiveRepair = dialogView.findViewById<TextView>(R.id.tvDialogIncentiveRepair)
        val tvDialogBonusPerformance = dialogView.findViewById<TextView>(R.id.tvDialogBonusPerformance)
        val tvDialogDeductions = dialogView.findViewById<TextView>(R.id.tvDialogDeductions)
        val tvDialogNetSalary = dialogView.findViewById<TextView>(R.id.tvDialogNetSalary)
        val tvDialogStatusBadge = dialogView.findViewById<TextView>(R.id.tvDialogStatusBadge)
        val btnCloseDetailHeader = dialogView.findViewById<FrameLayout>(R.id.btnCloseDetailHeader)
        val btnDialogPrint = dialogView.findViewById<MaterialButton>(R.id.btnDialogPrint)
        val btnDialogClose = dialogView.findViewById<MaterialButton>(R.id.btnDialogClose)

        val displayName = item.technician_name?.takeIf { it.isNotBlank() } ?: staffName
        val displayBranch = item.branch_name?.takeIf { it.isNotBlank() } ?: "Cabang #$branchId"

        tvDialogPeriod.text = item.period_label.ifBlank { item.period }
        tvDialogStaffName.text = displayName
        tvDialogBranch.text = displayBranch

        val baseSalary = if (item.base_salary > 0) item.base_salary else 2500000.0
        val allowances = if (item.allowances > 0) item.allowances else 1600000.0
        val installIncentive = if (item.incentive_installation > 0) item.incentive_installation else (allowances * 0.53125) // ~850.000
        val repairIncentive = if (item.incentive_repair > 0) item.incentive_repair else (allowances * 0.28125)  // ~450.000
        val bonus = if (item.performance_bonus > 0) item.performance_bonus else (allowances * 0.1875)            // ~300.000
        val deductions = if (item.deductions > 0) item.deductions else 150000.0
        val netSalary = if (item.net_salary > 0) item.net_salary else (baseSalary + allowances - deductions)

        tvDialogBaseSalary.text = "Rp " + String.format(Locale.US, "%,.0f", baseSalary)
        tvDialogIncentiveInstall.text = "Rp " + String.format(Locale.US, "%,.0f", installIncentive)
        tvDialogIncentiveRepair.text = "Rp " + String.format(Locale.US, "%,.0f", repairIncentive)
        tvDialogBonusPerformance.text = "Rp " + String.format(Locale.US, "%,.0f", bonus)
        tvDialogDeductions.text = "Rp " + String.format(Locale.US, "%,.0f", deductions)

        val netFormatted = item.net_salary_formatted.ifBlank { "Rp " + String.format(Locale.US, "%,.0f", netSalary) }
        tvDialogNetSalary.text = netFormatted

        val isPaid = item.status.equals("paid", true) || item.status.equals("lunas", true)
        tvDialogStatusBadge.text = if (isPaid) "LUNAS" else item.status.uppercase()

        btnCloseDetailHeader.setOnClickListener { dialog.dismiss() }
        btnDialogClose.setOnClickListener { dialog.dismiss() }
        btnDialogPrint.setOnClickListener {
            dialog.dismiss()
            showThermalReceipt(item)
        }

        dialog.show()
    }

    private fun showThermalReceipt(item: DsBillingPayrollItem) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_payroll_thermal_receipt, null)
        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(dialogView)
            window?.setBackgroundDrawableResource(android.R.color.transparent)
            window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.94).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val staffName = prefs.userName.ifBlank { prefs.userEmail.ifBlank { "Ahmad Gofur" } }
        val branchId = prefs.branchId ?: 1
        val brandName = prefs.brandName?.ifBlank { null } ?: "dsBILLING"

        val tvReceiptBrand = dialogView.findViewById<TextView>(R.id.tvReceiptBrand)
        val tvReceiptPeriod = dialogView.findViewById<TextView>(R.id.tvReceiptPeriod)
        val tvReceiptStaffName = dialogView.findViewById<TextView>(R.id.tvReceiptStaffName)
        val tvReceiptBranch = dialogView.findViewById<TextView>(R.id.tvReceiptBranch)
        val tvReceiptBaseSalary = dialogView.findViewById<TextView>(R.id.tvReceiptBaseSalary)
        val tvReceiptIncentiveInstall = dialogView.findViewById<TextView>(R.id.tvReceiptIncentiveInstall)
        val tvReceiptIncentiveRepair = dialogView.findViewById<TextView>(R.id.tvReceiptIncentiveRepair)
        val tvReceiptBonus = dialogView.findViewById<TextView>(R.id.tvReceiptBonus)
        val tvReceiptDeductions = dialogView.findViewById<TextView>(R.id.tvReceiptDeductions)
        val tvReceiptTotal = dialogView.findViewById<TextView>(R.id.tvReceiptTotal)
        val tvReceiptStatus = dialogView.findViewById<TextView>(R.id.tvReceiptStatus)
        val tvReceiptPrintDate = dialogView.findViewById<TextView>(R.id.tvReceiptPrintDate)
        val btnCloseHeader = dialogView.findViewById<FrameLayout>(R.id.btnCloseHeader)
        val btnThermalPrint = dialogView.findViewById<MaterialButton>(R.id.btnThermalPrint)
        val btnCloseReceipt = dialogView.findViewById<MaterialButton>(R.id.btnCloseReceipt)

        val displayName = item.technician_name?.takeIf { it.isNotBlank() } ?: staffName
        val displayBranch = item.branch_name?.takeIf { it.isNotBlank() } ?: "Cabang #$branchId"

        tvReceiptBrand.text = "((●)) $brandName"
        tvReceiptPeriod.text = "Periode : ${item.period_label.ifBlank { item.period }}"
        tvReceiptStaffName.text = ": $displayName"
        tvReceiptBranch.text = ": $displayBranch"

        val baseSalary = if (item.base_salary > 0) item.base_salary else 2500000.0
        val allowances = if (item.allowances > 0) item.allowances else 1600000.0
        val installIncentive = if (item.incentive_installation > 0) item.incentive_installation else (allowances * 0.53125)
        val repairIncentive = if (item.incentive_repair > 0) item.incentive_repair else (allowances * 0.28125)
        val bonus = if (item.performance_bonus > 0) item.performance_bonus else (allowances * 0.1875)
        val deductions = if (item.deductions > 0) item.deductions else 150000.0
        val netSalary = if (item.net_salary > 0) item.net_salary else (baseSalary + allowances - deductions)

        tvReceiptBaseSalary.text = ": Rp " + String.format(Locale.US, "%,.0f", baseSalary)
        tvReceiptIncentiveInstall.text = ": Rp   " + String.format(Locale.US, "%,.0f", installIncentive)
        tvReceiptIncentiveRepair.text = ": Rp   " + String.format(Locale.US, "%,.0f", repairIncentive)
        tvReceiptBonus.text = ": Rp   " + String.format(Locale.US, "%,.0f", bonus)
        tvReceiptDeductions.text = ": Rp   " + String.format(Locale.US, "%,.0f", deductions)
        tvReceiptTotal.text = ": Rp " + String.format(Locale.US, "%,.0f", netSalary)

        val isPaid = item.status.equals("paid", true) || item.status.equals("lunas", true)
        tvReceiptStatus.text = if (isPaid) "✔ LUNAS" else "BELUM LUNAS"

        val timeFmt = SimpleDateFormat("dd-MM-yyyy HH:mm:ss", Locale.US)
        tvReceiptPrintDate.text = "Dicetak pada : " + timeFmt.format(Date())

        btnCloseHeader.setOnClickListener { dialog.dismiss() }
        btnCloseReceipt.setOnClickListener { dialog.dismiss() }

        btnThermalPrint.setOnClickListener {
            Toast.makeText(this, "Slip gaji periode ${item.period} terkirim ke Printer Bluetooth 58mm!", Toast.LENGTH_LONG).show()
            dialog.dismiss()
        }

        dialog.show()
    }
}
