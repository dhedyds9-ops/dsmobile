package com.genieacs.client.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.data.model.DsBillingNotification
import com.genieacs.client.databinding.ItemNotificationBinding

class NotificationAdapter(
    private val onItemClick: (DsBillingNotification) -> Unit
) : ListAdapter<DsBillingNotification, NotificationAdapter.NotificationViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): NotificationViewHolder {
        val binding = ItemNotificationBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return NotificationViewHolder(binding)
    }

    override fun onBindViewHolder(holder: NotificationViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class NotificationViewHolder(
        private val binding: ItemNotificationBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingNotification) {
            binding.tvNotifTitle.text = item.title
            binding.tvNotifMessage.text = item.message
            binding.tvNotifTime.text = item.created_at ?: item.sent_at ?: ""

            binding.vNotifUnreadDot.visibility = if (item.isRead) View.GONE else View.VISIBLE

            binding.root.setOnClickListener {
                onItemClick(item)
                val context = binding.root.context
                val text = "${item.title} ${item.message} ${item.type ?: ""}".lowercase()
                try {
                    when {
                        text.contains("tiket") || text.contains("ticket") || text.contains("gangguan") -> {
                            context.startActivity(android.content.Intent(context, com.genieacs.client.ui.TicketsActivity::class.java))
                        }
                        text.contains("instalasi") || text.contains("pasang baru") || text.contains("spk") || text.contains("work order") -> {
                            context.startActivity(android.content.Intent(context, com.genieacs.client.ui.WorkOrderActivity::class.java))
                        }
                        text.contains("outage") || text.contains("alarm") -> {
                            context.startActivity(android.content.Intent(context, com.genieacs.client.ui.GenieAcsActivity::class.java))
                        }
                    }
                } catch (_: Exception) {}
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<DsBillingNotification>() {
        override fun areItemsTheSame(oldItem: DsBillingNotification, newItem: DsBillingNotification): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: DsBillingNotification, newItem: DsBillingNotification): Boolean {
            return oldItem == newItem
        }
    }
}
