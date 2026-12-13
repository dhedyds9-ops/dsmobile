package com.genieacs.client.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.databinding.ItemNetworkDiscoveryBinding

data class DiscoveryDeviceItem(
    val ip: String,
    val name: String,
    val pingMs: Long,
    val isGateway: Boolean = false
)

class NetworkDiscoveryAdapter : RecyclerView.Adapter<NetworkDiscoveryAdapter.ViewHolder>() {

    private val items = mutableListOf<DiscoveryDeviceItem>()

    fun submitList(newItems: List<DiscoveryDeviceItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemNetworkDiscoveryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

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
}
