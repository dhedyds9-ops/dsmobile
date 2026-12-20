package com.genieacs.client.ui.dialog

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.data.model.DsBillingTechnician
import com.genieacs.client.data.model.DsBillingWorkOrder
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetWorkOrdersBinding
import com.genieacs.client.ui.adapter.WorkOrderAdapter
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

class WorkOrdersBottomSheet(
    private val onSelectWorkOrderForModem: ((DsBillingWorkOrder) -> Unit)? = null
) : BottomSheetDialogFragment() {

    private var _binding: BottomSheetWorkOrdersBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var adapter: WorkOrderAdapter
    private var allOrders: List<DsBillingWorkOrder> = emptyList()
    private var currentFilter: String = "ALL"

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetWorkOrdersBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())

        setupUI()
        setupListeners()

        if (prefs.isDsBillingConnected) {
            showConnectedView()
            loadWorkOrders()
        } else {
            showDisconnectedView()
        }
    }

    private fun setupUI() {
        adapter = WorkOrderAdapter(
            onStartClick = { order -> confirmStartOrder(order) },
            onCompleteClick = { order -> confirmCompleteOrder(order) },
            onFindInGenieAcsClick = { order -> handleModemActionForOrder(order) },
            onAddMaterialClick = { order -> showAddMaterialDialog(order) },
            onItemClick = { order -> showOrderDetailDialog(order) },
            onAssignClick = { order -> showAssignTechnicianDialog(order) },
            onEvidenceClick = { order -> showWorkEvidenceBottomSheet(order) }
        )

        binding.rvWorkOrders.layoutManager = LinearLayoutManager(requireContext())
        binding.rvWorkOrders.setHasFixedSize(true)
        binding.rvWorkOrders.adapter = adapter

        binding.swipeRefreshOrders.setOnRefreshListener {
            loadWorkOrders()
        }

        binding.etDsBillingUrl.setText(prefs.dsBillingUrl)
    }

    private fun setupListeners() {
        binding.btnClose.setOnClickListener {
            dismiss()
        }

        binding.btnConfigDsBilling.setOnClickListener {
            showConfigOptionsDialog()
        }

        binding.btnLoginDsBilling.setOnClickListener {
            attemptLogin()
        }

        binding.chipFilterAll.setOnClickListener {
            currentFilter = "ALL"
            applyOrderFilter()
        }
        binding.chipFilterAssigned.setOnClickListener {
            currentFilter = "ASSIGNED"
            applyOrderFilter()
        }
        binding.chipFilterPending.setOnClickListener {
            currentFilter = "PENDING"
            applyOrderFilter()
        }
        binding.chipFilterInProgress.setOnClickListener {
            currentFilter = "IN_PROGRESS"
            applyOrderFilter()
        }
        binding.chipFilterApproval.setOnClickListener {
            currentFilter = "PENDING_APPROVAL"
            applyOrderFilter()
        }
        binding.chipFilterCompleted.setOnClickListener {
            currentFilter = "COMPLETED"
            applyOrderFilter()
        }
    }

    private fun showDisconnectedView() {
        binding.layoutDisconnected.visibility = View.VISIBLE
        binding.layoutConnected.visibility = View.GONE
        binding.tvDsBillingStatus.text = "Belum terhubung ke DSBilling"
    }

    private fun showConnectedView() {
        binding.layoutDisconnected.visibility = View.GONE
        binding.layoutConnected.visibility = View.VISIBLE
        val userLabel = if (prefs.dsBillingUserName.isNotBlank()) prefs.dsBillingUserName else prefs.dsBillingUserEmail
        val roleLabel = prefs.userRole.ifBlank { "Staff" }
        binding.tvDsBillingStatus.text = "Terhubung: $userLabel [$roleLabel] (${prefs.dsBillingUrl})"
    }

    private fun attemptLogin() {
        val url = binding.etDsBillingUrl.text.toString().trim()
        val email = binding.etDsBillingEmail.text.toString().trim()
        val pass = binding.etDsBillingPassword.text.toString()

        if (url.isBlank()) {
            Toast.makeText(requireContext(), "URL Server DSBilling harus diisi", Toast.LENGTH_SHORT).show()
            return
        }
        if (email.isBlank() || pass.isBlank()) {
            Toast.makeText(requireContext(), "Email & Password harus diisi", Toast.LENGTH_SHORT).show()
            return
        }

        binding.pbLogin.visibility = View.VISIBLE
        binding.btnLoginDsBilling.isEnabled = false

        val apiService = DsBillingApiService(baseUrl = url)

        lifecycleScope.launch {
            val res = apiService.login(email, pass)
            binding.pbLogin.visibility = View.GONE
            binding.btnLoginDsBilling.isEnabled = true

            res.onSuccess { loginRes ->
                prefs.dsBillingUrl = url
                prefs.dsBillingToken = loginRes.token
                prefs.dsBillingUserName = loginRes.user.name
                prefs.dsBillingUserEmail = loginRes.user.email
                prefs.userRole = loginRes.user.role
                prefs.permissions = loginRes.user.permissions

                loginRes.acs_config?.url?.let { acsUrl ->
                    if (acsUrl.isNotBlank()) {
                        prefs.serverUrl = acsUrl
                    }
                }
                loginRes.acs_config?.username?.let { acsUser ->
                    if (acsUser.isNotBlank()) {
                        prefs.username = acsUser
                    }
                }

                Toast.makeText(requireContext(), "Berhasil login sebagai ${loginRes.user.role}!", Toast.LENGTH_SHORT).show()
                showConnectedView()
                loadWorkOrders()
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Gagal login: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun loadWorkOrders() {
        binding.pbLoadingOrders.visibility = View.VISIBLE
        binding.layoutEmptyOrders.visibility = View.GONE

        val apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        lifecycleScope.launch {
            val res = apiService.getWorkOrders()
            binding.pbLoadingOrders.visibility = View.GONE
            binding.swipeRefreshOrders.isRefreshing = false

            res.onSuccess { list ->
                allOrders = list
                applyOrderFilter()
            }.onFailure { err ->
                val syncManager = com.genieacs.client.data.offline.OfflineSyncManager(requireContext())
                lifecycleScope.launch {
                    val cached = syncManager.getCachedWorkOrders()
                    if (cached.isNotEmpty()) {
                        allOrders = cached
                        applyOrderFilter()
                        Toast.makeText(requireContext(), "Mode Offline: Memuat ${cached.size} SPK dari cache lokal.", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(requireContext(), "Gagal memuat SPK: ${err.message}", Toast.LENGTH_LONG).show()
                        if (allOrders.isEmpty()) {
                            binding.layoutEmptyOrders.visibility = View.VISIBLE
                            binding.tvEmptyOrdersMessage.text = "Gagal memuat SPK.\nPeriksa koneksi ke ${prefs.dsBillingUrl}"
                        }
                    }
                }
            }
        }
    }

    private fun applyOrderFilter() {
        val filtered = when (currentFilter) {
            "ASSIGNED" -> allOrders.filter { it.isAssigned }
            "PENDING" -> allOrders.filter { it.isPending }
            "IN_PROGRESS" -> allOrders.filter { it.isInProgress }
            "PENDING_APPROVAL" -> allOrders.filter { it.isPendingApproval }
            "COMPLETED" -> allOrders.filter { it.isCompleted }
            else -> allOrders
        }
        adapter.submitList(filtered)

        if (filtered.isEmpty()) {
            binding.layoutEmptyOrders.visibility = View.VISIBLE
            binding.tvEmptyOrdersMessage.text = when (currentFilter) {
                "ASSIGNED" -> "Tidak ada SPK yang berstatus Ditugaskan."
                "PENDING" -> "Tidak ada SPK yang berstatus Menunggu."
                "IN_PROGRESS" -> "Tidak ada SPK yang sedang dikerjakan."
                "PENDING_APPROVAL" -> "Tidak ada SPK yang menunggu approval."
                "COMPLETED" -> "Belum ada SPK yang diselesaikan."
                else -> "Belum ada SPK yang ditugaskan ke akun Anda."
            }
        } else {
            binding.layoutEmptyOrders.visibility = View.GONE
        }
    }

    private fun showOrderDetailDialog(order: DsBillingWorkOrder) {
        val ctx = requireContext()
        val customer = order.customer
        val custName = customer?.name ?: "Pelanggan Umum"
        val phone = customer?.phone?.takeIf { it.isNotBlank() } ?: customer?.whatsapp
        val address = customer?.address?.takeIf { it.isNotBlank() } ?: "Alamat tidak tersedia"

        val sb = StringBuilder()
        sb.append("📋 SPK #${order.id}: ${order.title ?: "Tugas"}\n")
        sb.append("📊 Status: ${order.statusDisplay} | Prioritas: ${order.priorityDisplay}\n\n")
        sb.append("👤 Pelanggan: $custName\n")
        if (!customer?.customer_code.isNullOrBlank()) {
            sb.append("🆔 ID Pelanggan: ${customer?.customer_code}\n")
        }
        if (!phone.isNullOrBlank()) {
            sb.append("📞 Kontak: $phone\n")
        }
        sb.append("📍 Alamat: $address\n\n")

        if (!order.description.isNullOrBlank()) {
            sb.append("📝 Deskripsi Pekerjaan:\n${order.description}\n\n")
        }
        if (!order.notes.isNullOrBlank()) {
            sb.append("📌 Catatan / Riwayat Status:\n${order.notes}\n\n")
        }
        if (order.assigned_technician != null) {
            sb.append("👷 Teknisi Ditugaskan: ${order.assigned_technician.name}\n")
        }

        val builder = AlertDialog.Builder(ctx)
            .setTitle("Detail SPK #${order.id}")
            .setMessage(sb.toString())

        // Telepon / WA action
        if (!phone.isNullOrBlank()) {
            builder.setNeutralButton("Hubungi WA") { _, _ ->
                val cleanPhone = phone.replace("+", "").replace("-", "").replace(" ", "")
                val waNumber = if (cleanPhone.startsWith("0")) "62" + cleanPhone.substring(1) else cleanPhone
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$waNumber"))
                try {
                    startActivity(intent)
                } catch (e: Exception) {
                    Toast.makeText(ctx, "Tidak dapat membuka WhatsApp", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // Action button based on permissions
        val perms = order.permissions
        val isManager = perms?.can_assign == true || perms?.can_approve == true

        if (perms?.can_approve == true) {
            builder.setPositiveButton("Setujui SPK") { _, _ ->
                confirmCompleteOrder(order)
            }
        } else if (perms?.can_request_approval == true) {
            builder.setPositiveButton("Kirim Approval") { _, _ ->
                confirmCompleteOrder(order)
            }
        } else if (perms?.can_start == true) {
            builder.setPositiveButton("Mulai Kerja") { _, _ ->
                confirmStartOrder(order)
            }
        } else {
            builder.setPositiveButton("Tutup", null)
        }

        if (isManager && perms?.can_assign == true) {
            builder.setNegativeButton("Tugaskan") { _, _ ->
                showAssignTechnicianDialog(order)
            }
        } else {
            builder.setNegativeButton("Tutup", null)
        }

        builder.show()
    }

    private fun showAssignTechnicianDialog(order: DsBillingWorkOrder) {
        val ctx = requireContext()
        val apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        lifecycleScope.launch {
            Toast.makeText(ctx, "Memuat daftar teknisi...", Toast.LENGTH_SHORT).show()
            val res = apiService.getTechnicians()
            res.onSuccess { techList ->
                if (techList.isEmpty()) {
                    Toast.makeText(ctx, "Tidak ada teknisi aktif di cabang ini", Toast.LENGTH_SHORT).show()
                    return@onSuccess
                }

                val names = techList.map { "${it.name} (${it.job_title ?: "Teknisi"})" }.toTypedArray()
                var selectedIdx = 0

                AlertDialog.Builder(ctx)
                    .setTitle("Pilih Teknisi untuk SPK #${order.id}")
                    .setSingleChoiceItems(names, 0) { _, which ->
                        selectedIdx = which
                    }
                    .setPositiveButton("Tugaskan") { _, _ ->
                        val selectedTech = techList[selectedIdx]
                        lifecycleScope.launch {
                            val assignRes = apiService.assignWorkOrder(order.id, selectedTech.id)
                            assignRes.onSuccess {
                                Toast.makeText(ctx, "SPK #${order.id} berhasil ditugaskan ke ${selectedTech.name}", Toast.LENGTH_SHORT).show()
                                loadWorkOrders()
                            }.onFailure { err ->
                                Toast.makeText(ctx, "Gagal menugaskan: ${err.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }.onFailure { err ->
                Toast.makeText(ctx, "Gagal memuat teknisi: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun confirmStartOrder(order: DsBillingWorkOrder) {
        AlertDialog.Builder(requireContext())
            .setTitle("Mulai Kerjakan SPK #${order.id}")
            .setMessage("Apakah Anda ingin menandai SPK '${order.title ?: "Tugas"}' sebagai sedang dikerjakan?")
            .setPositiveButton("Mulai") { _, _ ->
                val apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)
                lifecycleScope.launch {
                    val res = apiService.startWorkOrder(order.id)
                    res.onSuccess {
                        Toast.makeText(requireContext(), "Status SPK #${order.id} diperbarui: Dikerjakan", Toast.LENGTH_SHORT).show()
                        loadWorkOrders()
                    }.onFailure { err ->
                        Toast.makeText(requireContext(), "Gagal: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmCompleteOrder(order: DsBillingWorkOrder) {
        val perms = order.permissions
        val isManager = perms?.can_approve == true

        val title = if (isManager) "Setujui & Selesaikan SPK #${order.id}" else "Kirim Hasil Pekerjaan SPK #${order.id}"
        val message = if (isManager) 
            "Apakah Anda menyetujui penyelesaian pekerjaan untuk ${order.customer?.name ?: "pelanggan"}?" 
            else "Apakah pekerjaan lapangan telah selesai dan siap diajukan untuk approval?"

        val ctx = requireContext()
        val etNotes = EditText(ctx).apply {
            hint = "Catatan hasil pekerjaan (opsional)"
        }

        AlertDialog.Builder(ctx)
            .setTitle(title)
            .setMessage(message)
            .setView(etNotes)
            .setPositiveButton(if (isManager) "Setujui" else "Kirim") { _, _ ->
                val notes = etNotes.text.toString().trim().takeIf { it.isNotBlank() }
                val targetStatus = if (isManager) "completed" else "pending_approval"
                val apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)
                lifecycleScope.launch {
                    val res = apiService.updateWorkOrderStatus(order.id, targetStatus, notes)
                    res.onSuccess {
                        val successMsg = if (isManager) "SPK #${order.id} berhasil diselesaikan!" else "SPK #${order.id} telah diajukan untuk approval!"
                        Toast.makeText(ctx, successMsg, Toast.LENGTH_SHORT).show()
                        loadWorkOrders()
                    }.onFailure { err ->
                        Toast.makeText(ctx, "Gagal: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showAddMaterialDialog(order: DsBillingWorkOrder) {
        val ctx = requireContext()
        val layout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(50, 20, 50, 10)
        }

        val etMaterial = EditText(ctx).apply {
            hint = "Nama Material (e.g. ONT ZTE F663, Dropcore 150m)"
        }
        val etQty = EditText(ctx).apply {
            hint = "Jumlah / Qty (e.g. 1)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText("1")
        }
        val etSn = EditText(ctx).apply {
            hint = "Serial Number / MAC (Opsional)"
        }

        layout.addView(etMaterial)
        layout.addView(etQty)
        layout.addView(etSn)

        AlertDialog.Builder(ctx)
            .setTitle("Catat Material SPK #${order.id}")
            .setView(layout)
            .setPositiveButton("Simpan") { _, _ ->
                val matName = etMaterial.text.toString().trim()
                val qty = etQty.text.toString().toIntOrNull() ?: 1
                val sn = etSn.text.toString().trim().takeIf { it.isNotBlank() }

                if (matName.isBlank()) {
                    Toast.makeText(ctx, "Nama material harus diisi", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

                val apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)
                lifecycleScope.launch {
                    val res = apiService.addMaterialUsage(
                        workOrderId = order.id,
                        materialId = "MAT-${System.currentTimeMillis() % 10000}",
                        materialName = matName,
                        quantity = qty,
                        serialNumber = sn
                    )
                    res.onSuccess {
                        Toast.makeText(ctx, "Material berhasil dicatat ke SPK #${order.id}", Toast.LENGTH_SHORT).show()
                        loadWorkOrders()
                    }.onFailure { err ->
                        Toast.makeText(ctx, "Gagal mencatat material: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showWorkEvidenceBottomSheet(order: DsBillingWorkOrder) {
        val evidenceSheet = WorkEvidenceBottomSheet(order) {
            loadWorkOrders()
        }
        evidenceSheet.show(parentFragmentManager, WorkEvidenceBottomSheet.TAG)
    }

    private fun handleModemActionForOrder(order: DsBillingWorkOrder) {
        val custSn = order.customer?.onu_sn
        val options = mutableListOf<String>()
        if (!custSn.isNullOrBlank()) {
            options.add("📡 Diagnostik & Remote ONT ($custSn)")
        }
        options.add("📷 Scan Barcode & Pasang ONT Baru")
        options.add("🔍 Cari di Daftar Perangkat GenieACS")

        AlertDialog.Builder(requireContext())
            .setTitle("Operasi ONT SPK #${order.id}")
            .setItems(options.toTypedArray()) { _, which ->
                val choice = options[which]
                when {
                    choice.startsWith("📡") -> {
                        val diagSheet = DeviceDiagnosticsBottomSheet(custSn!!)
                        diagSheet.show(parentFragmentManager, DeviceDiagnosticsBottomSheet.TAG)
                    }
                    choice.startsWith("📷") -> {
                        val sanitized = com.genieacs.client.utils.CustomerFieldSanitizer.sanitize(order)
                        val intent = Intent(requireContext(), com.genieacs.client.ui.ProvisionOntActivity::class.java).apply {
                            putExtra(com.genieacs.client.ui.ProvisionOntActivity.EXTRA_WORK_ORDER_ID, order.id)
                            putExtra(com.genieacs.client.ui.ProvisionOntActivity.EXTRA_CUSTOMER_ID, order.customer_id ?: order.customer?.id ?: -1L)
                            putExtra(com.genieacs.client.ui.ProvisionOntActivity.EXTRA_WO_TITLE, order.title)
                            putExtra(com.genieacs.client.ui.ProvisionOntActivity.EXTRA_CUSTOMER_NAME, sanitized.name)
                            putExtra(com.genieacs.client.ui.ProvisionOntActivity.EXTRA_CUSTOMER_PHONE, sanitized.phone ?: "")
                            putExtra(com.genieacs.client.ui.ProvisionOntActivity.EXTRA_CUSTOMER_ADDRESS, sanitized.address ?: "")
                            sanitized.latitude?.let { putExtra(com.genieacs.client.ui.ProvisionOntActivity.EXTRA_CUSTOMER_LATITUDE, it) }
                            sanitized.longitude?.let { putExtra(com.genieacs.client.ui.ProvisionOntActivity.EXTRA_CUSTOMER_LONGITUDE, it) }
                        }
                        dismissAllowingStateLoss()
                        startActivity(intent)
                    }
                    choice.startsWith("🔍") -> {
                        dismissAllowingStateLoss()
                        onSelectWorkOrderForModem?.invoke(order)
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showConfigOptionsDialog() {
        val options = arrayOf(
            "🔄 Muat Ulang SPK",
            "🚪 Putus Koneksi DSBilling (Logout)"
        )
        AlertDialog.Builder(requireContext())
            .setTitle("Menu DSBilling")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> loadWorkOrders()
                    1 -> {
                        prefs.clearDsBillingSession()
                        showDisconnectedView()
                        Toast.makeText(requireContext(), "Koneksi DSBilling diputus", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "WorkOrdersBottomSheet"
    }
}
