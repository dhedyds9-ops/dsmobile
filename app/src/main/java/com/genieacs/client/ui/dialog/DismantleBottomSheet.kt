package com.genieacs.client.ui.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetDismantleBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

class DismantleBottomSheet(
    private val prefilledSn: String? = null,
    private val onDismantleSuccess: (() -> Unit)? = null
) : BottomSheetDialogFragment() {

    private var _binding: BottomSheetDismantleBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService

    private val scanBarcodeLauncher = registerForActivityResult(ScanContract()) { result ->
        if (result.contents != null) {
            val clean = result.contents.trim().uppercase()
            binding.etSn.setText(clean)
            binding.tilSn.error = null
            Toast.makeText(requireContext(), "Barcode SN terbaca: $clean", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchScanner() {
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.ALL_CODE_TYPES)
            setPrompt("Arahkan kamera ke Barcode SN Modem yang akan dicabut")
            setCameraId(0)
            setBeepEnabled(true)
            setBarcodeImageEnabled(false)
            setOrientationLocked(false)
        }
        try {
            scanBarcodeLauncher.launch(options)
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Gagal membuka kamera scanner: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
    private var transactionId: String = "DISM-" + java.util.UUID.randomUUID().toString()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetDismantleBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        if (!prefilledSn.isNullOrBlank()) {
            binding.etSn.setText(prefilledSn)
        }

        binding.btnClose.setOnClickListener {
            dismiss()
        }

        binding.tilSn.setEndIconOnClickListener {
            launchScanner()
        }

        binding.btnSubmitDismantle.setOnClickListener {
            executeDismantle()
        }
    }

    private fun executeDismantle() {
        val sn = binding.etSn.text?.toString()?.trim().orEmpty()
        val reason = binding.etReason.text?.toString()?.trim().orEmpty()
        val condition = if (binding.rbGood.isChecked) "good" else "damaged"

        if (sn.isBlank()) {
            binding.tilSn.error = "Serial Number ONT wajib diisi"
            return
        }
        binding.tilSn.error = null

        binding.btnSubmitDismantle.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            val res = api.dismantle(
                sn = sn,
                condition = condition,
                reason = if (reason.isBlank()) "Penarikan ONT via dsBilling Mobile" else reason,
                transactionId = transactionId
            )
            binding.progressBar.visibility = View.GONE
            binding.btnSubmitDismantle.isEnabled = true

            res.onSuccess { msg ->
                transactionId = "DISM-" + java.util.UUID.randomUUID().toString()
                Toast.makeText(requireContext(), "✅ $msg", Toast.LENGTH_LONG).show()
                onDismantleSuccess?.invoke()
                dismiss()
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Dismantle Gagal: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "DismantleBottomSheet"
    }
}
