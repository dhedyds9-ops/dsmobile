package com.genieacs.client.ui.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.offline.OfflineSyncManager
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetOfflineSyncBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

class OfflineSyncBottomSheet(
    private val onSyncFinished: (() -> Unit)? = null
) : BottomSheetDialogFragment() {

    private var _binding: BottomSheetOfflineSyncBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var apiService: DsBillingApiService
    private lateinit var syncManager: OfflineSyncManager

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetOfflineSyncBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())
        apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)
        syncManager = OfflineSyncManager(requireContext())

        setupUI()
        setupListeners()
    }

    private fun setupUI() {
        val lastSync = syncManager.getLastSyncTime() ?: "Belum pernah sinkron"
        binding.tvLastBootstrapTime.text = "Terakhir: $lastSync"

        updatePendingQueueBadge()
    }

    private fun updatePendingQueueBadge() {
        lifecycleScope.launch {
            val count = syncManager.getPendingCount()
            if (count > 0) {
                binding.tvPendingQueueBadge.text = "⚠️ $count Aksi Belum Dikirim"
                binding.tvPendingQueueBadge.setBackgroundResource(R.drawable.bg_badge_warning)
                binding.tvPendingQueueBadge.setTextColor(ContextCompat.getColor(requireContext(), R.color.status_warning))
                binding.btnUploadPendingQueue.visibility = View.VISIBLE
            } else {
                binding.tvPendingQueueBadge.text = "✅ Semua Data Sinkron"
                binding.tvPendingQueueBadge.setBackgroundResource(R.drawable.bg_badge_online)
                binding.tvPendingQueueBadge.setTextColor(ContextCompat.getColor(requireContext(), R.color.status_online))
                binding.btnUploadPendingQueue.visibility = View.GONE
            }
        }
    }

    private fun setupListeners() {
        binding.btnSyncClose.setOnClickListener {
            dismiss()
        }

        binding.btnDownloadOfflineData.setOnClickListener {
            downloadBootstrapData()
        }

        binding.btnUploadPendingQueue.setOnClickListener {
            uploadPendingQueue()
        }
    }

    private fun downloadBootstrapData() {
        binding.pbSyncProgress.visibility = View.VISIBLE
        binding.btnDownloadOfflineData.isEnabled = false

        lifecycleScope.launch {
            val res = apiService.getBootstrapData()
            binding.pbSyncProgress.visibility = View.GONE
            binding.btnDownloadOfflineData.isEnabled = true

            res.onSuccess { data ->
                syncManager.saveBootstrapCache(data)
                binding.tvLastBootstrapTime.text = "Terakhir: Baru saja"
                val msg = "Berhasil unduh: ${data.work_orders_count} SPK, ${data.custody_count} Material, ${data.odps_count} ODP. Siap kerja offline!"
                Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                onSyncFinished?.invoke()
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal unduh data offline: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun uploadPendingQueue() {
        binding.pbSyncProgress.visibility = View.VISIBLE
        binding.btnUploadPendingQueue.isEnabled = false

        lifecycleScope.launch {
            val res = syncManager.flushQueueToServer(apiService)
            binding.pbSyncProgress.visibility = View.GONE
            binding.btnUploadPendingQueue.isEnabled = true

            res.onSuccess { batchRes ->
                val msg = "Sinkronisasi selesai: ${batchRes.success_count} berhasil, ${batchRes.failed_count} gagal."
                Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
                updatePendingQueueBadge()
                onSyncFinished?.invoke()
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal kirim antrean: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "OfflineSyncBottomSheet"
    }
}
