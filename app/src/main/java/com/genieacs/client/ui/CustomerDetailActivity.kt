package com.genieacs.client.ui

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingCustomerItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityCustomerDetailBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.Gson
import kotlinx.coroutines.launch

class CustomerDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCustomerDetailBinding
    private lateinit var prefs: AppPreferences
    private val gson = Gson()
    private var customerItem: DsBillingCustomerItem? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCustomerDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)

        val userRole = prefs.userRole.uppercase()
        if (userRole == "TECHNICIAN" || userRole == "TEKNISI") {
            android.widget.Toast.makeText(this, "Akses Dibatasi: Hanya untuk Reseller & Administrator.", android.widget.Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val json = intent.getStringExtra(EXTRA_CUSTOMER_JSON)
        if (!json.isNullOrBlank()) {
            customerItem = try {
                gson.fromJson(json, DsBillingCustomerItem::class.java)
            } catch (_: Exception) {
                null
            }
        }

        setupToolbar()
        setupTabs()
        bindCustomerData()
        setupActionButtons()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnTopMore.setOnClickListener {
            showMoreOptionsDialog()
        }
    }

    private fun setupTabs() {
        binding.tabInfo.setOnClickListener { selectTab(0) }
        binding.tabService.setOnClickListener { selectTab(1) }
        binding.tabInvoices.setOnClickListener {
            val c = customerItem
            val intent = Intent(this, InvoicesActivity::class.java)
            if (c != null) {
                intent.putExtra("customer_id", c.id)
                intent.putExtra("customer_name", c.name)
            }
            startActivity(intent)
        }
        binding.tabActivity.setOnClickListener { selectTab(3) }
    }

    private fun selectTab(index: Int) {
        val activeColor = ContextCompat.getColor(this, R.color.brand_primary)
        val mutedColor = ContextCompat.getColor(this, R.color.genie_text_secondary)

        binding.tvTabInfo.setTextColor(if (index == 0) activeColor else mutedColor)
        binding.indicatorTabInfo.visibility = if (index == 0) View.VISIBLE else View.INVISIBLE

        binding.tvTabService.setTextColor(if (index == 1) activeColor else mutedColor)
        binding.indicatorTabService.visibility = if (index == 1) View.VISIBLE else View.INVISIBLE

        binding.tvTabInvoices.setTextColor(if (index == 2) activeColor else mutedColor)
        binding.indicatorTabInvoices.visibility = if (index == 2) View.VISIBLE else View.INVISIBLE

        binding.tvTabActivity.setTextColor(if (index == 3) activeColor else mutedColor)
        binding.indicatorTabActivity.visibility = if (index == 3) View.VISIBLE else View.INVISIBLE

        if (index == 1) {
            Toast.makeText(this, "Menampilkan rincian layanan & konfigurasi ONU", Toast.LENGTH_SHORT).show()
        } else if (index == 3) {
            Toast.makeText(this, "Menampilkan riwayat koneksi & sesi pelanggan", Toast.LENGTH_SHORT).show()
        }
    }

    private fun bindCustomerData() {
        val item = customerItem ?: return

        // 1. Header Profile
        binding.tvDetailCustomerName.text = item.name ?: "Pelanggan #${item.id}"
        val identity = listOfNotNull(
            item.code?.ifBlank { null },
            item.service?.username?.ifBlank { null }
        ).joinToString(" • ")
        binding.tvDetailCustomerCode.text = identity.ifBlank { "Belum ada kode layanan" }

        // Status badge (billing): Aktif / Isolir / Nonaktif
        val status = item.status.lowercase()
        when {
            status.contains("active") || status.contains("aktif") || status.contains("online") -> {
                binding.tvDetailCustomerStatus.text = "● Aktif"
                binding.tvDetailCustomerStatus.setTextColor(Color.parseColor("#10B981"))
                binding.tvDetailCustomerStatus.setBackgroundResource(R.drawable.bg_badge_online)
            }
            status.contains("isol") || status.contains("suspend") -> {
                binding.tvDetailCustomerStatus.text = "● Isolir"
                binding.tvDetailCustomerStatus.setTextColor(Color.parseColor("#F59E0B"))
                binding.tvDetailCustomerStatus.setBackgroundResource(R.drawable.bg_badge_warning)
            }
            else -> {
                binding.tvDetailCustomerStatus.text = "● Nonaktif"
                binding.tvDetailCustomerStatus.setTextColor(Color.parseColor("#EF4444"))
                binding.tvDetailCustomerStatus.setBackgroundResource(R.drawable.bg_badge_offline)
            }
        }

        // Status koneksi nyata (sesi RADIUS), terpisah dari status billing.
        if (item.service?.is_online == true) {
            binding.tvStatusConnection.text = "● Online"
            binding.tvStatusConnection.setTextColor(Color.parseColor("#10B981"))
        } else {
            binding.tvStatusConnection.text = "● Offline"
            binding.tvStatusConnection.setTextColor(Color.parseColor("#EF4444"))
        }

        // 2. Section 1: Informasi Pelanggan
        binding.tvInfoName.text = item.name ?: "-"
        binding.tvInfoPhone.text = item.phone?.ifBlank { null } ?: "-"
        binding.tvInfoAddress.text = item.address?.ifBlank { null } ?: "Alamat belum dilengkapi"

        // 3. Section 2: Informasi Layanan (nilai "-" bila data belum tersedia di server)
        val srv = item.service
        binding.tvServicePackage.text = srv?.profile_name?.ifBlank { null } ?: "-"
        binding.tvServiceUsername.text = srv?.username?.ifBlank { null } ?: "-"
        binding.tvServiceIp.text = srv?.ip_address?.ifBlank { null } ?: "-"
        binding.tvServiceOltOnu.text = srv?.onu_serial?.ifBlank { null } ?: "-"

        // 4. Section 3: Status & Info
        binding.tvStatusRegisteredDate.text = formatRegistrationDate(item.created_at)

        // Toggle text for Isolir button
        if (status.contains("isol") || status.contains("suspend")) {
            binding.tvIsolateLabel.text = "Buka Isolir"
            binding.ivIsolateIcon.setImageResource(R.drawable.ic_check_circle)
            binding.ivIsolateIcon.setColorFilter(Color.parseColor("#10B981"))
        } else {
            binding.tvIsolateLabel.text = "Isolir"
            binding.ivIsolateIcon.setImageResource(R.drawable.ic_action_isolate)
            binding.ivIsolateIcon.setColorFilter(Color.parseColor("#F59E0B"))
        }
    }

    private fun setupActionButtons() {
        val item = customerItem

        // Direct phone dialer
        binding.layoutInfoPhone.setOnClickListener {
            val phone = item?.phone
            if (!phone.isNullOrBlank()) {
                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))
                startActivity(intent)
            } else {
                Toast.makeText(this, "Nomor telepon belum diisi.", Toast.LENGTH_SHORT).show()
            }
        }

        // 1. Edit
        binding.btnActionEdit.setOnClickListener {
            if (item != null) showEditDialog(item)
        }

        // 2. Ubah Paket
        binding.btnActionChangePackage.setOnClickListener {
            if (item != null) showChangePackageDialog(item)
        }

        // 3. Isolir
        binding.btnActionIsolate.setOnClickListener {
            if (item != null) toggleIsolateCustomer(item)
        }

        // 4. Lihat Tagihan
        binding.btnActionViewInvoices.setOnClickListener {
            val intent = Intent(this, InvoicesActivity::class.java).apply {
                if (item != null) {
                    putExtra("customer_id", item.id)
                    putExtra("customer_name", item.name)
                }
            }
            startActivity(intent)
        }

        // 5. Pembayaran
        binding.btnActionPayment.setOnClickListener {
            if (item != null) showPaymentDialog(item)
        }

        // 6. Lainnya
        binding.btnActionMore.setOnClickListener {
            showMoreOptionsDialog()
        }
    }

    private fun showEditDialog(c: DsBillingCustomerItem) {
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(40, 20, 40, 10)
        }

        val etName = com.google.android.material.textfield.TextInputEditText(this).apply {
            hint = "Nama Pelanggan"
            setText(c.name)
        }
        val etPhone = com.google.android.material.textfield.TextInputEditText(this).apply {
            hint = "No HP / WA"
            setText(c.phone)
        }
        val etAddress = com.google.android.material.textfield.TextInputEditText(this).apply {
            hint = "Alamat"
            setText(c.address)
        }

        layout.addView(etName)
        layout.addView(etPhone)
        layout.addView(etAddress)

        MaterialAlertDialogBuilder(this)
            .setTitle("✏️ Edit Data Pelanggan")
            .setView(layout)
            .setPositiveButton("Simpan Perubahan") { _, _ ->
                val newName = etName.text?.toString()?.trim().orEmpty()
                val newPhone = etPhone.text?.toString()?.trim().orEmpty()
                val newAddr = etAddress.text?.toString()?.trim().orEmpty()

                if (newName.isBlank()) {
                    Toast.makeText(this, "Nama tidak boleh kosong.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

                executeEditCustomer(c.id, newName, newPhone, newAddr)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun executeEditCustomer(id: Long, name: String, phone: String, address: String) {
        lifecycleScope.launch {
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val currentStatus = customerItem?.status ?: "active"
            val res = api.updateCustomer(id, name, phone, address, status = currentStatus)
            res.onSuccess { msg ->
                Toast.makeText(this@CustomerDetailActivity, msg, Toast.LENGTH_SHORT).show()
                binding.tvDetailCustomerName.text = name
                binding.tvInfoName.text = name
                binding.tvInfoPhone.text = phone
                binding.tvInfoAddress.text = address
            }.onFailure { err ->
                Toast.makeText(this@CustomerDetailActivity, "Gagal memperbarui: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showChangePackageDialog(c: DsBillingCustomerItem) {
        lifecycleScope.launch {
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val res = api.getServiceProfiles()
            res.onSuccess { profiles ->
                if (profiles.isEmpty()) {
                    Toast.makeText(this@CustomerDetailActivity, "Belum ada paket layanan tersedia.", Toast.LENGTH_SHORT).show()
                    return@onSuccess
                }
                val labels = profiles.map { p ->
                    val priceFormatted = if (p.isFreePackage) {
                        "Gratis"
                    } else "Rp ${String.format(java.util.Locale.US, "%,.0f", p.price).replace(',', '.')}"
                    "${p.name} - $priceFormatted"
                }.toTypedArray()

                MaterialAlertDialogBuilder(this@CustomerDetailActivity)
                    .setTitle("📦 Pilih Paket Baru")
                    .setItems(labels) { _, which ->
                        val selected = profiles[which]
                        applyServiceProfileChange(c, selected.id, selected.name)
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }.onFailure { err ->
                Toast.makeText(this@CustomerDetailActivity, "Gagal memuat paket: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun applyServiceProfileChange(c: DsBillingCustomerItem, profileId: Long, profileName: String) {
        lifecycleScope.launch {
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val res = api.updateCustomer(
                id = c.id,
                name = c.name ?: "Pelanggan",
                phone = c.phone ?: "",
                address = c.address,
                status = c.status,
                serviceProfileId = profileId
            )
            res.onSuccess { msg ->
                Toast.makeText(this@CustomerDetailActivity, msg, Toast.LENGTH_SHORT).show()
                binding.tvServicePackage.text = profileName
                customerItem = customerItem?.let { it.copy(service = it.service?.copy(profile_id = profileId, profile_name = profileName)) }
            }.onFailure { err ->
                Toast.makeText(this@CustomerDetailActivity, "Gagal mengganti paket: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun toggleIsolateCustomer(c: DsBillingCustomerItem) {
        val isCurrentlyIsolated = c.status.lowercase().contains("isol") || c.status.lowercase().contains("suspend")
        val actionText = if (isCurrentlyIsolated) "Buka Isolir (Aktifkan)" else "Isolir Pelanggan"
        val newStatus = if (isCurrentlyIsolated) "active" else "isolated"

        MaterialAlertDialogBuilder(this)
            .setTitle(actionText)
            .setMessage("Apakah Anda yakin ingin memproses status pelanggan ${c.name}?")
            .setPositiveButton("Ya, Proses") { _, _ ->
                lifecycleScope.launch {
                    val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                    val res = api.updateCustomer(
                        id = c.id,
                        name = c.name ?: "Pelanggan",
                        phone = c.phone ?: "",
                        address = c.address,
                        status = newStatus
                    )
                    res.onSuccess { msg ->
                        Toast.makeText(this@CustomerDetailActivity, msg, Toast.LENGTH_LONG).show()
                        if (isCurrentlyIsolated) {
                            binding.tvDetailCustomerStatus.text = "● Aktif"
                            binding.tvDetailCustomerStatus.setTextColor(Color.parseColor("#10B981"))
                            binding.tvDetailCustomerStatus.setBackgroundResource(R.drawable.bg_badge_online)
                            binding.tvIsolateLabel.text = "Isolir"
                            binding.ivIsolateIcon.setImageResource(R.drawable.ic_action_isolate)
                            binding.ivIsolateIcon.setColorFilter(Color.parseColor("#F59E0B"))
                        } else {
                            binding.tvDetailCustomerStatus.text = "● Isolir"
                            binding.tvDetailCustomerStatus.setTextColor(Color.parseColor("#F59E0B"))
                            binding.tvDetailCustomerStatus.setBackgroundResource(R.drawable.bg_badge_warning)
                            binding.tvIsolateLabel.text = "Buka Isolir"
                            binding.ivIsolateIcon.setImageResource(R.drawable.ic_check_circle)
                            binding.ivIsolateIcon.setColorFilter(Color.parseColor("#10B981"))
                        }
                    }.onFailure { err ->
                        Toast.makeText(this@CustomerDetailActivity, "Gagal memproses isolir: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showPaymentDialog(c: DsBillingCustomerItem) {
        val intent = Intent(this, InvoicesActivity::class.java).apply {
            putExtra("customer_id", c.id)
            putExtra("customer_name", c.name)
            putExtra("action_pay_cash", true)
        }
        startActivity(intent)
    }

    private fun showMoreOptionsDialog() {
        val c = customerItem ?: return
        val options = arrayOf("💬 Hubungi via WhatsApp", "🔍 Diagnosa Modem ONT")

        MaterialAlertDialogBuilder(this)
            .setTitle(c.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openWhatsApp(c.phone)
                    1 -> startActivity(Intent(this, DiagnosticActivity::class.java))
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun openWhatsApp(phone: String?) {
        if (phone.isNullOrBlank()) {
            Toast.makeText(this, "Nomor HP / WA belum terdaftar.", Toast.LENGTH_SHORT).show()
            return
        }
        var cleanPhone = phone.trim().replace("[^0-9]".toRegex(), "")
        if (cleanPhone.startsWith("0")) {
            cleanPhone = "62" + cleanPhone.substring(1)
        }
        val waUrl = "https://api.whatsapp.com/send?phone=$cleanPhone"
        try {
            val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse(waUrl))
            startActivity(waIntent)
        } catch (_: Exception) {
            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(waUrl))
            startActivity(browserIntent)
        }
    }

    private fun formatRegistrationDate(dateStr: String?): String {
        if (dateStr.isNullOrBlank()) return "-"
        return try {
            val sdfIn = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            val d = sdfIn.parse(dateStr.substringBefore("T"))
            val sdfOut = java.text.SimpleDateFormat("dd MMM yyyy", java.util.Locale("id", "ID"))
            if (d != null) sdfOut.format(d) else "-"
        } catch (_: Exception) {
            dateStr.take(10)
        }
    }

    companion object {
        const val EXTRA_CUSTOMER_JSON = "extra_customer_json"
    }
}
