package com.genieacs.client.ui

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingCustomerItem
import com.genieacs.client.data.model.DsBillingTicketItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityTicketsBinding
import com.genieacs.client.databinding.BottomSheetCreateTicketBinding
import com.genieacs.client.ui.adapter.TicketAdapter
import com.genieacs.client.ui.dialog.SelectCustomerDialog
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class TicketsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTicketsBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService
    private lateinit var adapter: TicketAdapter

    private var allTickets: List<DsBillingTicketItem> = emptyList()
    private var cachedCustomers: List<DsBillingCustomerItem> = emptyList()
    private var activeFilter: String = "all"
    private var currentSearch: String = ""
    private var searchJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTicketsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            binding.root.setPadding(0, statusBars.top, 0, 0)
            val density = resources.displayMetrics.density
            val margin20 = (20 * density).toInt()
            binding.fabCreateTicket.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = margin20 + navBars.bottom
                rightMargin = margin20
            }
            binding.rvTickets.setPadding(0, 0, 0, (80 * density).toInt() + navBars.bottom)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupToolbar()
        setupRecyclerView()
        setupFilters()
        setupFab()
        loadTickets()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener { finish() }
        binding.btnRefreshTickets.setOnClickListener { loadTickets() }
    }

    private fun setupRecyclerView() {
        adapter = TicketAdapter(emptyList()) { ticket ->
            showTicketDetailDialog(ticket)
        }
        binding.rvTickets.layoutManager = LinearLayoutManager(this)
        binding.rvTickets.adapter = adapter

        binding.swipeRefreshTickets.setOnRefreshListener {
            loadTickets()
        }
    }

    private fun setupFilters() {
        binding.chipGroupTicketStatus.setOnCheckedStateChangeListener { _, checkedIds ->
            if (checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            activeFilter = when (checkedIds.first()) {
                R.id.chipTicketOpen -> "open"
                R.id.chipTicketProcess -> "in_progress"
                R.id.chipTicketResolved -> "resolved"
                else -> "all"
            }
            loadTickets()
        }

        binding.etSearchTicket.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim().orEmpty()
                binding.btnClearSearchTicket.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE

                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    delay(350)
                    currentSearch = q
                    loadTickets()
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnClearSearchTicket.setOnClickListener {
            binding.etSearchTicket.setText("")
            currentSearch = ""
            loadTickets()
        }
    }

    private fun setupFab() {
        binding.fabCreateTicket.setOnClickListener {
            showCreateTicketBottomSheet()
        }
    }

    private fun loadTickets() {
        binding.swipeRefreshTickets.isRefreshing = true

        lifecycleScope.launch {
            val res = api.getTickets(
                status = if (activeFilter == "all") null else activeFilter,
                search = currentSearch.ifBlank { null }
            )
            binding.swipeRefreshTickets.isRefreshing = false

            res.onSuccess { list ->
                allTickets = list
                adapter.submitList(list)

                val openCount = list.count { it.status == "open" || it.status == "pending" }
                val procCount = list.count { it.status == "in_progress" || it.status == "started" || it.status == "assigned" }
                val resCount = list.count { it.status == "resolved" || it.status == "closed" || it.status == "completed" }

                binding.tvCountOpenTickets.text = "$openCount"
                binding.tvCountProcessTickets.text = "$procCount"
                binding.tvCountResolvedTickets.text = "$resCount"

                binding.layoutEmptyTickets.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }.onFailure { err ->
                allTickets = emptyList()
                adapter.submitList(emptyList())
                binding.tvCountOpenTickets.text = "0"
                binding.tvCountProcessTickets.text = "0"
                binding.tvCountResolvedTickets.text = "0"
                binding.layoutEmptyTickets.visibility = View.VISIBLE
                Toast.makeText(this@TicketsActivity, "Belum ada tiket gangguan yang dilaporkan.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showCreateTicketBottomSheet() {
        val sheet = BottomSheetDialog(this)
        val sheetBinding = BottomSheetCreateTicketBinding.inflate(LayoutInflater.from(this))
        sheet.setContentView(sheetBinding.root)

        var selectedCustomerForTicket: DsBillingCustomerItem? = null

        // Dialog Pencarian & Pemilihan Pelanggan
        val openCustomerPicker = {
            if (cachedCustomers.isNotEmpty()) {
                SelectCustomerDialog.show(supportFragmentManager, cachedCustomers) { cust ->
                    selectedCustomerForTicket = cust
                    val label = "${cust.name ?: "Pelanggan"} (#${cust.code ?: cust.id})"
                    sheetBinding.etTicketCustomer.setText(label)
                    sheetBinding.tilTicketCustomer.error = null

                    if (sheetBinding.etTicketTitle.text.isNullOrBlank()) {
                        sheetBinding.etTicketTitle.setText("[Gangguan] ${cust.name ?: "Klien"} - ")
                        sheetBinding.etTicketTitle.setSelection(sheetBinding.etTicketTitle.text?.length ?: 0)
                    }
                }
            } else {
                sheetBinding.tilTicketCustomer.helperText = "Memuat daftar pelanggan..."
                lifecycleScope.launch {
                    val res = api.getCustomers()
                    res.onSuccess { list ->
                        cachedCustomers = list
                        sheetBinding.tilTicketCustomer.helperText = "Ketuk untuk mencari & memilih pelanggan"
                        SelectCustomerDialog.show(supportFragmentManager, list) { cust ->
                            selectedCustomerForTicket = cust
                            val label = "${cust.name ?: "Pelanggan"} (#${cust.code ?: cust.id})"
                            sheetBinding.etTicketCustomer.setText(label)
                            sheetBinding.tilTicketCustomer.error = null

                            if (sheetBinding.etTicketTitle.text.isNullOrBlank()) {
                                sheetBinding.etTicketTitle.setText("[Gangguan] ${cust.name ?: "Klien"} - ")
                                sheetBinding.etTicketTitle.setSelection(sheetBinding.etTicketTitle.text?.length ?: 0)
                            }
                        }
                    }.onFailure { err ->
                        sheetBinding.tilTicketCustomer.helperText = "Gagal memuat pelanggan: ${err.message}"
                        Toast.makeText(this@TicketsActivity, "Gagal memuat pelanggan: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        sheetBinding.etTicketCustomer.setOnClickListener { openCustomerPicker() }
        sheetBinding.tilTicketCustomer.setEndIconOnClickListener { openCustomerPicker() }

        sheetBinding.btnSubmitTicket.setOnClickListener {
            val title = sheetBinding.etTicketTitle.text?.toString()?.trim().orEmpty()
            val desc = sheetBinding.etTicketDesc.text?.toString()?.trim().orEmpty()
            val custText = sheetBinding.etTicketCustomer.text?.toString()?.trim().orEmpty()

            if (title.isBlank()) {
                sheetBinding.tilTicketTitle.error = "Judul kendala wajib diisi"
                return@setOnClickListener
            }
            if (desc.isBlank()) {
                sheetBinding.tilTicketDesc.error = "Deskripsi kendala wajib diisi"
                return@setOnClickListener
            }

            val priority = when (sheetBinding.chipGroupPriority.checkedChipId) {
                R.id.chipPriorityUrgent -> "urgent"
                R.id.chipPriorityHigh -> "high"
                else -> "medium"
            }

            sheetBinding.btnSubmitTicket.isEnabled = false
            sheetBinding.btnSubmitTicket.text = "Mengirim..."

            val fullDesc = if (custText.isNotBlank() && selectedCustomerForTicket == null) {
                "Klien: $custText\n$desc"
            } else {
                desc
            }

            lifecycleScope.launch {
                val res = api.createTicket(
                    title = title,
                    description = fullDesc,
                    customerId = selectedCustomerForTicket?.id,
                    priority = priority
                )
                sheet.dismiss()

                res.onSuccess {
                    Toast.makeText(this@TicketsActivity, "Tiket gangguan berhasil dikirim ke NOC!", Toast.LENGTH_LONG).show()
                    loadTickets()
                }.onFailure { err ->
                    Toast.makeText(this@TicketsActivity, "Gagal mengirim tiket: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        sheet.show()
    }

    private fun showTicketDetailDialog(ticket: DsBillingTicketItem) {
        val photoCount = ticket.photos?.size ?: 0
        val info = StringBuilder().apply {
            append("• ID Tiket: #${ticket.id}\n")
            append("• Judul: ${ticket.title}\n")
            append("• Status: ${ticket.status.uppercase()}\n")
            append("• Prioritas: ${ticket.priority.uppercase()}\n")
            if (!ticket.customer_name.isNullOrBlank()) append("• Klien: ${ticket.customer_name}\n")
            if (ticket.work_order_id != null) append("• Terkait SPK: #WO-${ticket.work_order_id}\n")
            if (photoCount > 0) append("• Foto Bukti: $photoCount foto terlampir\n")
            if (!ticket.created_at.isNullOrBlank()) append("• Dilaporkan: ${ticket.created_at}\n\n")
            append("Rincian Kendala:\n${ticket.description ?: "-"}")
        }.toString()

        val role = prefs.userRole.uppercase()
        val isTech = role == "TECHNICIAN" || role == "TEKNISI" || role == "STAFF"

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(ticket.title)
            .setMessage(info)
            .setPositiveButton("Tutup", null)

        if (isTech && ticket.status != "resolved" && ticket.status != "closed") {
            if (ticket.work_order_id != null && ticket.work_order_id > 0) {
                dialog.setNeutralButton("Buka SPK #WO-${ticket.work_order_id}") { _, _ ->
                    val intent = Intent(this, WorkOrderDetailActivity::class.java).apply {
                        putExtra(WorkOrderDetailActivity.EXTRA_WORK_ORDER_ID, ticket.work_order_id)
                    }
                    startActivity(intent)
                }
            } else {
                dialog.setNeutralButton("Buka SPK Lapangan") { _, _ ->
                    val intent = Intent(this, WorkOrderActivity::class.java).apply {
                        putExtra("initial_tab", "GANGGUAN")
                    }
                    startActivity(intent)
                }
            }
        }

        dialog.show()
    }
}
