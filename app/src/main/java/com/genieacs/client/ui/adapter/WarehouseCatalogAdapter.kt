package com.genieacs.client.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingWarehouseItem
import com.genieacs.client.databinding.ItemWarehouseCatalogBinding

class WarehouseCatalogAdapter(
    private val onItemClick: (DsBillingWarehouseItem) -> Unit
) : ListAdapter<DsBillingWarehouseItem, WarehouseCatalogAdapter.ViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemWarehouseCatalogBinding.inflate(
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
        private val binding: ItemWarehouseCatalogBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingWarehouseItem) {
            val context = binding.root.context
            binding.tvWarehouseItemName.text = item.name

            val skuInfo = if (item.sku.isNotBlank()) "SKU: ${item.sku}" else ""
            val catInfo = if (item.category.isNotBlank()) "Kategori: ${item.category}" else ""
            val meta = listOf(skuInfo, catInfo).filter { it.isNotBlank() }.joinToString(" • ")
            binding.tvWarehouseItemCategory.text = if (meta.isNotBlank()) meta else "Barang Gudang"

            val isReady = item.available_stock > 0
            val stkStr = if (item.available_stock % 1.0 == 0.0) {
                item.available_stock.toInt().toString()
            } else {
                item.available_stock.toString()
            }

            if (isReady) {
                binding.tvWarehouseStockBadge.text = "🟢 Stok Ready: $stkStr ${item.unit}"
                binding.tvWarehouseStockBadge.setBackgroundResource(R.drawable.bg_badge_ready)
                binding.tvWarehouseStockBadge.setTextColor(ContextCompat.getColor(context, R.color.badge_success_text))
                binding.btnQuickRequest.text = "Minta"
                val cyanText = ContextCompat.getColor(context, R.color.badge_cyan_text)
                binding.btnQuickRequest.setTextColor(cyanText)
                binding.btnQuickRequest.strokeColor = android.content.res.ColorStateList.valueOf(cyanText)
            } else {
                binding.tvWarehouseStockBadge.text = "🔴 Stok Habis (Pengadaan)"
                binding.tvWarehouseStockBadge.setBackgroundResource(R.drawable.bg_badge_warning)
                binding.tvWarehouseStockBadge.setTextColor(ContextCompat.getColor(context, R.color.badge_warning_text))
                binding.btnQuickRequest.text = "Restock"
                val warnText = ContextCompat.getColor(context, R.color.status_warning)
                binding.btnQuickRequest.setTextColor(warnText)
                binding.btnQuickRequest.strokeColor = android.content.res.ColorStateList.valueOf(warnText)
            }

            // Icon by name / category
            val nameLower = item.name.lowercase()
            when {
                nameLower.contains("onu") || nameLower.contains("ont") || nameLower.contains("modem") -> {
                    binding.ivWarehouseItemIcon.setImageResource(R.drawable.ic_modem)
                    binding.ivWarehouseItemIcon.setColorFilter(ContextCompat.getColor(context, R.color.brand_purple))
                }
                nameLower.contains("kabel") || nameLower.contains("dropcore") || nameLower.contains("cable") -> {
                    binding.ivWarehouseItemIcon.setImageResource(R.drawable.ic_cable_spool)
                    binding.ivWarehouseItemIcon.setColorFilter(ContextCompat.getColor(context, R.color.status_online))
                }
                nameLower.contains("adaptor") || nameLower.contains("power") || nameLower.contains("catu") -> {
                    binding.ivWarehouseItemIcon.setImageResource(R.drawable.ic_lightning)
                    binding.ivWarehouseItemIcon.setColorFilter(ContextCompat.getColor(context, R.color.status_warning))
                }
                else -> {
                    binding.ivWarehouseItemIcon.setImageResource(R.drawable.ic_inventory_box)
                    binding.ivWarehouseItemIcon.setColorFilter(ContextCompat.getColor(context, R.color.brand_purple))
                }
            }

            binding.root.setOnClickListener {
                onItemClick(item)
            }

            binding.btnQuickRequest.setOnClickListener {
                onItemClick(item)
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<DsBillingWarehouseItem>() {
        override fun areItemsTheSame(oldItem: DsBillingWarehouseItem, newItem: DsBillingWarehouseItem): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: DsBillingWarehouseItem, newItem: DsBillingWarehouseItem): Boolean {
            return oldItem == newItem
        }
    }
}
