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
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingWorkOrder
import com.genieacs.client.databinding.DialogSelectPsbWorkOrderBinding
import com.genieacs.client.databinding.ItemDialogSelectPsbBinding

/**
 * Modern & Premium Selection Modal for Surat Perintah Kerja (SPK) Pasang Baru (PSB)
 * Designed to match INETS staff dashboard aesthetic with custom scale/fade animation,
 * electric blue gradient header, and selectable high-contrast cards.
 */
class SelectPsbWorkOrderDialog(
    private val orders: List<DsBillingWorkOrder>,
    private val initialSelectedId: Long? = null,
    private val onSelected: (DsBillingWorkOrder) -> Unit
) : DialogFragment() {

    private var _binding: DialogSelectPsbWorkOrderBinding? = null
    private val binding get() = _binding!!

    private var selectedPosition: Int = -1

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
        _binding = DialogSelectPsbWorkOrderBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.let { window ->
            // Transparent background for 24dp card corner clipping
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            // Scale and fade in/out animation
            window.setWindowAnimations(R.style.DialogAnimationScaleFade)

            // Responsive width: 92% screen width, capped at 480dp for tablets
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

        // Find initial selection index
        selectedPosition = if (initialSelectedId != null) {
            orders.indexOfFirst { it.id == initialSelectedId }
        } else {
            -1
        }

        // Close and Cancel buttons
        binding.btnCloseDialog.setOnClickListener { dismiss() }
        binding.btnCancelSpk.setOnClickListener { dismiss() }

        // Setup confirm button initial state
        updateConfirmButtonState()

        binding.btnConfirmSpk.setOnClickListener {
            if (selectedPosition in orders.indices) {
                val selectedWo = orders[selectedPosition]
                onSelected(selectedWo)
                dismiss()
            }
        }

        // Setup RecyclerView & Empty State
        if (orders.isEmpty()) {
            binding.layoutEmptySpk.visibility = View.VISIBLE
            binding.rvSpkList.visibility = View.GONE
        } else {
            binding.layoutEmptySpk.visibility = View.GONE
            binding.rvSpkList.visibility = View.VISIBLE

            val adapter = SpkAdapter(orders, selectedPosition) { newPos ->
                val prevPos = selectedPosition
                selectedPosition = newPos
                updateConfirmButtonState()
            }

            binding.rvSpkList.layoutManager = LinearLayoutManager(requireContext())
            binding.rvSpkList.adapter = adapter
            binding.rvSpkList.isNestedScrollingEnabled = true
        }
    }

    private fun updateConfirmButtonState() {
        val hasSelection = selectedPosition in orders.indices
        binding.btnConfirmSpk.isEnabled = hasSelection
        binding.btnConfirmSpk.isClickable = hasSelection
        binding.tvConfirmText.alpha = if (hasSelection) 1.0f else 0.7f
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "SelectPsbWorkOrderDialog"

        fun show(
            fragmentManager: FragmentManager,
            orders: List<DsBillingWorkOrder>,
            initialSelectedId: Long? = null,
            onSelected: (DsBillingWorkOrder) -> Unit
        ) {
            SelectPsbWorkOrderDialog(orders, initialSelectedId, onSelected)
                .show(fragmentManager, TAG)
        }
    }

    /**
     * Inner Adapter for SPK cards with alternating icon badges and single-choice selection
     */
    private class SpkAdapter(
        private val items: List<DsBillingWorkOrder>,
        private var selectedIdx: Int,
        private val onSelectionChanged: (Int) -> Unit
    ) : RecyclerView.Adapter<SpkAdapter.SpkViewHolder>() {

        inner class SpkViewHolder(val itemBinding: ItemDialogSelectPsbBinding) :
            RecyclerView.ViewHolder(itemBinding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SpkViewHolder {
            val itemBinding = ItemDialogSelectPsbBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return SpkViewHolder(itemBinding)
        }

        override fun onBindViewHolder(holder: SpkViewHolder, position: Int) {
            val wo = items[position]
            val isSelected = position == selectedIdx
            val b = holder.itemBinding

            // SPK Title: e.g. "PSB: Badru" or wo.title
            val title = if (!wo.title.isNullOrBlank()) {
                wo.title
            } else {
                "PSB: ${wo.customer?.name ?: "ID #${wo.id}"}"
            }
            b.tvSpkTitle.text = title

            // Subtitle: Customer • Job Type • Short Address
            val sanitized = com.genieacs.client.utils.CustomerFieldSanitizer.sanitize(wo)
            val custName = sanitized.name
            val jobType = wo.type ?: "Instalasi Pasang Baru (PSB)"
            val addr = sanitized.address
            val shortAddr = if (!addr.isNullOrBlank()) {
                val cleanAddr = addr.trim()
                if (cleanAddr.length > 28) " • ${cleanAddr.take(28)}..." else " • $cleanAddr"
            } else ""

            b.tvSpkSubtitle.text = "$custName • $jobType$shortAddr"

            // Alternating icon badges: Blue vs Purple
            if (position % 2 == 0) {
                b.layoutIconContainer.setBackgroundResource(R.drawable.bg_icon_doc_blue)
                b.ivDocIcon.setColorFilter(Color.parseColor("#2563EB"))
            } else {
                b.layoutIconContainer.setBackgroundResource(R.drawable.bg_icon_doc_purple)
                b.ivDocIcon.setColorFilter(Color.parseColor("#7C3AED"))
            }

            // Selection card styling & radio state
            if (isSelected) {
                b.cardSpkItem.setBackgroundResource(R.drawable.bg_spk_card_selected)
                b.rbSelected.isChecked = true
            } else {
                b.cardSpkItem.setBackgroundResource(R.drawable.bg_spk_card_unselected)
                b.rbSelected.isChecked = false
            }

            // Click listener on entire card
            b.cardSpkItem.setOnClickListener {
                val currentPos = holder.adapterPosition
                if (currentPos != RecyclerView.NO_POSITION && selectedIdx != currentPos) {
                    val prev = selectedIdx
                    selectedIdx = currentPos
                    if (prev >= 0) notifyItemChanged(prev)
                    notifyItemChanged(selectedIdx)
                    onSelectionChanged(selectedIdx)
                }
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
