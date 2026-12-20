package com.genieacs.client.ui

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingOdp
import com.genieacs.client.data.model.DsBillingOlt
import com.genieacs.client.data.model.DsBillingServiceProfileItem
import com.genieacs.client.data.model.DsBillingVendor
import com.genieacs.client.data.model.DsBillingWorkOrder
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityProvisionOntBinding
import com.genieacs.client.ui.adapter.ServiceProfileAdapter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

class ProvisionOntActivity : AppCompatActivity() {

    private lateinit var binding: ActivityProvisionOntBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService

    // Current Stepper Step (1 to 6)
    private var currentStep = 1

    // Step 1: Work Order & Customer
    private var workOrderId: Long? = null
    private var customerId: Long? = null
    private var workOrderTitle: String? = null
    private var customerName: String? = null
    private var customerPhone: String? = null
    private var customerAddress: String? = null
    private var customerLatitude: Double? = null
    private var customerLongitude: Double? = null
    private var assignedWorkOrders: List<DsBillingWorkOrder> = emptyList()

    // Step 2: Service Profiles
    private lateinit var profileAdapter: ServiceProfileAdapter
    private var serviceProfiles: List<DsBillingServiceProfileItem> = emptyList()
    private var selectedServiceProfile: DsBillingServiceProfileItem? = null

    // Step 3: ODP & Port
    private var availableOdps: List<DsBillingOdp> = emptyList()
    private var selectedOdp: DsBillingOdp? = null
    private var skipOdp = false

    // Step 4: OLT & PON Port
    private var oltsList: List<DsBillingOlt> = emptyList()
    private var selectedOlt: DsBillingOlt? = null

    // Step 5: ONT & Wi-Fi & Materials
    private var selectedWifiSecurityMode: String = "wpa2"
    private var unregisteredOnuDialog: com.genieacs.client.ui.dialog.SelectUnregisteredOnuDialog? = null
    private var provisionedSn: String? = null

    // Step 5: Vendor ONT (onu_vendor_id) — paritas Wizard.php
    private var vendorsList: List<DsBillingVendor> = emptyList()
    private var selectedVendor: DsBillingVendor? = null

    companion object {
        const val EXTRA_WORK_ORDER_ID = "extra_wo_id"
        const val EXTRA_CUSTOMER_ID = "extra_customer_id"
        const val EXTRA_WO_TITLE = "extra_wo_title"
        const val EXTRA_CUSTOMER_NAME = "extra_customer_name"
        const val EXTRA_CUSTOMER_PHONE = "extra_customer_phone"
        const val EXTRA_CUSTOMER_ADDRESS = "extra_customer_address"
        const val EXTRA_CUSTOMER_LATITUDE = "extra_customer_latitude"
        const val EXTRA_CUSTOMER_LONGITUDE = "extra_customer_longitude"
        const val EXTRA_PREFILLED_SN = "extra_prefilled_sn"
    }

    private val scanBarcodeLauncher = registerForActivityResult(
        com.journeyapps.barcodescanner.ScanContract()
    ) { result ->
        if (result.contents != null) {
            val clean = result.contents.trim().uppercase()
            binding.etSn.setText(clean)
            binding.tvStep4SelectedSn.text = clean
            binding.cardStep4DetectedSn.visibility = View.VISIBLE
            applyAutoDetectionFromSn(clean)
            Toast.makeText(this, "Barcode SN terbaca: $clean", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityProvisionOntBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val statusBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            val density = resources.displayMetrics.density

            val topHeaderPadding = statusBars.top + (12 * density).toInt()
            val bottomNavPadding = (16 * density).toInt() + navBars.bottom
            val step7Padding = (24 * density).toInt() + navBars.bottom

            binding.layoutHeaderHero.setPadding(
                binding.layoutHeaderHero.paddingLeft,
                topHeaderPadding,
                binding.layoutHeaderHero.paddingRight,
                binding.layoutHeaderHero.paddingBottom
            )

            binding.layoutBottomNav.setPadding(
                binding.layoutBottomNav.paddingLeft,
                binding.layoutBottomNav.paddingTop,
                binding.layoutBottomNav.paddingRight,
                bottomNavPadding
            )

            binding.layoutStep7.setPadding(
                binding.layoutStep7.paddingLeft,
                binding.layoutStep7.paddingTop,
                binding.layoutStep7.paddingRight,
                step7Padding
            )

            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        extractIntentExtras()

        setupToolbar()
        setupStepperNavigation()
        setupStep1Listeners()
        setupStep2ProfileRecycler()
        setupStep3OdpListeners()
        setupStep4OltListeners()
        setupStep5OntListeners()
        setupStep6ActivationListeners()

        // Load background data
        loadAssignedWorkOrders()
        loadServiceProfiles()
        loadAvailableOdps()
        loadOlts()
        loadVendors()
        loadRegisteredCustomers()

        updateStepView(1)
    }

    private fun extractIntentExtras() {
        val woIdExtra = intent.getLongExtra(EXTRA_WORK_ORDER_ID, -1L)
        if (woIdExtra > 0) workOrderId = woIdExtra

        val custIdExtra = intent.getLongExtra(EXTRA_CUSTOMER_ID, -1L)
        if (custIdExtra > 0) customerId = custIdExtra

        workOrderTitle = intent.getStringExtra(EXTRA_WO_TITLE)
        val rawCustName = intent.getStringExtra(EXTRA_CUSTOMER_NAME)
        val rawCustPhone = intent.getStringExtra(EXTRA_CUSTOMER_PHONE)
        val rawCustAddress = intent.getStringExtra(EXTRA_CUSTOMER_ADDRESS)

        val rawLat = intent.getDoubleExtra(EXTRA_CUSTOMER_LATITUDE, 0.0)
        val initLat = if (rawLat != 0.0) rawLat else null
        val rawLng = intent.getDoubleExtra(EXTRA_CUSTOMER_LONGITUDE, 0.0)
        val initLng = if (rawLng != 0.0) rawLng else null

        val sanitized = com.genieacs.client.utils.CustomerFieldSanitizer.sanitize(
            name = rawCustName,
            phone = rawCustPhone,
            address = rawCustAddress,
            latitude = initLat,
            longitude = initLng
        )
        customerName = sanitized.name
        customerPhone = sanitized.phone
        customerAddress = sanitized.address
        customerLatitude = sanitized.latitude
        customerLongitude = sanitized.longitude

        val prefilledSn = intent.getStringExtra(EXTRA_PREFILLED_SN)
        if (!prefilledSn.isNullOrBlank()) {
            binding.etSn.setText(prefilledSn.trim().uppercase())
        }

        updateStep1Display()
    }

    private fun setupToolbar() {
        binding.btnHeaderBack.setOnClickListener {
            if (currentStep > 1) {
                updateStepView(currentStep - 1)
            } else {
                finish()
            }
        }
        setupHeaderBrandLogo()
    }

    private fun setupHeaderBrandLogo() {
        val logoUrl = prefs.brandLogoUrl?.ifBlank { null }
        if (!logoUrl.isNullOrBlank()) {
            val resolvedUrl = if (logoUrl.startsWith("http://") || logoUrl.startsWith("https://")) {
                logoUrl
            } else {
                val base = prefs.dsBillingUrl.removeSuffix("/")
                val path = "/" + logoUrl.removePrefix("/")
                "$base$path"
            }
            com.genieacs.client.utils.ImageLoader.loadImage(
                context = this,
                url = resolvedUrl,
                target = binding.ivDsBillingBrandLogo,
                placeholder = R.drawable.logo_dsbilling_header,
                onSuccess = {},
                onError = {
                    binding.ivDsBillingBrandLogo.setImageResource(R.drawable.logo_dsbilling_header)
                }
            )
        } else {
            binding.ivDsBillingBrandLogo.setImageResource(R.drawable.logo_dsbilling_header)
        }
    }

    private fun setupStepperNavigation() {
        binding.btnPrevStep.setOnClickListener {
            if (currentStep > 1) {
                updateStepView(currentStep - 1)
            }
        }

        binding.btnNextStep.setOnClickListener {
            if (validateCurrentStep()) {
                if (currentStep < 6) {
                    updateStepView(currentStep + 1)
                }
            }
        }
    }

    private fun updateStepView(step: Int) {
        currentStep = step
        binding.stepProgressBar.progress = step

        // Hide all layouts
        binding.layoutStep1.visibility = if (step == 1) View.VISIBLE else View.GONE
        binding.layoutStep2.visibility = if (step == 2) View.VISIBLE else View.GONE
        binding.layoutStep3.visibility = if (step == 3) View.VISIBLE else View.GONE
        binding.layoutStep4.visibility = if (step == 4) View.VISIBLE else View.GONE
        binding.layoutStep5.visibility = if (step == 5) View.VISIBLE else View.GONE
        binding.layoutStep6.visibility = if (step == 6) View.VISIBLE else View.GONE
        binding.layoutStep7.visibility = if (step == 7) View.VISIBLE else View.GONE

        // Step 2 logic: auto-load profiles if empty & sync credentials
        if (step == 2) {
            if (serviceProfiles.isEmpty()) {
                loadServiceProfiles()
            }
            if (binding.etStep2PppoeUsername.text.isNullOrBlank() && !binding.etPppoeUsername.text.isNullOrBlank()) {
                binding.etStep2PppoeUsername.setText(binding.etPppoeUsername.text.toString())
            }
            if (binding.etStep2PppoePassword.text.isNullOrBlank() && !binding.etPppoePassword.text.isNullOrBlank()) {
                binding.etStep2PppoePassword.setText(binding.etPppoePassword.text.toString())
            }
        }

        // Apply smart credentials visibility for Step 2, 5, 6
        if (step == 2 || step == 5 || step == 6) {
            applyPackageTypeSmartCredentials()
        }

        // Update Stepper Chips (7 Tahap Standar INETS)
        val chips = listOf(
            binding.chipStep1,
            binding.chipStep2,
            binding.chipStep3,
            binding.chipStep4,
            binding.chipStep5,
            binding.chipStep6,
            binding.chipStep7
        )

        chips.forEachIndexed { index, chip ->
            val stepNum = index + 1
            when {
                stepNum < step -> {
                    // Completed step
                    chip.setBackgroundResource(R.drawable.bg_stepper_chip_completed)
                    chip.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.genie_blue))
                }
                stepNum == step -> {
                    // Active step
                    chip.setBackgroundResource(R.drawable.bg_stepper_chip_active)
                    chip.setTextColor(Color.WHITE)
                }
                else -> {
                    // Pending step
                    chip.setBackgroundResource(R.drawable.bg_stepper_chip_pending)
                    chip.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.genie_text_secondary))
                }
            }

            // Navigasi langsung: chip tahap sebelumnya dapat diklik (paritas Wizard.php goToStep).
            val canNavigateBack = stepNum < step && step < 7
            chip.isClickable = canNavigateBack
            chip.isFocusable = canNavigateBack
            chip.setOnClickListener {
                if (canNavigateBack) updateStepView(stepNum)
            }
        }

        // Footer buttons handling
        if (step == 7) {
            binding.layoutBottomNav.visibility = View.GONE
        } else {
            binding.layoutBottomNav.visibility = View.VISIBLE
            binding.btnPrevStep.visibility = if (step > 1) View.VISIBLE else View.INVISIBLE
            if (step == 6) {
                binding.btnNextStep.visibility = View.GONE
                populateReviewSummary()
            } else {
                binding.btnNextStep.visibility = View.VISIBLE
                binding.btnNextStep.text = "Selanjutnya →"
            }
        }

        // Auto-scroll to top on step transition
        binding.scrollContainer.smoothScrollTo(0, 0)
    }

    private fun validateCurrentStep(): Boolean {
        when (currentStep) {
            1 -> {
                val role = prefs.userRole.uppercase()
                val isExemptFromSpk = role == "ADMINISTRATOR" || role == "SUPERADMIN" || role == "MANAGER" || role == "RESELLER" || prefs.isReseller
                if (workOrderId == null && !isExemptFromSpk) {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("SPK Belum Dipilih")
                        .setMessage("Anda wajib memilih Surat Perintah Kerja (SPK) penugasan sebelum melanjutkan instalasi.")
                        .setPositiveButton("Pilih SPK") { _, _ -> showWorkOrderSelectionDialog() }
                        .setNegativeButton("Batal", null)
                        .show()
                    return false
                }
                val inputName = binding.etStep1CustomerName.text?.toString()?.trim().orEmpty()
                if (inputName.isBlank()) {
                    binding.tilCustomerName.error = "Nama pelanggan wajib diisi"
                    binding.etStep1CustomerName.requestFocus()
                    return false
                } else {
                    binding.tilCustomerName.error = null
                }

                val rawInputPhone = binding.etStep1CustomerPhone.text?.toString()?.trim()
                if (rawInputPhone.isNullOrBlank()) {
                    binding.tilCustomerPhone.error = "Nomor HP pelanggan wajib diisi"
                    binding.etStep1CustomerPhone.requestFocus()
                    return false
                } else {
                    binding.tilCustomerPhone.error = null
                }

                val rawInputAddress = binding.etStep1CustomerAddress.text?.toString()?.trim()
                if (rawInputAddress.isNullOrBlank()) {
                    binding.tilCustomerAddress.error = "Alamat pelanggan wajib diisi"
                    binding.etStep1CustomerAddress.requestFocus()
                    return false
                } else {
                    binding.tilCustomerAddress.error = null
                }

                val sanitized = com.genieacs.client.utils.CustomerFieldSanitizer.sanitize(
                    name = inputName,
                    phone = rawInputPhone,
                    address = rawInputAddress,
                    latitude = customerLatitude,
                    longitude = customerLongitude
                )

                customerName = sanitized.name
                customerPhone = sanitized.phone
                customerAddress = sanitized.address
                if (sanitized.latitude != null) customerLatitude = sanitized.latitude
                if (sanitized.longitude != null) customerLongitude = sanitized.longitude

                // Reflect cleaned fields back to the UI inputs
                if (customerPhone != rawInputPhone) {
                    binding.etStep1CustomerPhone.setText(customerPhone ?: "")
                }
                if (customerAddress != rawInputAddress) {
                    binding.etStep1CustomerAddress.setText(customerAddress ?: "")
                }

                // Prefill PPPoE username if blank
                if (binding.etPppoeUsername.text.isNullOrBlank()) {
                    val cleanName = customerName!!.replace(" ", "").lowercase()
                    binding.etPppoeUsername.setText(cleanName)
                    binding.etStep2PppoeUsername.setText(cleanName)
                }
                return true
            }
            2 -> {
                if (selectedServiceProfile == null && serviceProfiles.isNotEmpty()) {
                    Toast.makeText(this, "Silakan pilih salah satu paket layanan terlebih dahulu.", Toast.LENGTH_SHORT).show()
                    return false
                }
                if (selectedServiceProfile?.isFreePackage == true && !prefs.isAdministrator) {
                    Toast.makeText(this, "Akses Ditolak: Hanya Administrator yang dapat memilih Paket Gratis (0 Rupiah).", Toast.LENGTH_LONG).show()
                    return false
                }
                return true
            }
            3 -> {
                // ODP opsional (paritas Wizard.php: tersedia opsi "Tanpa ODP").
                if (selectedOdp == null) {
                    return true
                }
                val portStr = binding.etStep3OdpPort.text?.toString()?.trim()
                val port = portStr?.toIntOrNull()
                if (port == null || port < 1 || port > 64) {
                    Toast.makeText(this, "Nomor port ODP harus antara 1 sampai 64.", Toast.LENGTH_SHORT).show()
                    binding.etStep3OdpPort.requestFocus()
                    return false
                }
                return true
            }
            4 -> {
                if (selectedOlt == null && oltsList.isNotEmpty()) {
                    Toast.makeText(this, "Silakan pilih perangkat OLT wilayah.", Toast.LENGTH_SHORT).show()
                    return false
                }
                val ponStr = binding.etStep4PonPort.text?.toString()?.trim()
                val pon = ponStr?.toIntOrNull()
                if (pon == null || pon < 1 || pon > 64) {
                    Toast.makeText(this, "Nomor Port PON OLT harus antara 1 sampai 64.", Toast.LENGTH_SHORT).show()
                    binding.etStep4PonPort.requestFocus()
                    return false
                }
                return true
            }
            5 -> {
                val sn = binding.etSn.text?.toString()?.trim()?.uppercase().orEmpty()
                if (sn.length < 4) {
                    binding.tilSn.error = "Serial Number (SN) ONT wajib diisi minimal 4 karakter"
                    binding.etSn.requestFocus()
                    return false
                }
                binding.tilSn.error = null

                // Vendor ONT wajib (paritas Wizard.php: onu_vendor_id required|exists:vendors,id).
                if (selectedVendor == null && vendorsList.isNotEmpty()) {
                    binding.tilOnuVendor.error = "Silakan pilih vendor ONT"
                    Toast.makeText(this, "Silakan pilih vendor ONT terlebih dahulu.", Toast.LENGTH_SHORT).show()
                    return false
                } else {
                    binding.tilOnuVendor.error = null
                }

                // SSID & password Wi-Fi opsional di web (Wizard.php): bila password diisi minimal 8 karakter.
                val ssid = binding.etSsid.text?.toString()?.trim()
                if (selectedWifiSecurityMode != "open") {
                    val pass = binding.etWifiPassword.text?.toString()?.trim()
                    if (!pass.isNullOrBlank() && pass.length < 8) {
                        Toast.makeText(this, "Password Wi-Fi minimal 8 karakter.", Toast.LENGTH_SHORT).show()
                        binding.etWifiPassword.requestFocus()
                        return false
                    }
                }
                if (ssid.isNullOrBlank() && !binding.etWifiPassword.text.isNullOrBlank()) {
                    Toast.makeText(this, "Nama SSID Wi-Fi wajib diisi bila password diisi.", Toast.LENGTH_SHORT).show()
                    binding.etSsid.requestFocus()
                    return false
                }

                return true
            }
        }
        return true
    }

    // ==========================================
    // STEP 1 LOGIC: Work Order & Customer
    // ==========================================
    private var registeredCustomers: List<com.genieacs.client.data.model.DsBillingCustomerItem> = emptyList()

    private fun setupStep1Listeners() {
        binding.btnSelectAssignedWo.setOnClickListener {
            showWorkOrderSelectionDialog()
        }
        binding.btnSearchExistingCustomer.setOnClickListener {
            showCustomerSearchDialog()
        }
    }

    private fun loadRegisteredCustomers(onLoaded: (() -> Unit)? = null) {
        lifecycleScope.launch {
            val res = api.getCustomers()
            res.onSuccess { list ->
                registeredCustomers = list.filter { cust ->
                    val name = cust.name?.trim()?.lowercase().orEmpty()
                    val code = cust.code?.trim()?.lowercase().orEmpty()
                    !name.startsWith("guest") && !name.startsWith("tamu") && !name.startsWith("voucher") &&
                    !code.startsWith("gst-") && !code.startsWith("vcr-")
                }
                onLoaded?.invoke()
            }
        }
    }

    private fun showCustomerSearchDialog() {
        if (registeredCustomers.isNotEmpty()) {
            com.genieacs.client.ui.dialog.SelectCustomerDialog.show(
                supportFragmentManager,
                registeredCustomers,
                customerId
            ) { selected ->
                selectExistingCustomer(selected)
            }
        } else {
            binding.progressBar.visibility = View.VISIBLE
            loadRegisteredCustomers {
                binding.progressBar.visibility = View.GONE
                if (registeredCustomers.isEmpty()) {
                    Toast.makeText(this, "Tidak ada data pelanggan terdaftar di server", Toast.LENGTH_SHORT).show()
                } else {
                    com.genieacs.client.ui.dialog.SelectCustomerDialog.show(
                        supportFragmentManager,
                        registeredCustomers,
                        customerId
                    ) { selected ->
                        selectExistingCustomer(selected)
                    }
                }
            }
        }
    }

    private fun selectExistingCustomer(cust: com.genieacs.client.data.model.DsBillingCustomerItem) {
        customerId = cust.id
        customerName = cust.name
        customerPhone = cust.phone
        customerAddress = cust.address

        binding.etStep1CustomerName.setText(customerName ?: "")
        binding.etStep1CustomerPhone.setText(customerPhone ?: "")
        binding.etStep1CustomerAddress.setText(customerAddress ?: "")

        val codeLabel = cust.code ?: "ID:${cust.id}"
        binding.tvCustomerTypeBadge.text = "TERDAFTAR (#$codeLabel)"
        binding.tvCustomerTypeBadge.setBackgroundResource(R.drawable.bg_badge_rx_good)
        binding.tvCustomerTypeBadge.setTextColor(Color.parseColor("#059669"))

        // Auto prefill PPPoE username (prioritaskan username layanan existing jika ada)
        val existingSvcUsername = cust.service?.username?.takeIf { it.isNotBlank() }
        if (!existingSvcUsername.isNullOrBlank()) {
            binding.etPppoeUsername.setText(existingSvcUsername)
            binding.etStep2PppoeUsername.setText(existingSvcUsername)
        } else if (!cust.code.isNullOrBlank()) {
            val u = cust.code.lowercase()
            binding.etPppoeUsername.setText(u)
            binding.etStep2PppoeUsername.setText(u)
        } else if (!customerName.isNullOrBlank()) {
            val cleanName = customerName!!.replace(" ", "").lowercase()
            binding.etPppoeUsername.setText(cleanName)
            binding.etStep2PppoeUsername.setText(cleanName)
        }

        Toast.makeText(this, "Pelanggan '${cust.name}' terpilih", Toast.LENGTH_SHORT).show()
    }

    private fun loadAssignedWorkOrders() {
        lifecycleScope.launch {
            val res = api.getWorkOrders()
            res.onSuccess { list ->
                // SSOT: hanya SPK Instalasi/PSB aktif yang relevan untuk Wizard Provisioning.
                // Tidak ada auto-select: teknisi wajib memilih SPK secara sadar (paritas Wizard.php).
                assignedWorkOrders = list.filter { wo ->
                    val status = wo.status.lowercase()
                    val isActive = status != "completed" && status != "closed" && status != "cancelled"
                    isActive && wo.isPsbJob
                }
            }
        }
    }

    private fun showWorkOrderSelectionDialog() {
        if (assignedWorkOrders.isEmpty()) {
            Toast.makeText(this, "Tidak ada SPK aktif yang ditugaskan kepada Anda saat ini.", Toast.LENGTH_LONG).show()
            return
        }

        com.genieacs.client.ui.dialog.SelectPsbWorkOrderDialog.show(
            supportFragmentManager,
            assignedWorkOrders,
            workOrderId
        ) { wo ->
            selectWorkOrder(wo)
        }
    }

    private fun selectWorkOrder(wo: DsBillingWorkOrder) {
        workOrderId = wo.id
        customerId = wo.customer_id ?: wo.customer?.id
        workOrderTitle = wo.title
        val sanitized = com.genieacs.client.utils.CustomerFieldSanitizer.sanitize(wo)
        customerName = sanitized.name
        customerPhone = sanitized.phone
        customerAddress = sanitized.address
        customerLatitude = sanitized.latitude
        customerLongitude = sanitized.longitude

        updateStep1Display()

        // Auto prefill PPPoE username if available
        if (!wo.customer?.pppoe_username.isNullOrBlank()) {
            val u = wo.customer?.pppoe_username?.lowercase().orEmpty()
            binding.etPppoeUsername.setText(u)
            binding.etStep2PppoeUsername.setText(u)
        } else if (!wo.customer?.customer_code.isNullOrBlank()) {
            val u = wo.customer?.customer_code?.lowercase().orEmpty()
            binding.etPppoeUsername.setText(u)
            binding.etStep2PppoeUsername.setText(u)
        } else if (!customerName.isNullOrBlank()) {
            val cleanName = customerName!!.replace(" ", "").lowercase()
            binding.etPppoeUsername.setText(cleanName)
            binding.etStep2PppoeUsername.setText(cleanName)
        }
    }

    private fun updateStep1Display() {
        val role = prefs.userRole.uppercase()
        val isExempt = role == "ADMINISTRATOR" || role == "SUPERADMIN" || role == "MANAGER" || role == "RESELLER" || prefs.isReseller

        if (workOrderId != null) {
            binding.tvStep1WoNumber.text = "SPK #${workOrderId} • ${workOrderTitle ?: "Pemasangan Baru"}"
            binding.tvStep1StatusBadge.text = "SPK TERVERIFIKASI"
            binding.tvStep1StatusBadge.setBackgroundResource(R.drawable.bg_badge_rx_good)
            binding.tvStep1StatusBadge.setTextColor(Color.parseColor("#059669"))
            binding.btnSelectAssignedWo.text = "Ganti SPK"
        } else if (isExempt) {
            binding.tvStep1WoNumber.text = if (prefs.isReseller) "Pemasangan Mandiri (Reseller / Mitra)" else "Instalasi Mandiri (Admin)"
            binding.tvStep1StatusBadge.text = "MANDIRI (TANPA SPK)"
            binding.tvStep1StatusBadge.setBackgroundResource(R.drawable.bg_badge_ready)
            binding.tvStep1StatusBadge.setTextColor(Color.parseColor("#065F46"))
            binding.btnSelectAssignedWo.text = "Pilih SPK (Opsional)"
        } else {
            binding.tvStep1WoNumber.text = "SPK Belum Dipilih"
            binding.tvStep1StatusBadge.text = "PERLU SPK"
            binding.tvStep1StatusBadge.setBackgroundResource(R.drawable.bg_badge_warning_pill)
            binding.tvStep1StatusBadge.setTextColor(Color.parseColor("#B45309"))
            binding.btnSelectAssignedWo.text = "Pilih SPK"
        }

        binding.etStep1CustomerName.setText(customerName ?: "")
        binding.etStep1CustomerPhone.setText(customerPhone?.takeIf { it != "-" } ?: "")
        binding.etStep1CustomerAddress.setText(customerAddress?.takeIf { it != "-" && it != "Alamat belum tercatat" } ?: "")

        if (customerId != null && customerId!! > 0) {
            binding.tvCustomerTypeBadge.text = "TERDAFTAR (#CUST-$customerId)"
            binding.tvCustomerTypeBadge.setBackgroundResource(R.drawable.bg_badge_rx_good)
            binding.tvCustomerTypeBadge.setTextColor(Color.parseColor("#059669"))
        } else {
            binding.tvCustomerTypeBadge.text = "PELANGGAN BARU"
            binding.tvCustomerTypeBadge.setBackgroundResource(R.drawable.bg_badge_warning_pill)
            binding.tvCustomerTypeBadge.setTextColor(Color.parseColor("#B45309"))
        }
    }

    // ==========================================
    // STEP 2 LOGIC: Service Profile Selection
    // ==========================================
    private fun setupStep2ProfileRecycler() {
        profileAdapter = ServiceProfileAdapter { profile ->
            selectedServiceProfile = profile
            applyPackageTypeSmartCredentials()
            val typeStr = if (profile.isHotspot) "Hotspot" else "PPPoE"
            Toast.makeText(this, "Paket Terpilih: ${profile.name} ($typeStr)", Toast.LENGTH_SHORT).show()
        }

        binding.rvServiceProfiles.layoutManager = LinearLayoutManager(this)
        binding.rvServiceProfiles.adapter = profileAdapter

        binding.btnRetryProfiles.setOnClickListener {
            loadServiceProfiles()
        }

        // Two-way sync username between Step 2 and Step 5
        binding.etStep2PppoeUsername.addTextChangedListener { s ->
            val text = s?.toString().orEmpty()
            if (binding.etPppoeUsername.text?.toString() != text) {
                binding.etPppoeUsername.setText(text)
            }
            if (selectedServiceProfile?.isHotspot == true) {
                if (binding.etStep2PppoePassword.text?.toString() != text) {
                    binding.etStep2PppoePassword.setText(text)
                }
                if (binding.etPppoePassword.text?.toString() != text) {
                    binding.etPppoePassword.setText(text)
                }
            }
        }
        binding.etPppoeUsername.addTextChangedListener { s ->
            val text = s?.toString().orEmpty()
            if (binding.etStep2PppoeUsername.text?.toString() != text) {
                binding.etStep2PppoeUsername.setText(text)
            }
            if (selectedServiceProfile?.isHotspot == true) {
                if (binding.etStep2PppoePassword.text?.toString() != text) {
                    binding.etStep2PppoePassword.setText(text)
                }
                if (binding.etPppoePassword.text?.toString() != text) {
                    binding.etPppoePassword.setText(text)
                }
            }
        }

        // Two-way sync password between Step 2 and Step 5 (for PPPoE)
        binding.etStep2PppoePassword.addTextChangedListener { s ->
            val text = s?.toString().orEmpty()
            if (binding.etPppoePassword.text?.toString() != text) {
                binding.etPppoePassword.setText(text)
            }
        }
        binding.etPppoePassword.addTextChangedListener { s ->
            val text = s?.toString().orEmpty()
            if (binding.etStep2PppoePassword.text?.toString() != text) {
                binding.etStep2PppoePassword.setText(text)
            }
        }
    }

    private fun applyPackageTypeSmartCredentials() {
        val isHotspot = selectedServiceProfile?.isHotspot == true
        if (isHotspot) {
            // Step 2
            binding.tvStep2CredentialTitle.text = "Akun Hotspot Pelanggan (Username = Password)"
            binding.tvStep2CredentialSubtitle.visibility = View.VISIBLE
            binding.tvStep2CredentialSubtitle.text = "Layanan Hotspot: Cukup masukkan Username. Password otomatis disamakan."
            binding.tilStep2PppoeUsername.hint = "Username / Kode Hotspot"
            binding.tilStep2PppoePassword.visibility = View.GONE

            // Step 5
            binding.tvStep5CredentialTitle.text = "C. Kredensial Hotspot Pelanggan"
            binding.tvStep5HotspotHint.visibility = View.VISIBLE
            binding.tilPppoeUsername.hint = "Username / Kode Hotspot"
            binding.tilPppoePassword.visibility = View.GONE

            // Auto-select Open Security Mode for Hotspot
            selectedWifiSecurityMode = "open"
            binding.spinnerWifiSecurityMode.setSelection(1)
            binding.tilWifiPassword.visibility = View.GONE
            binding.cardWifiOpenInfo.visibility = View.VISIBLE

            val curUname = binding.etStep2PppoeUsername.text?.toString().orEmpty().ifBlank {
                binding.etPppoeUsername.text?.toString().orEmpty()
            }
            if (curUname.isNotBlank()) {
                binding.etStep2PppoePassword.setText(curUname)
                binding.etPppoePassword.setText(curUname)
            }
        } else {
            // Step 2
            binding.tvStep2CredentialTitle.text = "Akun PPPoE Dial-Up (Otomatis / Kustom)"
            binding.tvStep2CredentialSubtitle.visibility = View.GONE
            binding.tilStep2PppoeUsername.hint = "PPPoE Username"
            binding.tilStep2PppoePassword.visibility = View.VISIBLE

            // Step 5
            binding.tvStep5CredentialTitle.text = "C. Akun PPPoE Dial-Up (Kredensial)"
            binding.tvStep5HotspotHint.visibility = View.GONE
            binding.tilPppoeUsername.hint = "PPPoE Username"
            binding.tilPppoePassword.visibility = View.VISIBLE

            // Auto-select WPA2 Security Mode for PPPoE
            selectedWifiSecurityMode = "wpa2"
            binding.spinnerWifiSecurityMode.setSelection(0)
            binding.tilWifiPassword.visibility = View.VISIBLE
            binding.cardWifiOpenInfo.visibility = View.GONE
        }
    }

    private fun loadServiceProfiles() {
        binding.progressServiceProfiles.visibility = View.VISIBLE
        binding.layoutEmptyProfiles.visibility = View.GONE
        lifecycleScope.launch {
            val res = api.getServiceProfiles()
            binding.progressServiceProfiles.visibility = View.GONE
            res.onSuccess { list ->
                // The server (/api/mobile/customers/service-profiles) already applies the
                // role-based policy (only PPPoE/Hotspot/Voucher, free packages limited to
                // administrators). Trust it as-is so valid PPPoE/Hotspot packages are never
                // hidden by a mismatched client-side price check.
                serviceProfiles = list
                profileAdapter.submitList(list)
                if (list.isNotEmpty()) {
                    binding.layoutEmptyProfiles.visibility = View.GONE
                    // Tidak ada auto-select paket pertama; teknisi wajib memilih secara sadar (paritas Wizard.php).
                    if (selectedServiceProfile != null && list.none { it.id == selectedServiceProfile?.id }) {
                        selectedServiceProfile = null
                    }
                    profileAdapter.setSelectedId(selectedServiceProfile?.id)
                    applyPackageTypeSmartCredentials()
                } else {
                    binding.layoutEmptyProfiles.visibility = View.VISIBLE
                    binding.tvEmptyProfilesMessage.text = "Belum ada paket PPPoE, Hotspot, atau Voucher yang tersedia."
                }
            }.onFailure { err ->
                binding.layoutEmptyProfiles.visibility = View.VISIBLE
                binding.tvEmptyProfilesMessage.text = "Gagal memuat paket: ${err.message}"
                Toast.makeText(this@ProvisionOntActivity, "Gagal memuat paket: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ==========================================
    // STEP 3 LOGIC: ODP & Port Selection
    // ==========================================
    private fun setupStep3OdpListeners() {
        binding.btnOpenOdpPicker.setOnClickListener {
            skipOdp = false
            showOdpSelectionDialog()
        }
        binding.btnSkipOdp.setOnClickListener {
            skipOdp = true
            selectedOdp = null
            binding.tvStep3SelectedOdp.text = "Tanpa ODP (Dilewati)"
            binding.tvStep3OdpDetails.text = "Pelanggan tidak diikat ke titik distribusi ODP."
            Toast.makeText(this, "Tahap ODP dilewati. Lanjutkan ke pemilihan OLT.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadAvailableOdps() {
        lifecycleScope.launch {
            val res = api.getOdps()
            res.onSuccess { list ->
                availableOdps = list
                // Tidak auto-select ODP: ODP bersifat opsional dan dipilih secara sadar.
            }.onFailure { err ->
                availableOdps = emptyList()
                Toast.makeText(this@ProvisionOntActivity, "Gagal memuat ODP: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun selectOdp(odp: DsBillingOdp) {
        selectedOdp = odp
        skipOdp = false
        binding.tvStep3SelectedOdp.text = "${odp.code} • ${odp.name}"
        binding.tvStep3OdpDetails.text = "Lokasi: ${odp.address ?: "ODP"} • Sisa ${odp.available_ports} dari ${odp.port_count} Port"
    }

    private fun showOdpSelectionDialog() {
        if (availableOdps.isEmpty()) {
            // Retry loading and report the outcome instead of silently doing nothing.
            Toast.makeText(this, "Memuat daftar ODP...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val res = api.getOdps()
                res.onSuccess { list ->
                    availableOdps = list
                    if (list.isEmpty()) {
                        showOdpEmptyDialog("Belum ada data ODP untuk wilayah kerja Anda. Pastikan ODP sudah didaftarkan pada web portal.")
                    } else {
                        showOdpSelectionDialog()
                    }
                }.onFailure { err ->
                    showOdpEmptyDialog("Gagal memuat daftar ODP: ${err.message}")
                }
            }
            return
        }

        val items = availableOdps.map { odp ->
            val dist = if (odp.distance_meters != null) " (~${odp.distance_meters}m)" else ""
            "${odp.code} • ${odp.name} [Sisa ${odp.available_ports}/${odp.port_count} Port]$dist"
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle("Pilih Titik Distribusi ODP")
            .setItems(items) { _, which ->
                selectOdp(availableOdps[which])
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showOdpEmptyDialog(message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Data ODP Tidak Tersedia")
            .setMessage(message)
            .setPositiveButton("Muat Ulang") { _, _ ->
                availableOdps = emptyList()
                loadAvailableOdps()
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    // ==========================================
    // STEP 4 LOGIC: OLT & PON Selection
    // ==========================================
    private fun setupStep4OltListeners() {
        // Handled in loadOlts()
    }

    private fun loadOlts() {
        lifecycleScope.launch {
            val res = api.getOlts()
            res.onSuccess { list ->
                oltsList = list
                val names = mutableListOf<String>()
                if (list.isEmpty()) {
                    names.add("-- Belum Ada OLT Terdaftar --")
                } else {
                    names.addAll(list.map { "${it.name} (${it.code ?: it.ip_address})" })
                }

                val adapter = ArrayAdapter(
                    this@ProvisionOntActivity,
                    android.R.layout.simple_spinner_item,
                    names
                ).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
                binding.spinnerStep4Olt.adapter = adapter
                binding.spinnerStep4Olt.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        if (position >= 0 && position < oltsList.size) {
                            selectedOlt = oltsList[position]
                        }
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) {
                        selectedOlt = null
                    }
                }

                if (list.isNotEmpty()) {
                    selectedOlt = list[0]
                }
            }
        }

        binding.btnStep4DetectOlt.setOnClickListener {
            val olt = selectedOlt
            if (olt == null) {
                Toast.makeText(this, "Silakan pilih perangkat OLT terlebih dahulu.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val ponPort = binding.etStep4PonPort.text?.toString()?.trim()?.toIntOrNull()
            detectUnregisteredOnusFromOlt(olt, ponPort)
        }

        binding.btnStep4ScanBarcode.setOnClickListener {
            launchBarcodeScanner()
        }
    }

    private fun loadVendors() {
        lifecycleScope.launch {
            val res = api.getVendors()
            res.onSuccess { list ->
                vendorsList = list
                val names = list.map { it.name }
                val adapter = ArrayAdapter(
                    this@ProvisionOntActivity,
                    android.R.layout.simple_dropdown_item_1line,
                    names
                )
                binding.actvOnuVendor.setAdapter(adapter)
                binding.actvOnuVendor.setOnItemClickListener { _, _, position, _ ->
                    if (position >= 0 && position < vendorsList.size) {
                        selectedVendor = vendorsList[position]
                        binding.tilOnuVendor.error = null
                    }
                }
            }.onFailure {
                vendorsList = emptyList()
            }
        }
    }

    private fun detectUnregisteredOnusFromOlt(olt: DsBillingOlt, ponPort: Int?) {
        val portLabel = if (ponPort != null && ponPort > 0) "Port PON $ponPort" else "Semua Port PON"
        // Ganti ProgressDialog (deprecated) dengan indikator inline agar aman saat rotate/back.
        binding.progressBar.visibility = View.VISIBLE
        binding.btnStep4DetectOlt.isEnabled = false

        lifecycleScope.launch {
            val res = api.getUnregisteredOnus(olt.id, ponPort)
            if (isFinishing || isDestroyed) return@launch
            binding.progressBar.visibility = View.GONE
            binding.btnStep4DetectOlt.isEnabled = true
            res.onSuccess { rawList ->
                val list = rawList.filter { item ->
                    val sn = item.serialNumber.trim().uppercase()
                    sn.length >= 6 &&
                    sn != "AUTOMATICALLY" && sn != "AUTO" && sn != "UNCONFIGURED" && sn != "UNKNOWN" &&
                    !sn.all { it.isLetter() }
                }
                if (list.isEmpty()) {
                    Toast.makeText(
                        this@ProvisionOntActivity,
                        "Tidak ada ONT unconfigured yang terdeteksi di OLT ${olt.name} ($portLabel)",
                        Toast.LENGTH_LONG
                    ).show()
                }
                unregisteredOnuDialog = com.genieacs.client.ui.dialog.SelectUnregisteredOnuDialog.show(
                    fragmentManager = supportFragmentManager,
                    oltName = olt.name,
                    ponPort = ponPort,
                    onusList = list,
                    onRefreshRequested = {
                        lifecycleScope.launch {
                            val refRes = api.getUnregisteredOnus(olt.id, ponPort)
                            if (isFinishing || isDestroyed) return@launch
                            val dlg = unregisteredOnuDialog
                            refRes.onSuccess { updatedList ->
                                val filtered = updatedList.filter { item ->
                                    val sn = item.serialNumber.trim().uppercase()
                                    sn.length >= 6 &&
                                    sn != "AUTOMATICALLY" && sn != "AUTO" && sn != "UNCONFIGURED" && sn != "UNKNOWN" &&
                                    !sn.all { it.isLetter() }
                                }
                                if (dlg != null && dlg.isAdded) dlg.updateList(filtered)
                            }.onFailure {
                                if (dlg != null && dlg.isAdded) dlg.updateList(emptyList())
                            }
                        }
                    },
                    onSelected = { chosen ->
                        binding.tvStep4SelectedSn.text = chosen.serialNumber
                        binding.cardStep4DetectedSn.visibility = View.VISIBLE
                        binding.etSn.setText(chosen.serialNumber)
                        if (chosen.ponPort != null && chosen.ponPort > 0) {
                            binding.etStep4PonPort.setText(chosen.ponPort.toString())
                        }
                        applyAutoDetectionFromSn(chosen.serialNumber)
                        Toast.makeText(
                            this@ProvisionOntActivity,
                            "SN ${chosen.serialNumber} (Port PON ${chosen.ponPort ?: 1}) berhasil dipilih untuk Tahap 5!",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }.onFailure { err ->
                Toast.makeText(
                    this@ProvisionOntActivity,
                    "Gagal query ke OLT: ${err.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    // ==========================================
    // STEP 5 LOGIC: ONT & Wi-Fi Configuration
    // ==========================================
    private fun setupStep5OntListeners() {
        val secModes = listOf(
            "WPA2-Personal (Direkomendasikan)",
            "Open / Tanpa Password (Hotspot)",
            "WPA / WPA2 Mixed (Kompatibilitas)"
        )
        val secAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, secModes).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        binding.spinnerWifiSecurityMode.adapter = secAdapter
        binding.spinnerWifiSecurityMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                selectedWifiSecurityMode = when (position) {
                    1 -> "open"
                    2 -> "wpa_mixed"
                    else -> "wpa2"
                }
                if (selectedWifiSecurityMode == "open") {
                    binding.tilWifiPassword.visibility = View.GONE
                    binding.cardWifiOpenInfo.visibility = View.VISIBLE
                } else {
                    binding.tilWifiPassword.visibility = View.VISIBLE
                    binding.cardWifiOpenInfo.visibility = View.GONE
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        binding.btnScanBarcode.setOnClickListener {
            launchBarcodeScanner()
        }

        binding.tilSn.setEndIconOnClickListener {
            launchBarcodeScanner()
        }

        binding.btnPasteSn.setOnClickListener {
            pasteFromClipboard()
        }

        binding.switchTr069AutoConfig.setOnCheckedChangeListener { _, isChecked ->
            binding.layoutTr069Fields.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        binding.rgTr069Mode.setOnCheckedChangeListener { _, checkedId ->
            val isStatic = checkedId == binding.rbTr069Static.id
            binding.layoutTr069StaticInputs.visibility = if (isStatic) View.VISIBLE else View.GONE
        }

        binding.etSn.addTextChangedListener { editable ->
            val sn = editable?.toString()?.trim()?.uppercase().orEmpty()
            if (sn.length >= 4) {
                applyAutoDetectionFromSn(sn)
            }
        }
    }

    private fun applyAutoDetectionFromSn(sn: String) {
        val clean = sn.trim().uppercase()
        if (clean.length >= 4) {
            val prefix = clean.substring(0, 4)
            val model = when (prefix) {
                "ZTEG" -> "F609"
                "HWTC" -> "HG8245H"
                "FHTT" -> "HG6145F"
                "ALCL" -> "G-240W-A"
                "CIOT", "CDAT" -> "FD511G-X"
                else -> null
            }
            if (model != null) {
                binding.etModel.setText(model)
            }
            // Auto-deteksi Vendor ONT dari prefix SN (paritas Wizard.php updatedOnuSn()).
            if (selectedVendor == null) {
                val vendorName = when (prefix) {
                    "ZTEG" -> "ZTE"
                    "HWTC" -> "Huawei"
                    "FHTT" -> "FiberHome"
                    "ALCL" -> "Nokia"
                    "CIOT", "CDAT" -> "C-Data"
                    else -> null
                }
                val match = vendorName?.let { name ->
                    vendorsList.firstOrNull { it.name.contains(name, ignoreCase = true) }
                }
                if (match != null) {
                    selectedVendor = match
                    binding.actvOnuVendor.setText(match.name, false)
                    binding.tilOnuVendor.error = null
                }
            }
            if (binding.etSsid.text.isNullOrBlank() || binding.etSsid.text.toString() == "INETS_WiFi") {
                val last4 = if (clean.length >= 4) clean.takeLast(4) else clean
                binding.etSsid.setText("WINETS-$last4")
            }
        }
    }

    private fun launchBarcodeScanner() {
        val options = com.journeyapps.barcodescanner.ScanOptions().apply {
            setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.ALL_CODE_TYPES)
            setPrompt("Arahkan kamera ke Barcode / QR Code SN ONT")
            setCameraId(0)
            setBeepEnabled(true)
            setBarcodeImageEnabled(true)
            setOrientationLocked(false)
        }
        try {
            scanBarcodeLauncher.launch(options)
        } catch (e: Exception) {
            Toast.makeText(this, "Tidak dapat membuka scanner kamera: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun pasteFromClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        if (clip != null && clip.itemCount > 0) {
            val text = clip.getItemAt(0).text?.toString()?.trim()?.uppercase()
            if (!text.isNullOrBlank()) {
                binding.etSn.setText(text)
                applyAutoDetectionFromSn(text)
                Toast.makeText(this, "SN Ditempel: $text", Toast.LENGTH_SHORT).show()
                return
            }
        }
        Toast.makeText(this, "Clipboard kosong", Toast.LENGTH_SHORT).show()
    }

    // ==========================================
    // STEP 6 LOGIC: Review & Final Activation
    // ==========================================
    private fun setupStep6ActivationListeners() {
        binding.btnFinalActivate.setOnClickListener {
            confirmAndExecuteActivation()
        }

        // Edit shortcuts for each step
        binding.btnEditStep1.setOnClickListener { updateStepView(1) }
        binding.btnEditStep2.setOnClickListener { updateStepView(2) }
        binding.btnEditStep3.setOnClickListener { updateStepView(3) }
        binding.btnEditStep4.setOnClickListener { updateStepView(4) }
        binding.btnEditStep5.setOnClickListener { updateStepView(5) }

        // Step 7 Action Buttons
        binding.btnContinueSpkEvidence.setOnClickListener {
            val woId = workOrderId
            if (woId != null && woId > 0L) {
                val intent = Intent(this, WorkOrderDetailActivity::class.java).apply {
                    putExtra(WorkOrderDetailActivity.EXTRA_WORK_ORDER_ID, woId)
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(intent)
            }
            setResult(Activity.RESULT_OK)
            finish()
        }

        binding.btnOpenDiagnostic.setOnClickListener {
            val sn = provisionedSn ?: binding.etSn.text?.toString()?.trim()?.uppercase()
            val intent = Intent(this, DiagnosticActivity::class.java).apply {
                putExtra(DiagnosticActivity.EXTRA_SERIAL_NUMBER, sn)
            }
            startActivity(intent)
            finish()
        }

        binding.btnFinishWizard.setOnClickListener {
            setResult(Activity.RESULT_OK)
            finish()
        }
    }

    private fun populateReviewSummary() {
        // Customer
        val custText = "${customerName ?: "Pelanggan Baru"}\nSPK: #${workOrderId ?: "-"} • Telp: ${customerPhone ?: "-"}\nAlamat: ${customerAddress ?: "-"}"
        binding.tvReviewCustomer.text = custText

        // Package
        val sp = selectedServiceProfile
        val priceStr = if (sp != null && sp.price > 0) {
            val nf = NumberFormat.getCurrencyInstance(Locale("id", "ID"))
            nf.format(sp.price).replace(",00", "") + "/bln"
        } else "Sesuai Kontrak"
        val isHotspot = sp?.isHotspot == true
        val credType = if (isHotspot) "Hotspot" else "PPPoE"
        val uname = binding.etPppoeUsername.text?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "(Otomatis)"
        val credSummary = if (isHotspot) "User: $uname (Username = Password)" else "User PPPoE: $uname"
        binding.tvReviewPackage.text = "${sp?.name ?: "Paket Standar"} (${sp?.speed_limit ?: "Dynamic"})\nTarif: $priceStr • Layanan: $credType • $credSummary"

        // ODP & OLT
        val odpCode = selectedOdp?.code ?: "-"
        val odpPort = binding.etStep3OdpPort.text?.toString()?.trim() ?: "1"
        val oltName = selectedOlt?.name ?: "OLT Induk"
        val ponPort = binding.etStep4PonPort.text?.toString()?.trim() ?: "1"
        binding.tvReviewOdpOlt.text = "ODP: $odpCode (Port $odpPort)\nOLT: $oltName (Port PON $ponPort)"

        // ONT & WiFi
        val sn = binding.etSn.text?.toString()?.trim()?.uppercase() ?: "-"
        val model = binding.etModel.text?.toString()?.trim() ?: "ONT"
        val ssid = binding.etSsid.text?.toString()?.trim() ?: "-"
        val rx = binding.etOpticalPower.text?.toString()?.trim() ?: "-"
        val tr069Desc = if (binding.switchTr069AutoConfig.isChecked) {
            val modeStr = if (binding.rbTr069Dhcp.isChecked) "DHCP" else "STATIC"
            val vlanStr = binding.etTr069Vlan.text?.toString()?.trim()?.ifEmpty { "901" } ?: "901"
            "Injeksi OMCI TR-069: VLAN $vlanStr ($modeStr)"
        } else {
            "Injeksi OMCI TR-069: Nonaktif"
        }
        val secModeLabel = when (selectedWifiSecurityMode) {
            "open" -> "Open (Tanpa Password)"
            "wpa_mixed" -> "WPA / WPA2 Mixed"
            else -> "WPA2-Personal"
        }
        binding.tvReviewOnt.text = "SN: $sn ($model)\nSSID: $ssid • Keamanan: $secModeLabel • Redaman Rx: $rx dBm\n$tr069Desc"

        // Materials
        val dropcore = binding.etDropcoreMeters.text?.toString()?.trim() ?: "0"
        val fastConn = binding.etFastConnectorQty.text?.toString()?.trim() ?: "0"
        binding.tvReviewMaterial.text = "Kabel Dropcore: $dropcore Meter • Fast Connector: $fastConn Pcs"
    }

    private fun confirmAndExecuteActivation() {
        if (selectedServiceProfile?.isFreePackage == true && !prefs.isAdministrator) {
            Toast.makeText(this, "Aktivasi ditolak: Hanya Administrator yang berhak memilih Paket Gratis (0 Rupiah).", Toast.LENGTH_LONG).show()
            return
        }

        val sn = binding.etSn.text?.toString()?.trim()?.uppercase().orEmpty()
        val model = binding.etModel.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val mac = binding.etMac.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val odpPort = binding.etStep3OdpPort.text?.toString()?.trim()?.toIntOrNull() ?: 1
        val ponPort = binding.etStep4PonPort.text?.toString()?.trim()?.toIntOrNull() ?: 1
        val ssid = binding.etSsid.text?.toString()?.trim()
        val wifiPass = binding.etWifiPassword.text?.toString()?.trim()
        val isHotspot = selectedServiceProfile?.isHotspot == true
        val pppoeUser = binding.etPppoeUsername.text?.toString()?.trim()
        val pppoePass = if (isHotspot) pppoeUser else binding.etPppoePassword.text?.toString()?.trim()
        val opticalPower = binding.etOpticalPower.text?.toString()?.trim()?.toDoubleOrNull()
        val dropcore = binding.etDropcoreMeters.text?.toString()?.trim()?.toIntOrNull() ?: 0
        val fastConn = binding.etFastConnectorQty.text?.toString()?.trim()?.toIntOrNull() ?: 0

        val enableTr069 = binding.switchTr069AutoConfig.isChecked
        val tr069Mode = if (binding.rbTr069Dhcp.isChecked) "dhcp" else "static"
        val tr069Vlan = binding.etTr069Vlan.text?.toString()?.trim()?.toIntOrNull() ?: 901
        val tr069StaticIp = binding.etTr069StaticIp.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val tr069Netmask = binding.etTr069Netmask.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val tr069Gateway = binding.etTr069Gateway.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
        val tr069AcsUrl = binding.etTr069AcsUrl.text?.toString()?.trim()?.takeIf { it.isNotBlank() }

        MaterialAlertDialogBuilder(this)
            .setTitle("Konfirmasi Aktivasi Instalasi")
            .setMessage("Apakah seluruh konfigurasi lapangan sudah terverifikasi?\n\n• ONT SN: $sn\n• Paket: ${selectedServiceProfile?.name ?: "Standar"}\n• ODP: ${selectedOdp?.code} (Port $odpPort)\n• OLT: ${selectedOlt?.name} (PON $ponPort)\n• Injeksi TR-069: ${if (enableTr069) "VLAN $tr069Vlan ($tr069Mode)" else "Nonaktif"}\n\nData akan segera disinkronisasi ke OLT dan GenieACS TR-069.")
            .setPositiveButton("Ya, Aktifkan Sekarang") { _, _ ->
                executeProvisioningApi(
                    sn = sn,
                    mac = mac,
                    model = model,
                    odpPort = odpPort,
                    ponPort = ponPort,
                    ssid = ssid,
                    wifiPass = wifiPass,
                    pppoeUser = pppoeUser,
                    pppoePass = pppoePass,
                    opticalPower = opticalPower,
                    dropcore = dropcore,
                    fastConn = fastConn,
                    enableTr069 = enableTr069,
                    tr069Mode = tr069Mode,
                    tr069Vlan = tr069Vlan,
                    tr069StaticIp = tr069StaticIp,
                    tr069Netmask = tr069Netmask,
                    tr069Gateway = tr069Gateway,
                    tr069AcsUrl = tr069AcsUrl
                )
            }
            .setNegativeButton("Periksa Ulang", null)
            .show()
    }

    private fun executeProvisioningApi(
        sn: String,
        mac: String?,
        model: String?,
        odpPort: Int,
        ponPort: Int,
        ssid: String?,
        wifiPass: String?,
        pppoeUser: String?,
        pppoePass: String?,
        opticalPower: Double?,
        dropcore: Int,
        fastConn: Int,
        enableTr069: Boolean,
        tr069Mode: String,
        tr069Vlan: Int,
        tr069StaticIp: String?,
        tr069Netmask: String?,
        tr069Gateway: String?,
        tr069AcsUrl: String?
    ) {
        binding.btnFinalActivate.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            val res = api.provisionOnt(
                serialNumber = sn,
                macAddress = mac,
                model = model,
                onuVendorId = selectedVendor?.id,
                workOrderId = workOrderId,
                customerId = customerId,
                customerName = customerName,
                customerPhone = customerPhone,
                customerAddress = customerAddress,
                latitude = customerLatitude,
                longitude = customerLongitude,
                serviceProfileId = selectedServiceProfile?.id,
                odpId = selectedOdp?.id,
                odpPort = odpPort,
                oltId = selectedOlt?.id,
                ponPort = ponPort,
                wifiSecurityMode = selectedWifiSecurityMode,
                wifiSsid = ssid,
                wifiPassword = if (selectedWifiSecurityMode == "open") null else wifiPass,
                pppoeUsername = pppoeUser,
                pppoePassword = pppoePass,
                opticalPower = opticalPower,
                dropcoreMeters = dropcore,
                fastConnectorQty = fastConn,
                enableTr069IpHost = enableTr069,
                tr069Mode = tr069Mode,
                tr069Vlan = tr069Vlan,
                tr069StaticIp = tr069StaticIp,
                tr069Netmask = tr069Netmask,
                tr069Gateway = tr069Gateway,
                tr069AcsUrl = tr069AcsUrl
            )

            binding.progressBar.visibility = View.GONE

            res.onSuccess { result ->
                provisionedSn = result.onu?.serial_number ?: sn
                binding.btnFinalActivate.isEnabled = true

                // Move directly to Step 7 (Hasil Akhir)
                updateStepView(7)

                // SSOT: tampilkan status nyata dari respons backend, bukan teks hardcoded.
                val hwWarning = result.hardware_warning?.takeIf { it.isNotBlank() }
                val backendMessage = result.message?.takeIf { it.isNotBlank() }

                binding.ivResultIcon.setImageResource(R.drawable.ic_check_circle)
                binding.ivResultIcon.setColorFilter(Color.parseColor("#16A36A"))
                binding.tvResultTitle.text = if (hwWarning != null) "Instalasi Tersimpan (Perlu Perhatian)" else "Instalasi PSB Berhasil!"
                binding.tvResultSubtitle.text = backendMessage ?: "Perangkat ONT & layanan telah tersinkronisasi ke OLT & GenieACS"

                if (hwWarning != null) {
                    binding.cardErrorResult.visibility = View.VISIBLE
                    binding.tvErrorMessage.text = hwWarning
                } else {
                    binding.cardErrorResult.visibility = View.GONE
                }

                binding.tvStatusOlt.text = if (hwWarning != null) "TERHUBUNG (PERINGATAN)" else "TERHUBUNG (PON $ponPort)"
                binding.tvStatusGenieAcs.text = "PROVISIONED"
                binding.tvStatusTr069.text = if (hwWarning != null) "SYNC WARNING / CEK MANUAL" else "ONLINE / INFORM READY"
                binding.tvResultSn.text = provisionedSn
                binding.tvResultCustomer.text = "${customerName ?: "Pelanggan"} • ${selectedServiceProfile?.name ?: "Standar"}"
                if (workOrderId != null && workOrderId!! > 0L) {
                    binding.tvResultWorkOrder.text = "SIAP DOKUMENTASI & TUTUP SPK #${workOrderId}"
                    binding.btnContinueSpkEvidence.visibility = View.VISIBLE
                    binding.btnFinishWizard.text = "Tutup Wizard"
                } else {
                    binding.tvResultWorkOrder.text = "AKTIVASI MANDIRI SELESAI"
                    binding.btnContinueSpkEvidence.visibility = View.GONE
                    binding.btnFinishWizard.text = "Selesai & Dashboard"
                }

                Toast.makeText(this@ProvisionOntActivity, "Aktivasi Berhasil Diselesaikan!", Toast.LENGTH_LONG).show()
            }.onFailure { err ->
                binding.btnFinalActivate.isEnabled = true

                // Move to Step 7 with Error & Retry option
                updateStepView(7)

                binding.ivResultIcon.setImageResource(R.drawable.ic_close)
                binding.ivResultIcon.setColorFilter(Color.parseColor("#DC2626"))
                binding.tvResultTitle.text = "Provisioning Memerlukan Perhatian"
                binding.tvResultSubtitle.text = "Data disimpan di database, namun sinkronisasi perangkat mengalami kendala."
                binding.cardErrorResult.visibility = View.VISIBLE
                binding.tvErrorMessage.text = err.message ?: "Gagal sinkronisasi ke OLT / GenieACS."

                binding.tvStatusOlt.text = "MENUNGGU SINKRONISASI"
                binding.tvStatusGenieAcs.text = "GAGAL / BUTUH RETRY"
                binding.tvStatusTr069.text = "TIMEOUT / WAITING INFORM"
                binding.tvResultSn.text = sn
                binding.tvResultCustomer.text = "${customerName ?: "Pelanggan"} • ${selectedServiceProfile?.name ?: "Standar"}"
                binding.tvResultWorkOrder.text = "DALAM PROSES (IN PROGRESS)"

                binding.btnRetryProvisioning.setOnClickListener {
                    confirmAndExecuteActivation()
                }
            }
        }
    }
}
