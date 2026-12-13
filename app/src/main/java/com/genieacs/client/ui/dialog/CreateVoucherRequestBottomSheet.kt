package com.genieacs.client.ui.dialog

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.data.model.DsBillingVoucherPackageItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetCreateVoucherRequestBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

class CreateVoucherRequestBottomSheet(
    private val packages: List<DsBillingVoucherPackageItem>,
    private val onRequestSubmitted: (() -> Unit)? = null
) : BottomSheetDialogFragment() {

    private var _binding: BottomSheetCreateVoucherRequestBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService
    private val currencyFormat = NumberFormat.getIntegerInstance(Locale("id", "ID"))

    private var selectedPackage: DsBillingVoucherPackageItem? = null
    private var selectedDeliveryType: String = "physical_print"
    private var selectedPaymentMethod: String = "deposit"

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetCreateVoucherRequestBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupUI()
        setupListeners()

        // Select first package by default if available
        if (packages.isNotEmpty()) {
            selectPackage(packages[0])
        }
    }

    private fun setupUI() {
        // 1. Setup Packages Dropdown
        val packageLabels = packages.map { pkg ->
            "${pkg.name} (Jual: Rp ${currencyFormat.format(pkg.unit_price.toLong())} | Modal: Rp ${currencyFormat.format(pkg.cost_price.toLong())})"
        }
        val packageAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, packageLabels)
        binding.actvPackage.setAdapter(packageAdapter)
        binding.actvPackage.setOnItemClickListener { _, _, position, _ ->
            if (position in packages.indices) {
                selectPackage(packages[position])
            }
        }

        // 2. Setup Delivery Type Dropdown
        val deliveryOptions = listOf("Cetak Fisik (Kertas/Karton)", "Digital (Kode Serial SAJA)")
        val deliveryValues = listOf("physical_print", "digital")
        val deliveryAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, deliveryOptions)
        binding.actvDeliveryType.setAdapter(deliveryAdapter)
        binding.actvDeliveryType.setText(deliveryOptions[0], false)
        binding.actvDeliveryType.setOnItemClickListener { _, _, position, _ ->
            selectedDeliveryType = deliveryValues.getOrElse(position) { "physical_print" }
        }

        // 3. Setup Payment Method Dropdown (nilai valid backend: deposit|cash|tempo)
        val paymentOptions = listOf("Potong Saldo Deposit", "Bayar Tunai ke Kasir / Admin", "Tempo (Bayar Nanti)")
        val paymentValues = listOf("deposit", "cash", "tempo")
        val paymentAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, paymentOptions)
        binding.actvPaymentMethod.setAdapter(paymentAdapter)
        binding.actvPaymentMethod.setText(paymentOptions[0], false)
        binding.actvPaymentMethod.setOnItemClickListener { _, _, position, _ ->
            selectedPaymentMethod = paymentValues.getOrElse(position) { "deposit" }
        }

        // 4. Setup Template
        val templateOptions = listOf("Voucher MSRadius Dynamic Color (Default)")
        val templateAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, templateOptions)
        binding.actvTemplate.setAdapter(templateAdapter)
        binding.actvTemplate.setText(templateOptions[0], false)
    }

    private fun setupListeners() {
        binding.btnCloseSheet.setOnClickListener { dismiss() }
        binding.btnCancel.setOnClickListener { dismiss() }

        // Chip group presets
        binding.chipQty50.setOnClickListener { binding.etQuantity.setText("50") }
        binding.chipQty100.setOnClickListener { binding.etQuantity.setText("100") }
        binding.chipQty200.setOnClickListener { binding.etQuantity.setText("200") }
        binding.chipQty500.setOnClickListener { binding.etQuantity.setText("500") }

        // Quantity text watcher
        binding.etQuantity.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val qty = s?.toString()?.toIntOrNull() ?: 0
                syncChips(qty)
                recalculatePricing()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnSubmit.setOnClickListener {
            submitRequest()
        }
    }

    private fun syncChips(qty: Int) {
        when (qty) {
            50 -> binding.chipQty50.isChecked = true
            100 -> binding.chipQty100.isChecked = true
            200 -> binding.chipQty200.isChecked = true
            500 -> binding.chipQty500.isChecked = true
            else -> binding.chipGroupQty.clearCheck()
        }
    }

    private fun selectPackage(pkg: DsBillingVoucherPackageItem) {
        selectedPackage = pkg
        val label = "${pkg.name} (Jual: Rp ${currencyFormat.format(pkg.unit_price.toLong())} | Modal: Rp ${currencyFormat.format(pkg.cost_price.toLong())})"
        binding.actvPackage.setText(label, false)
        binding.tilPackage.error = null
        recalculatePricing()
    }

    private fun recalculatePricing() {
        val pkg = selectedPackage
        val qty = binding.etQuantity.text?.toString()?.toIntOrNull() ?: 0

        if (pkg == null) {
            binding.tvRetailPrice.text = "Rp 0"
            binding.tvCostPrice.text = "Rp 0"
            binding.tvTotalAmount.text = "Rp 0"
            binding.tvEstimatedProfit.text = "+ Rp 0"
            return
        }

        val unitRetail = pkg.unit_price
        val unitCost = pkg.cost_price
        val totalCost = unitCost * qty
        val totalProfit = (unitRetail - unitCost) * qty

        binding.tvRetailPrice.text = "Rp " + currencyFormat.format(unitRetail.toLong())
        binding.tvCostPrice.text = "Rp " + currencyFormat.format(unitCost.toLong())
        binding.tvTotalAmount.text = "Rp " + currencyFormat.format(totalCost.toLong())
        binding.tvEstimatedProfit.text = "+ Rp " + currencyFormat.format(totalProfit.toLong())
    }

    private fun submitRequest() {
        val pkg = selectedPackage
        if (pkg == null) {
            binding.tilPackage.error = "Silakan pilih paket voucher terlebih dahulu"
            return
        }
        binding.tilPackage.error = null

        val qty = binding.etQuantity.text?.toString()?.toIntOrNull() ?: 0
        if (qty <= 0) {
            binding.tilQuantity.error = "Minimal 1"
            return
        }
        binding.tilQuantity.error = null

        val notes = binding.etNotes.text?.toString()?.trim()

        binding.btnSubmit.isEnabled = false
        binding.btnCancel.isEnabled = false
        binding.pbSubmitting.visibility = View.VISIBLE

        lifecycleScope.launch {
            val res = api.submitVoucherRequest(
                serviceProfileId = pkg.id,
                quantity = qty,
                deliveryType = selectedDeliveryType,
                paymentMethod = selectedPaymentMethod,
                notes = if (notes.isNullOrBlank()) "Diajukan via dsBilling Mobile App" else notes
            )

            binding.pbSubmitting.visibility = View.GONE
            binding.btnSubmit.isEnabled = true
            binding.btnCancel.isEnabled = true

            res.onSuccess { resp ->
                val req = resp.data
                dismiss()
                onRequestSubmitted?.invoke()

                MaterialAlertDialogBuilder(requireActivity())
                    .setTitle("Permintaan Terkirim! 🎉")
                    .setMessage(
                        "No. Permintaan: ${req?.request_no ?: "-"}\n" +
                        "Paket: ${req?.service_profile_name ?: pkg.name}\n" +
                        "Jumlah: ${req?.quantity ?: qty} Pcs\n" +
                        "Total Modal: Rp ${currencyFormat.format((req?.total_amount ?: (pkg.cost_price * qty)).toLong())}\n" +
                        "Status: ${req?.status_label ?: "Menunggu Review"}\n\n" +
                        "Permintaan Anda telah masuk ke sistem dan akan segera diproses oleh Admin."
                    )
                    .setPositiveButton("OK", null)
                    .show()
            }.onFailure { err ->
                MaterialAlertDialogBuilder(requireActivity())
                    .setTitle("Gagal Mengajukan Permintaan")
                    .setMessage(err.message ?: "Terjadi kesalahan saat menghubungi server.")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "CreateVoucherRequestBottomSheet"
    }
}
