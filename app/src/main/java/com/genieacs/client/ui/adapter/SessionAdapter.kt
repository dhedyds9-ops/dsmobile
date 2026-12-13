package com.genieacs.client.ui.adapter

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingSessionItem
import com.genieacs.client.databinding.ItemSessionCardBinding

class SessionAdapter(
    private var sessions: List<DsBillingSessionItem> = emptyList(),
    private val onKickClick: (DsBillingSessionItem) -> Unit
) : RecyclerView.Adapter<SessionAdapter.SessionViewHolder>() {

    fun submitList(newList: List<DsBillingSessionItem>) {
        sessions = newList
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SessionViewHolder {
        val binding = ItemSessionCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return SessionViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SessionViewHolder, position: Int) {
        holder.bind(sessions[position])
    }

    override fun getItemCount(): Int = sessions.size

    inner class SessionViewHolder(
        private val binding: ItemSessionCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DsBillingSessionItem) {
            val type = item.type.lowercase()

            val ctx = binding.root.context
            // Badge pill styling
            when (type) {
                "pppoe" -> {
                    binding.tvSessionTypeBadge.text = "PPPoE"
                    binding.tvSessionTypeBadge.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_blue_text))
                    binding.tvSessionTypeBadge.backgroundTintList = android.content.res.ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_blue_bg))
                }
                "voucher" -> {
                    binding.tvSessionTypeBadge.text = "VOUCHER"
                    binding.tvSessionTypeBadge.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_purple_text))
                    binding.tvSessionTypeBadge.backgroundTintList = android.content.res.ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_purple_bg))
                }
                else -> {
                    binding.tvSessionTypeBadge.text = "HOTSPOT"
                    binding.tvSessionTypeBadge.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_orange_text))
                    binding.tvSessionTypeBadge.backgroundTintList = android.content.res.ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(ctx, R.color.badge_orange_bg))
                }
            }

            binding.tvSessionUsername.text = item.username ?: "-"
            
            val custText = StringBuilder()
            if (!item.customer_name.isNullOrBlank()) {
                custText.append(item.customer_name)
            }
            if (!item.service_profile.isNullOrBlank()) {
                if (custText.isNotEmpty()) custText.append(" • ")
                custText.append(item.service_profile)
            }
            binding.tvSessionCustomerName.text = if (custText.isNotEmpty()) custText.toString() else "Pelanggan Reseller"

            binding.tvSessionUptime.text = "⏱ ${item.uptime}"
            binding.tvSessionIp.text = "🌐 IP: ${item.ip_address}"
            binding.tvSessionMac.text = "MAC: ${item.mac_address}"
            binding.tvSessionRouter.text = "Router: ${item.router_name}"

            binding.btnKickSession.setOnClickListener {
                onKickClick(item)
            }
        }
    }
}
