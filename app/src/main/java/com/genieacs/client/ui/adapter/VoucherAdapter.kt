package com.genieacs.client.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingVoucherItem
import com.genieacs.client.databinding.ItemVoucherCardBinding
import java.text.NumberFormat
import java.util.Locale

class VoucherAdapter(
    private val onItemClick: (DsBillingVoucherItem) -> Unit = {}
) : ListAdapter<DsBillingVoucherItem, VoucherAdapter.VoucherViewHolder>(DiffCallback) {

    private val currencyFormat = NumberFormat.getIntegerInstance(Locale("id", "ID"))

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VoucherViewHolder {
        val binding = ItemVoucherCardBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VoucherViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VoucherViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class VoucherViewHolder(private val binding: ItemVoucherCardBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingVoucherItem) {
            binding.tvVoucherCode.text = item.code
            binding.tvVoucherProfile.text = item.service_profile_name
            binding.tvVoucherPrice.text = "Rp " + currencyFormat.format(item.price.toLong())
            binding.tvVoucherFee.text = "+ Rp " + currencyFormat.format(item.fee_seller.toLong())
            binding.tvVoucherValidity.text = "Masa Aktif: ${item.validity_days} Hari"
            // Tampilkan jam pemakaian: jam login (aktivasi) & jam keluar (kedaluwarsa).
            binding.tvVoucherDate.text = buildString {
                if (!item.activated_at.isNullOrBlank()) append("Login: ${item.activated_at}")
                if (!item.expires_at.isNullOrBlank()) {
                    if (isNotEmpty()) append("\n")
                    append("Kedaluwarsa: ${item.expires_at}")
                }
                if (isEmpty()) {
                    append(if (!item.created_at.isNullOrBlank()) "Dibuat: ${item.created_at}" else "Stok Reseller")
                }
            }

            // Status mengikuti web: Tersedia (hijau) / Terpakai (amber) / Kedaluwarsa (merah).
            val statusNorm = item.status.lowercase()
            val ctx = binding.root.context
            when {
                statusNorm == "used" || statusNorm == "terpakai" -> {
                    binding.tvVoucherStatus.text = "Terpakai"
                    binding.tvVoucherStatus.setBackgroundResource(R.drawable.bg_badge_warning)
                    binding.tvVoucherStatus.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_warning_text))
                }
                statusNorm == "expired" || statusNorm == "kadaluarsa" -> {
                    binding.tvVoucherStatus.text = "Kedaluwarsa"
                    binding.tvVoucherStatus.setBackgroundResource(R.drawable.bg_badge_offline)
                    binding.tvVoucherStatus.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_danger_text))
                }
                else -> {
                    binding.tvVoucherStatus.text = "Tersedia"
                    binding.tvVoucherStatus.setBackgroundResource(R.drawable.bg_badge_online)
                    binding.tvVoucherStatus.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_success_text))
                }
            }

            binding.root.setOnClickListener {
                onItemClick(item)
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<DsBillingVoucherItem>() {
            override fun areItemsTheSame(
                oldItem: DsBillingVoucherItem,
                newItem: DsBillingVoucherItem
            ): Boolean = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: DsBillingVoucherItem,
                newItem: DsBillingVoucherItem
            ): Boolean = oldItem == newItem
        }
    }
}
