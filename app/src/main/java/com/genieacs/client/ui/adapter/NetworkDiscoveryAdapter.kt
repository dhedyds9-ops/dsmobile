package com.genieacs.client.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.databinding.ItemNetworkDiscoveryBinding

data class DiscoveryDeviceItem(
    val ip: String,
    val name: String,
    val pingMs: Long,
    val isGateway: Boolean = false
)

class NetworkDiscoveryAdapter :
    ListAdapter<DiscoveryDeviceItem, NetworkDiscoveryAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemNetworkDiscoveryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class ViewHolder(private val binding: ItemNetworkDiscoveryBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: DiscoveryDeviceItem) {
            binding.tvDeviceName.text = item.name
            binding.tvDeviceIp.text = item.ip
            binding.tvDevicePing.text = "${item.pingMs} ms"

            if (item.isGateway) {
                binding.ivDeviceTypeIcon.setImageResource(R.drawable.ic_router_ap)
            } else {
                binding.ivDeviceTypeIcon.setImageResource(R.drawable.ic_phone_device)
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<DiscoveryDeviceItem>() {
            override fun areItemsTheSame(oldItem: DiscoveryDeviceItem, newItem: DiscoveryDeviceItem): Boolean =
                oldItem.ip == newItem.ip

            override fun areContentsTheSame(oldItem: DiscoveryDeviceItem, newItem: DiscoveryDeviceItem): Boolean =
                oldItem == newItem
        }
    }
}
