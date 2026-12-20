package com.genieacs.client.ui.adapter

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingRevenuePayment
import com.genieacs.client.databinding.ItemTransactionCardBinding
import java.text.NumberFormat
import java.util.Locale

class TransactionAdapter(
    private val onItemClick: ((DsBillingRevenuePayment) -> Unit)? = null
) : ListAdapter<DsBillingRevenuePayment, TransactionAdapter.ViewHolder>(DiffCallback) {

    fun updateData(newItems: List<DsBillingRevenuePayment>) {
        submitList(newItems)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemTransactionCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(private val binding: ItemTransactionCardBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingRevenuePayment) {
            val isExpense = item.type.equals("expense", true)
            val formatId = NumberFormat.getIntegerInstance(Locale("id", "ID"))
            val transactionAmount = if (item.harga_ppn != null && item.harga_ppn > 0) item.harga_ppn else item.amount
            val formattedAmount = formatId.format(transactionAmount.toLong())

            // Title: Customer Name or title
            val customerName = item.customer_name?.takeIf { it.isNotBlank() }
                ?: item.title?.takeIf { it.isNotBlank() }
                ?: if (isExpense) "Biaya Operasional" else "Pembayaran Pelanggan"
            binding.tvTransactionTitle.text = customerName

            // Subtitle: Ref • Package
            val refNo = item.reference_number?.takeIf { it.isNotBlank() } ?: item.subtitle?.takeIf { it.isNotBlank() } ?: "INV-${item.id ?: "-"}"
            val pkg = item.package_name?.takeIf { it.isNotBlank() }
            binding.tvTransactionSubtitle.text = if (pkg != null) "$refNo • $pkg" else refNo

            // Date
            binding.tvTransactionDate.text = item.paid_at?.ifBlank { null } ?: "Hari ini"

            // Service Type Badge
            val sType = item.service_type?.uppercase() ?: when {
                item.package_name?.contains("voucher", true) == true -> "VOUCHER"
                item.title?.contains("voucher", true) == true -> "VOUCHER"
                item.subtitle?.contains("hotspot", true) == true -> "HOTSPOT"
                else -> "PPPOE"
            }
            binding.tvServiceTypeBadge.visibility = View.VISIBLE
            binding.tvServiceTypeBadge.text = sType
            when (sType) {
                "VOUCHER" -> {
                    binding.tvServiceTypeBadge.setTextColor(Color.parseColor("#7C3AED"))
                    binding.tvServiceTypeBadge.setBackgroundResource(R.drawable.bg_pill_purple)
                }
                "HOTSPOT" -> {
                    binding.tvServiceTypeBadge.setTextColor(Color.parseColor("#D97706"))
                    binding.tvServiceTypeBadge.setBackgroundResource(R.drawable.bg_badge_warning)
                }
                else -> {
                    binding.tvServiceTypeBadge.setTextColor(Color.parseColor("#0866F5"))
                    binding.tvServiceTypeBadge.setBackgroundResource(R.drawable.bg_badge_info)
                }
            }

            // Commission Badge
            val commissionVal = item.fee_seller
            if (commissionVal != null && commissionVal > 0) {
                binding.tvCommissionBadge.visibility = View.VISIBLE
                binding.tvCommissionBadge.text = "Komisi: +Rp " + formatId.format(commissionVal.toLong())
            } else {
                binding.tvCommissionBadge.visibility = View.GONE
            }

            val ctx = binding.root.context
            if (isExpense) {
                // Red theme for Expense
                binding.tvTransactionAmount.text = "- Rp $formattedAmount"
                binding.tvTransactionAmount.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.status_offline))

                binding.layoutTransactionIcon.backgroundTintList = ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(ctx, R.color.status_offline_bg))
                binding.ivTransactionIcon.setImageResource(R.drawable.ic_wallet_card)
                binding.ivTransactionIcon.imageTintList = ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(ctx, R.color.status_offline))
            } else {
                // Green theme for Income
                binding.tvTransactionAmount.text = "+ Rp $formattedAmount"
                binding.tvTransactionAmount.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.status_online))

                binding.layoutTransactionIcon.backgroundTintList = ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(ctx, R.color.status_online_bg))
                binding.ivTransactionIcon.setImageResource(R.drawable.ic_check_circle)
                binding.ivTransactionIcon.imageTintList = ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(ctx, R.color.status_online))
            }

            binding.root.setOnClickListener {
                onItemClick?.invoke(item)
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<DsBillingRevenuePayment>() {
            override fun areItemsTheSame(
                oldItem: DsBillingRevenuePayment,
                newItem: DsBillingRevenuePayment
            ): Boolean = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: DsBillingRevenuePayment,
                newItem: DsBillingRevenuePayment
            ): Boolean = oldItem == newItem
        }
    }
}
