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

        val typeStr = when (order.type?.lowercase()) {
            "installation", "install", "pasang_baru", "psb" -> "Instalasi (PSB)"
            "repair", "troubleshoot", "gangguan" -> "Tiket Gangguan"
            "onu_replacement", "ganti_onu", "ganti_ont", "swap_ont" -> "Ganti ONT"
            "dismantle", "cabut_ont", "cabut_onu" -> "Cabut ONT"
            "maintenance", "pemeliharaan", "perawatan" -> "Pemeliharaan"
            "survey" -> "Survey"
            "upgrade" -> "Upgrade Paket"
            else -> order.type?.replace("_", " ")?.replaceFirstChar { it.uppercase() } ?: "Instalasi (PSB)"
        }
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
            ?: (extractPacketName(order.description) ?: "- (Belum Ditentukan)")
        binding.tvDetailPaket.text = packetName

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

        // Checklist Section
        renderChecklistSection(order)

        // Integrated Field Actions (PSB Wizard / ONT Diagnostik)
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
        val isInstallation = order.type?.contains("install", true) == true ||
            order.type?.contains("psb", true) == true ||
            order.title?.contains("psb", true) == true ||
            order.title?.contains("pasang baru", true) == true

        val isGangguan = order.type?.contains("repair", true) == true ||
            order.type?.contains("gangguan", true) == true ||
            order.type?.contains("trouble", true) == true

        if (isInstallation) {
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
        } else if (isGangguan) {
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
                val sanitized = com.genieacs.client.utils.CustomerFieldSanitizer.sanitize(order)
                val intent = Intent(this, ProvisionOntActivity::class.java).apply {
                    putExtra(ProvisionOntActivity.EXTRA_WORK_ORDER_ID, order.id)
                    putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_ID, order.customer_id ?: order.customer?.id)
                    putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_NAME, sanitized.name)
                    putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_PHONE, sanitized.phone ?: "")
                    putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_ADDRESS, sanitized.address ?: "")
                    sanitized.latitude?.let { putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_LATITUDE, it) }
                    sanitized.longitude?.let { putExtra(ProvisionOntActivity.EXTRA_CUSTOMER_LONGITUDE, it) }
                    putExtra("EXTRA_IS_SWAP", true)
                }
                startActivity(intent)
            }
        } else if (order.type?.contains("maint", true) == true || order.type?.contains("pelihara", true) == true || order.type?.contains("rawat", true) == true) {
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
        } else if (order.type?.contains("survey", true) == true) {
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
        } else {
            binding.cardWizardAction.visibility = View.GONE
            binding.btnSecondaryWizard.visibility = View.GONE
        }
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
            // Seed default installation checklist items
            seedDefaultChecklists(order.id)
            return
        }

        for (item in existingChecklists) {
            addChecklistView(order.id, item)
        }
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

    private fun seedDefaultChecklists(woId: Long) {
        val defaults = listOf(
            "Pasang kabel dropcore",
            "Instalasi ONU & registrasi",
            "Konfigurasi PPPoE/WAN"
        )

        lifecycleScope.launch {
            for (title in defaults) {
                api.addChecklist(woId, title)
            }
            // Reload to display the new checklist items
            val res = api.getWorkOrderDetail(woId)
            res.onSuccess { updated ->
                currentOrder = updated
                binding.layoutChecklistContainer.removeAllViews()
                for (item in updated.checklists.orEmpty()) {
                    addChecklistView(woId, item)
                }
            }
        }
    }

    private fun updatePrimaryActionButton(order: DsBillingWorkOrder) {
        val isInstallation = order.type?.contains("install", true) == true ||
            order.type?.contains("psb", true) == true ||
            order.title?.contains("psb", true) == true ||
            order.title?.contains("pasang baru", true) == true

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
        val isInstallation = order.type?.contains("install", true) == true ||
            order.type?.contains("psb", true) == true ||
            order.title?.contains("psb", true) == true ||
            order.title?.contains("pasang baru", true) == true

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

        val tvTitle = dialogView.findViewById<android.widget.TextView>(R.id.tvSpkTitle)
        val tvChecklistSummary = dialogView.findViewById<android.widget.TextView>(R.id.tvChecklistSummary)
        val etNotes = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etWorkNotes)
        val btnSubmit = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSubmitComplete)
        val btnCancel = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCancelComplete)

        tvTitle?.text = "Selesaikan SPK #$woId"

        val checklists = order.checklists.orEmpty()
        val totalChecklists = checklists.size
        val doneChecklists = checklists.count { it.completed }
        if (totalChecklists > 0) {
            tvChecklistSummary?.text = "Checklist: $doneChecklists/$totalChecklists Selesai • Foto Bukti: $totalPhotos"
        } else {
            tvChecklistSummary?.text = "Seluruh pekerjaan lapangan terverifikasi ($totalPhotos foto bukti)"
        }

        btnCancel?.setOnClickListener {
            bottomSheet.dismiss()
        }

        btnSubmit?.setOnClickListener {
            val notes = etNotes?.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
            btnSubmit.isEnabled = false
            btnSubmit.text = "Menyimpan & Validasi..."

            lifecycleScope.launch {
                val loc = LocationHelper.getLastKnownLocation(this@WorkOrderDetailActivity)
                val res = api.updateWorkOrderStatus(
                    id = woId,
                    targetStatus = "completed",
                    notes = notes,
                    latitude = loc?.latitude,
                    longitude = loc?.longitude,
                    accuracy = loc?.accuracy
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
