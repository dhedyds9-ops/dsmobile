package com.genieacs.client.ui.dialog

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.BottomSheetAttendanceBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AttendanceBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetAttendanceBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService

    var onAttendanceUpdated: (() -> Unit)? = null

    private var currentLat: Double = 0.0
    private var currentLng: Double = 0.0
    private var isGpsAcquired: Boolean = false
    private var locationManager: LocationManager? = null
    private var locationListener: LocationListener? = null

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fine = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarse = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
        if (fine || coarse) {
            startGpsLocationAcquisition()
        } else {
            binding.tvGpsStatus.text = "⚠️ Izin GPS ditolak oleh pengguna"
            binding.tvGpsCoordinates.text = "Aktifkan izin lokasi di pengaturan HP agar presensi akurat."
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetAttendanceBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = AppPreferences(requireContext())
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
        locationManager = requireContext().getSystemService(Context.LOCATION_SERVICE) as LocationManager

        setupUI()
        setupListeners()
        checkLocationPermissionAndFetch()
        loadAttendanceData()
    }

    private fun setupUI() {
        val todayStr = SimpleDateFormat("EEEE, dd MMMM yyyy", Locale("id", "ID")).format(Date())
        binding.tvShiftDate.text = todayStr

        val staffRole = prefs.userRole.uppercase()
        val branchText = if (prefs.branchId != null && prefs.branchId != -1L) "Cabang #${prefs.branchId}" else "Cabang Utama"
        binding.tvAttendanceSubtitle.text = "${prefs.userEmail} · $staffRole · $branchText"
    }

    private fun setupListeners() {
        binding.btnClose.setOnClickListener {
            dismiss()
        }

        binding.btnRefreshGps.setOnClickListener {
            checkLocationPermissionAndFetch()
        }

        binding.btnCheckIn.setOnClickListener {
            executeCheckIn()
        }

        binding.btnCheckOut.setOnClickListener {
            executeCheckOut()
        }

        binding.btnOpenFullMap.setOnClickListener {
            dismiss()
            startActivity(android.content.Intent(requireContext(), com.genieacs.client.ui.AttendanceActivity::class.java))
        }
    }

    private fun checkLocationPermissionAndFetch() {
        val fine = ContextCompat.checkSelfPermission(
            requireContext(),
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            requireContext(),
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (fine || coarse) {
            startGpsLocationAcquisition()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGpsLocationAcquisition() {
        val lm = locationManager ?: return
        binding.tvGpsStatus.text = "📡 Mencari sinyal GPS..."

        val fine = ContextCompat.checkSelfPermission(
            requireContext(),
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            requireContext(),
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!fine && !coarse) {
            binding.tvGpsStatus.text = "⚠️ Izin lokasi belum diberikan"
            return
        }

        var bestLocation: Location? = null
        try {
            val providers = lm.getProviders(true)
            for (provider in providers) {
                try {
                    if (provider == LocationManager.GPS_PROVIDER && !fine) {
                        continue
                    }
                    val l = lm.getLastKnownLocation(provider) ?: continue
                    if (bestLocation == null || l.accuracy < bestLocation.accuracy) {
                        bestLocation = l
                    }
                } catch (_: SecurityException) {
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}

        if (bestLocation != null) {
            updateGpsDisplay(bestLocation)
        }

        // Register continuous updates for higher accuracy
        removeLocationUpdates()
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                updateGpsDisplay(loc)
            }
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        locationListener = listener

        try {
            if (fine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 5f, listener)
            }
        } catch (_: SecurityException) {}
        catch (_: Throwable) {}

        try {
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000L, 10f, listener)
            }
        } catch (_: SecurityException) {}
        catch (_: Throwable) {}
    }

    private fun updateGpsDisplay(location: Location) {
        val currentBinding = _binding ?: return
        if (!isAdded) return
        currentLat = location.latitude
        currentLng = location.longitude
        isGpsAcquired = true
        val accuracy = location.accuracy.toInt()

        currentBinding.tvGpsStatus.text = "📍 Lokasi GPS Terkunci (Akurasi: ±${accuracy}m)"
        currentBinding.tvGpsCoordinates.text = String.format(Locale.US, "Lat: %.6f, Lng: %.6f", currentLat, currentLng)
    }

    private fun removeLocationUpdates() {
        locationListener?.let {
            try {
                locationManager?.removeUpdates(it)
            } catch (_: Exception) {}
            locationListener = null
        }
    }

    private fun loadAttendanceData() {
        binding.progressBar.visibility = View.VISIBLE
        binding.tvErrorMessage.visibility = View.GONE

        lifecycleScope.launch {
            val result = api.getTodayAttendance()
            binding.progressBar.visibility = View.GONE

            result.onSuccess { data ->
                val att = data.attendance
                if (data.is_active_shift) {
                    // Sedang bertugas (Checked-In, belum Check-Out)
                    binding.tvShiftBadge.text = "Sedang Bertugas"
                    binding.tvShiftBadge.setBackgroundResource(R.drawable.bg_badge_shift_in)
                    binding.tvShiftBadge.setTextColor(Color.parseColor("#03543F"))

                    binding.tvCheckInTime.text = "${att?.checked_in_time ?: '-'} WIB"
                    binding.tvCheckOutTime.text = "--:-- WIB"

                    binding.btnCheckIn.visibility = View.GONE
                    binding.btnCheckOut.visibility = View.VISIBLE
                    binding.tvCompletedInfo.visibility = View.GONE
                } else if (data.has_checked_out) {
                    // Selesai dinas
                    binding.tvShiftBadge.text = "Shift Selesai"
                    binding.tvShiftBadge.setBackgroundResource(R.drawable.bg_badge_shift_in)
                    binding.tvShiftBadge.setTextColor(Color.parseColor("#03543F"))

                    binding.tvCheckInTime.text = "${att?.checked_in_time ?: '-'} WIB"
                    binding.tvCheckOutTime.text = "${att?.checked_out_time ?: '-'} WIB"

                    binding.btnCheckIn.visibility = View.GONE
                    binding.btnCheckOut.visibility = View.GONE
                    binding.tvCompletedInfo.visibility = View.VISIBLE
                } else {
                    // Belum absen masuk
                    binding.tvShiftBadge.text = "Belum Shift"
                    binding.tvShiftBadge.setBackgroundResource(R.drawable.bg_badge_shift_out)
                    binding.tvShiftBadge.setTextColor(Color.parseColor("#92400E"))

                    binding.tvCheckInTime.text = "--:-- WIB"
                    binding.tvCheckOutTime.text = "--:-- WIB"

                    binding.btnCheckIn.visibility = View.VISIBLE
                    binding.btnCheckOut.visibility = View.GONE
                    binding.tvCompletedInfo.visibility = View.GONE
                }
            }.onFailure { err ->
                binding.tvErrorMessage.visibility = View.VISIBLE
                binding.tvErrorMessage.text = "Gagal memuat status absensi: ${err.message}"
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun executeCheckIn() {
        val notes = binding.etNotes.text?.toString()?.trim()
        val isField = binding.switchFieldAssignment.isChecked

        // Validasi GPS
        if (!isGpsAcquired && (currentLat == 0.0 && currentLng == 0.0)) {
            // Mencoba ambil titik terakhir sekali lagi
            val lm = locationManager
            val providers = lm?.getProviders(true) ?: emptyList()
            for (p in providers) {
                try {
                    val l = lm?.getLastKnownLocation(p)
                    if (l != null) {
                        currentLat = l.latitude
                        currentLng = l.longitude
                        isGpsAcquired = true
                        break
                    }
                } catch (_: Exception) {}
            }
        }

        binding.progressBar.visibility = View.VISIBLE
        binding.btnCheckIn.isEnabled = false
        binding.tvErrorMessage.visibility = View.GONE

        lifecycleScope.launch {
            val res = api.checkInAttendance(
                lat = currentLat,
                lng = currentLng,
                notes = if (notes.isNullOrEmpty()) "Absen Masuk Mobile dsBilling" else notes,
                isField = isField
            )
            binding.progressBar.visibility = View.GONE
            binding.btnCheckIn.isEnabled = true

            res.onSuccess { msg ->
                Toast.makeText(requireContext(), "✅ $msg", Toast.LENGTH_LONG).show()
                loadAttendanceData()
                onAttendanceUpdated?.invoke()
            }.onFailure { err ->
                binding.tvErrorMessage.visibility = View.VISIBLE
                binding.tvErrorMessage.text = "Check-In Gagal: ${err.message}"
            }
        }
    }

    private fun executeCheckOut() {
        val notes = binding.etNotes.text?.toString()?.trim()

        binding.progressBar.visibility = View.VISIBLE
        binding.btnCheckOut.isEnabled = false
        binding.tvErrorMessage.visibility = View.GONE

        lifecycleScope.launch {
            val res = api.checkOutAttendance(
                lat = currentLat,
                lng = currentLng,
                notes = if (notes.isNullOrEmpty()) "Shift Selesai via Mobile" else notes
            )
            binding.progressBar.visibility = View.GONE
            binding.btnCheckOut.isEnabled = true

            res.onSuccess { msg ->
                Toast.makeText(requireContext(), "🚪 $msg", Toast.LENGTH_LONG).show()
                loadAttendanceData()
                onAttendanceUpdated?.invoke()
            }.onFailure { err ->
                binding.tvErrorMessage.visibility = View.VISIBLE
                binding.tvErrorMessage.text = "Check-Out Gagal: ${err.message}"
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        removeLocationUpdates()
        _binding = null
    }

    companion object {
        const val TAG = "AttendanceBottomSheet"
    }
}
