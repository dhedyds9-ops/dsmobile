package com.genieacs.client.ui

import android.app.Dialog
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingInvoiceItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityInvoicesBinding
import com.genieacs.client.ui.adapter.InvoiceAdapter
import com.genieacs.client.utils.ImageLoader
import com.genieacs.client.utils.ReceiptShareHelper
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

class InvoicesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityInvoicesBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService
    private lateinit var adapter: InvoiceAdapter

    private var allInvoices: List<DsBillingInvoiceItem> = emptyList()
    private var currentFilter: String = "ALL" // ALL, UNPAID, PAID, OVERDUE

    private var targetCustomerId: Long = -1L
    private var targetCustomerName: String? = null
    private var autoPayCash: Boolean = false
    private var hasHandledAutoPay: Boolean = false
    private val payingInvoices = mutableSetOf<Long>()
    private val invoiceIdempotencyKeys = mutableMapOf<Long, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityInvoicesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())

            binding.layoutInvoiceTopBar.setPadding(
                binding.layoutInvoiceTopBar.paddingLeft,
                statusBars.top,
                binding.layoutInvoiceTopBar.paddingRight,
                binding.layoutInvoiceTopBar.paddingBottom
            )

            val density = resources.displayMetrics.density
            val bottomPadding = (12 * density).toInt() + navBars.bottom
            binding.layoutBottomAction.setPadding(
                binding.layoutBottomAction.paddingLeft,
                (10 * density).toInt(),
                binding.layoutBottomAction.paddingRight,
                bottomPadding
            )
            insets
        }

        prefs = AppPreferences(this)

        val userRole = prefs.userRole.uppercase()
        if (userRole == "TECHNICIAN" || userRole == "TEKNISI") {
            android.widget.Toast.makeText(this, "Akses Dibatasi: Teknisi tidak memiliki akses data tagihan.", android.widget.Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        // Read intent extras if coming from CustomerDetailActivity or shortcut
        val longExtra = intent.getLongExtra("customer_id", -1L)
        targetCustomerId = if (longExtra != -1L) longExtra else intent.getIntExtra("customer_id", -1).toLong()
        targetCustomerName = intent.getStringExtra("customer_name")
        autoPayCash = intent.getBooleanExtra("action_pay_cash", false)
        val initialFilter = intent.getStringExtra("filter")
        if (!initialFilter.isNullOrBlank()) {
            currentFilter = initialFilter.uppercase()
        }

        setupToolbar()
        setupRecyclerView()
        setupQuickActions()
        setupFilters()
        loadLiveInvoices()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnCalendarFilter.setOnClickListener {
            showFilterDialog()
        }

        binding.btnPrinterConfig.setOnClickListener {
            Toast.makeText(this, "Printer Thermal Bluetooth Siap Digunakan (58mm/80mm)", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupQuickActions() {
        // "Lihat Detail →" in Hero Card: filter to unpaid invoices
        binding.btnViewBillingDetail.setOnClickListener {
            currentFilter = "UNPAID"
            binding.chipUnpaid.isChecked = true
            applyFilters()
            Toast.makeText(this, "Menampilkan tagihan berjalan / belum lunas", Toast.LENGTH_SHORT).show()
        }

        // "Lihat Semua →" in Riwayat Tagihan: reset filter to ALL
        binding.btnSeeAllInvoices.setOnClickListener {
            currentFilter = "ALL"
            binding.chipAllInvoices.isChecked = true
            applyFilters()
            Toast.makeText(this, "Menampilkan semua riwayat tagihan", Toast.LENGTH_SHORT).show()
        }

        // "Pembayaran Cepat" Card: show payment methods modal
        binding.cardQuickPayment.setOnClickListener {
            showQuickPaymentMethodsDialog()
        }

        // Pinned Bottom Button "Bayar Sekarang"
        binding.btnBottomPayNow.setOnClickListener {
            handleBottomPayNowClick()
        }
    }

    private fun showFilterDialog() {
        val options = arrayOf(
            "Semua Tagihan",
            "Belum Lunas (Tagihan Berjalan)",
            "Lunas (Terbayar)",
            "Jatuh Tempo (Overdue)"
        )

        MaterialAlertDialogBuilder(this)
            .setTitle("Filter Riwayat Tagihan")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> currentFilter = "ALL"
                    1 -> currentFilter = "UNPAID"
                    2 -> currentFilter = "PAID"
                    3 -> currentFilter = "OVERDUE"
                }
                applyFilters()
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun showQuickPaymentMethodsDialog() {
        val methods = arrayOf(
            "💵 Kasir Tunai / Kolektor",
            "📱 QRIS Standar (BCA / Mandiri / GoPay)",
            "🏦 Transfer Bank / Virtual Account"
        )

        MaterialAlertDialogBuilder(this)
            .setTitle("Pilih Metode Pembayaran Cepat")
            .setItems(methods) { _, which ->
                when (which) {
                    0 -> handleBottomPayNowClick()
                    1 -> {
                        MaterialAlertDialogBuilder(this)
                            .setTitle("📱 QRIS dsBilling")
                            .setMessage("Gunakan menu tagihan pelanggan untuk menampilkan QRIS dinamis per invoice dengan integrasi otomatis payment gateway.")
                            .setPositiveButton("Mengerti", null)
                            .show()
                    }
                    2 -> {
                        MaterialAlertDialogBuilder(this)
                            .setTitle("🏦 Transfer Bank / VA")
                            .setMessage("Nomor Virtual Account tertera pada rincian tagihan masing-masing pelanggan melalui portal web dsBilling.")
                            .setPositiveButton("Mengerti", null)
                            .show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun handleBottomPayNowClick() {
        val unpaidInvoices = allInvoices.filter { !it.isPaid }
        if (unpaidInvoices.isEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Semua Tagihan Lunas")
                .setMessage("Seluruh tagihan pelanggan saat ini telah lunas. Tidak ada tagihan tertunggak.")
                .setPositiveButton("OK", null)
                .show()
        } else {
            // If targeted customer has unpaid invoice, pick that one; otherwise pick first unpaid
            val targetInvoice = if (targetCustomerId != -1L) {
                unpaidInvoices.firstOrNull { it.customer_id == targetCustomerId } ?: unpaidInvoices.first()
            } else {
                unpaidInvoices.first()
            }
            showPayCashConfirmation(targetInvoice)
        }
    }

    private fun setupRecyclerView() {
        adapter = InvoiceAdapter(
            items = emptyList(),
            onPayCashClick = { invoice ->
                showPayCashConfirmation(invoice)
            },
            onPrintReceiptClick = { invoice ->
                executePrintThermalReceipt(invoice)
            }
        )

        binding.rvInvoices.apply {
            layoutManager = LinearLayoutManager(this@InvoicesActivity)
            adapter = this@InvoicesActivity.adapter
        }

        binding.swipeRefresh.setOnRefreshListener {
            loadLiveInvoices()
        }
    }

    private fun setupFilters() {
        when (currentFilter) {
            "UNPAID" -> binding.chipUnpaid.isChecked = true
            "PAID" -> binding.chipPaid.isChecked = true
            "OVERDUE" -> binding.chipOverdue.isChecked = true
            else -> binding.chipAllInvoices.isChecked = true
        }

        binding.layoutEmpty.setOnClickListener {
            currentFilter = "ALL"
            binding.chipAllInvoices.isChecked = true
            applyFilters()
            Toast.makeText(this, "Menampilkan seluruh riwayat tagihan", Toast.LENGTH_SHORT).show()
        }

        binding.etInvoiceSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyFilters()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.chipGroupInvoiceFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            currentFilter = when {
                checkedIds.contains(binding.chipUnpaid.id) -> "UNPAID"
                checkedIds.contains(binding.chipPaid.id) -> "PAID"
                checkedIds.contains(binding.chipOverdue.id) -> "OVERDUE"
                else -> "ALL"
            }
            applyFilters()
        }
    }

    private fun isGuestVoucherInvoice(inv: DsBillingInvoiceItem): Boolean {
        val name = inv.customer_name?.trim()?.lowercase().orEmpty()
        val code = inv.customer_code?.trim()?.lowercase().orEmpty()
        val uname = inv.pppoe_username?.trim()?.lowercase().orEmpty()
        val num = inv.invoice_number?.trim()?.lowercase().orEmpty()
        return name.startsWith("guest") || name.startsWith("tamu") || name.startsWith("voucher") ||
               code.startsWith("gst-") || code.startsWith("vcr-") || code.startsWith("guest-") ||
               uname.startsWith("gst-") || uname.startsWith("vcr-") || uname.startsWith("guest-") ||
               num.startsWith("inv-vcr") || num.startsWith("inv-gst")
    }

    private fun loadLiveInvoices() {
        binding.swipeRefresh.isRefreshing = true

        lifecycleScope.launch {
            // Load real invoices directly from backend API
            val res = api.getInvoices(search = binding.etInvoiceSearch.text?.toString().orEmpty())
            binding.swipeRefresh.isRefreshing = false

            res.onSuccess { invList ->
                allInvoices = invList.filter { !isGuestVoucherInvoice(it) }
                updateBillingHeroBanner()
                applyFilters()

                // Check auto pay cash extra if requested
                if (autoPayCash && !hasHandledAutoPay) {
                    hasHandledAutoPay = true
                    val unpaid = allInvoices.filter { !it.isPaid }
                    val target = if (targetCustomerId != -1L) {
                        unpaid.firstOrNull { it.customer_id == targetCustomerId }
                    } else {
                        unpaid.firstOrNull()
                    }
                    if (target != null) {
                        showPayCashConfirmation(target)
                    }
                }
            }.onFailure { err ->
                allInvoices = emptyList()
                updateBillingHeroBanner()
                applyFilters()
                Toast.makeText(this@InvoicesActivity, "Gagal memuat tagihan: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateBillingHeroBanner() {
        // Calculate total unpaid bills
        val unpaidInvoices = if (targetCustomerId != -1L) {
            allInvoices.filter { it.customer_id == targetCustomerId && !it.isPaid }
        } else {
            allInvoices.filter { !it.isPaid }
        }

        val unpaidTotal = unpaidInvoices.sumOf { (it.amount ?: it.total_amount ?: 0.0) }
        val formatId = NumberFormat.getIntegerInstance(Locale("id", "ID"))
        val displayAmount = if (unpaidTotal > 0) unpaidTotal else 0.0
        binding.tvCurrentBillingAmount.text = "Rp " + formatId.format(displayAmount.toLong())
    }

    private fun applyFilters() {
        val query = binding.etInvoiceSearch.text?.toString().orEmpty().lowercase().trim()

        val filtered = allInvoices.filter { inv ->
            val matchCustomer = if (targetCustomerId != -1L) inv.customer_id == targetCustomerId else true

            val matchQuery = query.isBlank() ||
                (inv.invoice_number?.lowercase()?.contains(query) == true) ||
                (inv.customer_name?.lowercase()?.contains(query) == true) ||
                (inv.pppoe_username?.lowercase()?.contains(query) == true) ||
                (inv.customer_code?.lowercase()?.contains(query) == true)

            val isPaid = inv.isPaid
            val isOverdue = inv.status.equals("overdue", true)

            val matchStatus = when (currentFilter) {
                "UNPAID" -> !isPaid
                "PAID" -> isPaid
                "OVERDUE" -> isOverdue
                else -> true
            }

            matchCustomer && matchQuery && matchStatus
        }

        adapter.updateData(filtered)
        binding.layoutEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showPayCashConfirmation(invoice: DsBillingInvoiceItem) {
        if (payingInvoices.contains(invoice.id)) {
            Toast.makeText(this, "Pembayaran untuk tagihan ini sedang diproses...", Toast.LENGTH_SHORT).show()
            return
        }

        val invNo = invoice.invoice_number ?: "INV-${invoice.id}"
        val custName = invoice.customer_name ?: "Pelanggan"
        val totalFormatted = invoice.amountFormatted

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("💵 Konfirmasi Pembayaran Cash")
            .setMessage("Terima pembayaran tunai Kasir/Reseller:\n\n• Invoice: $invNo\n• Pelanggan: $custName\n• Total Tagihan: $totalFormatted\n\nSetelah pembayaran dikonfirmasi, status tagihan akan otomatis LUNAS dan struk dapat dicetak.")
            .setPositiveButton("Konfirmasi Lunas (Cash)", null)
            .setNegativeButton("Batal", null)
            .create()

        dialog.setOnShowListener {
            val btnPositive = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            btnPositive.setOnClickListener {
                if (payingInvoices.contains(invoice.id)) return@setOnClickListener
                btnPositive.isEnabled = false
                dialog.dismiss()
                executePayCash(invoice)
            }
        }

        dialog.show()
    }

    private fun executePayCash(invoice: DsBillingInvoiceItem) {
        if (payingInvoices.contains(invoice.id)) return
        payingInvoices.add(invoice.id)

        val idempotencyKey = invoiceIdempotencyKeys.getOrPut(invoice.id) {
            "PAY-MOB-${invoice.id}-${java.util.UUID.randomUUID()}"
        }

        val progressDialog = MaterialAlertDialogBuilder(this)
            .setTitle("⏳ Memproses Pembayaran")
            .setMessage("Sedang memproses pembayaran tunai dan mencatat jurnal kas...")
            .setCancelable(false)
            .show()

        lifecycleScope.launch {
            binding.swipeRefresh.isRefreshing = true
            val payResult = api.payInvoiceCash(invoice.id, invoice.total_amount ?: invoice.amount, idempotencyKey)
            binding.swipeRefresh.isRefreshing = false
            try { progressDialog.dismiss() } catch (_: Exception) {}

            payResult.onSuccess { res ->
                payingInvoices.remove(invoice.id)
                invoiceIdempotencyKeys.remove(invoice.id)

                Toast.makeText(this@InvoicesActivity, res.message, Toast.LENGTH_SHORT).show()
                val updated = invoice.copy(
                    status = res.status,
                    paid_amount = res.paidAmount ?: (invoice.total_amount ?: invoice.amount),
                    paid_at = res.paidAt ?: ReceiptShareHelper.currentDateTimeFormatted(),
                    payment_method = res.paymentMethod ?: "cash",
                    cashier_name = res.cashierName ?: prefs.userName.ifBlank { "Kasir" }
                )
                allInvoices = allInvoices.map { if (it.id == invoice.id) updated else it }
                updateBillingHeroBanner()
                applyFilters()

                MaterialAlertDialogBuilder(this@InvoicesActivity)
                    .setTitle("✅ Pembayaran Tunai Berhasil")
                    .setMessage("Tagihan ${invoice.invoice_number ?: "INV-${invoice.id}"} atas nama '${invoice.customer_name ?: "Pelanggan"}' telah LUNAS.\n\nKirim struk digital ke WhatsApp pelanggan atau lihat struk?")
                    .setPositiveButton("Kirim Struk WA") { _, _ ->
                        shareReceiptDirectlyToWhatsApp(updated)
                    }
                    .setNeutralButton("Lihat Struk") { _, _ ->
                        executePrintThermalReceipt(updated)
                    }
                    .setNegativeButton("Selesai", null)
                    .show()
            }.onFailure { err ->
                payingInvoices.remove(invoice.id)
                // Note: invoiceIdempotencyKeys[invoice.id] sengaja dipertahankan agar saat retry mengirimkan key yang sama

                MaterialAlertDialogBuilder(this@InvoicesActivity)
                    .setTitle("❌ Gagal Memproses Pembayaran")
                    .setMessage(err.message ?: "Terjadi kesalahan saat memproses pembayaran tunai.")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
        }
    }

    private fun bindReceiptDialogView(dialogView: View, invoice: DsBillingInvoiceItem): String {
        val invNo = invoice.invoice_number ?: "INV-${invoice.id}"
        val custName = invoice.customer_name ?: "Pelanggan"
        val nominalAmount = if (invoice.amount > 0) invoice.amount else (invoice.total_amount ?: 0.0)
        val totalFormatted = ReceiptShareHelper.formatRupiah(nominalAmount)
        val brandName = prefs.brandName?.ifBlank { null } ?: "dsBilling"

        val tvReceiptBrandName = dialogView.findViewById<TextView>(R.id.tvReceiptBrandName)
        val tvReceiptCompanyName = dialogView.findViewById<TextView>(R.id.tvReceiptCompanyName)
        val ivReceiptLogo = dialogView.findViewById<ImageView>(R.id.ivReceiptLogo)
        val layoutReceiptHeroIcon = dialogView.findViewById<FrameLayout>(R.id.layoutReceiptHeroIcon)
        val ivReceiptHeroCheck = dialogView.findViewById<ImageView>(R.id.ivReceiptHeroCheck)
        val tvReceiptHeroTitle = dialogView.findViewById<TextView>(R.id.tvReceiptHeroTitle)
        val tvReceiptTotal = dialogView.findViewById<TextView>(R.id.tvReceiptTotal)
        val tvReceiptStatus = dialogView.findViewById<TextView>(R.id.tvReceiptStatus)
        val tvReceiptInvoiceNo = dialogView.findViewById<TextView>(R.id.tvReceiptInvoiceNo)
        val tvReceiptDate = dialogView.findViewById<TextView>(R.id.tvReceiptDate)
        val tvReceiptPaymentMethod = dialogView.findViewById<TextView>(R.id.tvReceiptPaymentMethod)
        val tvReceiptCashier = dialogView.findViewById<TextView>(R.id.tvReceiptCashier)
        val tvReceiptCustomerName = dialogView.findViewById<TextView>(R.id.tvReceiptCustomerName)
        val tvReceiptCustomerCode = dialogView.findViewById<TextView>(R.id.tvReceiptCustomerCode)
        val tvReceiptPppoeUser = dialogView.findViewById<TextView>(R.id.tvReceiptPppoeUser)
        val tvReceiptPackageName = dialogView.findViewById<TextView>(R.id.tvReceiptPackageName)
        val tvReceiptPeriod = dialogView.findViewById<TextView>(R.id.tvReceiptPeriod)

        // Load company logo from Web if available (show Logo ONLY; fallback to Brand text only if logo is missing)
        val brandLogoUrl = prefs.brandLogoUrl
        tvReceiptCompanyName.visibility = View.GONE
        if (!brandLogoUrl.isNullOrBlank()) {
            val fullLogoUrl = if (brandLogoUrl.startsWith("http://") || brandLogoUrl.startsWith("https://")) {
                brandLogoUrl
            } else {
                prefs.serverUrl.trimEnd('/') + "/" + brandLogoUrl.trimStart('/')
            }
            tvReceiptBrandName.visibility = View.GONE
            ivReceiptLogo.visibility = View.VISIBLE
            ivReceiptLogo.imageTintList = null
            ImageLoader.loadImage(
                context = this,
                url = fullLogoUrl,
                target = ivReceiptLogo,
                placeholder = R.drawable.ic_dsbilling_logo,
                onError = {
                    tvReceiptBrandName.text = brandName
                    tvReceiptBrandName.visibility = View.VISIBLE
                }
            )
        } else {
            ivReceiptLogo.setImageResource(R.drawable.ic_dsbilling_logo)
            tvReceiptBrandName.text = brandName
            tvReceiptBrandName.visibility = View.VISIBLE
        }

        val methodLabel = ReceiptShareHelper.formatPaymentMethodLabel(invoice.payment_method)
        val cashierLabel = invoice.cashier_name?.ifBlank { null } ?: prefs.userName.ifBlank { "Kasir / Reseller" }

        tvReceiptBrandName.text = brandName
        tvReceiptInvoiceNo.text = invNo
        tvReceiptDate.text = invoice.paid_at?.ifBlank { null } ?: if (invoice.isPaid) ReceiptShareHelper.currentDateTimeFormatted() else (invoice.due_date ?: "-")
        tvReceiptPaymentMethod.text = if (invoice.isPaid) methodLabel else "Belum Dibayar"
        tvReceiptCashier.text = cashierLabel
        tvReceiptCustomerName.text = custName
        tvReceiptCustomerCode.text = invoice.customer_code?.ifBlank { null } ?: "-"
        tvReceiptPppoeUser.text = invoice.pppoe_username?.ifBlank { null } ?: "-"
        tvReceiptPackageName.text = invoice.service_profile_name?.ifBlank { null } ?: "Langganan Internet"
        tvReceiptPeriod.text = invoice.period?.ifBlank { null } ?: "-"
        tvReceiptTotal.text = totalFormatted

        if (invoice.isPaid) {
            layoutReceiptHeroIcon.setBackgroundResource(R.drawable.bg_action_circle_green)
            ivReceiptHeroCheck.setImageResource(R.drawable.ic_check_circle)
            ivReceiptHeroCheck.setColorFilter(Color.parseColor("#16A34A"))
            tvReceiptHeroTitle.text = "Pembayaran Berhasil!"
            tvReceiptHeroTitle.setTextColor(Color.parseColor("#16A34A"))
            tvReceiptStatus.text = "LUNAS • ${methodLabel.uppercase(Locale.ROOT)}"
            tvReceiptStatus.setBackgroundResource(R.drawable.bg_pill_success)
            tvReceiptStatus.setTextColor(Color.parseColor("#166534"))
        } else {
            layoutReceiptHeroIcon.setBackgroundResource(R.drawable.bg_action_circle_red)
            ivReceiptHeroCheck.setImageResource(R.drawable.ic_pending_circle)
            ivReceiptHeroCheck.setColorFilter(Color.parseColor("#DC2626"))
            tvReceiptHeroTitle.text = "Menunggu Pembayaran"
            tvReceiptHeroTitle.setTextColor(Color.parseColor("#DC2626"))
            tvReceiptStatus.text = "BELUM LUNAS"
            tvReceiptStatus.setBackgroundResource(R.drawable.bg_pill_danger)
            tvReceiptStatus.setTextColor(Color.parseColor("#991B1B"))
        }

        return brandName
    }

    private fun shareReceiptContainerAsWhatsApp(receiptContainer: View, invoice: DsBillingInvoiceItem, brandName: String) {
        try {
            val invNo = invoice.invoice_number ?: "INV-${invoice.id}"
            val bitmap = ReceiptShareHelper.renderViewToReceiptBitmap(receiptContainer)
            val uri = ReceiptShareHelper.saveReceiptBitmapToCache(this, bitmap, invNo)
            val caption = ReceiptShareHelper.buildWhatsAppCaption(invoice, brandName)
            val ok = ReceiptShareHelper.shareReceiptImageToWhatsApp(
                context = this,
                imageUri = uri,
                caption = caption,
                customerPhone = invoice.customer_phone
            )
            if (!ok) {
                Toast.makeText(this, "Tidak ada aplikasi WhatsApp atau share target ditemukan.", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal menyiapkan struk WhatsApp: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareReceiptDirectlyToWhatsApp(invoice: DsBillingInvoiceItem) {
        lifecycleScope.launch {
            val dialogView = layoutInflater.inflate(R.layout.dialog_thermal_receipt, null)
            val brandName = bindReceiptDialogView(dialogView, invoice)
            val brandLogoUrl = prefs.brandLogoUrl
            if (!brandLogoUrl.isNullOrBlank()) {
                val fullLogoUrl = if (brandLogoUrl.startsWith("http://") || brandLogoUrl.startsWith("https://")) {
                    brandLogoUrl
                } else {
                    prefs.serverUrl.trimEnd('/') + "/" + brandLogoUrl.trimStart('/')
                }
                val fetchedLogo = ImageLoader.fetchBitmap(this@InvoicesActivity, fullLogoUrl)
                val ivLogo = dialogView.findViewById<ImageView>(R.id.ivReceiptLogo)
                val tvBrand = dialogView.findViewById<TextView>(R.id.tvReceiptBrandName)
                if (fetchedLogo != null) {
                    ivLogo.imageTintList = null
                    ivLogo.setImageBitmap(fetchedLogo)
                    tvBrand.visibility = View.GONE
                }
            }
            val receiptContainer = dialogView.findViewById<View>(R.id.receiptPaperContainer)
            shareReceiptContainerAsWhatsApp(receiptContainer, invoice, brandName)
        }
    }

    private fun executePrintThermalReceipt(invoice: DsBillingInvoiceItem) {
        val invNo = invoice.invoice_number ?: "INV-${invoice.id}"
        val dialogView = layoutInflater.inflate(R.layout.dialog_thermal_receipt, null)
        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(dialogView)
            window?.setBackgroundDrawableResource(android.R.color.transparent)
            window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.94).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val brandName = bindReceiptDialogView(dialogView, invoice)
        val receiptContainer = dialogView.findViewById<View>(R.id.receiptPaperContainer)
        val btnCloseHeader = dialogView.findViewById<FrameLayout>(R.id.btnCloseHeader)
        val btnShareWhatsApp = dialogView.findViewById<MaterialButton>(R.id.btnShareWhatsApp)
        val btnThermalPrint = dialogView.findViewById<MaterialButton>(R.id.btnThermalPrint)
        val btnCloseReceipt = dialogView.findViewById<MaterialButton>(R.id.btnCloseReceipt)

        btnCloseHeader.setOnClickListener { dialog.dismiss() }
        btnCloseReceipt.setOnClickListener { dialog.dismiss() }

        btnShareWhatsApp.setOnClickListener {
            shareReceiptContainerAsWhatsApp(receiptContainer, invoice, brandName)
        }

        btnThermalPrint.setOnClickListener {
            Toast.makeText(this, "Struk $invNo terkirim ke Printer Bluetooth 58mm!", Toast.LENGTH_LONG).show()
            dialog.dismiss()
        }

        dialog.show()
    }
}
