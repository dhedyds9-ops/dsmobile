package com.genieacs.client.ui.dialog

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingChecklist
import com.genieacs.client.data.model.DsBillingEvidencePhoto
import com.genieacs.client.data.model.DsBillingWorkOrder
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetWorkEvidenceBinding
import com.genieacs.client.utils.ImageCompressor
import com.genieacs.client.utils.LocationHelper
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

class WorkEvidenceBottomSheet(
    private var order: DsBillingWorkOrder,
    private val onEvidenceUpdated: (() -> Unit)? = null
) : BottomSheetDialogFragment() {

    private var _binding: BottomSheetWorkEvidenceBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var apiService: DsBillingApiService

    private data class PhotoSlotConfig(
        val title: String,
        val uploadCategory: String,
        val matchCategories: Set<String>
    )

    private lateinit var photoSlots: List<PhotoSlotConfig>

    private var pendingUploadCategory: String = "general"
    private var tempCameraFile: File? = null
    private var currentLocation: Location? = null
    private var gpsRequestHandle: LocationHelper.LocationRequestHandle? = null

    // Launchers for Camera & Gallery
    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success && tempCameraFile != null && tempCameraFile!!.exists()) {
            uploadPhotoFromFile(tempCameraFile!!, pendingUploadCategory)
        }
    }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) {
                uploadPhotoFromUri(uri, pendingUploadCategory)
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetWorkEvidenceBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())
        apiService = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        setupHeader()
        setupGpsSection()
        setupOpticalPowerSection()
        setupChecklistSection()
        setupPhotoSection()
        setupSignatureSection()

        binding.btnEvidenceClose.setOnClickListener {
            dismiss()
        }
    }

    private fun setupHeader() {
        val custName = order.customer?.name ?: "Pelanggan"
        val headerPrefix = when {
            order.isPsbJob -> "📸 Bukti Instalasi PSB"
            order.isSurveyJob -> "🗺️ Dokumentasi Survey"
            order.isMaintenanceJob -> "🔧 Dokumentasi Pemeliharaan"
            order.isTicketOrGangguanJob -> "⚠️ Bukti Penanganan Gangguan"
            else -> "📸 Bukti SPK"
        }
        binding.tvEvidenceHeaderTitle.text = "$headerPrefix #${order.id}"
        binding.tvEvidenceHeaderSubtitle.text = "Pelanggan: $custName • ${order.typeDisplay} • ${order.statusDisplay}"
    }

    private fun setupGpsSection() {
        refreshGpsLocation()

        binding.btnRefreshGps.setOnClickListener {
            refreshGpsLocation()
        }
    }

    private fun refreshGpsLocation() {
        val ctx = context ?: return
        val b = _binding ?: return
        b.btnRefreshGps.isEnabled = false
        b.tvEvidenceGpsCoords.text = "Mencari koordinat GPS terkini..."

        gpsRequestHandle?.cancel()
        gpsRequestHandle = LocationHelper.requestFreshLocation(ctx, timeoutMs = 6000L) { loc ->
            val currentBinding = _binding ?: return@requestFreshLocation
            if (!isAdded) return@requestFreshLocation
            currentBinding.btnRefreshGps.isEnabled = true
            currentLocation = loc
            bindGpsData(loc)
        }
    }

    private fun bindGpsData(loc: Location?) {
        if (!isAdded || _binding == null) return
        val ctx = context ?: return
        if (loc != null) {
            val lat = loc.latitude
            val lng = loc.longitude
            val acc = loc.accuracy

            binding.tvEvidenceGpsCoords.text = String.format("Titik GPS: %.5f, %.5f", lat, lng)
            binding.tvEvidenceGpsAccuracy.text = LocationHelper.getAccuracyDescription(acc)

            val colorRes = if (LocationHelper.isAccuracyAcceptable(acc)) {
                binding.layoutGpsWarning.visibility = View.GONE
                if (acc <= LocationHelper.ACCURACY_OPTIMAL_METERS) R.color.status_online else R.color.genie_blue
            } else {
                binding.layoutGpsWarning.visibility = View.VISIBLE
                binding.tvGpsWarningText.text = "Akurasi GPS rendah (±${Math.round(acc)}m > 50m). Disarankan berada di luar ruangan lalu ketuk 'Perbarui GPS'."
                R.color.status_offline
            }
            binding.tvEvidenceGpsAccuracy.setTextColor(ContextCompat.getColor(requireContext(), colorRes))

            // Hitung jarak ke lokasi pelanggan terdaftar
            val custLat = order.customer?.latitude ?: order.latitude
            val custLng = order.customer?.longitude ?: order.longitude
            val distance = LocationHelper.calculateDistanceMeters(lat, lng, custLat, custLng)

            if (distance != null) {
                binding.tvEvidenceGpsDistance.visibility = View.VISIBLE
                val distText = if (distance < 1000f) {
                    "${Math.round(distance)} meter dari pelanggan"
                } else {
                    String.format("%.1f km dari pelanggan", distance / 1000f)
                }
                binding.tvEvidenceGpsDistance.text = distText
            } else {
                binding.tvEvidenceGpsDistance.visibility = View.GONE
            }

            // Sync GPS log to backend in background
            lifecycleScope.launch {
                apiService.logGPS(lat, lng)
            }
        } else {
            binding.tvEvidenceGpsCoords.text = "GPS tidak aktif / izin belum diberikan"
            binding.tvEvidenceGpsAccuracy.text = "⚠️ Lokasi belum terdeteksi"
            binding.tvEvidenceGpsAccuracy.setTextColor(ContextCompat.getColor(requireContext(), R.color.status_offline))
            binding.tvEvidenceGpsDistance.visibility = View.GONE
            binding.layoutGpsWarning.visibility = View.VISIBLE
            binding.tvGpsWarningText.text = "Izin lokasi diperlukan untuk memastikan keaslian pengerjaan di titik pelanggan."
        }
    }

    private fun setupOpticalPowerSection() {
        if (order.isSurveyJob) {
            binding.cardOpticalPower.visibility = View.GONE
            return
        }
        binding.cardOpticalPower.visibility = View.VISIBLE
        if (order.isPsbJob) {
            binding.tvOpticalTitle.text = "⚡ Redaman Aktivasi Optik (OPM)"
            binding.tvOpticalSubtitle.text = "Wajib ukur setelah aktivasi: Optimal -14 s/d -23 dBm. Loss < -26 dBm."
        } else if (order.isMaintenanceJob) {
            binding.tvOpticalTitle.text = "⚡ Pengukuran Redaman Berkala (OPM)"
            binding.tvOpticalSubtitle.text = "Catat hasil ukur redaman pada titik ODP/pelanggan saat inspeksi."
        } else {
            binding.tvOpticalTitle.text = "⚡ Cek Redaman Optik (Jika Terkait Fiber)"
            binding.tvOpticalSubtitle.text = "Isi jika gangguan terkait sinyal optik / LOS. Optimal -14 s/d -23 dBm."
        }

        if (order.optical_rx_power != null) {
            binding.etOpticalRx.setText(order.optical_rx_power.toString())
        }
        if (order.optical_tx_power != null) {
            binding.etOpticalTx.setText(order.optical_tx_power.toString())
        }
        updateOpticalBadge(order.optical_rx_power, order.opticalQuality)

        binding.btnSaveMeasurements.setOnClickListener {
            val rxStr = binding.etOpticalRx.text?.toString()?.trim()
            val txStr = binding.etOpticalTx.text?.toString()?.trim()

            val rx = rxStr?.toDoubleOrNull()
            val tx = txStr?.toDoubleOrNull()

            if (rx == null) {
                Toast.makeText(requireContext(), "Nilai RX Optical Power (dBm) wajib diisi", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            lifecycleScope.launch {
                val res = apiService.saveMeasurements(order.id, rx, tx)
                res.onSuccess { quality ->
                    val qualText = quality.ifBlank { "Optimal" }
                    order = order.copy(optical_rx_power = rx, optical_tx_power = tx)
                    updateOpticalBadge(rx, qualText)
                    Toast.makeText(requireContext(), "Pengukuran redaman tersimpan: $qualText!", Toast.LENGTH_SHORT).show()
                    onEvidenceUpdated?.invoke()
                }.onFailure { err ->
                    Toast.makeText(requireContext(), "Gagal menyimpan redaman: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun updateOpticalBadge(rxPower: Double?, quality: String?) {
        if (rxPower != null) {
            binding.tvOpticalQualityStatus.visibility = View.VISIBLE
            val qualText = quality ?: when {
                rxPower in -23.0..-14.0 -> "Optimal"
                rxPower < -26.0 || rxPower > -8.0 -> "Loss/Kritis"
                else -> "Toleransi"
            }
            binding.tvOpticalQualityStatus.text = "Kualitas Redaman: $qualText ($rxPower dBm)"

            val colorRes = when {
                qualText.contains("Optimal", ignoreCase = true) -> R.color.status_online
                qualText.contains("Loss", ignoreCase = true) || qualText.contains("Kritis", ignoreCase = true) -> R.color.status_offline
                else -> R.color.status_warning
            }
            binding.tvOpticalQualityStatus.setTextColor(ContextCompat.getColor(requireContext(), colorRes))
        } else {
            binding.tvOpticalQualityStatus.visibility = View.GONE
        }
    }

    private fun setupChecklistSection() {
        renderChecklistItems(order.checklists ?: emptyList())

        binding.btnAddChecklistItem.setOnClickListener {
            val title = binding.etNewChecklistItem.text.toString().trim()
            if (title.isBlank()) {
                Toast.makeText(requireContext(), "Nama item checklist tidak boleh kosong", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            lifecycleScope.launch {
                val res = apiService.addChecklist(order.id, title)
                res.onSuccess { newChecklist ->
                    val current = (order.checklists ?: emptyList()).toMutableList()
                    current.add(newChecklist)
                    order = order.copy(checklists = current)
                    renderChecklistItems(current)
                    binding.etNewChecklistItem.text?.clear()
                    Toast.makeText(requireContext(), "Item checklist berhasil ditambahkan", Toast.LENGTH_SHORT).show()
                    onEvidenceUpdated?.invoke()
                }.onFailure { err ->
                    Toast.makeText(requireContext(), "Gagal menambahkan checklist: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun renderChecklistItems(items: List<DsBillingChecklist>) {
        binding.llChecklistContainer.removeAllViews()

        if (items.isEmpty()) {
            val exampleHint = when {
                order.isPsbJob -> "Tarik dropcore ke ODP & aktivasi ONT (Contoh)"
                order.isSurveyJob -> "Cek ODP terdekat & validasi koordinat GPS (Contoh)"
                order.isMaintenanceJob -> "Inspeksi jalur kabel & ukur redaman ODP (Contoh)"
                else -> "Cek indikator ONT & verifikasi penyebab gangguan (Contoh)"
            }
            val emptyTv = CheckBox(requireContext()).apply {
                text = exampleHint
                isEnabled = false
                setTextColor(Color.GRAY)
            }
            binding.llChecklistContainer.addView(emptyTv)
            binding.tvChecklistSummary.text = "Belum ada checklist. Tambahkan item di bawah:"
            return
        }

        val completed = items.count { it.completed }
        binding.tvChecklistSummary.text = "Selesai: $completed dari ${items.size} item"

        items.forEach { chk ->
            val cb = CheckBox(requireContext()).apply {
                text = chk.item
                isChecked = chk.completed
                textSize = 13f
                setPadding(8, 8, 8, 8)
                setOnCheckedChangeListener { _, isChecked ->
                    lifecycleScope.launch {
                        apiService.toggleChecklist(order.id, chk.id, isChecked)
                            .onSuccess { updatedChk ->
                                val current = (order.checklists ?: emptyList()).map {
                                    if (it.id == updatedChk.id) updatedChk else it
                                }
                                order = order.copy(checklists = current)
                                val done = current.count { it.completed }
                                binding.tvChecklistSummary.text = "Selesai: $done dari ${current.size} item"
                                onEvidenceUpdated?.invoke()
                            }
                    }
                }
            }
            binding.llChecklistContainer.addView(cb)
        }
    }

    private fun buildPhotoSlots(): List<PhotoSlotConfig> {
        return when {
            order.isPsbJob -> listOf(
                PhotoSlotConfig("📸 Lokasi Sebelum", "before", setOf("before", "kondisi_sebelum", "initial_condition")),
                PhotoSlotConfig("🛣️ Jalur Kabel", "cable_route", setOf("cable_route", "wiring")),
                PhotoSlotConfig("🔌 ODC / ODP", "odp", setOf("odp", "odc_odp", "odc")),
                PhotoSlotConfig("📡 Label ONT/SN", "ont", setOf("ont", "modem")),
                PhotoSlotConfig("🏠 Hasil Akhir", "after", setOf("after", "kondisi_setelah", "final_result"))
            )
            order.isSurveyJob -> listOf(
                PhotoSlotConfig("📸 Lokasi Rumah", "before", setOf("before", "initial_condition")),
                PhotoSlotConfig("🛣️ Rencana Jalur", "cable_route", setOf("cable_route", "wiring")),
                PhotoSlotConfig("🔌 ODP Terdekat", "odp", setOf("odp", "odc_odp")),
                PhotoSlotConfig("🔍 Tiang / Akses", "inspection", setOf("inspection")),
                PhotoSlotConfig("🏠 Titik Pasang", "after", setOf("after", "final_result"))
            )
            order.isMaintenanceJob -> listOf(
                PhotoSlotConfig("📸 Kondisi Awal", "before", setOf("before", "kondisi_sebelum", "initial_condition")),
                PhotoSlotConfig("🔍 Hasil Inspeksi", "inspection", setOf("inspection")),
                PhotoSlotConfig("⚠️ Temuan Anomali", "fault_point", setOf("fault_point", "damage")),
                PhotoSlotConfig("🛠️ Perapihan", "repair_process", setOf("repair_process", "action")),
                PhotoSlotConfig("✅ Kondisi Akhir", "after", setOf("after", "kondisi_setelah", "final_result"))
            )
            else -> listOf(
                PhotoSlotConfig("📸 Kondisi Awal", "before", setOf("before", "kondisi_sebelum", "initial_condition")),
                PhotoSlotConfig("🔍 Pemeriksaan", "inspection", setOf("inspection")),
                PhotoSlotConfig("⚠️ Titik Kerusakan", "fault_point", setOf("fault_point", "damage")),
                PhotoSlotConfig("🛠️ Perbaikan", "repair_process", setOf("repair_process", "action")),
                PhotoSlotConfig("✅ Hasil Normal", "after", setOf("after", "kondisi_setelah", "final_result"))
            )
        }
    }

    private fun setupPhotoSection() {
        photoSlots = buildPhotoSlots()

        binding.tvPhotoSectionTitle.text = when {
            order.isPsbJob -> "📷 Foto Dokumentasi Instalasi PSB"
            order.isSurveyJob -> "📷 Foto Dokumentasi Survey Coveran"
            order.isMaintenanceJob -> "📷 Foto Inspeksi Pemeliharaan"
            else -> "📷 Foto Penanganan Gangguan"
        }
        binding.tvPhotoSectionSubtitle.text = when {
            order.isPsbJob -> "Minimal 2 foto bukti instalasi (sebelum/jalur kabel & ODP/ONT/hasil akhir)."
            order.isSurveyJob -> "Minimal 1 foto lokasi calon pelanggan atau ODP terdekat."
            else -> "Minimal 1 foto kondisi/perbaikan gangguan sebagai bukti penyelesaian."
        }

        val titleViews = listOf(
            binding.tvTitleBefore,
            binding.tvTitleStage2,
            binding.tvTitleOdp,
            binding.tvTitleModem,
            binding.tvTitleAfter
        )
        val uploadButtons = listOf(
            binding.btnUploadBefore,
            binding.btnUploadStage2,
            binding.btnUploadOdp,
            binding.btnUploadModem,
            binding.btnUploadAfter
        )

        photoSlots.forEachIndexed { idx, slot ->
            titleViews[idx].text = slot.title
            uploadButtons[idx].setOnClickListener {
                promptPhotoPicker(slot.uploadCategory)
            }
        }

        updatePhotoBadges()
    }

    private fun updatePhotoBadges() {
        val photos = order.evidence_photos ?: emptyList()
        val statusViews = listOf(
            binding.tvStatusBefore,
            binding.tvStatusStage2,
            binding.tvStatusOdp,
            binding.tvStatusModem,
            binding.tvStatusAfter
        )

        photoSlots.forEachIndexed { idx, slot ->
            val count = photos.count { it.category.lowercase() in slot.matchCategories }
            setPhotoStatusBadge(statusViews[idx], count)
        }
    }

    private fun setPhotoStatusBadge(textView: android.widget.TextView, count: Int) {
        textView.text = if (count > 0) "✅ $count Foto" else "Belum ada"
        textView.setTextColor(
            if (count > 0) ContextCompat.getColor(requireContext(), R.color.status_online)
            else ContextCompat.getColor(requireContext(), R.color.genie_text_muted)
        )
    }

    private fun promptPhotoPicker(category: String) {
        pendingUploadCategory = category

        val options = arrayOf("📸 Ambil Foto Langsung (Kamera)", "🖼️ Pilih dari Galeri")
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Unggah Bukti: ${category.uppercase().replace('_', ' ')}")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openCameraIntent()
                    1 -> openGalleryIntent()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun openCameraIntent() {
        val ctx = requireContext()
        val tempFile = File(ctx.cacheDir, "temp_cam_${System.currentTimeMillis()}.jpg")
        tempCameraFile = tempFile

        try {
            val photoUri = FileProvider.getUriForFile(
                ctx,
                "${ctx.packageName}.fileprovider",
                tempFile
            )
            takePictureLauncher.launch(photoUri)
        } catch (e: Exception) {
            Toast.makeText(ctx, "Tidak dapat membuka kamera: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openGalleryIntent() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        try {
            pickImageLauncher.launch(intent)
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Tidak dapat membuka galeri: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun uploadPhotoFromFile(file: File, category: String) {
        val ctx = requireContext()
        Toast.makeText(ctx, "Mengompresi & mengunggah foto...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val bytes = ImageCompressor.compressFileToBytes(file)
            val filename = "evidence_${category}_${System.currentTimeMillis()}.jpg"
            val lat = currentLocation?.latitude
            val lng = currentLocation?.longitude
            val acc = currentLocation?.accuracy
            val customUuid = UUID.randomUUID().toString()

            val res = apiService.uploadEvidencePhoto(
                workOrderId = order.id,
                photoType = category,
                imageBytes = bytes,
                filename = filename,
                caption = "Bukti foto $category",
                latitude = lat,
                longitude = lng,
                accuracy = acc,
                uuid = customUuid
            )

            res.onSuccess {
                val currentPhotos = (order.evidence_photos ?: emptyList()).toMutableList()
                currentPhotos.add(
                    DsBillingEvidencePhoto(
                        uuid = customUuid,
                        type = category,
                        url = "",
                        caption = "Bukti foto $category",
                        latitude = lat,
                        longitude = lng,
                        accuracy = acc
                    )
                )
                order = order.copy(evidence_photos = currentPhotos)
                updatePhotoBadges()
                Toast.makeText(ctx, "Foto berhasil diunggah dengan GPS!", Toast.LENGTH_SHORT).show()
                onEvidenceUpdated?.invoke()
                try { file.delete() } catch (_: Exception) {}
            }.onFailure { err ->
                Toast.makeText(ctx, "Gagal unggah foto: ${err.message}", Toast.LENGTH_SHORT).show()
                try { file.delete() } catch (_: Exception) {}
            }
        }
    }

    private fun uploadPhotoFromUri(uri: Uri, category: String) {
        val ctx = requireContext()
        Toast.makeText(ctx, "Mengompresi & mengunggah foto...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val bytes = ImageCompressor.compressUriToBytes(ctx, uri)
            val filename = "evidence_${category}_${System.currentTimeMillis()}.jpg"
            val lat = currentLocation?.latitude
            val lng = currentLocation?.longitude
            val acc = currentLocation?.accuracy
            val customUuid = UUID.randomUUID().toString()

            val res = apiService.uploadEvidencePhoto(
                workOrderId = order.id,
                photoType = category,
                imageBytes = bytes,
                filename = filename,
                caption = "Bukti foto $category",
                latitude = lat,
                longitude = lng,
                accuracy = acc,
                uuid = customUuid
            )

            res.onSuccess {
                val currentPhotos = (order.evidence_photos ?: emptyList()).toMutableList()
                currentPhotos.add(
                    DsBillingEvidencePhoto(
                        uuid = customUuid,
                        type = category,
                        url = "",
                        caption = "Bukti foto $category",
                        latitude = lat,
                        longitude = lng,
                        accuracy = acc
                    )
                )
                order = order.copy(evidence_photos = currentPhotos)
                updatePhotoBadges()
                Toast.makeText(ctx, "Foto berhasil diunggah dengan GPS!", Toast.LENGTH_SHORT).show()
                onEvidenceUpdated?.invoke()
            }.onFailure { err ->
                Toast.makeText(ctx, "Gagal unggah foto: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun setupSignatureSection() {
        if (order.isSurveyJob || order.isMaintenanceJob) {
            binding.cardSignature.visibility = View.GONE
            return
        }
        binding.cardSignature.visibility = View.VISIBLE
        if (order.isPsbJob) {
            binding.tvSignatureTitle.text = "✍️ Tanda Tangan Berita Acara PSB"
            binding.tvSignatureSubtitle.text = "Minta pelanggan menandatangani bukti serah terima instalasi:"
        } else {
            binding.tvSignatureTitle.text = "✍️ Tanda Tangan Pelanggan (Opsional)"
            binding.tvSignatureSubtitle.text = "Konfirmasi pelanggan bahwa layanan sudah kembali normal:"
        }

        val hasSig = !order.customer_signature.isNullOrBlank()
        if (hasSig) {
            binding.tvSignatureStatus.text = "✅ Sudah Ditandatangani"
            binding.tvSignatureStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.status_online))
        } else {
            binding.tvSignatureStatus.text = "Belum Ditandatangani"
            binding.tvSignatureStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.genie_text_muted))
        }

        binding.btnClearSignature.setOnClickListener {
            binding.signatureView.clear()
        }

        binding.btnSaveSignature.setOnClickListener {
            if (!binding.signatureView.hasSignature()) {
                Toast.makeText(requireContext(), "Silakan goreskan tanda tangan terlebih dahulu", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val base64Sig = binding.signatureView.toBase64Png()
            if (base64Sig.isNullOrBlank()) {
                Toast.makeText(requireContext(), "Gagal membuat format tanda tangan", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val signerName = order.customer?.name ?: "Pelanggan"

            lifecycleScope.launch {
                val res = apiService.saveSignature(order.id, base64Sig)
                res.onSuccess {
                    order = order.copy(customer_signature = base64Sig, has_signature = true)
                    binding.tvSignatureStatus.text = "✅ Sudah Ditandatangani ($signerName)"
                    binding.tvSignatureStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.status_online))
                    Toast.makeText(requireContext(), "Tanda tangan digital berhasil disimpan!", Toast.LENGTH_SHORT).show()
                    onEvidenceUpdated?.invoke()
                }.onFailure { err ->
                    Toast.makeText(requireContext(), "Gagal menyimpan TTD: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onDestroyView() {
        gpsRequestHandle?.cancel()
        gpsRequestHandle = null
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "WorkEvidenceBottomSheet"
    }
}
