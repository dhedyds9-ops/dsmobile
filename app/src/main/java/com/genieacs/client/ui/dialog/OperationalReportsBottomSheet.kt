package com.genieacs.client.ui.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetOperationalReportsBinding
import com.genieacs.client.ui.adapter.ActivityLogAdapter
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

class OperationalReportsBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetOperationalReportsBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var apiService: DsBillingApiService
    private lateinit var logAdapter: ActivityLogAdapter

    private var currentPeriod = "this_month"

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetOperationalReportsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())
        apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        setupUI()
        setupListeners()
        loadAllReports()
    }

    private fun setupUI() {
        logAdapter = ActivityLogAdapter()
        binding.rvActivityLogs.layoutManager = LinearLayoutManager(requireContext())
        binding.rvActivityLogs.adapter = logAdapter

        binding.tvReportSubtitle.text = "${prefs.userName} • ${prefs.userRole}"
    }

    private fun setupListeners() {
        binding.btnReportsClose.setOnClickListener {
            dismiss()
        }

        binding.chipPeriodToday.setOnClickListener {
            setPeriod("today")
        }
        binding.chipPeriodWeek.setOnClickListener {
            setPeriod("this_week")
        }
        binding.chipPeriodMonth.setOnClickListener {
            setPeriod("this_month")
        }
        binding.chipPeriodAllTime.setOnClickListener {
            setPeriod("all_time")
        }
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
        loadPerformance()
        loadMaterials()
        loadActivityLogs()
    }

    private fun loadPerformance() {
        lifecycleScope.launch {
            val res = apiService.getTechnicianPerformance(currentPeriod)
            res.onSuccess { perf ->
                binding.tvKpiTotalCompleted.text = perf.total_completed.toString()
                binding.tvKpiRatePercent.text = "${perf.completion_rate_percent}%"
                binding.tvKpiAvgDuration.text = perf.avg_duration_formatted
                binding.tvKpiScoreBadge.text = "Evaluasi KPI: ${perf.score_label}"

                val b = perf.breakdown_by_type
                val pasangBaru = b["installation"] ?: 0
                val gangguan = b["repair"] ?: 0
                val maint = b["maintenance"] ?: 0
                val upgrade = b["upgrade"] ?: 0
                binding.tvKpiBreakdown.text = "Rincian SPK: $pasangBaru Pasang Baru • $gangguan Gangguan • $maint Maintenance • $upgrade Upgrade"
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal memuat KPI: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadMaterials() {
        lifecycleScope.launch {
            val res = apiService.getMaterialConsumption(currentPeriod)
            res.onSuccess { mat ->
                binding.tvMatOntInstalled.text = "📡 ONT: ${mat.total_ont_installed} Unit"
                binding.tvMatDropcoreMeters.text = "🔌 Dropcore: ${mat.total_dropcore_meters} Meter"

                val topNames = mat.top_materials.take(3).joinToString(", ") { "${it.material_name} (${it.total_quantity.toInt()})" }
                val summaryText = if (topNames.isNotBlank()) "Material terbanyak: $topNames" else "Total ${mat.total_materials_used} material terpakai."
                binding.tvMatTopSummary.text = summaryText
            }
        }
    }

    private fun loadActivityLogs() {
        lifecycleScope.launch {
            val res = apiService.getActivityLogs(25)
            res.onSuccess { logs ->
                logAdapter.submitList(logs)
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "OperationalReportsBottomSheet"
    }
}
