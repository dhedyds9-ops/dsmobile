package com.genieacs.client.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingPayrollItem
import com.genieacs.client.databinding.ItemPayrollCardBinding

class PayrollAdapter(
    private val onItemClick: ((DsBillingPayrollItem) -> Unit)? = null,
    private val onPrintClick: ((DsBillingPayrollItem) -> Unit)? = null
) : ListAdapter<DsBillingPayrollItem, PayrollAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemPayrollCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(private val binding: ItemPayrollCardBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingPayrollItem) {
            binding.tvPeriodLabel.text = item.period_label.ifBlank { item.period }
            val paymentText = if (!item.payment_date.isNullOrBlank()) {
                "Dibayar: ${item.payment_date}"
            } else {
                "Jadwal: Akhir Bulan"
            }
            binding.tvPaymentDate.text = paymentText

            val isPaid = item.status.equals("paid", ignoreCase = true) || item.status.equals("lunas", ignoreCase = true)
            binding.tvStatusBadge.text = if (isPaid) "LUNAS" else item.status.uppercase()
            val ctx = binding.root.context
            if (isPaid) {
                binding.tvStatusBadge.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_success_text))
            } else {
                binding.tvStatusBadge.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_warning_text))
            }

            binding.tvBaseSalary.text = "Rp " + String.format("%,.0f", item.base_salary)
            binding.tvAllowances.text = "+ Rp " + String.format("%,.0f", item.allowances)
            binding.tvDeductions.text = "- Rp " + String.format("%,.0f", item.deductions)

            binding.tvNetSalary.text = item.net_salary_formatted.ifBlank {
                "Rp " + String.format("%,.0f", item.net_salary)
            }

            val workDaysText = if (item.work_days > 0) {
                "Kehadiran: ${item.present_days} / ${item.work_days} hari kerja"
            } else {
                "Hari Kerja: ${item.present_days} hari"
            }
            binding.tvWorkDaysInfo.text = workDaysText

            binding.root.setOnClickListener {
                onItemClick?.invoke(item)
            }

            binding.btnItemDetail.setOnClickListener {
                onItemClick?.invoke(item)
            }

            binding.btnItemPrint.setOnClickListener {
                onPrintClick?.invoke(item)
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<DsBillingPayrollItem>() {
            override fun areItemsTheSame(
                oldItem: DsBillingPayrollItem,
                newItem: DsBillingPayrollItem
            ): Boolean = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: DsBillingPayrollItem,
                newItem: DsBillingPayrollItem
            ): Boolean = oldItem == newItem
        }
    }
}
