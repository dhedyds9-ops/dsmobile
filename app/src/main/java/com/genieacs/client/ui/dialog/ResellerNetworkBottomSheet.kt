package com.genieacs.client.ui.dialog

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingOlt
import com.genieacs.client.data.model.DsBillingOnuDevice
import com.genieacs.client.data.model.DsBillingPonPort
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetResellerNetworkBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.launch

class ResellerNetworkBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetResellerNetworkBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService

    private var currentTab = 0 // 0: OLT, 1: PON, 2: ONU
    private var oltList: List<DsBillingOlt> = emptyList()
    private var ponPortList: List<DsBillingPonPort> = emptyList()
    private var onuList: List<DsBillingOnuDevice> = emptyList()

    private var selectedOltId: Long? = null
    private var selectedPonPortId: Long? = null

    companion object {
        const val TAG = "ResellerNetworkBottomSheet"
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetResellerNetworkBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        binding.rvNetworkItems.layoutManager = LinearLayoutManager(requireContext())
        binding.rvNetworkItems.setHasFixedSize(true)
        binding.btnCloseNetworkSheet.setOnClickListener { dismiss() }

        binding.tabNetworkMode.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                currentTab = tab?.position ?: 0
                loadDataForCurrentTab()
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        binding.etSearchNetwork.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterData(s.toString())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        loadDataForCurrentTab()
    }

    private fun loadDataForCurrentTab() {
        when (currentTab) {
            0 -> loadOlts()
            1 -> {
                if (selectedOltId != null) {
                    loadPonPorts(selectedOltId!!)
                } else if (oltList.isNotEmpty()) {
                    loadPonPorts(oltList.first().id)
                } else {
                    loadOltsThenPonPorts()
                }
            }
            2 -> loadOnus()
        }
    }

    private fun showLoading(loading: Boolean) {
        binding.progressBarNetwork.visibility = if (loading) View.VISIBLE else View.GONE
    }

    private fun loadOlts() {
        showLoading(true)
        lifecycleScope.launch {
            val res = api.getOlts()
            showLoading(false)
            res.onSuccess { list ->
                oltList = list
                displayOlts(list)
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal memuat OLT: ${err.message}", Toast.LENGTH_SHORT).show()
                displayOlts(emptyList())
            }
        }
    }

    private fun loadOltsThenPonPorts() {
        showLoading(true)
        lifecycleScope.launch {
            val res = api.getOlts()
            res.onSuccess { list ->
                oltList = list
                if (list.isNotEmpty()) {
                    loadPonPorts(list.first().id)
                } else {
                    showLoading(false)
                    displayPonPorts(emptyList())
                }
            }.onFailure { err ->
                showLoading(false)
                Toast.makeText(requireContext(), "Gagal memuat OLT: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadPonPorts(oltId: Long) {
        selectedOltId = oltId
        showLoading(true)
        lifecycleScope.launch {
            val res = api.getPonPorts(oltId)
            showLoading(false)
            res.onSuccess { list ->
                ponPortList = list
                displayPonPorts(list)
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal memuat PON Port: ${err.message}", Toast.LENGTH_SHORT).show()
                displayPonPorts(emptyList())
            }
        }
    }

    private fun loadOnus() {
        showLoading(true)
        lifecycleScope.launch {
            val res = api.searchDevices(
                query = binding.etSearchNetwork.text?.toString(),
                oltId = selectedOltId,
                ponPortId = selectedPonPortId
            )
            showLoading(false)
            res.onSuccess { list ->
                onuList = list
                displayOnus(list)
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal memuat ONU: ${err.message}", Toast.LENGTH_SHORT).show()
                displayOnus(emptyList())
            }
        }
    }

    private fun filterData(query: String) {
        val q = query.trim().lowercase()
        when (currentTab) {
            0 -> {
                val filtered = oltList.filter {
                    it.name.lowercase().contains(q) ||
                    (it.code ?: "").lowercase().contains(q) ||
                    (it.ip_address ?: "").contains(q)
                }
                displayOlts(filtered)
            }
            1 -> {
                val filtered = ponPortList.filter {
                    (it.name ?: "").lowercase().contains(q) ||
                    it.port_number.toString().contains(q) ||
                    (it.port_index ?: "").contains(q)
                }
                displayPonPorts(filtered)
            }
            2 -> {
                val filtered = onuList.filter {
                    it.serial_number.lowercase().contains(q) ||
                    (it.customer_name ?: "").lowercase().contains(q) ||
                    (it.name ?: "").lowercase().contains(q)
                }
                displayOnus(filtered)
            }
        }
    }

    private fun displayOlts(list: List<DsBillingOlt>) {
        binding.tvEmptyNetwork.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        binding.rvNetworkItems.adapter = GenericNetworkAdapter(
            items = list.map { olt ->
                NetworkCardItem(
                    title = olt.name,
                    badge = olt.status?.uppercase() ?: "ACTIVE",
                    badgeColor = "#03543F",
                    badgeBg = R.drawable.bg_badge_shift_in,
                    subtitle = "Model: ${olt.brand ?: ""} ${olt.model ?: "OLT Terminal"}",
                    extra = "IP: ${olt.ip_address ?: "-"} • PON: ${olt.pon_ports_count} • ONU Online: ${olt.online_onus_count}/${olt.total_onus_count}",
                    onClick = {
                        selectedOltId = olt.id
                        binding.tabNetworkMode.getTabAt(1)?.select()
                    }
                )
            }
        )
    }

    private fun displayPonPorts(list: List<DsBillingPonPort>) {
        binding.tvEmptyNetwork.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        binding.rvNetworkItems.adapter = GenericNetworkAdapter(
            items = list.map { port ->
                NetworkCardItem(
                    title = port.name ?: "PON Port ${port.port_number}",
                    badge = port.status?.uppercase() ?: "ACTIVE",
                    badgeColor = "#03543F",
                    badgeBg = R.drawable.bg_badge_shift_in,
                    subtitle = "Index: ${port.port_index ?: "Port ${port.port_number}"}",
                    extra = "Kapasitas: ${port.total_onus} / ${port.max_onus} ONU (Online: ${port.online_onus})",
                    onClick = {
                        selectedPonPortId = port.id
                        binding.tabNetworkMode.getTabAt(2)?.select()
                    }
                )
            }
        )
    }

    private fun displayOnus(list: List<DsBillingOnuDevice>) {
        binding.tvEmptyNetwork.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        binding.rvNetworkItems.adapter = GenericNetworkAdapter(
            items = list.map { onu ->
                val qual = onu.optical_quality ?: "Belum Diukur"
                val (badgeColor, badgeBg) = when (qual) {
                    "Optimal" -> Pair("#03543F", R.drawable.bg_badge_shift_in)
                    "Toleransi" -> Pair("#92400E", R.drawable.bg_badge_shift_out)
                    else -> Pair("#991B1B", R.drawable.bg_badge_shift_out)
                }

                val rxText = if (onu.rx_power_dbm != null) "${onu.rx_power_dbm} dBm ($qual)" else "Rx: -"
                val txText = if (onu.tx_power_dbm != null) "${onu.tx_power_dbm} dBm" else "Tx: -"

                NetworkCardItem(
                    title = "${onu.serial_number} (${onu.customer_name ?: "Non-Pelanggan"})",
                    badge = onu.status?.uppercase() ?: "OFFLINE",
                    badgeColor = badgeColor,
                    badgeBg = badgeBg,
                    subtitle = "Model: ${onu.model ?: "ONT"} • SSID: ${onu.wifi_ssid ?: "-"}",
                    extra = "Daya Optik: $rxText | $txText",
                    onClick = {
                        showOnuDetailDialog(onu)
                    }
                )
            }
        )
    }

    private fun showOnuDetailDialog(onu: DsBillingOnuDevice) {
        val qual = onu.optical_quality ?: "Belum Diukur"
        val rx = onu.rx_power_dbm?.let { "$it dBm" } ?: "-"
        val options = arrayOf(
            "⚙️ Buka Panel Konfigurasi (WAN / Wi-Fi / Status)",
            "📊 Diagnostik Redaman Optik (Summon)",
            "🔄 Reboot ONT Jarak Jauh"
        )

        MaterialAlertDialogBuilder(requireContext())
            .setTitle("${onu.serial_number} (${onu.customer_name ?: "Non-Pelanggan"})")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openDeviceDetail(onu)
                    1 -> runDiagnostics(onu.serial_number)
                    2 -> confirmReboot(onu.serial_number)
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun openDeviceDetail(onu: DsBillingOnuDevice) {
        val intent = android.content.Intent(requireContext(), com.genieacs.client.ui.DeviceDetailActivity::class.java).apply {
            putExtra(com.genieacs.client.ui.DeviceDetailActivity.EXTRA_DEVICE_ID, onu.serial_number)
            putExtra(com.genieacs.client.ui.DeviceDetailActivity.EXTRA_DEVICE_SERIAL, onu.serial_number)
            putExtra(com.genieacs.client.ui.DeviceDetailActivity.EXTRA_DEVICE_MODEL, onu.model ?: "Modem ONT")
            putExtra(com.genieacs.client.ui.DeviceDetailActivity.EXTRA_DEVICE_CUSTOMER, onu.customer_name ?: "")
            putExtra(com.genieacs.client.ui.DeviceDetailActivity.EXTRA_DEVICE_PPPOE, onu.customer_code ?: "")
            putExtra(com.genieacs.client.ui.DeviceDetailActivity.EXTRA_DEVICE_SSID, onu.wifi_ssid ?: "")
            putExtra(com.genieacs.client.ui.DeviceDetailActivity.EXTRA_DEVICE_ODP, onu.odp_code ?: "")
            if (onu.rx_power_dbm != null) {
                putExtra(com.genieacs.client.ui.DeviceDetailActivity.EXTRA_DEVICE_HAS_RX, true)
                putExtra(com.genieacs.client.ui.DeviceDetailActivity.EXTRA_DEVICE_RX, onu.rx_power_dbm)
            }
            putExtra(com.genieacs.client.ui.DeviceDetailActivity.EXTRA_DEVICE_ONLINE, onu.status?.equals("online", ignoreCase = true) == true)
        }
        startActivity(intent)
    }

    private fun runDiagnostics(sn: String) {
        showLoading(true)
        lifecycleScope.launch {
            val res = api.getDeviceDiagnostics(sn)
            showLoading(false)
            res.onSuccess { data ->
                val diagMsg = """
                    SN: ${data.serial_number}
                    Status: ${data.status.uppercase()}
                    Online: ${if (data.is_online) "YA" else "TIDAK"}
                    Rx Power: ${data.rx_power_dbm ?: "-"} dBm
                    Tx Power: ${data.tx_power_dbm ?: "-"} dBm
                    Kualitas: ${data.optical_quality}
                    Terakhir Aktif: ${data.last_seen_at ?: "-"}
                """.trimIndent()

                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Hasil Diagnostik Jaringan")
                    .setMessage(diagMsg)
                    .setPositiveButton("OK", null)
                    .show()
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Diagnostik gagal: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmReboot(sn: String) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Konfirmasi Reboot ONT")
            .setMessage("Kirim perintah restart jarak jauh via TR-069 GenieACS ke perangkat $sn? Layanan internet pelanggan akan terputus sesaat.")
            .setPositiveButton("Reboot Sekarang") { _, _ ->
                showLoading(true)
                lifecycleScope.launch {
                    val res = api.rebootAcsDevice(sn)
                    showLoading(false)
                    res.onSuccess { msg ->
                        Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                    }.onFailure { err ->
                        Toast.makeText(requireContext(), "Reboot gagal: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    data class NetworkCardItem(
        val title: String,
        val badge: String,
        val badgeColor: String,
        val badgeBg: Int,
        val subtitle: String,
        val extra: String,
        val onClick: () -> Unit
    )

    class GenericNetworkAdapter(
        private val items: List<NetworkCardItem>
    ) : RecyclerView.Adapter<GenericNetworkAdapter.ViewHolder>() {

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val tvTitle: TextView = view.findViewById(R.id.tvItemTitle)
            val tvBadge: TextView = view.findViewById(R.id.tvItemBadge)
            val tvSubtitle: TextView = view.findViewById(R.id.tvItemSubtitle)
            val tvExtra: TextView = view.findViewById(R.id.tvItemExtra)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_reseller_network_card, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.tvTitle.text = item.title
            holder.tvBadge.text = item.badge
            holder.tvBadge.setBackgroundResource(item.badgeBg)
            holder.tvBadge.setTextColor(android.graphics.Color.parseColor(item.badgeColor))
            holder.tvSubtitle.text = item.subtitle
            holder.tvExtra.text = item.extra
            holder.itemView.setOnClickListener { item.onClick() }
        }

        override fun getItemCount(): Int = items.size
    }
}
