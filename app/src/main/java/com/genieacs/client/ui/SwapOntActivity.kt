package com.genieacs.client.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivitySwapOntBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanIntentResult
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.launch

class SwapOntActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySwapOntBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService

    companion object {
        const val EXTRA_OLD_SN = "extra_old_sn"
        const val EXTRA_OLD_ONU_ID = "extra_old_onu_id"
        const val EXTRA_WORK_ORDER_ID = "extra_work_order_id"
        const val EXTRA_TICKET_ID = "extra_ticket_id"
        const val EXTRA_CUSTOMER_ID = "extra_customer_id"
    }

    private enum class ScanTarget {
        OLD_SN,
        NEW_SN
    }

    private var currentScanTarget: ScanTarget? = null
    private var transactionId: String = "SWAP-" + java.util.UUID.randomUUID().toString()
    private var prefilledOnuId: Long? = null
    private var linkedWorkOrderId: Long? = null
    private var linkedTicketId: Long? = null
    private var linkedCustomerId: Long? = null

    private val barcodeLauncher = registerForActivityResult(ScanContract()) { result: ScanIntentResult ->
        val scanned = result.contents?.trim()
        if (!scanned.isNullOrBlank()) {
            when (currentScanTarget) {
                ScanTarget.OLD_SN -> {
                    binding.etOldSn.setText(scanned)
                    binding.tilOldSn.error = null
                    Toast.makeText(this, "SN Lama terdeteksi: $scanned", Toast.LENGTH_SHORT).show()
                }
                ScanTarget.NEW_SN -> {
                    binding.etNewSn.setText(scanned)
                    binding.tilNewSn.error = null
                    Toast.makeText(this, "SN Baru terdeteksi: $scanned", Toast.LENGTH_SHORT).show()
                }
                null -> {}
            }
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            currentScanTarget?.let { performLaunchScanner(it) }
        } else {
            Toast.makeText(this, "Izin kamera diperlukan untuk melakukan scan barcode", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchScanner(target: ScanTarget) {
        currentScanTarget = target
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            performLaunchScanner(target)
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun performLaunchScanner(target: ScanTarget) {
        val promptText = if (target == ScanTarget.OLD_SN) {
            "Arahkan kamera ke Barcode / QR Code SN Modem Lama"
        } else {
            "Arahkan kamera ke Barcode / QR Code SN Modem Baru"
        }
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.ALL_CODE_TYPES)
            setPrompt(promptText)
            setCameraId(0)
            setBeepEnabled(true)
            setBarcodeImageEnabled(false)
            setOrientationLocked(false)
        }
        try {
            barcodeLauncher.launch(options)
        } catch (e: Exception) {
            Toast.makeText(this, "Tidak dapat membuka kamera: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySwapOntBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val statusBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            binding.root.setPadding(0, statusBars.top, 0, 0)
            val density = resources.displayMetrics.density
            val basePadding = (16 * density).toInt()
            val topPadding = (12 * density).toInt()
            binding.layoutBottomAction.setPadding(basePadding, topPadding, basePadding, basePadding + navBars.bottom)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupToolbar()
        setupInputs()
    }

    private fun setupToolbar() {
        binding.toolbar.setNavigationOnClickListener {
            finish()
        }
    }

    private fun setupInputs() {
        val prefilledSn = intent.getStringExtra(EXTRA_OLD_SN)
        if (!prefilledSn.isNullOrBlank()) {
            binding.etOldSn.setText(prefilledSn)
        }

        // ID ONU lama dari daftar perangkat (opsional) — mempercepat resolusi ONT lama di backend.
        val onuIdExtra = intent.getLongExtra(EXTRA_OLD_ONU_ID, -1L)
        prefilledOnuId = if (onuIdExtra > 0L) onuIdExtra else null
        linkedWorkOrderId = intent.getLongExtra(EXTRA_WORK_ORDER_ID, -1L).takeIf { it > 0L }
        linkedTicketId = intent.getLongExtra(EXTRA_TICKET_ID, -1L).takeIf { it > 0L }
        linkedCustomerId = intent.getLongExtra(EXTRA_CUSTOMER_ID, -1L).takeIf { it > 0L }

        binding.tilOldSn.setEndIconOnClickListener {
            launchScanner(ScanTarget.OLD_SN)
        }

        binding.tilNewSn.setEndIconOnClickListener {
            launchScanner(ScanTarget.NEW_SN)
        }

        binding.rgActionType.setOnCheckedChangeListener { _, checkedId ->
            if (checkedId == binding.rbActionMaterialOnly.id) {
                binding.cardNewDevice.visibility = View.GONE
                binding.cardAccessories.visibility = View.VISIBLE
                binding.btnSubmitSwap.text = "Simpan Penggantian Aksesoris"
            } else {
                binding.cardNewDevice.visibility = View.VISIBLE
                binding.cardAccessories.visibility = View.GONE
                binding.btnSubmitSwap.text = "Proses Swap & Migrasi Sekarang"
            }
        }

        binding.btnSubmitSwap.setOnClickListener {
            confirmAndExecuteSwap()
        }
    }

    private fun confirmAndExecuteSwap() {
        val isMaterialOnly = binding.rbActionMaterialOnly.isChecked
        val oldSn = binding.etOldSn.text?.toString()?.trim().orEmpty()
        val notes = binding.etNotes.text?.toString()?.trim().orEmpty()

        if (oldSn.isBlank()) {
            binding.tilOldSn.error = "SN Modem Pelanggan wajib diisi"
            binding.etOldSn.requestFocus()
            return
        }
        binding.tilOldSn.error = null

        if (isMaterialOnly) {
            val materialType = when (binding.rgMaterialType.checkedRadioButtonId) {
                binding.rbMatAdaptor.id -> "adaptor"
                binding.rbMatFatcore.id -> "fatcore"
                binding.rbMatPatchcord.id -> "patchcord"
                else -> "adaptor"
            }
            val materialLabel = when (materialType) {
                "adaptor" -> "Adaptor ONT 12V"
                "fatcore" -> "Fast Connector SC/UPC (Fatcore)"
                "patchcord" -> "Patchcord / Dropcore Optik"
                else -> "Aksesoris"
            }
            val qtyStr = binding.etMaterialQty.text?.toString()?.trim().orEmpty()
            val qty = qtyStr.toDoubleOrNull() ?: 1.0

            MaterialAlertDialogBuilder(this)
                .setTitle("Konfirmasi Penggantian Aksesoris")
                .setMessage("Apakah Anda yakin ingin mencatat pemakaian:\n\n• Perangkat: Modem SN $oldSn\n• Material: $materialLabel\n• Jumlah: $qty\n\nStok material akan dipotong langsung dari stok tangan Anda.")
                .setPositiveButton("Ya, Simpan") { _, _ ->
                    executeMaterialUsage(oldSn, materialType, qty, notes)
                }
                .setNegativeButton("Batal", null)
                .show()
        } else {
            val newSn = binding.etNewSn.text?.toString()?.trim().orEmpty()
            if (newSn.isBlank()) {
                binding.tilNewSn.error = "SN Modem Baru wajib diisi untuk Swap Unit"
                binding.etNewSn.requestFocus()
                return
            }
            binding.tilNewSn.error = null

            if (oldSn.equals(newSn, ignoreCase = true)) {
                binding.tilNewSn.error = "SN Baru tidak boleh sama dengan SN Lama"
                return
            }

            MaterialAlertDialogBuilder(this)
                .setTitle("Konfirmasi Swap ONT")
                .setMessage("Apakah Anda yakin ingin mengganti modem:\n\n• SN Lama: $oldSn\n• SN Baru: $newSn\n\nSeluruh konfigurasi PPPoE, WiFi, dan binding ODP akan dipindahkan secara otomatis.")
                .setPositiveButton("Ya, Proses Swap") { _, _ ->
                    executeSwap(oldSn, newSn, notes)
                }
                .setNegativeButton("Batal", null)
                .show()
        }
    }

    private fun executeMaterialUsage(oldSn: String, materialType: String, qty: Double, notes: String) {
        binding.btnSubmitSwap.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            val result = api.recordCustomerMaterialUsage(
                customerId = linkedCustomerId,
                serialNumber = oldSn,
                materialType = materialType,
                quantity = qty,
                notes = notes.ifBlank { null },
                ticketId = linkedTicketId
            )
            binding.progressBar.visibility = View.GONE
            binding.btnSubmitSwap.isEnabled = true

            result.onSuccess { msg ->
                MaterialAlertDialogBuilder(this@SwapOntActivity)
                    .setTitle("Perbaikan Berhasil")
                    .setMessage(msg)
                    .setPositiveButton("Selesai") { _, _ ->
                        finish()
                    }
                    .setCancelable(false)
                    .show()
            }.onFailure { err ->
                MaterialAlertDialogBuilder(this@SwapOntActivity)
                    .setTitle("Gagal Menyimpan")
                    .setMessage(err.message ?: "Terjadi kesalahan saat memproses pemakaian material.")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
        }
    }

    private fun executeSwap(oldSn: String, newSn: String, notes: String) {
        binding.btnSubmitSwap.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            val result = api.swapOnt(
                oldSn = oldSn,
                newSn = newSn,
                notes = notes.ifBlank { null },
                workOrderId = linkedWorkOrderId,
                ticketId = linkedTicketId,
                customerId = linkedCustomerId,
                transactionId = transactionId,
                oldOnuId = prefilledOnuId
            )
            binding.progressBar.visibility = View.GONE
            binding.btnSubmitSwap.isEnabled = true

            result.onSuccess { msg ->
                transactionId = "SWAP-" + java.util.UUID.randomUUID().toString()
                MaterialAlertDialogBuilder(this@SwapOntActivity)
                    .setTitle("Swap ONT Berhasil")
                    .setMessage(msg)
                    .setPositiveButton("Selesai") { _, _ ->
                        finish()
                    }
                    .setCancelable(false)
                    .show()
            }.onFailure { err ->
                MaterialAlertDialogBuilder(this@SwapOntActivity)
                    .setTitle("Gagal Melakukan Swap")
                    .setMessage(err.message ?: "Terjadi kesalahan saat memproses penggantian ONT.")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
        }
    }
}
