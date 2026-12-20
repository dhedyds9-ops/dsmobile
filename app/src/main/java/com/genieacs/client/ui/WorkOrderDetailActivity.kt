package com.genieacs.client.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingChecklist
import com.genieacs.client.data.model.DsBillingWorkOrder
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityWorkOrderDetailBinding
import com.genieacs.client.ui.dialog.WorkEvidenceBottomSheet
import com.genieacs.client.utils.LocationHelper
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class WorkOrderDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWorkOrderDetailBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService

    private var workOrderId: Long = 0L
    private var currentOrder: DsBillingWorkOrder? = null
    private var isFirstLoad = true
    private val seededChecklistWoIds = mutableSetOf<Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWorkOrderDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            v.setPadding(0, statusBars.top, 0, 0)
            binding.layoutBottomAction.setPadding(
                binding.layoutBottomAction.paddingLeft,
                binding.layoutBottomAction.paddingTop,
                binding.layoutBottomAction.paddingRight,
                (16 * resources.displayMetrics.density).toInt() + navBars.bottom
            )
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        workOrderId = intent.getLongExtra(EXTRA_WORK_ORDER_ID, 0L)
        if (workOrderId == 0L) {
            Toast.makeText(this, "ID Work Order tidak valid", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setupToolbar()
        loadWorkOrderDetail()
    }

    override fun onResume() {
        super.onResume()
        if (isFirstLoad) {
            isFirstLoad = false
        } else if (workOrderId > 0L) {
            loadWorkOrderDetail()
        }
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }
    }

    private fun loadWorkOrderDetail() {
        lifecycleScope.launch {
            val res = api.getWorkOrderDetail(workOrderId)
            res.onSuccess { order ->
                currentOrder = order
                bindWorkOrderData(order)
            }.onFailure { err ->
                Toast.makeText(this@WorkOrderDetailActivity, "Gagal memuat detail: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun bindWorkOrderData(order: DsBillingWorkOrder) {
        // Badges
        binding.tvBadgeWoNumber.text = "#WO-${order.id}"

        val typeStr = order.typeDisplay
        binding.tvBadgeWoType.text = typeStr

        val prio = order.priority?.lowercase() ?: "medium"
        if (prio == "urgent" || prio == "high") {
            binding.tvBadgeWoPriority.visibility = View.VISIBLE
        } else {
            binding.tvBadgeWoPriority.visibility = View.GONE
        }

        // Customer details
        val sanitized = com.genieacs.client.utils.CustomerFieldSanitizer.sanitize(order)
        val cust = order.customer
        val custName = sanitized.name
        val phone = sanitized.phone ?: ""
        val address = sanitized.address ?: "Alamat tidak tersedia"

        binding.tvCustomerName.text = custName
        binding.tvCustomerPhone.text = if (phone.isNotBlank()) phone else "Nomor tidak terdaftar"

        // Ticket Code / Customer ID
        val ticketCode = order.ticket_code ?: order.ticket?.ticket_code ?: order.ticket?.ticket_number ?: cust?.customer_code
        if (!ticketCode.isNullOrBlank()) {
            binding.tvCustomerId.visibility = View.VISIBLE
            binding.tvCustomerId.text = "ID: $ticketCode"
        } else {
            binding.tvCustomerId.visibility = View.GONE
        }

        // Reseller / Mitra
        val reseller = order.reseller_name ?: order.ticket?.reseller_name ?: cust?.reseller_name
        if (!reseller.isNullOrBlank()) {
            binding.layoutReseller.visibility = View.VISIBLE
            binding.tvResellerName.text = "Mitra / Reseller: $reseller"
        } else {
            binding.layoutReseller.visibility = View.GONE
        }

        // Coordinates & GPS
        val lat = sanitized.latitude ?: order.latitude ?: order.ticket?.latitude ?: cust?.latitude
        val lng = sanitized.longitude ?: order.longitude ?: order.ticket?.longitude ?: cust?.longitude
        if (lat != null && lng != null && lat != 0.0 && lng != 0.0) {
            binding.layoutCoordinates.visibility = View.VISIBLE
            binding.tvCoordinatesText.text = "Titik GPS: $lat, $lng"
        } else {
            binding.layoutCoordinates.visibility = View.GONE
        }

        // Setup 3 Quick Contact Buttons (Phone, WhatsApp, Navigation)
        setupContactActions(phone, address, lat, lng, custName)

        // Detail Pekerjaan
        binding.tvDetailJenis.text = typeStr

        // Subjek Tiket
        val subject = order.ticket?.subject ?: (if (order.title != custName) order.title else null)
        if (!subject.isNullOrBlank()) {
            binding.rowDetailSubjek.visibility = View.VISIBLE
            binding.tvDetailSubjek.text = subject
        } else {
            binding.rowDetailSubjek.visibility = View.GONE
        }

        // Objek Jaringan / ODP
        val odpObj = order.odp_name ?: order.network_object ?: order.ticket?.object_name
        if (!odpObj.isNullOrBlank()) {
            binding.rowDetailObjekJaringan.visibility = View.VISIBLE
            binding.tvDetailObjekJaringan.text = odpObj
        } else {
            binding.rowDetailObjekJaringan.visibility = View.GONE
        }

        // Extract packet if available in customer, description or order
        val packetName = cust?.package_name?.takeIf { it.isNotBlank() }
            ?: extractPacketName(order.description)
        if (!order.isPsbJob && packetName.isNullOrBlank()) {
            binding.rowDetailPaket.visibility = View.GONE
        } else {
            binding.rowDetailPaket.visibility = View.VISIBLE
            binding.tvDetailPaket.text = packetName ?: "- (Belum Ditentukan)"
        }

        // SN ONT terpasang
        val onuSn = cust?.onu_sn?.takeIf { it.isNotBlank() }
        if (!onuSn.isNullOrBlank()) {
            binding.rowDetailSn.visibility = View.VISIBLE
            binding.tvDetailSn.text = onuSn
        } else {
            binding.rowDetailSn.visibility = View.GONE
        }

        // SLA
        if (!order.sla_status.isNullOrBlank()) {
            binding.rowDetailSla.visibility = View.VISIBLE
            binding.tvDetailSla.text = order.slaDisplay
            val slaColor = when {
                order.isSlaBreached -> Color.parseColor("#DC2626")
                order.isSlaWarning -> Color.parseColor("#D97706")
                else -> Color.parseColor("#059669")
            }
            binding.tvDetailSla.setTextColor(slaColor)
        } else {
            binding.rowDetailSla.visibility = View.GONE
        }

        // Keluhan / Deskripsi
        val descText = order.description?.takeIf { it.isNotBlank() }
        if (!descText.isNullOrBlank()) {
            binding.rowDetailDeskripsi.visibility = View.VISIBLE
            binding.tvDetailDeskripsiLabel.text = if (order.isTicketOrGangguanJob) "Keluhan" else "Deskripsi"
            binding.tvDetailDeskripsi.text = descText
        } else {
            binding.rowDetailDeskripsi.visibility = View.GONE
        }

        // Root Cause & Resolution (jika sudah terisi)
        val rootCauseText = (order.root_cause_label ?: order.root_cause)?.takeIf { it.isNotBlank() }
        if (!rootCauseText.isNullOrBlank()) {
            binding.rowDetailRootCause.visibility = View.VISIBLE
            binding.tvDetailRootCause.text = rootCauseText
        } else {
            binding.rowDetailRootCause.visibility = View.GONE
        }

        val resolutionText = (order.resolution_code_label ?: order.resolution_code)?.takeIf { it.isNotBlank() }
        if (!resolutionText.isNullOrBlank()) {
            binding.rowDetailResolution.visibility = View.VISIBLE
            binding.tvDetailResolution.text = resolutionText
        } else {
            binding.rowDetailResolution.visibility = View.GONE
        }

        binding.tvDetailAlamat.text = address
        binding.tvDetailJadwal.text = formatSchedule(order.scheduled_at)

        // Setup Photo Evidence click listeners
        binding.btnManageEvidence.setOnClickListener {
            openWorkEvidenceBottomSheet(order)
        }
        binding.layoutEmptyPhotos.setOnClickListener {
            openWorkEvidenceBottomSheet(order)
        }

        // Foto Bukti Pekerjaan (Evidence Photos)
        renderPhotosGallery(order)

        // Checklist Section (title & items adaptif per tipe SPK)
        binding.tvChecklistTitle.text = when {
            order.isPsbJob -> "Checklist Instalasi"
            order.isTicketOrGangguanJob -> "Checklist Penanganan Gangguan"
            order.isMaintenanceJob -> "Checklist Pemeliharaan"
            order.isSurveyJob -> "Checklist Survey"
            else -> "Checklist Tugas"
        }
        renderChecklistSection(order)

        // Material Section
        renderMaterialsSection(order)

        // Integrated Field Actions (PSB Wizard / ONT Diagnostik / Swap / Dismantle)
        setupIntegratedActions(order)

        // Primary Action Button
        updatePrimaryActionButton(order)
    }

    private fun openWorkEvidenceBottomSheet(order: DsBillingWorkOrder) {
        val sheet = WorkEvidenceBottomSheet(order) {
            loadWorkOrderDetail()
        }
        sheet.show(supportFragmentManager, "WorkEvidenceBottomSheet")
    }

    private fun renderPhotosGallery(order: DsBillingWorkOrder) {
        val allPhotos = mutableListOf<String>()
        order.photos?.filter { it.isNotBlank() }?.let { allPhotos.addAll(it) }
        order.ticket?.photos?.filter { it.isNotBlank() }?.let { allPhotos.addAll(it) }
        order.evidence_photos?.mapNotNull { it.url }?.filter { it.isNotBlank() }?.let { allPhotos.addAll(it) }
        val distinctPhotos = allPhotos.distinct()

        binding.cardPhotos.visibility = View.VISIBLE
        if (distinctPhotos.isNotEmpty()) {
            binding.layoutEmptyPhotos.visibility = View.GONE
            binding.scrollPhotos.visibility = View.VISIBLE
            binding.tvPhotosTitle.text = "📸 Dokumentasi & Foto Bukti (${distinctPhotos.size})"
            binding.layoutPhotosContainer.removeAllViews()

            val density = resources.displayMetrics.density
            val photoSizePx = (96 * density).toInt()
            val marginPx = (8 * density).toInt()

            for (photoUrl in distinctPhotos) {
                val fullUrl = if (photoUrl.startsWith("http://") || photoUrl.startsWith("https://")) {
                    photoUrl
                } else {
                    prefs.dsBillingUrl.trimEnd('/') + "/" + photoUrl.trimStart('/')
                }

                val frame = android.widget.FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(photoSizePx, photoSizePx).apply {
                        marginEnd = marginPx
                    }
                }

                val iv = ImageView(this).apply {
                    layoutParams = android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                    )
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundResource(R.drawable.bg_card)
                    clipToOutline = true
                }

                com.genieacs.client.utils.ImageLoader.loadImage(this, fullUrl, iv, R.drawable.bg_card)

                // Match with evidence photo to find category tag if available
                val matchedEvidence = order.evidence_photos?.find { it.url == photoUrl }
                if (matchedEvidence != null && !matchedEvidence.category.isNullOrBlank()) {
                    val tagTv = TextView(this).apply {
                        val categoryLabel = when (matchedEvidence.category.lowercase()) {
                            "before", "kondisi_sebelum" -> "Sebelum"
                            "cable_route", "wiring" -> "Kabel"
                            "odp", "odc" -> "ODP"
                            "ont", "modem" -> "ONT"
                            "after", "kondisi_setelah" -> "Selesai"
                            "inspection" -> "Inspeksi"
                            "fault_point" -> "Titik Putus"
                            "repair_process" -> "Perbaikan"
                            else -> matchedEvidence.category.replaceFirstChar { it.uppercase() }
                        }
                        text = categoryLabel
                        textSize = 9f
                        setTextColor(Color.WHITE)
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        setPadding((6 * density).toInt(), (2 * density).toInt(), (6 * density).toInt(), (2 * density).toInt())
                        val bgDrawable = android.graphics.drawable.GradientDrawable().apply {
                            setColor(Color.parseColor("#CC0F172A"))
                            cornerRadius = 6 * density
                        }
                        background = bgDrawable
                        layoutParams = android.widget.FrameLayout.LayoutParams(
                            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            gravity = android.view.Gravity.BOTTOM or android.view.Gravity.START
                            marginStart = (4 * density).toInt()
                            bottomMargin = (4 * density).toInt()
                        }
                    }
                    frame.addView(iv)
                    frame.addView(tagTv)
                } else {
                    frame.addView(iv)
                }

                frame.setOnClickListener {
                    try {
                        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(fullUrl))
                        startActivity(viewIntent)
                    } catch (_: Exception) {}
                }
                binding.layoutPhotosContainer.addView(frame)
            }
        } else {
            binding.layoutEmptyPhotos.visibility = View.VISIBLE
            binding.scrollPhotos.visibility = View.GONE
            binding.tvPhotosTitle.text = "📸 Dokumentasi & Foto Bukti (0)"
        }
    }

    private fun setupIntegratedActions(order: DsBillingWorkOrder) {
        when {
            order.isPsbJob -> {
                binding.cardWizardAction.visibility = View.VISIBLE
                binding.ivWizardCardIcon.setImageResource(R.drawable.ic_menu_instalasi)
                binding.ivWizardCardIcon.setColorFilter(Color.parseColor("#0866F5"))
                binding.tvWizardCardTitle.text = "Instalasi PSB Terintegrasi"
                binding.tvWizardCardDesc.text = "Jalankan Wizard 7 Tahap (Paket, ODP, OLT, Barcode ONT, PPPoE, Redaman & Aktivasi) untuk ${order.customer?.name ?: "pelanggan ini"}."
                binding.btnLaunchWizard.text = "Buka Wizard PSB (7 Tahap)"
                binding.btnLaunchWizard.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#0866F5"))
                binding.btnLaunchWizard.setOnClickListener {
                    if (order.isPending || order.isAssigned) {
                        confirmStartOrder(order.id) {
                            launchPsbWizard(order)
                        }
                    } else {
                        launchPsbWizard(order)
                    }
                }
                binding.btnSecondaryWizard.visibility = View.GONE
            }
            order.isSwapJob -> {
                binding.cardWizardAction.visibility = View.VISIBLE
                binding.ivWizardCardIcon.setImageResource(R.drawable.ic_diagnosa_pulse)
                binding.ivWizardCardIcon.setColorFilter(Color.parseColor("#E11D48"))
                binding.tvWizardCardTitle.text = "Penggantian / Swap ONT"
                binding.tvWizardCardDesc.text = "Pindai SN ONT lama dan ONT baru untuk migrasi otomatis konfigurasi PPPoE, Wi-Fi, dan ODP."
                binding.btnLaunchWizard.text = "🔄 Proses Ganti / Swap ONT"
                binding.btnLaunchWizard.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E11D48"))
                binding.btnLaunchWizard.setOnClickListener {
                    launchSwapOnt(order)
                }
                binding.btnSecondaryWizard.visibility = View.GONE
            }
            order.isDismantleJob -> {
                binding.cardWizardAction.visibility = View.VISIBLE
                binding.ivWizardCardIcon.setImageResource(R.drawable.ic_diagnosa_pulse)
                binding.ivWizardCardIcon.setColorFilter(Color.parseColor("#EA580C"))
                binding.tvWizardCardTitle.text = "Penarikan / Cabut ONT"
                binding.tvWizardCardDesc.text = "Catat penarikan perangkat ONT pelanggan dan kembalikan aset ke stok custody."
                binding.btnLaunchWizard.text = "🔌 Proses Cabut ONT"
                binding.btnLaunchWizard.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#EA580C"))
                binding.btnLaunchWizard.setOnClickListener {
                    val intent = Intent(this, DismantleActivity::class.java).apply {
                        order.customer?.onu_sn?.takeIf { it.isNotBlank() }?.let { putExtra(DismantleActivity.EXTRA_SN, it) }
                        putExtra(DismantleActivity.EXTRA_WORK_ORDER_ID, order.id)
                        order.ticket_id?.let { putExtra(DismantleActivity.EXTRA_TICKET_ID, it) }
                    }
                    startActivity(intent)
                }
                binding.btnSecondaryWizard.visibility = View.GONE
            }
            order.isTicketOrGangguanJob -> {
                binding.cardWizardAction.visibility = View.VISIBLE
                binding.ivWizardCardIcon.setImageResource(R.drawable.ic_diagnosa_pulse)
                binding.ivWizardCardIcon.setColorFilter(Color.parseColor("#7C3AED"))
                binding.tvWizardCardTitle.text = "Diagnostik Lapangan TR-069"
                binding.tvWizardCardDesc.text = "Inspeksi redaman fiber optik, status PON, dan parameter ONT pelanggan secara real-time."
                binding.btnLaunchWizard.text = "⚡ Diagnosa ONT"
                binding.btnLaunchWizard.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#7C3AED"))
                binding.btnLaunchWizard.setOnClickListener {
                    val targetSn = order.customer?.onu_sn?.takeIf { it.isNotBlank() } ?: ""
                    val intent = Intent(this, DiagnosticActivity::class.java).apply {
                        putExtra(DiagnosticActivity.EXTRA_SERIAL_NUMBER, targetSn)
                    }
                    startActivity(intent)
                }

                binding.btnSecondaryWizard.visibility = View.VISIBLE
                binding.btnSecondaryWizard.text = "🔄 Ganti / Swap ONT"
                binding.btnSecondaryWizard.setOnClickListener {
                    launchSwapOnt(order)
                }
            }
            order.isMaintenanceJob -> {
                binding.cardWizardAction.visibility = View.VISIBLE
                binding.ivWizardCardIcon.setImageResource(R.drawable.ic_diagnosa_pulse)
                binding.ivWizardCardIcon.setColorFilter(Color.parseColor("#0284C7"))
                binding.tvWizardCardTitle.text = "Pemeliharaan & Pengecekan Jaringan"
                binding.tvWizardCardDesc.text = "Lakukan inspeksi redaman kabel optik, pengecekan ODP, dan kelayakan perangkat secara berkala."
                binding.btnLaunchWizard.text = "⚡ Diagnosa ONT & Redaman"
                binding.btnLaunchWizard.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#0284C7"))
                binding.btnLaunchWizard.setOnClickListener {
                    val targetSn = order.customer?.onu_sn?.takeIf { it.isNotBlank() } ?: ""
                    val intent = Intent(this, DiagnosticActivity::class.java).apply {
                        putExtra(DiagnosticActivity.EXTRA_SERIAL_NUMBER, targetSn)
                    }
                    startActivity(intent)
                }
                binding.btnSecondaryWizard.visibility = View.GONE
            }
            order.isSurveyJob -> {
                binding.cardWizardAction.visibility = View.VISIBLE
                binding.ivWizardCardIcon.setImageResource(R.drawable.ic_map)
                binding.ivWizardCardIcon.setColorFilter(Color.parseColor("#16A34A"))
                binding.tvWizardCardTitle.text = "Survey Lokasi & Coveran"
                binding.tvWizardCardDesc.text = "Pemeriksaan titik ODP terdekat, estimasi tarikan kabel dropcore, dan validasi titik koordinat GPS calon pelanggan."
                binding.btnLaunchWizard.text = "🗺️ Buka Peta Jaringan & ODP"
                binding.btnLaunchWizard.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#16A34A"))
                binding.btnLaunchWizard.setOnClickListener {
                    startActivity(Intent(this, NetworkMapActivity::class.java))
                }
                binding.btnSecondaryWizard.visibility = View.GONE
            }
            else -> {
                binding.cardWizardAction.visibility = View.GONE
                binding.btnSecondaryWizard.visibility = View.GONE
            }
        }
    }

    private fun launchSwapOnt(order: DsBillingWorkOrder) {
        val intent = Intent(this, SwapOntActivity::class.java).apply {
            order.customer?.onu_sn?.takeIf { it.isNotBlank() }?.let { putExtra(SwapOntActivity.EXTRA_OLD_SN, it) }
            putExtra(SwapOntActivity.EXTRA_WORK_ORDER_ID, order.id)
            (order.ticket_id ?: order.ticket?.id)?.let { putExtra(SwapOntActivity.EXTRA_TICKET_ID, it) }
            (order.customer_id ?: order.customer?.id)?.let { putExtra(SwapOntActivity.EXTRA_CUSTOMER_ID, it) }
        }
        startActivity(intent)
    }

    private fun launchPsbWizard(order: DsBillingWorkOrder) {
        val sanitized = com.genieacs.client.utils.CustomerFieldSanitizer.sanitize(order)
        val intent = Intent(this, ProvisionOntActivity::class.java).apply {
            putExtra(ProvisionOntActivity.EXTRA_WORK_ORDER_ID, order.id)
            putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_ID, order.customer_id ?: order.customer?.id)
            putExtra(ProvisionOntActivity.EXTRA_WO_TITLE, order.title)
            putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_NAME, sanitized.name)
            putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_PHONE, sanitized.phone ?: "")
            putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_ADDRESS, sanitized.address ?: "")
            sanitized.latitude?.let { putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_LATITUDE, it) }
            sanitized.longitude?.let { putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_LONGITUDE, it) }
            putExtra(ProvisionOntActivity.EXTRA_PREFILLED_SN, "")
        }
        startActivity(intent)
    }

    private fun setupContactActions(phone: String, address: String, lat: Double? = null, lng: Double? = null, custName: String? = null) {
        // Telepon
        binding.btnCallCustomer.setOnClickListener {
            if (phone.isBlank() || phone == "Nomor tidak terdaftar") {
                Toast.makeText(this, "Nomor telepon tidak tersedia", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            try {
                val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))
                startActivity(dialIntent)
            } catch (e: Exception) {
                Toast.makeText(this, "Tidak dapat membuka dialer: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        // WhatsApp
        binding.btnWhatsappCustomer.setOnClickListener {
            if (phone.isBlank() || phone == "Nomor tidak terdaftar") {
                Toast.makeText(this, "Nomor WhatsApp tidak tersedia", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val cleanPhone = phone.replace("+", "").replace("-", "").replace(" ", "")
            val waNumber = if (cleanPhone.startsWith("0")) "62" + cleanPhone.substring(1) else cleanPhone
            try {
                val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$waNumber"))
                startActivity(waIntent)
            } catch (e: Exception) {
                Toast.makeText(this, "Tidak dapat membuka WhatsApp: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        // Navigasi / Buka Peta
        binding.btnNavigateCustomer.setOnClickListener {
            try {
                val uri = if (lat != null && lng != null && lat != 0.0 && lng != 0.0) {
                    Uri.parse("geo:$lat,$lng?q=$lat,$lng(" + Uri.encode(custName ?: "Lokasi Pelanggan") + ")")
                } else if (address.isNotBlank() && address != "Alamat tidak tersedia") {
                    Uri.parse("geo:0,0?q=" + Uri.encode(address))
                } else {
                    Toast.makeText(this, "Membuka Peta Jaringan dsBilling...", Toast.LENGTH_SHORT).show()
                    val mapIntent = Intent(this, NetworkMapActivity::class.java)
                    startActivity(mapIntent)
                    return@setOnClickListener
                }
                val navIntent = Intent(Intent.ACTION_VIEW, uri)
                startActivity(navIntent)
            } catch (e: Exception) {
                Toast.makeText(this, "Tidak dapat membuka aplikasi navigasi: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun renderChecklistSection(order: DsBillingWorkOrder) {
        binding.layoutChecklistContainer.removeAllViews()

        val existingChecklists = order.checklists.orEmpty()
        if (existingChecklists.isEmpty()) {
            if (seededChecklistWoIds.add(order.id)) {
                seedDefaultChecklists(order)
            }
            return
        }

        for (item in existingChecklists) {
            addChecklistView(order.id, item)
        }
    }

    private fun renderMaterialsSection(order: DsBillingWorkOrder) {
        val usages = order.materialUsages.orEmpty()
        binding.layoutMaterialsContainer.removeAllViews()
        if (usages.isEmpty()) {
            binding.tvMaterialsEmpty.visibility = View.VISIBLE
            binding.layoutMaterialsContainer.visibility = View.GONE
        } else {
            binding.tvMaterialsEmpty.visibility = View.GONE
            binding.layoutMaterialsContainer.visibility = View.VISIBLE
            val primaryColor = androidx.core.content.ContextCompat.getColor(this, R.color.genie_text_primary)
            val secondaryColor = androidx.core.content.ContextCompat.getColor(this, R.color.genie_text_secondary)
            usages.forEach { m ->
                val tv = TextView(this).apply {
                    val snSuffix = m.serial_number?.takeIf { it.isNotBlank() }?.let { " (SN: $it)" } ?: ""
                    text = "• ${m.material_name} × ${m.quantity}$snSuffix"
                    textSize = 13f
                    setTextColor(primaryColor)
                    setPadding(0, 4, 0, 4)
                }
                binding.layoutMaterialsContainer.addView(tv)
            }
            if (order.materials_count > usages.size) {
                val extraTv = TextView(this).apply {
                    text = "+${order.materials_count - usages.size} item lainnya"
                    textSize = 11f
                    setTextColor(secondaryColor)
                }
                binding.layoutMaterialsContainer.addView(extraTv)
            }
        }

        binding.btnAddMaterialDetail.isEnabled = !order.isCompleted && !order.isCancelled
        binding.btnAddMaterialDetail.setOnClickListener {
            showAddMaterialDialog(order)
        }
    }

    private fun showAddMaterialDialog(order: DsBillingWorkOrder) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 20, 48, 10)
        }
        val etName = EditText(this).apply {
            hint = "Nama Material (cth. Patchcord SC/UPC, Dropcore 50m)"
        }
        val etQty = EditText(this).apply {
            hint = "Jumlah (Qty)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText("1")
        }
        val etSn = EditText(this).apply {
            hint = "Serial Number / MAC (Opsional)"
        }
        layout.addView(etName)
        layout.addView(etQty)
        layout.addView(etSn)

        MaterialAlertDialogBuilder(this)
            .setTitle("Catat Pemakaian Material")
            .setView(layout)
            .setPositiveButton("Simpan") { _, _ ->
                val matName = etName.text?.toString()?.trim().orEmpty()
                val qty = etQty.text?.toString()?.trim()?.toIntOrNull() ?: 1
                val sn = etSn.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
                if (matName.isBlank()) {
                    Toast.makeText(this, "Nama material wajib diisi.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    val res = api.addMaterialUsage(
                        workOrderId = order.id,
                        materialId = "MAT-${System.currentTimeMillis() % 10000}",
                        materialName = matName,
                        quantity = qty,
                        serialNumber = sn
                    )
                    res.onSuccess {
                        Toast.makeText(this@WorkOrderDetailActivity, "Material dicatat ke SPK #${order.id}", Toast.LENGTH_SHORT).show()
                        loadWorkOrderDetail()
                    }.onFailure { err ->
                        Toast.makeText(this@WorkOrderDetailActivity, "Gagal mencatat material: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun addChecklistView(woId: Long, item: DsBillingChecklist) {
        val primaryText = androidx.core.content.ContextCompat.getColor(this, R.color.genie_text_primary)
        val secondaryText = androidx.core.content.ContextCompat.getColor(this, R.color.genie_text_secondary)
        val checkBox = MaterialCheckBox(this).apply {
            text = item.item
            textSize = 14f
            isChecked = item.completed
            setTextColor(if (item.completed) primaryText else secondaryText)
            buttonTintList = ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(this@WorkOrderDetailActivity, R.color.status_online))
            setPadding(8, 12, 8, 12)
        }

        checkBox.setOnCheckedChangeListener { _, isChecked ->
            checkBox.setTextColor(if (isChecked) primaryText else secondaryText)
            lifecycleScope.launch {
                val res = api.toggleChecklist(woId, item.id, isChecked)
                res.onSuccess {
                    Toast.makeText(this@WorkOrderDetailActivity, "Checklist '${item.item}' diperbarui", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    checkBox.isChecked = !isChecked
                    Toast.makeText(this@WorkOrderDetailActivity, "Gagal mengubah checklist: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.layoutChecklistContainer.addView(checkBox)
    }

    private fun seedDefaultChecklists(order: DsBillingWorkOrder) {
        val defaults = when {
            order.isPsbJob -> listOf(
                "Pasang kabel dropcore",
                "Instalasi ONU & registrasi",
                "Konfigurasi PPPoE/WAN"
            )
            order.isTicketOrGangguanJob -> listOf(
                "Cek indikator & redaman ONT",
                "Verifikasi jalur kabel / ODP",
                "Uji koneksi internet pelanggan normal"
            )
            order.isMaintenanceJob -> listOf(
                "Inspeksi fisik kabel & ODP",
                "Ukur redaman optik berkala",
                "Perapihan konektor & perangkat"
            )
            order.isSurveyJob -> listOf(
                "Cek ketersediaan port ODP terdekat",
                "Ukur estimasi jarak tarikan dropcore",
                "Validasi koordinat GPS calon pelanggan"
            )
            order.isSwapJob -> listOf(
                "Verifikasi SN ONT lama & kondisi",
                "Registrasi & migrasi ONT baru",
                "Uji koneksi & redaman pasca-swap"
            )
            order.isDismantleJob -> listOf(
                "Verifikasi identitas pelanggan & SN",
                "Cabut perangkat ONT & rapikan kabel",
                "Kembalikan unit ke custody teknisi"
            )
            else -> listOf(
                "Verifikasi lokasi & kondisi lapangan",
                "Eksekusi pekerjaan sesuai SPK",
                "Uji hasil pekerjaan"
            )
        }

        lifecycleScope.launch {
            for (title in defaults) {
                api.addChecklist(order.id, title)
            }
            val res = api.getWorkOrderDetail(order.id)
            res.onSuccess { updated ->
                currentOrder = updated
                binding.layoutChecklistContainer.removeAllViews()
                for (item in updated.checklists.orEmpty()) {
                    addChecklistView(order.id, item)
                }
            }
        }
    }

    private fun updatePrimaryActionButton(order: DsBillingWorkOrder) {
        val isInstallation = order.isPsbJob

        when {
            order.isPending || order.isAssigned -> {
                binding.btnPrimaryAction.text = "Mulai Pengerjaan SPK"
                binding.btnPrimaryAction.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#5B4DF5"))
                binding.btnPrimaryAction.isEnabled = true
                binding.btnPrimaryAction.setOnClickListener {
                    confirmStartOrder(order.id) {
                        if (isInstallation) {
                            launchPsbWizard(order)
                        }
                    }
                }
            }
            order.isInProgress -> {
                binding.btnPrimaryAction.text = if (isInstallation) "Selesaikan / Tutup SPK" else "Selesaikan SPK"
                binding.btnPrimaryAction.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (isInstallation) "#10B981" else "#5B4DF5"))
                binding.btnPrimaryAction.isEnabled = true
                binding.btnPrimaryAction.setOnClickListener {
                    confirmCompleteOrder(order.id)
                }
            }
            order.isPendingApproval -> {
                binding.btnPrimaryAction.text = "Menunggu Approval Manager"
                binding.btnPrimaryAction.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                binding.btnPrimaryAction.isEnabled = false
            }
            order.isCompleted -> {
                binding.btnPrimaryAction.text = "Pekerjaan Selesai ✓"
                binding.btnPrimaryAction.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
                binding.btnPrimaryAction.isEnabled = false
            }
            else -> {
                binding.btnPrimaryAction.text = order.statusDisplay
                binding.btnPrimaryAction.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#64748B"))
                binding.btnPrimaryAction.isEnabled = false
            }
        }
    }

    private fun confirmStartOrder(woId: Long, onSuccess: (() -> Unit)? = null) {
        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val sheetBinding = com.genieacs.client.databinding.BottomSheetGenericConfirmationBinding.inflate(layoutInflater)
        bottomSheet.setContentView(sheetBinding.root)

        sheetBinding.tvConfirmationTitle.text = "Mulai Pengerjaan SPK"
        sheetBinding.tvConfirmationMessage.text = "Tandai SPK #$woId sebagai sedang dikerjakan? Status pekerjaan akan diperbarui di dashboard operasional."
        sheetBinding.btnConfirmAction.text = "MULAI KERJAKAN"
        sheetBinding.btnConfirmAction.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#5B4DF5"))
        sheetBinding.ivConfirmationIcon.setImageResource(R.drawable.ic_check_circle)

        sheetBinding.btnDismissConfirm.setOnClickListener { bottomSheet.dismiss() }
        sheetBinding.btnConfirmAction.setOnClickListener {
            bottomSheet.dismiss()
            lifecycleScope.launch {
                val loc = LocationHelper.getLastKnownLocation(this@WorkOrderDetailActivity)
                val res = api.startWorkOrder(woId, loc?.latitude, loc?.longitude, loc?.accuracy)
                res.onSuccess {
                    Toast.makeText(this@WorkOrderDetailActivity, "Pengerjaan SPK #$woId dimulai!", Toast.LENGTH_SHORT).show()
                    loadWorkOrderDetail()
                    onSuccess?.invoke()
                }.onFailure { err ->
                    Toast.makeText(this@WorkOrderDetailActivity, "Gagal memulai: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        bottomSheet.show()
    }

    private fun confirmCompleteOrder(woId: Long) {
        val order = currentOrder ?: return
        val isInstallation = order.isPsbJob
        val isGangguan = order.isTicketOrGangguanJob && !isInstallation
        val isMaintenance = order.isMaintenanceJob

        // Phase 12 Quality & Documentation Gate
        val totalPhotos = (order.evidence_photos?.size ?: 0) + (order.photos?.size ?: 0) + (order.ticket?.photos?.size ?: 0)
        val minRequired = if (isInstallation) 2 else 1

        if (totalPhotos < minRequired) {
            val reqMsg = if (isInstallation) {
                "Instalasi PSB memerlukan minimal 2 foto bukti (Sebelum/Jalur Kabel & ODP/ONT/Hasil Akhir) sebelum dapat diselesaikan."
            } else {
                "Pekerjaan memerlukan minimal 1 foto bukti lapangan sebelum dapat diselesaikan."
            }
            MaterialAlertDialogBuilder(this)
                .setTitle("Dokumentasi Belum Lengkap")
                .setMessage("$reqMsg\n\nSaat ini baru ada $totalPhotos foto bukti terlampir.")
                .setIcon(R.drawable.ic_warning_triangle)
                .setPositiveButton("Ambil Foto Sekarang") { _, _ ->
                    openWorkEvidenceBottomSheet(order)
                }
                .setNegativeButton("Batal", null)
                .show()
            return
        }

        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val dialogView = layoutInflater.inflate(R.layout.dialog_complete_spk, null)
        bottomSheet.setContentView(dialogView)

        val tvTitle = dialogView.findViewById<TextView>(R.id.tvSpkTitle)
        val tvSubtitle = dialogView.findViewById<TextView>(R.id.tvSpkSubtitle)
        val tvChecklistSummary = dialogView.findViewById<TextView>(R.id.tvChecklistSummary)
        val etNotes = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etWorkNotes)
        val btnSubmit = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSubmitComplete)
        val btnCancel = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCancelComplete)

        val layoutGangguan = dialogView.findViewById<View>(R.id.layoutGangguanCompletionFields)
        val spinnerRootCause = dialogView.findViewById<android.widget.AutoCompleteTextView>(R.id.spinnerRootCause)
        val spinnerResolution = dialogView.findViewById<android.widget.AutoCompleteTextView>(R.id.spinnerResolutionCode)

        val layoutMaintenance = dialogView.findViewById<View>(R.id.layoutMaintenanceCompletionFields)
        val spinnerInspection = dialogView.findViewById<android.widget.AutoCompleteTextView>(R.id.spinnerInspectionResult)

        tvTitle?.text = when {
            isInstallation -> "Selesaikan Instalasi PSB #$woId"
            isGangguan -> "Selesaikan Penanganan Gangguan #$woId"
            isMaintenance -> "Selesaikan Pemeliharaan #$woId"
            else -> "Selesaikan SPK #$woId"
        }
        tvSubtitle?.text = when {
            isGangguan -> "Pilih penyebab gangguan & tindakan perbaikan sebelum menutup SPK."
            isMaintenance -> "Tentukan hasil inspeksi pemeliharaan sebelum menutup SPK."
            else -> "Apakah pekerjaan lapangan telah selesai dan siap disubmit?"
        }

        val checklists = order.checklists.orEmpty()
        val totalChecklists = checklists.size
        val doneChecklists = checklists.count { it.completed }
        if (totalChecklists > 0) {
            tvChecklistSummary?.text = "Checklist: $doneChecklists/$totalChecklists Selesai • Foto Bukti: $totalPhotos"
        } else {
            tvChecklistSummary?.text = "Seluruh pekerjaan lapangan terverifikasi ($totalPhotos foto bukti)"
        }

        // Gangguan Root Cause & Resolution options
        var selectedRootCauseCode: String? = order.root_cause
        var selectedResolutionCode: String? = order.resolution_code

        val defaultRootCauses = listOf(
            "cable_cut" to "Kabel Dropcore Putus / Tertekuk",
            "high_attenuation" to "Redaman Optik Tinggi / Bending",
            "ont_hardware" to "Modem / ONT Bermasalah / Hang",
            "odp_port_issue" to "Port / Splitter ODP Bermasalah",
            "config_auth" to "Konfigurasi PPPoE / Wi-Fi / Auth",
            "power_outage" to "Listrik / Adaptor Pelanggan Padam",
            "other" to "Kendala Lainnya"
        )
        val defaultResolutions = listOf(
            "splicing_repair" to "Penyambungan / Penggantian Kabel",
            "connector_reterminate" to "Re-terminasi Fast Connector / Patchcord",
            "ont_reconfig_reboot" to "Konfigurasi Ulang / Reboot ONT",
            "ont_swap" to "Penggantian Unit ONT (Swap)",
            "odp_port_move" to "Pindah / Perbaikan Port ODP",
            "customer_education" to "Edukasi / Verifikasi Perangkat Pelanggan",
            "other" to "Tindakan Perbaikan Lainnya"
        )

        if (isGangguan) {
            layoutGangguan?.visibility = View.VISIBLE
            fun bindDropdown(
                view: android.widget.AutoCompleteTextView?,
                items: List<Pair<String, String>>,
                initialCode: String?,
                onSelect: (String) -> Unit
            ) {
                if (view == null) return
                val labels = items.map { it.second }
                view.setAdapter(android.widget.ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, labels))
                val initialIdx = items.indexOfFirst { it.first.equals(initialCode, true) }
                if (initialIdx >= 0) {
                    view.setText(labels[initialIdx], false)
                    onSelect(items[initialIdx].first)
                }
                view.setOnItemClickListener { _, _, pos, _ ->
                    onSelect(items[pos].first)
                }
            }

            bindDropdown(spinnerRootCause, defaultRootCauses, selectedRootCauseCode) { selectedRootCauseCode = it }
            bindDropdown(spinnerResolution, defaultResolutions, selectedResolutionCode) { selectedResolutionCode = it }

            lifecycleScope.launch {
                val optRes = api.getTicketOptions()
                optRes.onSuccess { map ->
                    val serverRoots = parseOptionPairs(map["root_causes"])
                    val serverResolutions = parseOptionPairs(map["resolution_codes"])
                    if (serverRoots.isNotEmpty()) {
                        bindDropdown(spinnerRootCause, serverRoots, selectedRootCauseCode) { selectedRootCauseCode = it }
                    }
                    if (serverResolutions.isNotEmpty()) {
                        bindDropdown(spinnerResolution, serverResolutions, selectedResolutionCode) { selectedResolutionCode = it }
                    }
                }
            }
        }

        // Maintenance Inspection Result
        var selectedInspectionResult: String = order.inspection_result?.takeIf { it.isNotBlank() } ?: "good"
        val inspectionOptions = listOf(
            "good" to "Baik / Normal",
            "needs_attention" to "Perlu Tindak Lanjut",
            "critical" to "Kritis / Temuan Masalah"
        )
        if (isMaintenance) {
            layoutMaintenance?.visibility = View.VISIBLE
            val labels = inspectionOptions.map { it.second }
            spinnerInspection?.setAdapter(android.widget.ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, labels))
            val initIdx = inspectionOptions.indexOfFirst { it.first.equals(selectedInspectionResult, true) }.coerceAtLeast(0)
            spinnerInspection?.setText(labels[initIdx], false)
            selectedInspectionResult = inspectionOptions[initIdx].first
            spinnerInspection?.setOnItemClickListener { _, _, pos, _ ->
                selectedInspectionResult = inspectionOptions[pos].first
            }
        }

        btnCancel?.setOnClickListener {
            bottomSheet.dismiss()
        }

        btnSubmit?.setOnClickListener {
            if (isGangguan && (selectedRootCauseCode.isNullOrBlank() || selectedResolutionCode.isNullOrBlank())) {
                Toast.makeText(this, "Pilih Penyebab Gangguan dan Tindakan Perbaikan terlebih dahulu.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val notes = etNotes?.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
            btnSubmit.isEnabled = false
            btnSubmit.text = "Menyimpan & Validasi..."

            lifecycleScope.launch {
                val loc = LocationHelper.getLastKnownLocation(this@WorkOrderDetailActivity)
                if (isMaintenance) {
                    val meas = buildMap<String, Any> {
                        order.optical_rx_power?.let { put("optical_rx_power", it) }
                        order.optical_tx_power?.let { put("optical_tx_power", it) }
                    }.takeIf { it.isNotEmpty() }
                    api.saveMaintenanceInspection(
                        workOrderId = woId,
                        inspectionResult = selectedInspectionResult,
                        measurements = meas,
                        recommendations = notes,
                        hasCriticalIssue = selectedInspectionResult == "critical"
                    )
                }

                val res = api.updateWorkOrderStatus(
                    id = woId,
                    targetStatus = "completed",
                    notes = notes,
                    latitude = loc?.latitude,
                    longitude = loc?.longitude,
                    accuracy = loc?.accuracy,
                    rootCause = if (isGangguan) selectedRootCauseCode else null,
                    resolutionCode = if (isGangguan) selectedResolutionCode else null
                )
                bottomSheet.dismiss()

                res.onSuccess {
                    Toast.makeText(this@WorkOrderDetailActivity, "🎉 SPK #$woId Berhasil Diselesaikan!", Toast.LENGTH_LONG).show()
                    loadWorkOrderDetail()
                }.onFailure { err ->
                    MaterialAlertDialogBuilder(this@WorkOrderDetailActivity)
                        .setTitle("Gagal Menyelesaikan SPK")
                        .setMessage(err.message ?: "Terjadi kesalahan saat memvalidasi penyelesaian SPK.")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }

        bottomSheet.show()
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

    private fun extractPacketName(desc: String?): String? {
        if (desc.isNullOrBlank()) return null
        val regex = "(Fiber\\s+\\d+\\s+Mbps|Paket\\s+[^,\\n]+)".toRegex(RegexOption.IGNORE_CASE)
        val match = regex.find(desc)
        return match?.value
    }

    private fun formatSchedule(raw: String?): String {
        if (raw.isNullOrBlank()) return "Hari ini, 09:30"
        return try {
            val inputFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            val date = inputFormat.parse(raw)
                ?: SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).parse(raw)
            val timeFormat = SimpleDateFormat("HH:mm", Locale("id", "ID"))
            val dateFormat = SimpleDateFormat("dd MMM", Locale("id", "ID"))
            val todayStr = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
            if (raw.startsWith(todayStr)) {
                "Hari ini, ${timeFormat.format(date!!)}"
            } else {
                "${dateFormat.format(date!!)}, ${timeFormat.format(date)}"
            }
        } catch (e: Exception) {
            if (raw.length >= 16) raw.substring(11, 16) else raw
        }
    }

    companion object {
        const val EXTRA_WORK_ORDER_ID = "extra_work_order_id"
    }
}
