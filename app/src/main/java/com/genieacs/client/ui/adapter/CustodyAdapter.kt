package com.genieacs.client.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.data.model.DsBillingCustodyItem
import com.genieacs.client.databinding.ItemCustodyMaterialBinding

class CustodyAdapter(
    private val onTransferClick: (DsBillingCustodyItem) -> Unit,
    private val onReturnClick: (DsBillingCustodyItem) -> Unit,
    private val onItemClick: ((DsBillingCustodyItem) -> Unit)? = null
) : ListAdapter<DsBillingCustodyItem, CustodyAdapter.CustodyViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CustodyViewHolder {
        val binding = ItemCustodyMaterialBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return CustodyViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CustodyViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class CustodyViewHolder(
        private val binding: ItemCustodyMaterialBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingCustodyItem) {
            // Category & SKU
            binding.tvMaterialCategory.text = "${item.category.uppercase()} • ${item.sku}"

            // Serialized Badge
            binding.tvSerialBadge.visibility = if (item.is_serialized) View.VISIBLE else View.GONE

            // Name
            binding.tvMaterialName.text = item.item_name

            // Available Quantity
            val availQtyStr = if (item.available_quantity % 1.0 == 0.0) {
                "${item.available_quantity.toInt()} ${item.unit}"
            } else {
                "${item.available_quantity} ${item.unit}"
            }
            binding.tvAvailableQty.text = "Tersedia: $availQtyStr"

            // Breakdown
            binding.tvUsageBreakdown.text = "Total: ${item.quantity} | Terpakai: ${item.used_quantity} | Retur: ${item.returned_quantity}"

            // Serial Number
            if (!item.serial_number.isNullOrBlank()) {
                binding.tvSerialNumber.visibility = View.VISIBLE
                binding.tvSerialNumber.text = "🔢 Serial Number: ${item.serial_number}"
            } else {
                binding.tvSerialNumber.visibility = View.GONE
            }

            // Click Listeners
            binding.root.setOnClickListener {
                onItemClick?.invoke(item)
            }
            binding.btnTransferCustody.setOnClickListener {
                onTransferClick(item)
            }
            binding.btnReturnMaterial.setOnClickListener {
                onReturnClick(item)
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<DsBillingCustodyItem>() {
        override fun areItemsTheSame(oldItem: DsBillingCustodyItem, newItem: DsBillingCustodyItem): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: DsBillingCustodyItem, newItem: DsBillingCustodyItem): Boolean {
            return oldItem == newItem
        }
    }
}
