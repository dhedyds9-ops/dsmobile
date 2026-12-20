package com.genieacs.client.ui

import android.content.Intent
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
import com.genieacs.client.data.model.DeviceItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.network.GenieAcsNbiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityGenieacsBinding
import com.genieacs.client.ui.adapter.DeviceAdapter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class GenieAcsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGenieacsBinding
    private lateinit var prefs: AppPreferences
    private lateinit var nbiService: GenieAcsNbiService
    private lateinit var api: DsBillingApiService
    private lateinit var adapter: DeviceAdapter

    private var allCpeList: List<DeviceItem> = emptyList()
    private var searchJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGenieacsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)
        nbiService = GenieAcsNbiService(prefs.dsBillingUrl, authToken = prefs.dsBillingToken)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupToolbar()
        setupRecyclerView()
        setupSearch()
        loadGenieAcsDevices()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener { finish() }
        binding.btnRefreshAcs.setOnClickListener { loadGenieAcsDevices() }

        val host = try {
            java.net.URI(prefs.dsBillingUrl).host ?: prefs.dsBillingUrl
        } catch (_: Exception) {
            prefs.dsBillingUrl
        }
        binding.tvAcsServerHost.text = "$host • NBI TR-069 Proxy"
    }

    private fun setupRecyclerView() {
        adapter = DeviceAdapter(
            onItemClick = { dev -> openDeviceDetail(dev) },
            onDiagnosaClick = { dev -> openDeviceDetail(dev) },
            onSwapClick = { dev ->
                val intent = Intent(this, SwapOntActivity::class.java).apply {
                    putExtra(SwapOntActivity.EXTRA_OLD_SN, dev.serialNumber)
                    dev.onuId?.let { putExtra(SwapOntActivity.EXTRA_OLD_ONU_ID, it) }
                }
                startActivity(intent)
            },
            onEditNameClick = { dev -> openDeviceDetail(dev) },
            onDeleteClick = { dev ->
                confirmDeleteDevice(dev)
            }
        )

        binding.rvCpeList.layoutManager = LinearLayoutManager(this)
        binding.rvCpeList.setHasFixedSize(true)
        binding.rvCpeList.adapter = adapter

        binding.swipeRefreshCpe.setOnRefreshListener {
            loadGenieAcsDevices()
        }
    }

    private fun openDeviceDetail(dev: DeviceItem) {
        val intent = Intent(this, DeviceDetailActivity::class.java).apply {
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_ID, dev.id)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_MODEL, dev.productClass)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_MANUFACTURER, dev.manufacturer)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_SERIAL, dev.serialNumber)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_PPPOE, dev.pppoeUsername)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_CUSTOMER, dev.customerName)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_SSID, dev.ssid)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_RX, dev.rxPower ?: 0.0)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_HAS_RX, dev.rxPower != null)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_ONLINE, dev.isOnline)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_LAST_INFORM, dev.lastInform)
            putExtra(DeviceDetailActivity.EXTRA_DEVICE_ODP, dev.odpName)
        }
        startActivity(intent)
    }

    private fun setupSearch() {
        binding.etSearchCpe.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim().orEmpty()
                binding.btnClearSearchCpe.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE

                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    delay(300)
                    filterDevices(q)
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnClearSearchCpe.setOnClickListener {
            binding.etSearchCpe.setText("")
            filterDevices("")
        }
    }

    private fun loadGenieAcsDevices() {
        binding.swipeRefreshCpe.isRefreshing = true

        lifecycleScope.launch {
            // Strict GenieACS source (100% parity with Web /acs/devices — never inject OLT or fake -19.5 data)
            val res = nbiService.getDevices()
            val successList = res.getOrNull().orEmpty().filter {
                !it.serialNumber.contains("_dup_", ignoreCase = true)
            }

            binding.swipeRefreshCpe.isRefreshing = false

            if (successList.isNotEmpty()) {
                allCpeList = successList
                val onlineCount = successList.count { it.isOnline }
                val offlineCount = successList.size - onlineCount

                binding.tvTotalCpeCount.text = "${successList.size}"
                binding.tvOnlineCpeCount.text = "$onlineCount"
                binding.tvOfflineCpeCount.text = "$offlineCount"

                filterDevices(binding.etSearchCpe.text?.toString().orEmpty())
            } else {
                allCpeList = emptyList()
                adapter.submitList(emptyList())
                binding.tvTotalCpeCount.text = "0"
                binding.tvOnlineCpeCount.text = "0"
                binding.tvOfflineCpeCount.text = "0"
                binding.layoutEmptyCpe.visibility = View.VISIBLE
                if (res.isFailure) {
                    Toast.makeText(this@GenieAcsActivity, "Server GenieACS offline atau belum ada modem terhubung.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun filterDevices(query: String) {
        val q = query.lowercase().trim()
        val filtered = if (q.isBlank()) {
            allCpeList
        } else {
            allCpeList.filter { dev ->
                dev.serialNumber.lowercase().contains(q) ||
                    dev.customerName?.lowercase()?.contains(q) == true ||
                    dev.pppoeUsername.lowercase().contains(q) ||
                    dev.productClass.lowercase().contains(q) ||
                    dev.manufacturer.lowercase().contains(q) ||
                    dev.ssid.lowercase().contains(q)
            }
        }
        adapter.submitList(filtered)
        binding.layoutEmptyCpe.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun confirmDeleteDevice(dev: DeviceItem) {
        val custInfo = dev.customerName?.takeIf { it != "Belum Terikat" } ?: "Tanpa Pelanggan"

        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Hapus Perangkat GenieACS / Modem?")
            .setMessage("Apakah Anda yakin ingin menghapus modem ${dev.serialNumber} ($custInfo)? Perangkat akan dihapus dari server GenieACS TR-069 dan sistem dsBilling.")
            .setPositiveButton("Hapus") { _, _ ->
                binding.swipeRefreshCpe.isRefreshing = true
                lifecycleScope.launch {
                    // Backend me-resolve identifier (serial / GenieACS _id) ke device TR-069 & baris ONU lokal.
                    val targetAcsId = dev.serialNumber.ifBlank { dev.id }
                    val res = api.deleteAcsDevice(targetAcsId)
                    if (dev.onuId != null) {
                        try {
                            api.deleteOnu(dev.onuId.toString())
                        } catch (_: Exception) {}
                    }
                    binding.swipeRefreshCpe.isRefreshing = false
                    res.onSuccess { msg ->
                        Toast.makeText(this@GenieAcsActivity, "✅ $msg", Toast.LENGTH_SHORT).show()
                        loadGenieAcsDevices()
                    }.onFailure { err ->
                        Toast.makeText(this@GenieAcsActivity, "❌ Gagal: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }
}
