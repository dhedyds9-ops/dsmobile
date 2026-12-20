package com.genieacs.client.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingTicketItem
import com.genieacs.client.databinding.ItemTicketCardBinding

class TicketAdapter(
    private val onItemClick: (DsBillingTicketItem) -> Unit = {}
) : ListAdapter<DsBillingTicketItem, TicketAdapter.TicketViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TicketViewHolder {
        val binding = ItemTicketCardBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return TicketViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TicketViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class TicketViewHolder(private val binding: ItemTicketCardBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingTicketItem) {
            binding.tvTicketTitle.text = item.title
            binding.tvTicketCustomer.text = if (!item.customer_name.isNullOrBlank()) {
                "Klien: ${item.customer_name}"
            } else {
                "Permintaan Bantuan Teknisi"
            }
            binding.tvTicketDescription.text = item.description ?: "Tidak ada rincian tambahan"
            binding.tvTicketDate.text = item.created_at ?: "Hari ini"

            // Priority Badge
            val prioNorm = item.priority.lowercase()
            when {
                prioNorm == "urgent" || prioNorm == "critical" -> {
                    binding.tvTicketPriorityBadge.text = "DARURAT"
                    binding.tvTicketPriorityBadge.setBackgroundResource(R.drawable.bg_badge_offline)
                }
                prioNorm == "high" -> {
                    binding.tvTicketPriorityBadge.text = "PRIORITAS TINGGI"
                    binding.tvTicketPriorityBadge.setBackgroundResource(R.drawable.bg_badge_warning)
                }
                else -> {
                    binding.tvTicketPriorityBadge.text = "NORMAL"
                    binding.tvTicketPriorityBadge.setBackgroundResource(R.drawable.bg_badge_info)
                }
            }

            // Status Badge
            val statusNorm = item.status.lowercase()
            val ctx = binding.root.context
            when {
                statusNorm == "resolved" || statusNorm == "closed" || statusNorm == "completed" -> {
                    binding.tvTicketStatus.text = "Selesai"
                    binding.tvTicketStatus.setBackgroundResource(R.drawable.bg_badge_online)
                    binding.tvTicketStatus.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_success_text))
                }
                statusNorm == "in_progress" || statusNorm == "started" || statusNorm == "assigned" -> {
                    binding.tvTicketStatus.text = "Dalam Proses"
                    binding.tvTicketStatus.setBackgroundResource(R.drawable.bg_badge_info)
                    binding.tvTicketStatus.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_blue_text))
                }
                else -> {
                    binding.tvTicketStatus.text = "Menunggu NOC"
                    binding.tvTicketStatus.setBackgroundResource(R.drawable.bg_badge_warning)
                    binding.tvTicketStatus.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_warning_text))
                }
            }

            binding.root.setOnClickListener {
                onItemClick(item)
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<DsBillingTicketItem>() {
            override fun areItemsTheSame(
                oldItem: DsBillingTicketItem,
                newItem: DsBillingTicketItem
            ): Boolean = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: DsBillingTicketItem,
                newItem: DsBillingTicketItem
            ): Boolean = oldItem == newItem
        }
    }
}
