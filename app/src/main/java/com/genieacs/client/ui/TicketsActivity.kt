package com.genieacs.client.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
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
import com.genieacs.client.databinding.BottomSheetTicketDetailBinding
import com.genieacs.client.ui.adapter.TicketAdapter
import com.genieacs.client.ui.dialog.SelectCustomerDialog
import com.genieacs.client.utils.ImageCompressor
import com.genieacs.client.utils.ImageLoader
import com.genieacs.client.utils.LocationHelper
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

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

    private var tempCameraFile: File? = null
    private var activePhotoHandler: ((File?, Uri?) -> Unit)? = null

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success && tempCameraFile != null && tempCameraFile!!.exists()) {
            activePhotoHandler?.invoke(tempCameraFile, null)
        }
    }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) {
                activePhotoHandler?.invoke(null, uri)
            }
        }
    }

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
        adapter = TicketAdapter { ticket ->
            showTicketDetailDialog(ticket)
        }
        binding.rvTickets.layoutManager = LinearLayoutManager(this)
        binding.rvTickets.setHasFixedSize(true)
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
        var selectedCategoryCode: String? = "los"
        var attachedPhotoFile: File? = null
        var attachedPhotoUri: Uri? = null

        val defaultCategories = listOf(
            "los" to "LOS / Koneksi Putus",
            "slow" to "Koneksi Lambat",
            "disconnect" to "Putus-Putus / Tidak Stabil",
            "hardware" to "Modem / ONT Bermasalah",
            "cable" to "Kabel Dropcore / ODP",
            "billing" to "Administrasi / Tagihan",
            "other" to "Gangguan Lainnya"
        )

        fun bindCategories(items: List<Pair<String, String>>) {
            val labels = items.map { it.second }
            sheetBinding.spinnerTicketCategory.setAdapter(
                ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, labels)
            )
            val initIdx = items.indexOfFirst { it.first.equals(selectedCategoryCode, true) }.coerceAtLeast(0)
            if (items.isNotEmpty()) {
                sheetBinding.spinnerTicketCategory.setText(labels[initIdx], false)
                selectedCategoryCode = items[initIdx].first
            }
            sheetBinding.spinnerTicketCategory.setOnItemClickListener { _, _, pos, _ ->
                selectedCategoryCode = items[pos].first
            }
        }
        bindCategories(defaultCategories)

        lifecycleScope.launch {
            api.getTicketOptions().onSuccess { map ->
                val raw = map["categories"] ?: map["issue_categories"] ?: map["ticket_categories"]
                val serverCategories = parseOptionPairs(raw)
                if (serverCategories.isNotEmpty()) {
                    bindCategories(serverCategories)
                }
            }
        }

        sheetBinding.btnPickTicketPhoto.setOnClickListener {
            promptTicketPhotoPicker { file, uri ->
                attachedPhotoFile = file
                attachedPhotoUri = uri
                if (file != null) {
                    sheetBinding.ivTicketPhotoPreview.setImageURI(Uri.fromFile(file))
                } else if (uri != null) {
                    sheetBinding.ivTicketPhotoPreview.setImageURI(uri)
                }
                sheetBinding.ivTicketPhotoPreview.visibility = View.VISIBLE
                sheetBinding.btnClearTicketPhoto.visibility = View.VISIBLE
            }
        }

        sheetBinding.btnClearTicketPhoto.setOnClickListener {
            attachedPhotoFile = null
            attachedPhotoUri = null
            sheetBinding.ivTicketPhotoPreview.setImageDrawable(null)
            sheetBinding.ivTicketPhotoPreview.visibility = View.GONE
            sheetBinding.btnClearTicketPhoto.visibility = View.GONE
        }

        // Terapkan pelanggan terpilih ke form tiket
        val applySelectedCustomer: (DsBillingCustomerItem) -> Unit = { cust ->
            selectedCustomerForTicket = cust
            val label = "${cust.name ?: "Pelanggan"} (#${cust.code ?: cust.id})"
            sheetBinding.etTicketCustomer.setText(label)
            sheetBinding.tilTicketCustomer.error = null

            if (sheetBinding.etTicketTitle.text.isNullOrBlank()) {
                sheetBinding.etTicketTitle.setText("[Gangguan] ${cust.name ?: "Klien"} - ")
                sheetBinding.etTicketTitle.setSelection(sheetBinding.etTicketTitle.text?.length ?: 0)
            }
        }

        // SSOT: pencarian pelanggan didelegasikan ke server agar seluruh data
        // (melebihi limit 100 backend) tetap dapat ditemukan, bukan hanya filter lokal.
        val customerSearchProvider: suspend (String) -> List<DsBillingCustomerItem> = { query ->
            api.getCustomers(search = query).getOrElse { emptyList<DsBillingCustomerItem>() }
        }

        // Dialog Pencarian & Pemilihan Pelanggan
        var isCustomerPickerLoading = false
        val openCustomerPicker = {
            if (cachedCustomers.isNotEmpty()) {
                SelectCustomerDialog.show(
                    supportFragmentManager,
                    cachedCustomers,
                    searchProvider = customerSearchProvider,
                    onSelected = applySelectedCustomer
                )
            } else if (!isCustomerPickerLoading) {
                isCustomerPickerLoading = true
                sheetBinding.tilTicketCustomer.helperText = "Memuat daftar pelanggan..."
                lifecycleScope.launch {
                    val res = api.getCustomers()
                    isCustomerPickerLoading = false
                    if (isFinishing || isDestroyed) return@launch
                    res.onSuccess { list ->
                        cachedCustomers = list
                        sheetBinding.tilTicketCustomer.helperText = "Ketuk untuk mencari & memilih pelanggan"
                        SelectCustomerDialog.show(
                            supportFragmentManager,
                            list,
                            searchProvider = customerSearchProvider,
                            onSelected = applySelectedCustomer
                        )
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
                    priority = priority,
                    category = selectedCategoryCode
                )

                res.onSuccess { createdId ->
                    var photoMsg = ""
                    if (createdId != null && (attachedPhotoFile != null || attachedPhotoUri != null)) {
                        val bytes = if (attachedPhotoFile != null) {
                            ImageCompressor.compressFileToBytes(attachedPhotoFile!!)
                        } else {
                            ImageCompressor.compressUriToBytes(this@TicketsActivity, attachedPhotoUri!!)
                        }
                        if (bytes.isNotEmpty()) {
                            val loc = LocationHelper.getLastKnownLocation(this@TicketsActivity)
                            val uploadRes = api.uploadTicketEvidencePhoto(
                                ticketId = createdId,
                                photoType = "before",
                                imageBytes = bytes,
                                filename = "ticket_${createdId}_${System.currentTimeMillis()}.jpg",
                                caption = "Foto awal kendala",
                                latitude = loc?.latitude,
                                longitude = loc?.longitude,
                                accuracy = loc?.accuracy,
                                uuid = UUID.randomUUID().toString()
                            )
                            photoMsg = if (uploadRes.isSuccess) " + foto terlampir" else " (foto gagal diunggah)"
                        }
                    }
                    try { attachedPhotoFile?.delete() } catch (_: Exception) {}
                    sheet.dismiss()
                    Toast.makeText(this@TicketsActivity, "Tiket gangguan berhasil dikirim ke NOC$photoMsg!", Toast.LENGTH_LONG).show()
                    loadTickets()
                }.onFailure { err ->
                    sheet.dismiss()
                    Toast.makeText(this@TicketsActivity, "Gagal mengirim tiket: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        sheet.show()
    }

    private fun showTicketDetailDialog(ticket: DsBillingTicketItem) {
        val sheet = BottomSheetDialog(this)
        val detailBinding = BottomSheetTicketDetailBinding.inflate(LayoutInflater.from(this))
        sheet.setContentView(detailBinding.root)

        detailBinding.btnCloseTicketDetail.setOnClickListener { sheet.dismiss() }
        detailBinding.tvDetailTicketTitle.text = ticket.title
        detailBinding.tvDetailTicketMeta.text = "Tiket #${ticket.id} • ${ticket.created_at ?: "Hari ini"}"
        detailBinding.tvDetailTicketDesc.text = ticket.description?.takeIf { it.isNotBlank() } ?: "-"

        // Status badge
        val statusNorm = ticket.status.lowercase()
        when {
            statusNorm == "resolved" || statusNorm == "closed" || statusNorm == "completed" -> {
                detailBinding.tvDetailTicketStatus.text = "Selesai"
                detailBinding.tvDetailTicketStatus.setBackgroundResource(R.drawable.bg_badge_online)
                detailBinding.tvDetailTicketStatus.setTextColor(ContextCompat.getColor(this, R.color.badge_success_text))
            }
            statusNorm == "in_progress" || statusNorm == "started" || statusNorm == "assigned" -> {
                detailBinding.tvDetailTicketStatus.text = "Dalam Proses"
                detailBinding.tvDetailTicketStatus.setBackgroundResource(R.drawable.bg_badge_info)
                detailBinding.tvDetailTicketStatus.setTextColor(ContextCompat.getColor(this, R.color.badge_blue_text))
            }
            else -> {
                detailBinding.tvDetailTicketStatus.text = "Menunggu NOC"
                detailBinding.tvDetailTicketStatus.setBackgroundResource(R.drawable.bg_badge_warning)
                detailBinding.tvDetailTicketStatus.setTextColor(ContextCompat.getColor(this, R.color.badge_warning_text))
            }
        }

        // Priority badge
        val prioNorm = ticket.priority.lowercase()
        when {
            prioNorm == "urgent" || prioNorm == "critical" -> {
                detailBinding.tvDetailTicketPriority.text = "DARURAT"
                detailBinding.tvDetailTicketPriority.setBackgroundResource(R.drawable.bg_badge_offline)
            }
            prioNorm == "high" -> {
                detailBinding.tvDetailTicketPriority.text = "PRIORITAS TINGGI"
                detailBinding.tvDetailTicketPriority.setBackgroundResource(R.drawable.bg_badge_warning)
            }
            else -> {
                detailBinding.tvDetailTicketPriority.text = "NORMAL"
                detailBinding.tvDetailTicketPriority.setBackgroundResource(R.drawable.bg_badge_info)
            }
        }

        if (!ticket.category.isNullOrBlank()) {
            detailBinding.tvDetailTicketCategory.visibility = View.VISIBLE
            detailBinding.tvDetailTicketCategory.text = ticket.category.replace('_', ' ').uppercase()
        }

        if (!ticket.customer_name.isNullOrBlank()) {
            detailBinding.tvDetailTicketCustomer.visibility = View.VISIBLE
            detailBinding.tvDetailTicketCustomer.text = "Pelanggan: ${ticket.customer_name}"
        }

        if (ticket.work_order_id != null && ticket.work_order_id > 0L) {
            detailBinding.tvDetailTicketWorkOrder.visibility = View.VISIBLE
            detailBinding.tvDetailTicketWorkOrder.text = "Terkait SPK: #WO-${ticket.work_order_id}"
        }

        // Render Photos
        fun renderTicketPhotos(photos: List<String>) {
            detailBinding.tvDetailTicketPhotosTitle.text = "📸 Foto Bukti Kendala (${photos.size})"
            detailBinding.layoutTicketPhotosContainer.removeAllViews()
            if (photos.isEmpty()) {
                detailBinding.tvTicketPhotosEmpty.visibility = View.VISIBLE
                detailBinding.scrollTicketPhotos.visibility = View.GONE
                return
            }
            detailBinding.tvTicketPhotosEmpty.visibility = View.GONE
            detailBinding.scrollTicketPhotos.visibility = View.VISIBLE

            val density = resources.displayMetrics.density
            val sizePx = (90 * density).toInt()
            val marginPx = (8 * density).toInt()
            for (rawUrl in photos) {
                val fullUrl = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
                    rawUrl
                } else {
                    prefs.dsBillingUrl.trimEnd('/') + "/" + rawUrl.trimStart('/')
                }
                val iv = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                        marginEnd = marginPx
                    }
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundResource(R.drawable.bg_card)
                    clipToOutline = true
                    setOnClickListener {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fullUrl)))
                        } catch (_: Exception) {}
                    }
                }
                ImageLoader.loadImage(this, fullUrl, iv, R.drawable.bg_card)
                detailBinding.layoutTicketPhotosContainer.addView(iv)
            }
        }
        renderTicketPhotos(ticket.photos.orEmpty())

        detailBinding.btnUploadTicketPhoto.setOnClickListener {
            promptTicketPhotoPicker { file, uri ->
                Toast.makeText(this, "Mengunggah foto bukti tiket...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val bytes = if (file != null) {
                        ImageCompressor.compressFileToBytes(file)
                    } else if (uri != null) {
                        ImageCompressor.compressUriToBytes(this@TicketsActivity, uri)
                    } else ByteArray(0)

                    if (bytes.isEmpty()) {
                        Toast.makeText(this@TicketsActivity, "Gagal membaca gambar", Toast.LENGTH_SHORT).show()
                        return@launch
                    }

                    val loc = LocationHelper.getLastKnownLocation(this@TicketsActivity)
                    val res = api.uploadTicketEvidencePhoto(
                        ticketId = ticket.id,
                        photoType = "evidence",
                        imageBytes = bytes,
                        filename = "ticket_${ticket.id}_${System.currentTimeMillis()}.jpg",
                        caption = "Bukti kendala tiket #${ticket.id}",
                        latitude = loc?.latitude,
                        longitude = loc?.longitude,
                        accuracy = loc?.accuracy,
                        uuid = UUID.randomUUID().toString()
                    )
                    try { file?.delete() } catch (_: Exception) {}
                    res.onSuccess { msg ->
                        Toast.makeText(this@TicketsActivity, msg, Toast.LENGTH_SHORT).show()
                        sheet.dismiss()
                        loadTickets()
                    }.onFailure { err ->
                        Toast.makeText(this@TicketsActivity, "Gagal unggah foto: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        val role = prefs.userRole.uppercase()
        val isTech = role == "TECHNICIAN" || role == "TEKNISI" || role == "STAFF"
        val isAdmin = role == "ADMINISTRATOR" || role == "SUPERADMIN" || role == "MANAGER"
        if ((isTech || isAdmin) && ticket.status != "resolved" && ticket.status != "closed") {
            detailBinding.btnTicketActionSpk.visibility = View.VISIBLE
            if (ticket.work_order_id != null && ticket.work_order_id > 0) {
                detailBinding.btnTicketActionSpk.text = "Buka SPK #WO-${ticket.work_order_id}"
                detailBinding.btnTicketActionSpk.setOnClickListener {
                    sheet.dismiss()
                    val intent = Intent(this, WorkOrderDetailActivity::class.java).apply {
                        putExtra(WorkOrderDetailActivity.EXTRA_WORK_ORDER_ID, ticket.work_order_id)
                    }
                    startActivity(intent)
                }
            } else {
                detailBinding.btnTicketActionSpk.text = "Buka SPK Lapangan (Gangguan)"
                detailBinding.btnTicketActionSpk.setOnClickListener {
                    sheet.dismiss()
                    val intent = Intent(this, WorkOrderActivity::class.java).apply {
                        putExtra("initial_tab", "GANGGUAN")
                    }
                    startActivity(intent)
                }
            }
        }

        sheet.show()
    }

    private fun promptTicketPhotoPicker(onPicked: (File?, Uri?) -> Unit) {
        activePhotoHandler = onPicked
        val options = arrayOf("📸 Ambil Foto (Kamera)", "🖼️ Pilih dari Galeri")
        MaterialAlertDialogBuilder(this)
            .setTitle("Lampirkan Foto Kendala")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val file = File(cacheDir, "ticket_cam_${System.currentTimeMillis()}.jpg")
                        tempCameraFile = file
                        try {
                            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
                            takePictureLauncher.launch(uri)
                        } catch (e: Exception) {
                            Toast.makeText(this, "Tidak dapat membuka kamera: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                    1 -> {
                        try {
                            pickImageLauncher.launch(Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
                        } catch (e: Exception) {
                            Toast.makeText(this, "Tidak dapat membuka galeri: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun parseOptionPairs(raw: Any?): List<Pair<String, String>> {
        return when (raw) {
            is Map<*, *> -> raw.entries.mapNotNull { (k, v) ->
                val code = k?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val label = v?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: code
                code to label
            }
            is List<*> -> raw.mapNotNull { item ->
                when (item) {
                    is Map<*, *> -> {
                        val code = (item["code"] ?: item["value"] ?: item["id"] ?: item["key"])?.toString()?.trim()
                        val label = (item["label"] ?: item["name"] ?: item["title"] ?: code)?.toString()?.trim()
                        if (!code.isNullOrBlank() && !label.isNullOrBlank()) code to label else null
                    }
                    is String -> item.trim().takeIf { it.isNotEmpty() }?.let { it to it }
                    else -> null
                }
            }
            else -> emptyList()
        }
    }
}
