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
import com.genieacs.client.data.model.DsBillingInvoiceItem
import com.genieacs.client.databinding.ItemInvoiceCardBinding

class InvoiceAdapter(
    private val onPayCashClick: (DsBillingInvoiceItem) -> Unit,
    private val onPrintReceiptClick: (DsBillingInvoiceItem) -> Unit
) : ListAdapter<DsBillingInvoiceItem, InvoiceAdapter.ViewHolder>(DiffCallback) {

    fun updateData(newItems: List<DsBillingInvoiceItem>) {
        submitList(newItems)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemInvoiceCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(private val binding: ItemInvoiceCardBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingInvoiceItem) {
            val invNo = item.invoice_number ?: "INV-${item.id}"
            binding.tvInvoiceNumber.text = invNo

            // 1. Period / Month (e.g. April 2025)
            val periodText = item.period?.ifBlank { null } 
                ?: item.service_profile_name?.ifBlank { null }
                ?: "Periode Berjalan"
            binding.tvServiceProfileAndPeriod.text = periodText

            // 2. Amount (e.g. Rp 350.000)
            val totalVal = item.amount ?: item.total_amount ?: 0.0
            val formattedAmount = java.text.NumberFormat.getIntegerInstance(java.util.Locale("id", "ID")).format(totalVal.toLong())
            binding.tvTotalAmount.text = "Rp $formattedAmount"

            // 3. Customer Info (e.g. Budi Santoso • INV-202611-0012)
            val custName = item.customer_name?.ifBlank { null } ?: "Pelanggan #${item.customer_id ?: "-"}"
            binding.tvCustomerNameAndCode.text = "$custName • $invNo"

            // 4. Due Date / Registration Date (e.g. 10 Apr 2025)
            val due = item.due_date?.ifBlank { null } ?: "10 Tiap Bulan"
            binding.tvDueDate.text = due

            // 5. Status Pill & Status Circle Icon
            val isPaid = item.status.equals("paid", true) || item.status.equals("lunas", true)
            val isOverdue = item.status.equals("overdue", true) || item.status.equals("terlambat", true)

            val ctx = binding.root.context
            if (isPaid) {
                binding.tvInvoiceStatusBadge.text = "Lunas ›"
                binding.tvInvoiceStatusBadge.setBackgroundResource(R.drawable.bg_badge_online)
                binding.tvInvoiceStatusBadge.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_success_text))

                binding.layoutStatusCircle.backgroundTintList = ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(ctx, R.color.status_online_bg))
                binding.ivStatusCheck.setImageResource(R.drawable.ic_check_circle)
                binding.ivStatusCheck.imageTintList = ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(ctx, R.color.status_online))

                binding.layoutInvoiceActions.visibility = View.VISIBLE
                binding.btnPayCash.visibility = View.GONE
                binding.btnPrintReceipt.text = "Struk & WA"
            } else {
                binding.tvInvoiceStatusBadge.text = if (isOverdue) "Overdue ›" else "Belum Lunas ›"
                binding.tvInvoiceStatusBadge.setBackgroundResource(R.drawable.bg_badge_warning)
                binding.tvInvoiceStatusBadge.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_warning_text))

                binding.layoutStatusCircle.backgroundTintList = ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(ctx, R.color.status_warning_bg))
                binding.ivStatusCheck.setImageResource(R.drawable.ic_pending_circle)
                binding.ivStatusCheck.imageTintList = ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(ctx, R.color.status_warning))

                binding.layoutInvoiceActions.visibility = View.VISIBLE
                binding.btnPayCash.visibility = View.VISIBLE
                binding.btnPrintReceipt.text = "Cetak Struk"
            }

            binding.btnPayCash.setOnClickListener {
                onPayCashClick(item)
            }

            binding.btnPrintReceipt.setOnClickListener {
                onPrintReceiptClick(item)
            }

            binding.root.setOnClickListener {
                if (!isPaid) {
                    onPayCashClick(item)
                } else {
                    onPrintReceiptClick(item)
                }
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<DsBillingInvoiceItem>() {
            override fun areItemsTheSame(
                oldItem: DsBillingInvoiceItem,
                newItem: DsBillingInvoiceItem
            ): Boolean = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: DsBillingInvoiceItem,
                newItem: DsBillingInvoiceItem
            ): Boolean = oldItem == newItem
        }
    }
}
