package com.genieacs.client.ui.dialog

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetControlCenterBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.card.MaterialCardView
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Operational Control Center (OCC) Dialog for Administrators / Managers (Phase 4.4).
 * Fetches real-time KPIs, active SLA countdowns, and field technician statuses.
 */
class ControlCenterBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetControlCenterBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var apiService: DsBillingApiService

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetControlCenterBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        prefs = AppPreferences(requireContext())
        apiService = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        binding.btnControlCenterClose.setOnClickListener {
            dismiss()
        }

        binding.btnControlCenterRefresh.setOnClickListener {
            loadControlCenterData()
        }

        loadControlCenterData()
    }

    private fun loadControlCenterData() {
        binding.progressBarControlCenter.visibility = View.VISIBLE

        viewLifecycleOwner.lifecycleScope.launch {
            val userBranchId = prefs.branchId
            val branchId = if (userBranchId != null && userBranchId > 0L) userBranchId else null
            val result = withContext(Dispatchers.IO) {
                apiService.getControlCenter(branchId)
            }

            if (!isAdded || _binding == null) return@launch
            binding.progressBarControlCenter.visibility = View.GONE

            result.onSuccess { data ->
                renderSummary(data)
                renderUrgentJobs(data)
                renderTechnicians(data)
            }.onFailure { err ->
                Toast.makeText(
                    requireContext(),
                    "Gagal memuat Control Center: ${err.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun renderSummary(data: JsonObject) {
        val summary = data.getAsJsonObject("summary") ?: return

        val activeJobs = summary.safeInt("active_jobs") ?: 0
        val pendingQc = summary.safeInt("pending_qc") ?: 0
        val slaBreached = summary.safeInt("sla_breached") ?: 0
        val slaWarning = summary.safeInt("sla_warning") ?: 0
        val techsOnDuty = summary.safeInt("technicians_on_duty") ?: 0
        val complianceRate = summary.safeDouble("compliance_rate") ?: 100.0

        binding.tvCountActiveJobs.text = activeJobs.toString()
        binding.tvCountPendingQc.text = pendingQc.toString()
        binding.tvCountSlaBreached.text = slaBreached.toString()
        binding.tvCountSlaWarning.text = slaWarning.toString()
        binding.tvCountTechsOnDuty.text = techsOnDuty.toString()
        binding.tvCountComplianceRate.text = String.format("%.0f%%", complianceRate)
    }

    private fun renderUrgentJobs(data: JsonObject) {
        val urgentJobsArray = data.getAsJsonArray("urgent_jobs")
        binding.layoutUrgentJobsList.removeAllViews()

        if (urgentJobsArray == null || urgentJobsArray.size() == 0) {
            val emptyTv = TextView(requireContext()).apply {
                setBackgroundResource(R.drawable.bg_badge_wo_type)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                text = "Tidak ada pekerjaan yang terlampaui atau mendekati SLA saat ini. Operasional aman."
                setTextColor(Color.parseColor("#64748B"))
                textSize = 12f
            }
            binding.layoutUrgentJobsList.addView(emptyTv)
            return
        }

        for (i in 0 until urgentJobsArray.size()) {
            val el = urgentJobsArray.get(i)
            if (!el.isJsonObject) continue
            val job = el.asJsonObject
            val code = job.safeString("code") ?: "SPK"
            val title = job.safeString("title") ?: job.safeString("type") ?: "Pekerjaan"
            val customerName = job.safeString("customer_name") ?: "Pelanggan"
            val techName = job.safeString("technician_name") ?: "Belum Ditugaskan"
            val isBreached = job.safeBoolean("is_breached") ?: false
            val isWarning = job.safeBoolean("is_warning") ?: false
            val remainingText = job.safeString("remaining_text") ?: "-"

            val card = MaterialCardView(requireContext()).apply {
                radius = dp(10).toFloat()
                strokeWidth = dp(1)
                setCardBackgroundColor(Color.parseColor("#FFFFFF"))
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    setMargins(0, 0, 0, dp(8))
                }
                layoutParams = params

                if (isBreached) {
                    strokeColor = Color.parseColor("#FECACA")
                } else if (isWarning) {
                    strokeColor = Color.parseColor("#FED7AA")
                } else {
                    strokeColor = Color.parseColor("#E2E8F0")
                }

                val itemLayout = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))

                    // Row 1: Code + Badge
                    val headerRow = LinearLayout(requireContext()).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL

                        val tvCode = TextView(requireContext()).apply {
                            text = code
                            textSize = 13f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            setTextColor(Color.parseColor("#0F172A"))
                        }
                        addView(tvCode)

                        val spacer = View(requireContext()).apply {
                            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                        }
                        addView(spacer)

                        val tvBadge = TextView(requireContext()).apply {
                            textSize = 10f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            setPadding(dp(6), dp(2), dp(6), dp(2))
                            if (isBreached) {
                                text = "BREACHED ($remainingText)"
                                setBackgroundResource(R.drawable.bg_badge_prioritas)
                                setTextColor(Color.parseColor("#DC2626"))
                            } else if (isWarning) {
                                text = "WARNING ($remainingText)"
                                setBackgroundResource(R.drawable.bg_badge_warning)
                                setTextColor(Color.parseColor("#D97706"))
                            } else {
                                text = "ON TRACK"
                                setBackgroundResource(R.drawable.bg_badge_wo_green)
                                setTextColor(Color.parseColor("#16A34A"))
                            }
                        }
                        addView(tvBadge)
                    }
                    addView(headerRow)

                    // Row 2: Title & Customer
                    val tvTitle = TextView(requireContext()).apply {
                        text = "$title • $customerName"
                        textSize = 12f
                        setTextColor(Color.parseColor("#334155"))
                        setPadding(0, dp(4), 0, 0)
                    }
                    addView(tvTitle)

                    // Row 3: Technician
                    val tvTech = TextView(requireContext()).apply {
                        text = "Teknisi: $techName"
                        textSize = 11f
                        setTextColor(Color.parseColor("#64748B"))
                        setPadding(0, dp(2), 0, 0)
                    }
                    addView(tvTech)
                }
                addView(itemLayout)
            }
            binding.layoutUrgentJobsList.addView(card)
        }
    }

    private fun renderTechnicians(data: JsonObject) {
        val techsArray = data.getAsJsonArray("technicians")
        binding.layoutTechsList.removeAllViews()

        if (techsArray == null || techsArray.size() == 0) {
            val emptyTv = TextView(requireContext()).apply {
                setBackgroundResource(R.drawable.bg_badge_wo_type)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                text = "Belum ada data teknisi untuk cabang ini."
                setTextColor(Color.parseColor("#64748B"))
                textSize = 12f
            }
            binding.layoutTechsList.addView(emptyTv)
            return
        }

        for (i in 0 until techsArray.size()) {
            val el = techsArray.get(i)
            if (!el.isJsonObject) continue
            val tech = el.asJsonObject
            val name = tech.safeString("name") ?: "Teknisi"
            val branchName = tech.safeString("branch_name") ?: "Pusat"
            val isOnDuty = tech.safeBoolean("is_on_duty") ?: false
            val checkedInAt = tech.safeString("checked_in_at")
            val lastSeen = tech.safeString("last_seen") ?: "-"

            val card = MaterialCardView(requireContext()).apply {
                radius = dp(10).toFloat()
                strokeWidth = dp(1)
                strokeColor = Color.parseColor("#E2E8F0")
                setCardBackgroundColor(Color.parseColor("#FFFFFF"))
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    setMargins(0, 0, 0, dp(6))
                }
                layoutParams = params

                val itemLayout = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))

                    val infoLayout = LinearLayout(requireContext()).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

                        val tvName = TextView(requireContext()).apply {
                            text = name
                            textSize = 13f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            setTextColor(Color.parseColor("#0F172A"))
                        }
                        addView(tvName)

                        val tvSub = TextView(requireContext()).apply {
                            text = if (isOnDuty && !checkedInAt.isNullOrBlank()) {
                                "Cabang: $branchName • Masuk: $checkedInAt"
                            } else {
                                "Cabang: $branchName • $lastSeen"
                            }
                            textSize = 11f
                            setTextColor(Color.parseColor("#64748B"))
                            setPadding(0, dp(2), 0, 0)
                        }
                        addView(tvSub)
                    }
                    addView(infoLayout)

                    val tvDuty = TextView(requireContext()).apply {
                        textSize = 10f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setPadding(dp(8), dp(3), dp(8), dp(3))
                        if (isOnDuty) {
                            text = "ON DUTY"
                            setBackgroundResource(R.drawable.bg_badge_wo_green)
                            setTextColor(Color.parseColor("#16A34A"))
                        } else {
                            text = "OFF SHIFT"
                            setBackgroundResource(R.drawable.bg_badge_wo_type)
                            setTextColor(Color.parseColor("#94A3B8"))
                        }
                    }
                    addView(tvDuty)
                }
                addView(itemLayout)
            }
            binding.layoutTechsList.addView(card)
        }
    }

    private fun JsonObject.safeString(key: String): String? {
        val el = get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        return try { el.asString } catch (_: Exception) { null }
    }

    private fun JsonObject.safeInt(key: String): Int? {
        val el = get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        return try { el.asInt } catch (_: Exception) { null }
    }

    private fun JsonObject.safeDouble(key: String): Double? {
        val el = get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        return try { el.asDouble } catch (_: Exception) { null }
    }

    private fun JsonObject.safeBoolean(key: String): Boolean? {
        val el = get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        return try { el.asBoolean } catch (_: Exception) { null }
    }

    private fun dp(value: Int): Int {
        val density = resources.displayMetrics.density
        return (value * density).toInt()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
