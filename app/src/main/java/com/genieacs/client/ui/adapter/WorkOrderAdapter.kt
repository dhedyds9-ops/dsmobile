package com.genieacs.client.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingWorkOrder
import com.genieacs.client.databinding.ItemWorkOrderBinding

class WorkOrderAdapter(
    private val onStartClick: (DsBillingWorkOrder) -> Unit,
    private val onCompleteClick: (DsBillingWorkOrder) -> Unit,
    private val onFindInGenieAcsClick: (DsBillingWorkOrder) -> Unit,
    private val onAddMaterialClick: (DsBillingWorkOrder) -> Unit,
    private val onItemClick: ((DsBillingWorkOrder) -> Unit)? = null,
    private val onAssignClick: ((DsBillingWorkOrder) -> Unit)? = null,
    private val onEvidenceClick: ((DsBillingWorkOrder) -> Unit)? = null
) : ListAdapter<DsBillingWorkOrder, WorkOrderAdapter.WorkOrderViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): WorkOrderViewHolder {
        val binding = ItemWorkOrderBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return WorkOrderViewHolder(binding)
    }

    override fun onBindViewHolder(holder: WorkOrderViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class WorkOrderViewHolder(
        private val binding: ItemWorkOrderBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingWorkOrder) {
            val context = binding.root.context

            // SPK ID & Type
            val typeStr = when (item.type?.lowercase()) {
                "installation", "install", "pasang_baru" -> "Pasang Baru"
                "repair", "troubleshoot", "gangguan" -> "Gangguan"
                "maintenance", "pemeliharaan" -> "Maintenance"
                "upgrade" -> "Upgrade Paket"
                else -> item.type?.replace("_", " ")?.replaceFirstChar { it.uppercase() } ?: "Work Order"
            }
            val techSuffix = if (item.assigned_technician != null) " • ${item.assigned_technician.name}" else ""
            binding.tvOrderNumber.text = "SPK #${item.id} • $typeStr$techSuffix"

            // Priority Badge
            binding.tvPriorityBadge.text = item.priorityDisplay
            val prio = item.priority?.lowercase() ?: "medium"
            if (prio == "high" || prio == "urgent") {
                binding.tvPriorityBadge.setBackgroundResource(R.drawable.bg_badge_offline)
                binding.tvPriorityBadge.setTextColor(ContextCompat.getColor(context, R.color.status_offline))
            } else {
                binding.tvPriorityBadge.setBackgroundResource(R.drawable.bg_badge_warning)
                binding.tvPriorityBadge.setTextColor(ContextCompat.getColor(context, R.color.status_warning))
            }

            // Status Badge
            binding.tvStatusBadge.text = item.statusDisplay
            when {
                item.isCompleted -> {
                    binding.tvStatusBadge.setBackgroundResource(R.drawable.bg_badge_online)
                    binding.tvStatusBadge.setTextColor(ContextCompat.getColor(context, R.color.status_online))
                }
                item.isInProgress -> {
                    binding.tvStatusBadge.setBackgroundResource(R.drawable.bg_badge_info)
                    binding.tvStatusBadge.setTextColor(ContextCompat.getColor(context, R.color.status_info))
                }
                item.isAssigned -> {
                    binding.tvStatusBadge.setBackgroundResource(R.drawable.bg_badge_info)
                    binding.tvStatusBadge.setTextColor(ContextCompat.getColor(context, R.color.genie_blue))
                }
                item.isPendingApproval -> {
                    binding.tvStatusBadge.setBackgroundResource(R.drawable.bg_badge_warning)
                    binding.tvStatusBadge.setTextColor(ContextCompat.getColor(context, R.color.status_warning))
                }
                else -> {
                    binding.tvStatusBadge.setBackgroundResource(R.drawable.bg_badge_warning)
                    binding.tvStatusBadge.setTextColor(ContextCompat.getColor(context, R.color.status_warning))
                }
            }

            // Title
            binding.tvTitle.text = item.title ?: "SPK #${item.id} - ${item.customer?.name ?: "Pelanggan"}"

            // Customer
            val custName = item.customer?.name ?: "Pelanggan Umum"
            val custPhone = item.customer?.phone?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
            binding.tvCustomerName.text = "👤 $custName$custPhone"

            val address = item.customer?.address?.takeIf { it.isNotBlank() } ?: "Alamat belum diisi"
            binding.tvCustomerAddress.text = "📍 $address"

            // Description & Notes
            val desc = item.description?.takeIf { it.isNotBlank() }
            val notes = item.notes?.takeIf { it.isNotBlank() }?.let { "Catatan: $it" }
            val fullText = listOfNotNull(desc, notes).joinToString("\n")

            if (fullText.isNotBlank()) {
                binding.tvDescription.visibility = View.VISIBLE
                binding.tvDescription.text = fullText
            } else {
                binding.tvDescription.visibility = View.GONE
            }

            // Schedule
            if (!item.scheduled_at.isNullOrBlank()) {
                binding.tvSchedule.visibility = View.VISIBLE
                binding.tvSchedule.text = "🕒 Dijadwalkan: ${item.scheduled_at}"
            } else {
                binding.tvSchedule.visibility = View.GONE
            }

            // Optical Power & Checklist Status
            val hasRx = item.optical_rx_power != null
            val hasChecklist = !item.checklists.isNullOrEmpty()

            if (hasRx || hasChecklist) {
                binding.layoutEvidenceStatus.visibility = View.VISIBLE

                if (hasRx) {
                    val rx = item.optical_rx_power!!
                    val qual = item.opticalQuality ?: when {
                        rx in -23.0..-14.0 -> "Optimal"
                        rx < -26.0 || rx > -8.0 -> "Loss"
                        else -> "Toleransi"
                    }
                    binding.tvOpticalPowerBadge.visibility = View.VISIBLE
                    binding.tvOpticalPowerBadge.text = "⚡ RX: $rx dBm ($qual)"

                    val colorRes = when (qual.lowercase()) {
                        "optimal" -> R.color.status_online
                        "loss", "loss/kritis", "critical" -> R.color.status_offline
                        else -> R.color.status_warning
                    }
                    binding.tvOpticalPowerBadge.setTextColor(ContextCompat.getColor(context, colorRes))
                } else {
                    binding.tvOpticalPowerBadge.visibility = View.GONE
                }

                if (hasChecklist) {
                    val total = item.checklists!!.size
                    val done = item.checklists!!.count { it.completed }
                    binding.tvChecklistProgress.visibility = View.VISIBLE
                    binding.tvChecklistProgress.text = "Checklist: $done/$total"
                } else {
                    binding.tvChecklistProgress.visibility = View.GONE
                }
            } else {
                binding.layoutEvidenceStatus.visibility = View.GONE
            }

            // Buttons visibility & states
            val perms = item.permissions
            val canStart = perms?.can_start ?: (item.isPending || item.isAssigned)
            val canRequestApproval = perms?.can_request_approval ?: (item.isInProgress)
            val canApprove = perms?.can_approve ?: false
            val canComplete = perms?.can_complete ?: (item.isInProgress)

            binding.btnStartOrder.visibility = if (canStart) View.VISIBLE else View.GONE
            binding.btnAddMaterial.visibility = if (!item.isCompleted && !item.isCancelled) View.VISIBLE else View.GONE

            if (canApprove) {
                binding.btnCompleteOrder.visibility = View.VISIBLE
                binding.btnCompleteOrder.text = "Setujui SPK"
            } else if (canRequestApproval) {
                binding.btnCompleteOrder.visibility = View.VISIBLE
                binding.btnCompleteOrder.text = "Kirim Approval"
            } else if (canComplete) {
                binding.btnCompleteOrder.visibility = View.VISIBLE
                binding.btnCompleteOrder.text = "Selesaikan"
            } else {
                binding.btnCompleteOrder.visibility = View.GONE
            }

            // Listeners
            binding.root.setOnClickListener {
                onItemClick?.invoke(item)
            }
            binding.btnStartOrder.setOnClickListener {
                onStartClick(item)
            }
            binding.btnCompleteOrder.setOnClickListener {
                onCompleteClick(item)
            }
            binding.btnFindInGenieAcs.setOnClickListener {
                onFindInGenieAcsClick(item)
            }
            binding.btnEvidence.setOnClickListener {
                onEvidenceClick?.invoke(item)
            }
            binding.btnAddMaterial.setOnClickListener {
                onAddMaterialClick(item)
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<DsBillingWorkOrder>() {
        override fun areItemsTheSame(oldItem: DsBillingWorkOrder, newItem: DsBillingWorkOrder): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: DsBillingWorkOrder, newItem: DsBillingWorkOrder): Boolean {
            return oldItem == newItem
        }
    }
}
