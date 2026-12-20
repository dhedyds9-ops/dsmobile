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
import com.genieacs.client.databinding.ActivityDismantleBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanIntentResult
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.launch

class DismantleActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDismantleBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService

    companion object {
        const val EXTRA_SN = "extra_sn"
        const val EXTRA_WORK_ORDER_ID = "extra_work_order_id"
        const val EXTRA_TICKET_ID = "extra_ticket_id"
    }

    private var transactionId: String = "DISM-" + java.util.UUID.randomUUID().toString()
    private var linkedWorkOrderId: Long? = null
    private var linkedTicketId: Long? = null

    private val barcodeLauncher = registerForActivityResult(ScanContract()) { result: ScanIntentResult ->
        val scanned = result.contents?.trim()
        if (!scanned.isNullOrBlank()) {
            binding.etSn.setText(scanned)
            binding.tilSn.error = null
            Toast.makeText(this, "SN ONT terdeteksi: $scanned", Toast.LENGTH_SHORT).show()
            lookupOnu(scanned)
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            performLaunchScanner()
        } else {
            Toast.makeText(this, "Izin kamera diperlukan untuk melakukan scan barcode", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchScanner() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            performLaunchScanner()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun performLaunchScanner() {
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.ALL_CODE_TYPES)
            setPrompt("Arahkan kamera ke Barcode / QR Code SN Modem yang dicabut")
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

    private fun lookupOnu(sn: String) {
        lifecycleScope.launch {
            val result = api.getDeviceBySn(sn)
            result.onSuccess { dev ->
                val name = dev.name ?: dev.model ?: "ONT Terdeteksi"
                val odp = dev.odp_name ?: dev.odp_code
                val info = buildString {
                    append(name)
                    if (!odp.isNullOrBlank()) append(" • ODP: $odp")
                }
                binding.tilSn.helperText = "Terverifikasi: $info"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDismantleBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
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
        val prefilledSn = intent.getStringExtra(EXTRA_SN)
        if (!prefilledSn.isNullOrBlank()) {
            binding.etSn.setText(prefilledSn)
            lookupOnu(prefilledSn)
        }
        linkedWorkOrderId = intent.getLongExtra(EXTRA_WORK_ORDER_ID, -1L).takeIf { it > 0L }
        linkedTicketId = intent.getLongExtra(EXTRA_TICKET_ID, -1L).takeIf { it > 0L }

        binding.tilSn.setEndIconOnClickListener {
            launchScanner()
        }

        binding.btnSubmitDismantle.setOnClickListener {
            confirmAndExecuteDismantle()
        }
    }

    private fun confirmAndExecuteDismantle() {
        val sn = binding.etSn.text?.toString()?.trim().orEmpty()
        val reason = binding.etReason.text?.toString()?.trim().orEmpty()
        val condition = if (binding.rbGood.isChecked) "good" else "damaged"
        val conditionLabel = if (binding.rbGood.isChecked) "Masih Baik" else "Rusak"

        if (sn.isBlank()) {
            binding.tilSn.error = "Serial Number ONT wajib diisi"
            binding.etSn.requestFocus()
            return
        }
        binding.tilSn.error = null

        MaterialAlertDialogBuilder(this)
            .setTitle("Konfirmasi Penarikan Modem")
            .setMessage("Apakah Anda yakin ingin menarik modem:\n\n• SN: $sn\n• Kondisi Fisik: $conditionLabel\n• Alasan: ${reason.ifBlank { "Berhenti Berlangganan" }}\n\nPerangkat akan dicabut dari ODP & GenieACS dan masuk ke stok barang tarikan Anda.")
            .setPositiveButton("Ya, Tarik Modem") { _, _ ->
                executeDismantle(sn, reason, condition)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun executeDismantle(sn: String, reason: String, condition: String) {
        binding.btnSubmitDismantle.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            val result = api.dismantle(
                sn = sn,
                reason = reason.ifBlank { null },
                condition = condition,
                workOrderId = linkedWorkOrderId,
                ticketId = linkedTicketId,
                transactionId = transactionId
            )
            binding.progressBar.visibility = View.GONE
            binding.btnSubmitDismantle.isEnabled = true

            result.onSuccess { msg ->
                transactionId = "DISM-" + java.util.UUID.randomUUID().toString()
                MaterialAlertDialogBuilder(this@DismantleActivity)
                    .setTitle("Pencabutan Selesai")
                    .setMessage(msg)
                    .setPositiveButton("Selesai") { _, _ ->
                        finish()
                    }
                    .setCancelable(false)
                    .show()
            }.onFailure { err ->
                MaterialAlertDialogBuilder(this@DismantleActivity)
                    .setTitle("Gagal Menarik Modem")
                    .setMessage(err.message ?: "Terjadi kesalahan saat mencabut perangkat ONT.")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
        }
    }
}
