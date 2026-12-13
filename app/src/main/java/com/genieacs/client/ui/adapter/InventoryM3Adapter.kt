package com.genieacs.client.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingCustodyItem
import com.genieacs.client.databinding.ItemInventoryM3Binding

class InventoryM3Adapter(
    private val onItemClick: (DsBillingCustodyItem) -> Unit
) : ListAdapter<DsBillingCustodyItem, InventoryM3Adapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemInventoryM3Binding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemInventoryM3Binding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingCustodyItem) {
            val context = binding.root.context
            binding.tvItemName.text = item.item_name

            val qty = if (item.available_quantity % 1.0 == 0.0) {
                item.available_quantity.toInt().toString()
            } else {
                item.available_quantity.toString()
            }
            binding.tvItemStock.text = "Tersedia: $qty ${item.unit}"

            // Icon by category/name
            val nameLower = item.item_name.lowercase()
            when {
                nameLower.contains("onu") || nameLower.contains("ont") || nameLower.contains("modem") -> {
                    binding.ivItemIcon.setImageResource(R.drawable.ic_modem)
                    binding.ivItemIcon.setColorFilter(ContextCompat.getColor(context, R.color.brand_purple))
                }
                nameLower.contains("kabel") || nameLower.contains("dropcore") || nameLower.contains("cable") -> {
                    binding.ivItemIcon.setImageResource(R.drawable.ic_cable_spool)
                    binding.ivItemIcon.setColorFilter(ContextCompat.getColor(context, R.color.status_online))
                }
                else -> {
                    binding.ivItemIcon.setImageResource(R.drawable.ic_inventory_box)
                    binding.ivItemIcon.setColorFilter(ContextCompat.getColor(context, R.color.brand_purple))
                }
            }

            binding.root.setOnClickListener {
                onItemClick(item)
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
