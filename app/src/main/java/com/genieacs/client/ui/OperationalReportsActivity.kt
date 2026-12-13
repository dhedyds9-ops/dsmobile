package com.genieacs.client.ui

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityOperationalReportsBinding
import com.genieacs.client.ui.adapter.ActivityLogAdapter
import kotlinx.coroutines.launch

class OperationalReportsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOperationalReportsBinding
    private lateinit var prefs: AppPreferences
    private lateinit var apiService: DsBillingApiService
    private lateinit var logAdapter: ActivityLogAdapter

    private var currentPeriod = "this_month"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOperationalReportsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val sysBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            binding.root.setPadding(0, sysBars.top, 0, sysBars.bottom)
            insets
        }

        prefs = AppPreferences(this)
        apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        setupUI()
        setupListeners()
        loadAllReports()
    }

    private fun setupUI() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        logAdapter = ActivityLogAdapter()
        binding.rvActivityLogs.layoutManager = LinearLayoutManager(this)
        binding.rvActivityLogs.adapter = logAdapter

        val role = prefs.userRole.uppercase()
        val branchId = prefs.branchId ?: 1
        binding.tvReportSubtitle.text = "${prefs.userName} • $role (Cabang #$branchId)"
    }

    private fun setupListeners() {
        binding.chipPeriodToday.setOnClickListener { setPeriod("today") }
        binding.chipPeriodWeek.setOnClickListener { setPeriod("this_week") }
        binding.chipPeriodMonth.setOnClickListener { setPeriod("this_month") }
        binding.chipPeriodAllTime.setOnClickListener { setPeriod("all_time") }
    }

    private fun setPeriod(period: String) {
        currentPeriod = period
        binding.chipPeriodToday.isChecked = period == "today"
        binding.chipPeriodWeek.isChecked = period == "this_week"
        binding.chipPeriodMonth.isChecked = period == "this_month"
        binding.chipPeriodAllTime.isChecked = period == "all_time"
        loadAllReports()
    }

    private fun loadAllReports() {
        loadTechnicianPerformance()
        loadMaterialConsumption()
        loadActivityLogs()
    }

    private fun loadTechnicianPerformance() {
        lifecycleScope.launch {
            val result = apiService.getTechnicianPerformance(period = currentPeriod)
            result.onSuccess { perf ->
                binding.tvKpiTotalCompleted.text = perf.total_completed.toString()
                binding.tvKpiRatePercent.text = "${perf.completion_rate_percent}%"
                binding.tvKpiAvgDuration.text = perf.avg_duration_formatted
                binding.tvKpiScoreBadge.text = "Evaluasi KPI: ${perf.score_label}"

                val b = perf.breakdown_by_type
                val psb = b["installation"] ?: 0
                val trouble = b["repair"] ?: 0
                val maint = b["maintenance"] ?: 0
                val upgrade = b["upgrade"] ?: 0
                binding.tvKpiBreakdown.text = "Rincian SPK: $psb Pasang Baru • $trouble Gangguan • $maint Maintenance • $upgrade Upgrade"
            }.onFailure { err ->
                Toast.makeText(this@OperationalReportsActivity, "Gagal memuat KPI: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadMaterialConsumption() {
        lifecycleScope.launch {
            val result = apiService.getMaterialConsumption(period = currentPeriod)
            result.onSuccess { mat ->
                binding.tvMatOntInstalled.text = "ONT: ${mat.total_ont_installed} Unit"
                binding.tvMatDropcoreMeters.text = "Dropcore: ${mat.total_dropcore_meters} Meter"

                val topNames = mat.top_materials.take(3).joinToString(", ") { "${it.material_name} (${it.total_quantity.toInt()})" }
                val summaryText = if (topNames.isNotBlank()) "Material terbanyak: $topNames" else "Total ${mat.total_materials_used} material terpakai."
                binding.tvMatTopSummary.text = summaryText
            }.onFailure { err ->
                Toast.makeText(this@OperationalReportsActivity, "Gagal memuat material: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadActivityLogs() {
        lifecycleScope.launch {
            val result = apiService.getActivityLogs(limit = 25)
            result.onSuccess { logs ->
                logAdapter.submitList(logs)
            }.onFailure { err ->
                Toast.makeText(this@OperationalReportsActivity, "Gagal memuat log: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
