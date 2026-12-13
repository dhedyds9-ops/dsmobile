package com.genieacs.client.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingOnuDevice
import com.genieacs.client.databinding.ItemDiagnosticSearchResultBinding

class DiagnosticSearchAdapter(
    private val onItemClick: (DsBillingOnuDevice) -> Unit
) : ListAdapter<DsBillingOnuDevice, DiagnosticSearchAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemDiagnosticSearchResultBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(private val binding: ItemDiagnosticSearchResultBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingOnuDevice) {
            val displayName = item.customer_name?.ifBlank { null } ?: item.name?.ifBlank { null } ?: "ONT ${item.serial_number}"
            binding.tvCustomerName.text = displayName

            val pppoeStr = if (!item.customer_code.isNullOrBlank()) {
                "Pelanggan: ${item.customer_code} • ODP: ${item.odp_name ?: item.odp_code ?: "-"}"
            } else {
                "ODP: ${item.odp_name ?: item.odp_code ?: "-"} • OLT: ${item.olt_name ?: "-"}"
            }
            binding.tvPppoeInfo.text = pppoeStr

            val modelStr = item.model?.ifBlank { "ONT" } ?: "ONT"
            binding.tvDeviceSn.text = "SN: ${item.serial_number} ($modelStr)"

            val hasSignal = item.rx_power_dbm != null && item.rx_power_dbm != 0.0
            val isOnline = item.status.equals("active", true) 
                || item.status.equals("online", true)
                || item.status.equals("up", true)
                || item.status.equals("working", true)
                || hasSignal
            binding.tvStatusBadge.text = if (isOnline) "ONLINE" else "OFFLINE"
            binding.tvStatusBadge.setBackgroundResource(
                if (isOnline) R.drawable.bg_badge_online else R.drawable.bg_badge_offline
            )
            binding.tvStatusBadge.setTextColor(
                if (isOnline) 0xFF059669.toInt() else 0xFFDC2626.toInt()
            )

            if (item.rx_power_dbm != null) {
                binding.tvRxPower.visibility = View.VISIBLE
                binding.tvRxPower.text = String.format(java.util.Locale.US, "%.1f dBm", item.rx_power_dbm)
                val rxColor = when {
                    item.rx_power_dbm >= -23.0 -> 0xFF059669.toInt() // Green
                    item.rx_power_dbm < -26.0 -> 0xFFDC2626.toInt()  // Red
                    else -> 0xFFD97706.toInt()                        // Amber
                }
                binding.tvRxPower.setTextColor(rxColor)
            } else {
                binding.tvRxPower.visibility = View.GONE
            }

            binding.root.setOnClickListener {
                onItemClick(item)
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<DsBillingOnuDevice>() {
            override fun areItemsTheSame(oldItem: DsBillingOnuDevice, newItem: DsBillingOnuDevice): Boolean =
                oldItem.id == newItem.id && oldItem.serial_number == newItem.serial_number

            override fun areContentsTheSame(oldItem: DsBillingOnuDevice, newItem: DsBillingOnuDevice): Boolean =
                oldItem == newItem
        }
    }
}
