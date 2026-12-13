package com.genieacs.client.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.data.model.DsBillingActivityLogItem
import com.genieacs.client.databinding.ItemActivityLogBinding

class ActivityLogAdapter : ListAdapter<DsBillingActivityLogItem, ActivityLogAdapter.ActivityLogViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ActivityLogViewHolder {
        val binding = ItemActivityLogBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ActivityLogViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ActivityLogViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ActivityLogViewHolder(
        private val binding: ItemActivityLogBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingActivityLogItem) {
            binding.tvActivityTitle.text = item.title
            binding.tvActivityDesc.text = item.description
            binding.tvActivityTime.text = item.timestamp
            binding.tvActivityBadge.text = item.badge

            item.badge_color?.let { colorStr ->
                try {
                    val color = Color.parseColor(colorStr)
                    binding.tvActivityBadge.setTextColor(color)
                } catch (_: Exception) {}
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<DsBillingActivityLogItem>() {
        override fun areItemsTheSame(oldItem: DsBillingActivityLogItem, newItem: DsBillingActivityLogItem): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: DsBillingActivityLogItem, newItem: DsBillingActivityLogItem): Boolean {
            return oldItem == newItem
        }
    }
}
