package com.genieacs.client.ui.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.data.model.DsBillingNotification
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetNotificationsBinding
import com.genieacs.client.ui.adapter.NotificationAdapter
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

class NotificationsBottomSheet(
    private val onNotificationsChanged: (() -> Unit)? = null
) : BottomSheetDialogFragment() {

    private var _binding: BottomSheetNotificationsBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var apiService: DsBillingApiService
    private lateinit var adapter: NotificationAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetNotificationsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())
        apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        setupUI()
        setupListeners()
        loadNotifications()
    }

    private fun setupUI() {
        adapter = NotificationAdapter { notif ->
            markAsRead(notif)
        }

        binding.rvNotifications.layoutManager = LinearLayoutManager(requireContext())
        binding.rvNotifications.setHasFixedSize(true)
        binding.rvNotifications.adapter = adapter

        binding.swipeRefreshNotif.setOnRefreshListener {
            loadNotifications()
        }
    }

    private fun setupListeners() {
        binding.btnNotifClose.setOnClickListener {
            dismiss()
        }

        binding.btnMarkAllRead.setOnClickListener {
            markAllAsRead()
        }
    }

    private fun loadNotifications() {
        binding.swipeRefreshNotif.isRefreshing = true

        lifecycleScope.launch {
            val res = apiService.getNotifications()
            binding.swipeRefreshNotif.isRefreshing = false

            res.onSuccess { (unreadCount, list) ->
                adapter.submitList(list)
                binding.layoutEmptyNotif.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE

                binding.tvNotifHeaderSubtitle.text = if (unreadCount > 0) {
                    "$unreadCount notifikasi baru belum dibaca"
                } else {
                    "Semua notifikasi sudah dibaca"
                }
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal memuat notifikasi: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun markAsRead(notif: DsBillingNotification) {
        if (notif.isRead) return

        lifecycleScope.launch {
            apiService.markNotificationRead(notif.id).onSuccess {
                loadNotifications()
                onNotificationsChanged?.invoke()
            }
        }
    }

    private fun markAllAsRead() {
        lifecycleScope.launch {
            apiService.markAllNotificationsRead().onSuccess {
                Toast.makeText(requireContext(), "Seluruh notifikasi ditandai dibaca", Toast.LENGTH_SHORT).show()
                loadNotifications()
                onNotificationsChanged?.invoke()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "NotificationsBottomSheet"
    }
}
