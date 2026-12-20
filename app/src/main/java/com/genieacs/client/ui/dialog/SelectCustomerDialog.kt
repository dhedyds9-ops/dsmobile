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
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingCustomerItem
import com.genieacs.client.databinding.DialogSelectCustomerBinding
import com.genieacs.client.databinding.ItemDialogSelectCustomerBinding

class SelectCustomerDialog(
    allCustomers: List<DsBillingCustomerItem>,
    private val initialSelectedId: Long? = null,
    private val onSelected: (DsBillingCustomerItem) -> Unit
) : DialogFragment() {

    private var _binding: DialogSelectCustomerBinding? = null
    private val binding get() = _binding!!

    private val allCustomers: List<DsBillingCustomerItem> = sanitizeCustomers(allCustomers)
    private var filteredList: MutableList<DsBillingCustomerItem> = this.allCustomers.toMutableList()
    private var selectedCustomer: DsBillingCustomerItem? = null
    private lateinit var adapter: CustomerAdapter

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
                filterCustomers(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun filterCustomers(query: String) {
        val q = query.trim().lowercase()
        filteredList.clear()
        if (q.isEmpty()) {
            filteredList.addAll(allCustomers)
        } else {
            filteredList.addAll(allCustomers.filter { c ->
                (c.name ?: "").lowercase().contains(q) ||
                (c.phone ?: "").contains(q) ||
                (c.code ?: "").lowercase().contains(q) ||
                (c.address ?: "").lowercase().contains(q)
            })
        }
        adapter.submitList(filteredList.toList())
        updateEmptyState()
    }

    private fun updateEmptyState() {
        if (filteredList.isEmpty()) {
            binding.layoutEmpty.visibility = View.VISIBLE
            binding.rvCustomerList.visibility = View.GONE
        } else {
            binding.layoutEmpty.visibility = View.GONE
            binding.rvCustomerList.visibility = View.VISIBLE
        }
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
            onSelected: (DsBillingCustomerItem) -> Unit
        ) {
            SelectCustomerDialog(customers, initialSelectedId, onSelected)
                .show(fragmentManager, "SelectCustomerDialog")
        }
    }
}
