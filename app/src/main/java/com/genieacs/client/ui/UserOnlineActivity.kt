package com.genieacs.client.ui

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingSessionItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityUserOnlineBinding
import com.genieacs.client.ui.adapter.SessionAdapter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class UserOnlineActivity : AppCompatActivity() {

    private lateinit var binding: ActivityUserOnlineBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService
    private lateinit var adapter: SessionAdapter

    private var activeTab: String = "all"
    private var currentSearch: String = ""
    private var searchJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityUserOnlineBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupUI()
        loadSessions()
    }

    private fun setupUI() {
        binding.btnBack.setOnClickListener { finish() }

        adapter = SessionAdapter { session ->
            confirmKickSession(session)
        }

        binding.rvSessions.layoutManager = LinearLayoutManager(this)
        binding.rvSessions.setHasFixedSize(true)
        binding.rvSessions.adapter = adapter

        binding.swipeRefreshSessions.setOnRefreshListener {
            loadSessions()
        }

        // Chip Tabs
        binding.chipGroupTabs.setOnCheckedStateChangeListener { _, checkedIds ->
            if (checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            activeTab = when (checkedIds.first()) {
                R.id.chipTabPppoe -> "pppoe"
                R.id.chipTabHotspot -> "hotspot"
                R.id.chipTabVoucher -> "voucher"
                else -> "all"
            }
            loadSessions()
        }

        // Search Input
        binding.etSearchSession.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim().orEmpty()
                binding.btnClearSearch.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE

                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    delay(400)
                    currentSearch = q
                    loadSessions()
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnClearSearch.setOnClickListener {
            binding.etSearchSession.setText("")
            currentSearch = ""
            loadSessions()
        }
    }

    private fun loadSessions() {
        lifecycleScope.launch {
            binding.pbLoading.visibility = if (!binding.swipeRefreshSessions.isRefreshing) View.VISIBLE else View.GONE

            val res = api.getSessions(tab = activeTab, search = currentSearch.ifBlank { null })
            binding.swipeRefreshSessions.isRefreshing = false
            binding.pbLoading.visibility = View.GONE

            res.onSuccess { response ->
                val stats = response.stats
                binding.chipTabAll.text = "Semua (${stats.total})"
                binding.chipTabPppoe.text = "PPPoE (${stats.pppoe})"
                binding.chipTabHotspot.text = "Hotspot (${stats.hotspot})"
                binding.chipTabVoucher.text = "Voucher (${stats.voucher})"
                binding.tvTotalSessionsBadge.text = "${stats.total} Online"

                val list = response.data
                adapter.submitList(list)

                if (list.isEmpty()) {
                    binding.layoutEmptyState.visibility = View.VISIBLE
                    binding.rvSessions.visibility = View.GONE
                } else {
                    binding.layoutEmptyState.visibility = View.GONE
                    binding.rvSessions.visibility = View.VISIBLE
                }
            }.onFailure { err ->
                Toast.makeText(this@UserOnlineActivity, "Gagal memuat sesi: ${err.message}", Toast.LENGTH_SHORT).show()
                if (adapter.itemCount == 0) {
                    binding.layoutEmptyState.visibility = View.VISIBLE
                    binding.rvSessions.visibility = View.GONE
                }
            }
        }
    }

    private fun confirmKickSession(session: DsBillingSessionItem) {
        val userName = session.username ?: "user"
        MaterialAlertDialogBuilder(this)
            .setTitle("Putuskan Sesi?")
            .setMessage("Apakah Anda yakin ingin memutuskan sesi untuk user '$userName' dari router '${session.router_name}'?")
            .setPositiveButton("Putuskan") { _, _ ->
                executeKick(session)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun executeKick(session: DsBillingSessionItem) {
        lifecycleScope.launch {
            val progress = Toast.makeText(this@UserOnlineActivity, "Memutuskan sesi ${session.username}...", Toast.LENGTH_SHORT)
            progress.show()

            val kickRes = api.kickSession(session.type, session.id)
            kickRes.onSuccess { success ->
                if (success) {
                    Toast.makeText(this@UserOnlineActivity, "Sesi ${session.username} berhasil diputuskan!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@UserOnlineActivity, "Permintaan putus sesi dikirim ke router.", Toast.LENGTH_SHORT).show()
                }
                loadSessions()
            }.onFailure { err ->
                Toast.makeText(this@UserOnlineActivity, "Gagal putuskan sesi: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
}
