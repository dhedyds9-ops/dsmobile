package com.genieacs.client.ui.dialog

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingCustomerItem
import com.genieacs.client.databinding.DialogSelectCustomerBinding
import com.genieacs.client.databinding.ItemDialogSelectCustomerBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SelectCustomerDialog(
    initialCustomers: List<DsBillingCustomerItem>,
    private val initialSelectedId: Long? = null,
    private val searchProvider: (suspend (String) -> List<DsBillingCustomerItem>)? = null,
    private val onSelected: (DsBillingCustomerItem) -> Unit
) : DialogFragment() {

    private var _binding: DialogSelectCustomerBinding? = null
    private val binding get() = _binding!!

    // Dataset awal (dipertahankan agar bisa dikembalikan saat query dikosongkan)
    private val baseCustomers: List<DsBillingCustomerItem> = sanitizeCustomers(initialCustomers)

    // Dataset yang sedang aktif (bisa diperbarui oleh hasil pencarian server-side)
    private var allCustomers: List<DsBillingCustomerItem> = baseCustomers
    private var filteredList: MutableList<DsBillingCustomerItem> = this.allCustomers.toMutableList()
    private var selectedCustomer: DsBillingCustomerItem? = null
    private lateinit var adapter: CustomerAdapter
    private var searchJob: Job? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = super.onCreateDialog(savedInstanceState)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCanceledOnTouchOutside(true)
        return dialog
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogSelectCustomerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.setWindowAnimations(R.style.DialogAnimationScaleFade)

            // Keep the dialog visible (resized) when the soft keyboard opens for the search field
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

            val dm = resources.displayMetrics
            val maxTargetWidthPx = (480 * dm.density).toInt()
            val calculatedWidth = (dm.widthPixels * 0.92f).toInt()
            val finalWidth = minOf(calculatedWidth, maxTargetWidthPx)

            window.setLayout(finalWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(Gravity.CENTER)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        if (initialSelectedId != null) {
            selectedCustomer = allCustomers.firstOrNull { it.id == initialSelectedId }
        }

        binding.btnCloseDialog.setOnClickListener { dismiss() }
        binding.btnCancel.setOnClickListener { dismiss() }

        updateConfirmButtonState()

        binding.btnConfirm.setOnClickListener {
            selectedCustomer?.let {
                onSelected(it)
                dismiss()
            }
        }

        adapter = CustomerAdapter()
        adapter.submitList(filteredList.toList())
        binding.rvCustomerList.layoutManager = LinearLayoutManager(requireContext())
        binding.rvCustomerList.adapter = adapter

        updateEmptyState()

        binding.etSearchQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                onQueryChanged(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    /**
     * Dipanggil setiap kali isi kolom pencarian berubah.
     * - Tanpa [searchProvider]: filter lokal atas dataset yang sudah dimuat.
     * - Dengan [searchProvider]: filter lokal instan sebagai umpan balik, lalu
     *   query ke server (debounce) agar SELURUH pelanggan terjangkau — bukan hanya
     *   100 data pertama dari limit backend.
     */
    private fun onQueryChanged(raw: String) {
        val query = raw.trim()
        searchJob?.cancel()

        if (searchProvider == null) {
            submitFiltered(filterLocal(query))
            return
        }

        if (query.isEmpty()) {
            allCustomers = baseCustomers
            setLoading(false)
            submitFiltered(allCustomers)
            return
        }

        // Umpan balik instan dari data yang sudah dimuat.
        submitFiltered(filterLocal(query))

        searchJob = lifecycleScope.launch {
            delay(300)
            setLoading(true)
            val result = runCatching { searchProvider.invoke(query) }.getOrNull()
            if (_binding == null || result == null) {
                setLoading(false)
                return@launch
            }
            allCustomers = sanitizeCustomers(result)
            submitFiltered(allCustomers)
            setLoading(false)
        }
    }

    private fun filterLocal(query: String): List<DsBillingCustomerItem> {
        if (query.isEmpty()) return allCustomers
        val q = query.lowercase()
        return allCustomers.filter { c ->
            (c.name ?: "").lowercase().contains(q) ||
            (c.phone ?: "").contains(q) ||
            (c.code ?: "").lowercase().contains(q) ||
            (c.address ?: "").lowercase().contains(q)
        }
    }

    private fun submitFiltered(items: List<DsBillingCustomerItem>) {
        filteredList = items.toMutableList()
        if (::adapter.isInitialized) {
            adapter.submitList(filteredList.toList())
        }
        updateEmptyState()
    }

    private fun setLoading(loading: Boolean) {
        _binding?.progressLoading?.visibility = if (loading) View.VISIBLE else View.GONE
    }

    private fun updateEmptyState() {
        val empty = filteredList.isEmpty()
        binding.layoutEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        binding.rvCustomerList.visibility = if (empty) View.GONE else View.VISIBLE
    }

    private fun updateConfirmButtonState() {
        val hasSelection = selectedCustomer != null
        binding.btnConfirm.isEnabled = hasSelection
        binding.btnConfirm.alpha = if (hasSelection) 1.0f else 0.5f
    }

    inner class CustomerAdapter :
        ListAdapter<DsBillingCustomerItem, CustomerAdapter.CustomerViewHolder>(DiffCallback) {

        inner class CustomerViewHolder(val itemBinding: ItemDialogSelectCustomerBinding) :
            RecyclerView.ViewHolder(itemBinding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CustomerViewHolder {
            val itemBinding = ItemDialogSelectCustomerBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return CustomerViewHolder(itemBinding)
        }

        override fun onBindViewHolder(holder: CustomerViewHolder, position: Int) {
            val item = getItem(position)
            val isSelected = selectedCustomer?.id == item.id

            holder.itemBinding.tvCustomerName.text = item.name ?: "Pelanggan #${item.id}"
            val codePhone = listOfNotNull(item.code, item.phone).joinToString(" • ")
            holder.itemBinding.tvCustomerCodePhone.text = codePhone.ifEmpty { "Kode/Telp belum ada" }
            holder.itemBinding.tvCustomerAddress.text = item.address ?: "Alamat belum tercatat"
            holder.itemBinding.rbCustomerSelect.isChecked = isSelected

            val cardCtx = holder.itemBinding.root.context
            if (isSelected) {
                holder.itemBinding.cardCustomerSelect.strokeColor = androidx.core.content.ContextCompat.getColor(cardCtx, R.color.genie_blue)
                holder.itemBinding.cardCustomerSelect.strokeWidth = (2 * resources.displayMetrics.density).toInt()
                holder.itemBinding.cardCustomerSelect.setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(cardCtx, R.color.spk_selected_bg))
            } else {
                holder.itemBinding.cardCustomerSelect.strokeColor = androidx.core.content.ContextCompat.getColor(cardCtx, R.color.genie_border)
                holder.itemBinding.cardCustomerSelect.strokeWidth = (1 * resources.displayMetrics.density).toInt()
                holder.itemBinding.cardCustomerSelect.setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(cardCtx, R.color.genie_card_bg))
            }

            holder.itemBinding.cardCustomerSelect.setOnClickListener {
                selectedCustomer = item
                notifyItemRangeChanged(0, itemCount)
                updateConfirmButtonState()
            }
        }
    }

    override fun onDestroyView() {
        searchJob?.cancel()
        searchJob = null
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<DsBillingCustomerItem>() {
            override fun areItemsTheSame(
                oldItem: DsBillingCustomerItem,
                newItem: DsBillingCustomerItem
            ): Boolean = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: DsBillingCustomerItem,
                newItem: DsBillingCustomerItem
            ): Boolean = oldItem == newItem
        }

        fun sanitizeCustomers(list: List<DsBillingCustomerItem>): List<DsBillingCustomerItem> {
            return list.filter { cust ->
                val name = cust.name?.trim()?.lowercase().orEmpty()
                val code = cust.code?.trim()?.lowercase().orEmpty()
                !name.startsWith("guest") && !name.startsWith("tamu") && !name.startsWith("voucher") &&
                !code.startsWith("gst-") && !code.startsWith("vcr-")
            }
        }

        fun show(
            fragmentManager: FragmentManager,
            customers: List<DsBillingCustomerItem>,
            initialSelectedId: Long? = null,
            searchProvider: (suspend (String) -> List<DsBillingCustomerItem>)? = null,
            onSelected: (DsBillingCustomerItem) -> Unit
        ) {
            SelectCustomerDialog(customers, initialSelectedId, searchProvider, onSelected)
                .show(fragmentManager, "SelectCustomerDialog")
        }
    }
}
