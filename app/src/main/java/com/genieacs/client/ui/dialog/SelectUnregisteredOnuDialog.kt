package com.genieacs.client.ui.dialog

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.UnregisteredOnuItem
import com.genieacs.client.databinding.DialogSelectUnregisteredOnuBinding
import com.genieacs.client.databinding.ItemDialogSelectUnregisteredOnuBinding

class SelectUnregisteredOnuDialog(
    private val oltName: String,
    private val ponPort: Int? = null,
    private var onusList: List<UnregisteredOnuItem>,
    private val onRefreshRequested: () -> Unit,
    private val onSelected: (UnregisteredOnuItem) -> Unit
) : DialogFragment() {

    private var _binding: DialogSelectUnregisteredOnuBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: UnregisteredOnuAdapter

    init {
        onusList = sanitizeOnus(onusList)
    }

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
        _binding = DialogSelectUnregisteredOnuBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.setWindowAnimations(R.style.DialogAnimationScaleFade)

            val dm = resources.displayMetrics
            val maxTargetWidthPx = (480 * dm.density).toInt()
            val calculatedWidth = (dm.widthPixels * 0.92f).toInt()
            val finalWidth = if (calculatedWidth > maxTargetWidthPx) maxTargetWidthPx else calculatedWidth

            window.setLayout(finalWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(Gravity.CENTER)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val portText = if (ponPort != null && ponPort > 0) "Port PON $ponPort" else "Semua Port PON"
        binding.tvOltPortInfo.text = "OLT: $oltName • $portText"

        adapter = UnregisteredOnuAdapter { chosen ->
            onSelected(chosen)
            dismiss()
        }
        adapter.submitList(onusList)

        binding.rvUnregisteredOnus.layoutManager = LinearLayoutManager(requireContext())
        binding.rvUnregisteredOnus.adapter = adapter

        updateEmptyState()

        binding.btnCloseDialog.setOnClickListener { dismiss() }
        binding.btnCancel.setOnClickListener { dismiss() }

        binding.btnRefresh.setOnClickListener {
            binding.pbLoading.visibility = View.VISIBLE
            onRefreshRequested()
        }
    }

    fun updateList(newList: List<UnregisteredOnuItem>) {
        onusList = sanitizeOnus(newList)
        if (_binding != null) {
            binding.pbLoading.visibility = View.GONE
            adapter.submitList(onusList)
            updateEmptyState()
        }
    }

    private fun updateEmptyState() {
        if (onusList.isEmpty()) {
            binding.layoutEmptyState.visibility = View.VISIBLE
            binding.rvUnregisteredOnus.visibility = View.GONE
        } else {
            binding.layoutEmptyState.visibility = View.GONE
            binding.rvUnregisteredOnus.visibility = View.VISIBLE
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    inner class UnregisteredOnuAdapter(
        private val onItemClick: (UnregisteredOnuItem) -> Unit
    ) : ListAdapter<UnregisteredOnuItem, UnregisteredOnuAdapter.ViewHolder>(DiffCallback) {

        inner class ViewHolder(val b: ItemDialogSelectUnregisteredOnuBinding) :
            RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val b = ItemDialogSelectUnregisteredOnuBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return ViewHolder(b)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = getItem(position)
            val b = holder.b

            b.tvSerialNumber.text = item.serialNumber
            val vendor = item.vendorOui ?: if (item.serialNumber.length >= 4) item.serialNumber.substring(0, 4) else "ONT"
            b.tvVendorBadge.text = vendor

            val portDesc = if (item.ponPort != null && item.ponPort > 0) "Port PON ${item.ponPort}" else (if (ponPort != null && ponPort > 0) "Port PON $ponPort" else "Port PON 1")
            val srcDesc = if (item.source == "inventory") "• Dari Gudang/Stok" else "• Belum Terdaftar di OLT"
            b.tvPortDetails.text = "$portDesc $srcDesc"

            b.btnSelectThisOnu.setOnClickListener { onItemClick(item) }
            b.cardOnuItem.setOnClickListener { onItemClick(item) }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<UnregisteredOnuItem>() {
            override fun areItemsTheSame(
                oldItem: UnregisteredOnuItem,
                newItem: UnregisteredOnuItem
            ): Boolean = oldItem.serialNumber == newItem.serialNumber

            override fun areContentsTheSame(
                oldItem: UnregisteredOnuItem,
                newItem: UnregisteredOnuItem
            ): Boolean = oldItem == newItem
        }

        const val TAG = "SelectUnregisteredOnuDialog"

        fun sanitizeOnus(list: List<UnregisteredOnuItem>): List<UnregisteredOnuItem> {
            return list.filter { item ->
                val sn = item.serialNumber.trim().uppercase()
                sn.length >= 6 &&
                sn != "AUTOMATICALLY" && sn != "AUTO" && sn != "UNCONFIGURED" && sn != "UNKNOWN" &&
                !sn.all { it.isLetter() }
            }
        }

        fun show(
            fragmentManager: FragmentManager,
            oltName: String,
            ponPort: Int? = null,
            onusList: List<UnregisteredOnuItem>,
            onRefreshRequested: () -> Unit,
            onSelected: (UnregisteredOnuItem) -> Unit
        ): SelectUnregisteredOnuDialog {
            val dialog = SelectUnregisteredOnuDialog(oltName, ponPort, sanitizeOnus(onusList), onRefreshRequested, onSelected)
            dialog.show(fragmentManager, TAG)
            return dialog
        }
    }
}
