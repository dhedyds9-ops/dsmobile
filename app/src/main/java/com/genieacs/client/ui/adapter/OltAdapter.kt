package com.genieacs.client.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.data.model.DsBillingOlt
import com.genieacs.client.databinding.ItemOltCardBinding

class OltAdapter(
    private val onItemClick: (DsBillingOlt) -> Unit
) : ListAdapter<DsBillingOlt, OltAdapter.ViewHolder>(DiffCallback) {

    fun updateData(newItems: List<DsBillingOlt>) {
        submitList(newItems)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemOltCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(private val binding: ItemOltCardBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingOlt) {
            binding.tvOltName.text = item.name
            binding.tvOltIp.text = item.ip_address ?: "192.168.1.1"

            val brand = item.brandName ?: "OLT"
            val model = item.model ?: "EPON/GPON"
            val ports = if (item.pon_ports_count > 0) "${item.pon_ports_count} PON" else "PON"
            binding.tvOltModelAndPorts.text = "$brand $model • $ports"

            // Status badge (SSOT: ONLINE / WARNING / OFFLINE / UNKNOWN) — parity Web NOC /noc/olts
            when (item.resolvedStatus) {
                "ONLINE" -> {
                    binding.tvOltStatus.text = "● Online"
                    binding.tvOltStatus.setTextColor(Color.parseColor("#10B981"))
                }
                "WARNING" -> {
                    binding.tvOltStatus.text = "● Warning"
                    binding.tvOltStatus.setTextColor(Color.parseColor("#F59E0B"))
                }
                "UNKNOWN" -> {
                    binding.tvOltStatus.text = "● Unknown"
                    binding.tvOltStatus.setTextColor(Color.parseColor("#64748B"))
                }
                else -> {
                    binding.tvOltStatus.text = "● Offline"
                    binding.tvOltStatus.setTextColor(Color.parseColor("#EF4444"))
                }
            }

            val onuCount = if (item.total_onus_count > 0) item.total_onus_count else item.online_onus_count
            binding.tvOnuCountBadge.text = "$onuCount ONU"

            binding.root.setOnClickListener {
                onItemClick(item)
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<DsBillingOlt>() {
            override fun areItemsTheSame(oldItem: DsBillingOlt, newItem: DsBillingOlt): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: DsBillingOlt, newItem: DsBillingOlt): Boolean =
                oldItem == newItem
        }
    }
}
