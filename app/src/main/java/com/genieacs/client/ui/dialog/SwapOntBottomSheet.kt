package com.genieacs.client.ui.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetSwapOntBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

class SwapOntBottomSheet(
    private val prefilledOldSn: String? = null,
    private val onSwapSuccess: (() -> Unit)? = null
) : BottomSheetDialogFragment() {

    private var _binding: BottomSheetSwapOntBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService
    private var transactionId: String = "SWAP-" + java.util.UUID.randomUUID().toString()
    private var activeScanTarget: String = "NEW"

    private val scanBarcodeLauncher = registerForActivityResult(ScanContract()) { result ->
        if (result.contents != null) {
            val clean = result.contents.trim().uppercase()
            if (activeScanTarget == "OLD") {
                binding.etOldSn.setText(clean)
                binding.tilOldSn.error = null
            } else {
                binding.etNewSn.setText(clean)
                binding.tilNewSn.error = null
            }
            Toast.makeText(requireContext(), "Barcode SN terbaca: $clean", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchScanner(target: String) {
        activeScanTarget = target
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.ALL_CODE_TYPES)
            setPrompt(if (target == "OLD") "Arahkan kamera ke Barcode SN Modem Lama" else "Arahkan kamera ke Barcode SN Modem Baru")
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

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetSwapOntBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        if (!prefilledOldSn.isNullOrBlank()) {
            binding.etOldSn.setText(prefilledOldSn)
        }

        binding.btnClose.setOnClickListener {
            dismiss()
        }

        binding.tilOldSn.setEndIconOnClickListener {
            launchScanner("OLD")
        }

        binding.tilNewSn.setEndIconOnClickListener {
            launchScanner("NEW")
        }

        binding.btnSubmitSwap.setOnClickListener {
            executeSwap()
        }
    }

    private fun executeSwap() {
        val oldSn = binding.etOldSn.text?.toString()?.trim().orEmpty()
        val newSn = binding.etNewSn.text?.toString()?.trim().orEmpty()
        val notes = binding.etNotes.text?.toString()?.trim().orEmpty()

        if (oldSn.isBlank()) {
            binding.tilOldSn.error = "SN Modem Lama wajib diisi"
            return
        }
        binding.tilOldSn.error = null

        if (newSn.isBlank()) {
            binding.tilNewSn.error = "SN Modem Baru wajib diisi"
            return
        }
        binding.tilNewSn.error = null

        binding.btnSubmitSwap.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            val res = api.swapOnt(
                oldSn = oldSn,
                newSn = newSn,
                notes = if (notes.isBlank()) "Swap ONT via dsBilling Mobile" else notes,
                transactionId = transactionId
            )
            binding.progressBar.visibility = View.GONE
            binding.btnSubmitSwap.isEnabled = true

            res.onSuccess { msg ->
                transactionId = "SWAP-" + java.util.UUID.randomUUID().toString()
                Toast.makeText(requireContext(), "✅ $msg", Toast.LENGTH_LONG).show()
                onSwapSuccess?.invoke()
                dismiss()
            }.onFailure { err ->
                Toast.makeText(requireContext(), "Swap Gagal: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "SwapOntBottomSheet"
    }
}
