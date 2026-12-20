package com.genieacs.client.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.databinding.ItemWifiScanBinding

data class WifiScanItem(
    val ssid: String,
    val bssid: String,
    val rssi: Int,
    val frequency: Int,
    val capabilities: String
)

class WifiScanAdapter :
    ListAdapter<WifiScanItem, WifiScanAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemWifiScanBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class ViewHolder(private val binding: ItemWifiScanBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: WifiScanItem) {
            binding.tvScanSsid.text = if (item.ssid.isNotBlank()) item.ssid else "(Hidden Network)"
            val band = if (item.frequency >= 4900) "5 GHz" else "2.4 GHz"
            val channel = if (item.frequency >= 4900) (item.frequency - 5000) / 5 else (item.frequency - 2407) / 5
            val sec = when {
                item.capabilities.contains("WPA3", true) -> "WPA3"
                item.capabilities.contains("WPA2", true) -> "WPA2"
                item.capabilities.contains("WPA", true) -> "WPA"
                item.capabilities.contains("WEP", true) -> "WEP"
                else -> "Open"
            }
            binding.tvScanDetail.text = "$band • Ch $channel • $sec"
            binding.tvScanDbm.text = "${item.rssi} dBm"
            binding.tvScanBssid.text = item.bssid
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<WifiScanItem>() {
            override fun areItemsTheSame(oldItem: WifiScanItem, newItem: WifiScanItem): Boolean =
                oldItem.bssid == newItem.bssid

            override fun areContentsTheSame(oldItem: WifiScanItem, newItem: WifiScanItem): Boolean =
                oldItem == newItem
        }
    }
}
