package com.genieacs.client.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingServiceProfileItem
import com.genieacs.client.databinding.ItemServiceProfileBinding
import java.text.NumberFormat
import java.util.Locale

class ServiceProfileAdapter(
    private val onProfileSelected: (DsBillingServiceProfileItem) -> Unit
) : ListAdapter<DsBillingServiceProfileItem, ServiceProfileAdapter.ViewHolder>(DiffCallback) {

    private var selectedId: Long? = null

    fun setSelectedId(id: Long?) {
        val prev = selectedId
        selectedId = id
        notifyDataSetChanged()
    }

    fun getSelectedId(): Long? = selectedId

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemServiceProfileBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(private val binding: ItemServiceProfileBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingServiceProfileItem) {
            val isSelected = (item.id == selectedId)
            binding.tvProfileName.text = item.name
            
            val speed = item.speed_limit ?: "Uncapped / Dynamic"
            binding.tvProfileSpeed.text = "Kecepatan: $speed"

            val priceFormatted = if (item.isFreePackage || item.price <= 0) {
                "Paket Gratis (Rp 0)"
            } else {
                val nf = NumberFormat.getCurrencyInstance(Locale("id", "ID"))
                nf.format(item.price).replace(",00", "") + "/bln"
            }
            binding.tvProfilePrice.text = priceFormatted

            binding.rbSelected.isChecked = isSelected

            val ctx = binding.root.context
            if (isSelected) {
                binding.cardProfile.strokeColor = androidx.core.content.ContextCompat.getColor(ctx, R.color.genie_blue)
                binding.cardProfile.setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.spk_selected_bg))
            } else {
                binding.cardProfile.strokeColor = androidx.core.content.ContextCompat.getColor(ctx, R.color.genie_border)
                binding.cardProfile.setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.genie_card_bg))
            }

            binding.root.setOnClickListener {
                setSelectedId(item.id)
                onProfileSelected(item)
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<DsBillingServiceProfileItem>() {
            override fun areItemsTheSame(
                oldItem: DsBillingServiceProfileItem,
                newItem: DsBillingServiceProfileItem
            ): Boolean = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: DsBillingServiceProfileItem,
                newItem: DsBillingServiceProfileItem
            ): Boolean = oldItem == newItem
        }
    }
}
