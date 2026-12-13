package com.genieacs.client.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingWorkOrder
import com.genieacs.client.databinding.ItemWorkOrderM3Binding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class WorkOrderM3Adapter(
    private val onItemClick: (DsBillingWorkOrder) -> Unit
) : ListAdapter<DsBillingWorkOrder, WorkOrderM3Adapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemWorkOrderM3Binding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemWorkOrderM3Binding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingWorkOrder) {
            binding.tvWoNumber.text = "#WO-${item.id}"

            // Type string
            val typeStr = when (item.type?.lowercase()) {
                "installation", "install", "pasang_baru" -> "Instalasi Baru"
                "repair", "troubleshoot", "gangguan" -> "Gangguan"
                "onu_replacement", "ganti_onu" -> "Ganti ONU"
                "maintenance", "pemeliharaan", "perawatan" -> "Perawatan Rutin"
                "upgrade" -> "Upgrade Paket"
                else -> item.type?.replace("_", " ")?.replaceFirstChar { it.uppercase() } ?: "Instalasi Baru"
            }
            binding.tvWoType.text = typeStr

            // Priority badge
            val prio = item.priority?.lowercase() ?: "medium"
            if (prio == "urgent" || prio == "high") {
                binding.tvWoPriority.visibility = View.VISIBLE
            } else {
                binding.tvWoPriority.visibility = View.GONE
            }

            // Schedule display
            binding.tvWoSchedule.text = formatSchedule(item.scheduled_at)

            // Customer Name
            binding.tvCustomerName.text = item.customer?.name ?: item.title ?: "Pelanggan Umum"

            // Customer Address
            val address = item.customer?.address?.takeIf { it.isNotBlank() } ?: "Alamat belum tercatat"
            binding.tvCustomerAddress.text = address

            val ctx = binding.root.context
            // Status Badge
            binding.tvWoStatus.text = item.statusDisplay
            when {
                item.isCompleted -> {
                    binding.tvWoStatus.setBackgroundResource(R.drawable.bg_badge_wo_green)
                    binding.tvWoStatus.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_success_text))
                }
                item.isPendingApproval -> {
                    binding.tvWoStatus.setBackgroundResource(R.drawable.bg_badge_info)
                    binding.tvWoStatus.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_purple_text))
                }
                item.isInProgress -> {
                    binding.tvWoStatus.setBackgroundResource(R.drawable.bg_badge_info)
                    binding.tvWoStatus.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_cyan_text))
                }
                else -> {
                    binding.tvWoStatus.setBackgroundResource(R.drawable.bg_badge_wo_type)
                    binding.tvWoStatus.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.genie_text_secondary))
                }
            }

            // SLA Badge
            when {
                item.isSlaBreached -> {
                    binding.tvWoSla.visibility = View.VISIBLE
                    binding.tvWoSla.text = "SLA Terlampaui"
                    binding.tvWoSla.setBackgroundResource(R.drawable.bg_badge_prioritas)
                    binding.tvWoSla.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_danger_text))
                }
                item.isSlaWarning -> {
                    binding.tvWoSla.visibility = View.VISIBLE
                    binding.tvWoSla.text = "SLA Peringatan"
                    binding.tvWoSla.setBackgroundResource(R.drawable.bg_badge_warning)
                    binding.tvWoSla.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_warning_text))
                }
                item.isSlaOnTrack && !item.isCompleted -> {
                    binding.tvWoSla.visibility = View.VISIBLE
                    binding.tvWoSla.text = "SLA Sesuai"
                    binding.tvWoSla.setBackgroundResource(R.drawable.bg_badge_wo_green)
                    binding.tvWoSla.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_success_text))
                }
                else -> {
                    binding.tvWoSla.visibility = View.GONE
                }
            }

            // Click listener
            binding.root.setOnClickListener {
                onItemClick(item)
            }
        }

        private fun formatSchedule(raw: String?): String {
            if (raw.isNullOrBlank()) return "Hari ini, 09:30"
            return try {
                val inputFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                val date = inputFormat.parse(raw)
                    ?: SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).parse(raw)
                val timeFormat = SimpleDateFormat("HH:mm", Locale("id", "ID"))
                val dateFormat = SimpleDateFormat("dd MMM", Locale("id", "ID"))
                val todayStr = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
                if (raw.startsWith(todayStr)) {
                    "Hari ini, ${timeFormat.format(date!!)}"
                } else {
                    "${dateFormat.format(date!!)}, ${timeFormat.format(date)}"
                }
            } catch (e: Exception) {
                if (raw.length >= 16) raw.substring(11, 16) else raw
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
