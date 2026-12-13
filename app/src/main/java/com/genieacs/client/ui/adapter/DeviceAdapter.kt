package com.genieacs.client.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DeviceItem
import com.genieacs.client.databinding.ItemDeviceBinding

class DeviceAdapter(
    private val onItemClick: (DeviceItem) -> Unit,
    private val onDiagnosaClick: ((DeviceItem) -> Unit)? = null,
    private val onSwapClick: ((DeviceItem) -> Unit)? = null,
    private val onEditNameClick: ((DeviceItem) -> Unit)? = null,
    private val onDeleteClick: ((DeviceItem) -> Unit)? = null,
    private val onSummonClick: ((DeviceItem, com.google.android.material.button.MaterialButton) -> Unit)? = null,
    private val onTagClick: ((String) -> Unit)? = null
) : ListAdapter<DeviceItem, DeviceAdapter.DeviceViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DeviceViewHolder {
        val binding = ItemDeviceBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return DeviceViewHolder(binding)
    }

    override fun onBindViewHolder(holder: DeviceViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class DeviceViewHolder(
        private val binding: ItemDeviceBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DeviceItem) {
            val context = binding.root.context

            // 1. Status Evaluasi (ONLINE, LOW_RX, LOS, OFFLINE)
            val st = item.statusLabel?.uppercase() ?: if (item.isOnline) "ONLINE" else "OFFLINE"
            binding.tvStatusLabel.text = st.replace('_', ' ')

            when (st) {
                "ONLINE" -> {
                    binding.viewStatusDot.setBackgroundResource(R.drawable.bg_dot_online)
                    binding.tvStatusLabel.setBackgroundResource(R.drawable.bg_badge_online)
                    binding.tvStatusLabel.setTextColor(ContextCompat.getColor(context, R.color.badge_success_text))
                }
                "LOW_RX" -> {
                    binding.viewStatusDot.setBackgroundResource(R.drawable.bg_pill_warning)
                    binding.tvStatusLabel.setBackgroundResource(R.drawable.bg_badge_warning)
                    binding.tvStatusLabel.setTextColor(ContextCompat.getColor(context, R.color.badge_warning_text))
                }
                "LOS" -> {
                    binding.viewStatusDot.setBackgroundResource(R.drawable.bg_dot_offline)
                    binding.tvStatusLabel.setBackgroundResource(R.drawable.bg_badge_offline)
                    binding.tvStatusLabel.setTextColor(ContextCompat.getColor(context, R.color.badge_danger_text))
                }
                else -> {
                    binding.viewStatusDot.setBackgroundResource(R.drawable.bg_dot_offline)
                    binding.tvStatusLabel.setBackgroundResource(R.drawable.bg_badge_offline)
                    binding.tvStatusLabel.setTextColor(ContextCompat.getColor(context, R.color.badge_neutral_text))
                }
            }

            // 2. Cabang & Source Badge (ACS vs OLT)
            val branch = item.branchName?.ifBlank { null }
            if (branch != null) {
                binding.tvBranch.text = branch
                binding.tvBranch.visibility = View.VISIBLE
            } else {
                binding.tvBranch.visibility = View.GONE
            }

            val src = item.dataSource?.lowercase()
            if (src == "olt") {
                binding.tvSourceBadge.text = "OLT"
                binding.tvSourceBadge.setTextColor(ContextCompat.getColor(context, R.color.badge_cyan_text))
                binding.tvSourceBadge.backgroundTintList = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(context, R.color.badge_cyan_bg))
                binding.tvSourceBadge.visibility = View.VISIBLE
            } else {
                binding.tvSourceBadge.text = "ACS"
                binding.tvSourceBadge.setTextColor(ContextCompat.getColor(context, R.color.badge_purple_text))
                binding.tvSourceBadge.backgroundTintList = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(context, R.color.badge_purple_bg))
                binding.tvSourceBadge.visibility = View.VISIBLE
            }

            // 3. SN & Nama ONU (NEVER force ZTE F609 on unknown hardware)
            binding.tvSerial.text = item.serialNumber
            val brand = item.manufacturer.takeIf {
                it.isNotBlank() && !it.equals("Unknown", true) && !it.equals("ONT", true) && !it.equals("Modem", true)
            }
            val model = item.productClass.takeIf {
                it.isNotBlank() && !it.equals("Modem", true) && !it.equals("Modem ONU", true) && !it.equals("ONT", true)
            }
            val modelName = when {
                brand != null && model != null -> if (model.contains(brand, ignoreCase = true)) model else "$brand $model"
                model != null -> model
                brand != null -> brand
                else -> "ONT"
            }
            binding.tvModel.text = modelName

            // 4. Pelanggan & PPPoE User
            val custText = if (!item.customerName.isNullOrBlank() && item.customerName != "Belum Terikat") {
                "Nama: ${item.customerName}"
            } else {
                "Pelanggan: Belum Terikat"
            }
            binding.tvCustomerName.text = custText
            binding.tvCustomerName.setOnClickListener {
                onEditNameClick?.invoke(item)
            }

            val pppoeVal = item.pppoeUsername.takeIf { it.isNotBlank() && it != "-" } ?: "-"
            binding.tvPppoe.text = "PPPoE: $pppoeVal"

            // 5. MAC / IP Host
            val mac = item.macAddress?.ifBlank { "-" } ?: "-"
            val ip = item.ipAddress?.ifBlank { "-" } ?: "-"
            binding.tvMacIpHost.text = "$mac\n$ip"

            // 6. OLT / PON
            val oltPon = item.oltPon?.ifBlank { null }
                ?: if (!item.odpName.isNullOrBlank()) "ODP: ${item.odpName}" else "OLT / PON"
            binding.tvOltPon.text = oltPon

            // 7. Redaman (RX / TX)
            if (!item.rxTxPowerFormatted.isNullOrBlank()) {
                binding.tvRxTxPower.text = item.rxTxPowerFormatted
            } else if (item.rxPower != null) {
                val txStr = if (item.txPower != null) String.format(" / %.2f dBm", item.txPower) else ""
                binding.tvRxTxPower.text = String.format("%.2f dBm%s", item.rxPower, txStr)
            } else {
                binding.tvRxTxPower.text = if (item.isOnline) "Normal" else "-"
            }

            if (item.rxPower != null) {
                val rxVal = item.rxPower
                if (rxVal < -30.0) {
                    val danger = ContextCompat.getColor(context, R.color.badge_danger_text)
                    binding.tvRxTxPower.setTextColor(danger)
                    binding.tvRxPower.setBackgroundResource(R.drawable.bg_badge_rx_bad)
                    binding.tvRxPower.setTextColor(danger)
                } else if (rxVal < -27.0) {
                    val warn = ContextCompat.getColor(context, R.color.badge_warning_text)
                    binding.tvRxTxPower.setTextColor(warn)
                    binding.tvRxPower.setBackgroundResource(R.drawable.bg_badge_warning)
                    binding.tvRxPower.setTextColor(warn)
                } else {
                    val ok = ContextCompat.getColor(context, R.color.badge_success_text)
                    binding.tvRxTxPower.setTextColor(ok)
                    binding.tvRxPower.setBackgroundResource(R.drawable.bg_badge_rx_good)
                    binding.tvRxPower.setTextColor(ok)
                }
                binding.tvRxPower.text = String.format("%.1f dBm", rxVal)
            } else {
                binding.tvRxTxPower.setTextColor(ContextCompat.getColor(context, R.color.genie_text_secondary))
                binding.tvRxPower.text = if (item.isOnline) "ONLINE" else "OFFLINE"
                binding.tvRxPower.setBackgroundResource(if (item.isOnline) R.drawable.bg_badge_rx_good else R.drawable.bg_badge_rx_bad)
                binding.tvRxPower.setTextColor(
                    ContextCompat.getColor(context, if (item.isOnline) R.color.badge_success_text else R.color.badge_danger_text)
                )
            }

            // 8. Terakhir Aktif
            val lastSeen = item.lastInform?.takeIf { it.isNotBlank() && it != "-" } ?: "Aktif Sekarang"
            binding.tvLastActive.text = lastSeen

            // 9. Aksi Buttons
            binding.btnActionDiagnosa.setOnClickListener {
                if (onDiagnosaClick != null) {
                    onDiagnosaClick.invoke(item)
                } else {
                    onItemClick(item)
                }
            }

            binding.btnActionSwap.setOnClickListener {
                onSwapClick?.invoke(item)
            }

            binding.btnActionEditName.setOnClickListener {
                onEditNameClick?.invoke(item)
            }

            // 10. Hapus Device Offline
            val isOffline = !item.isOnline || st == "OFFLINE" || st == "LOS"
            if (isOffline) {
                binding.btnActionDelete.visibility = View.VISIBLE
                binding.btnActionDelete.setOnClickListener {
                    onDeleteClick?.invoke(item)
                }
            } else {
                binding.btnActionDelete.visibility = View.GONE
            }

            // Fallback root click
            binding.root.setOnClickListener {
                onItemClick(item)
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<DeviceItem>() {
        override fun areItemsTheSame(oldItem: DeviceItem, newItem: DeviceItem): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: DeviceItem, newItem: DeviceItem): Boolean {
            return oldItem == newItem
        }
    }
}
