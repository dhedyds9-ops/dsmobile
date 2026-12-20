package com.genieacs.client.ui.adapter

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingCustomerItem
import com.genieacs.client.databinding.ItemCustomerCardBinding

class CustomerAdapter(
    private val onMoreClick: ((DsBillingCustomerItem) -> Unit)? = null,
    private val onItemClick: ((DsBillingCustomerItem) -> Unit)? = null
) : ListAdapter<DsBillingCustomerItem, CustomerAdapter.CustomerViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CustomerViewHolder {
        val binding = ItemCustomerCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return CustomerViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CustomerViewHolder, position: Int) {
        holder.bind(getItem(position), position)
    }

    inner class CustomerViewHolder(
        private val binding: ItemCustomerCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingCustomerItem, position: Int) {
            val ctx = binding.root.context

            // 1. Customer Name
            binding.tvCustomerName.text = item.name ?: "Pelanggan #${item.id}"

            // 2. Code & Username — hanya tampilkan data nyata dari server (tanpa fallback palsu)
            val identity = listOfNotNull(
                item.code?.ifBlank { null },
                item.service?.username?.ifBlank { null }
            ).joinToString(" • ")
            binding.tvCustomerCode.text = identity.ifBlank { "Belum ada kode layanan" }

            // 3. Package & Area — hanya tampilkan bila tersedia dari server
            val profileLine = listOfNotNull(
                item.service?.profile_name?.ifBlank { null },
                item.address?.ifBlank { null }
            ).joinToString(" • ")
            binding.tvCustomerProfile.text = profileLine.ifBlank { "Paket & alamat belum dilengkapi" }

            // 4. Status Badge Pill & Service Type Pill
            val sType = item.service?.service_type?.lowercase() ?: "pppoe"
            if (sType.contains("hotspot")) {
                binding.tvServiceTypePill.text = "Hotspot"
                binding.tvServiceTypePill.setTextColor(ContextCompat.getColor(ctx, R.color.badge_orange_text))
                binding.tvServiceTypePill.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.badge_orange_bg))
            } else {
                binding.tvServiceTypePill.text = "PPPoE"
                binding.tvServiceTypePill.setTextColor(ContextCompat.getColor(ctx, R.color.badge_blue_text))
                binding.tvServiceTypePill.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.badge_blue_bg))
            }

            // 4. Status Badge = status koneksi nyata (SSOT parity web crm/customer/index):
            // Isolir (suspend billing) > Online (sesi RADIUS aktif) > Offline.
            val status = item.status.lowercase()
            val svcStatus = item.service?.status?.lowercase().orEmpty()
            val isSuspended = status.contains("isol") || status.contains("suspend") ||
                svcStatus.contains("suspend")
            when {
                isSuspended -> {
                    binding.tvCustomerStatus.text = "● Isolir"
                    binding.tvCustomerStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_warning))
                    binding.tvCustomerStatus.background = ContextCompat.getDrawable(ctx, R.drawable.bg_badge_warning_pill)
                }
                item.service?.is_online == true -> {
                    binding.tvCustomerStatus.text = "● Online"
                    binding.tvCustomerStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_online))
                    binding.tvCustomerStatus.background = ContextCompat.getDrawable(ctx, R.drawable.bg_badge_online)
                }
                else -> {
                    binding.tvCustomerStatus.text = "● Offline"
                    binding.tvCustomerStatus.setTextColor(ContextCompat.getColor(ctx, R.color.genie_text_secondary))
                    binding.tvCustomerStatus.background = ContextCompat.getDrawable(ctx, R.drawable.bg_badge_gray_pill)
                }
            }

            // 5. Avatar Pastel Background Palette (Blue, Amber, Purple, Mint)
            val bgResIds = intArrayOf(R.color.status_info_bg, R.color.status_warning_bg, R.color.badge_purple_bg, R.color.status_online_bg)
            val tintResIds = intArrayOf(R.color.isp_blue, R.color.isp_amber, R.color.isp_purple, R.color.isp_emerald)
            val colorIdx = kotlin.math.abs(position % 4)

            binding.layoutAvatarContainer.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, bgResIds[colorIdx]))
            binding.ivCustomerAvatar.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, tintResIds[colorIdx]))

            // 6. Click Actions
            binding.btnMoreActions.setOnClickListener {
                onMoreClick?.invoke(item) ?: onItemClick?.invoke(item)
            }

            binding.root.setOnClickListener {
                onItemClick?.invoke(item)
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<DsBillingCustomerItem>() {
            override fun areItemsTheSame(
                oldItem: DsBillingCustomerItem,
                newItem: DsBillingCustomerItem
            ): Boolean = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: DsBillingCustomerItem,
                newItem: DsBillingCustomerItem
            ): Boolean = oldItem == newItem
        }
    }
}
