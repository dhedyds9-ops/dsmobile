package com.genieacs.client.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.view.View
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityAttendanceBinding
import com.genieacs.client.databinding.ItemAttendanceHistoryBinding
import kotlinx.coroutines.launch
import java.util.Locale

class AttendanceActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAttendanceBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService

    private var currentLat: Double = 0.0
    private var currentLng: Double = 0.0
    private var currentAccuracy: Float = 0f
    private var isGpsAcquired: Boolean = false
    private var isMapLoaded: Boolean = false

    private var locationManager: LocationManager? = null
    private var locationListener: LocationListener? = null

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fine = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarse = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
        if (fine || coarse) {
            startGpsTracking()
        } else {
            binding.tvMapGpsBadge.text = "⚠️ Izin GPS Ditolak"
            binding.tvStatusAccuracy.text = "Izin lokasi diperlukan untuk absensi presisi."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAttendanceBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        setupToolbar()
        setupWebViewMap()
        setupListeners()
        checkLocationPermissionAndTrack()
        loadAttendanceData()
        loadAttendanceHistory()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnRefresh.setOnClickListener {
            loadAttendanceData()
            loadAttendanceHistory()
            checkLocationPermissionAndTrack()
        }
    }

    private var webViewMap: WebView? = null
    private var isWebViewAvailable: Boolean = false

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebViewMap() {
        try {
            val wv = WebView(this).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.cacheMode = WebSettings.LOAD_DEFAULT

                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        isMapLoaded = true
                        if (isGpsAcquired) {
                            pushLocationToMap(currentLat, currentLng, currentAccuracy)
                        }
                    }
                }

                loadUrl("file:///android_asset/map/attendance_map.html")
            }
            binding.mapContainer.addView(wv, 0)
            binding.layoutMapFallback.visibility = View.GONE
            webViewMap = wv
            isWebViewAvailable = true
        } catch (_: Throwable) {
            isWebViewAvailable = false
            webViewMap = null
            try {
                binding.layoutMapFallback.visibility = View.VISIBLE
            } catch (_: Throwable) {}
        }
    }

    private fun setupListeners() {
        binding.btnRecenterMap.setOnClickListener {
            if (isGpsAcquired) {
                pushLocationToMap(currentLat, currentLng, currentAccuracy)
            } else {
                Toast.makeText(this, "Sedang mencari koordinat GPS...", Toast.LENGTH_SHORT).show()
                checkLocationPermissionAndTrack()
            }
        }

        binding.btnAbsenMasuk.setOnClickListener {
            executeCheckIn()
        }

        binding.btnAbsenPulang.setOnClickListener {
            executeCheckOut()
        }
    }

    private fun checkLocationPermissionAndTrack() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        if (fine || coarse) {
            startGpsTracking()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGpsTracking() {
        val lm = locationManager ?: return
        binding.tvMapGpsBadge.text = "Mencari GPS..."

        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        if (!fine && !coarse) {
            binding.tvMapGpsBadge.text = "⚠️ Izin Lokasi Belum Ada"
            binding.tvStatusAccuracy.text = "Izin lokasi diperlukan untuk absensi presisi."
            return
        }

        // Read last known location safely
        var best: Location? = null
        try {
            val providers = lm.getProviders(true)
            for (provider in providers) {
                try {
                    // Do not query GPS provider if only coarse location is granted to prevent SecurityException on Android 12+
                    if (provider == LocationManager.GPS_PROVIDER && !fine) {
                        continue
                    }
                    val l = lm.getLastKnownLocation(provider) ?: continue
                    if (best == null || l.accuracy < best.accuracy) {
                        best = l
                    }
                } catch (_: SecurityException) {
                    // Ignored: provider restricted
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}

        if (best != null) {
            onLocationReceived(best)
        }

        // Request live location updates safely
        removeLocationUpdates()
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                onLocationReceived(loc)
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

    private fun onLocationReceived(loc: Location) {
        if (isFinishing || isDestroyed) return
        currentLat = loc.latitude
        currentLng = loc.longitude
        currentAccuracy = loc.accuracy
        isGpsAcquired = true

        val accMeters = loc.accuracy.toInt()
        binding.tvMapGpsBadge.text = "📍 GPS Terkunci (±${accMeters}m)"
        binding.tvStatusAccuracy.text = "Lokasi: Akurat (±$accMeters m)"

        if (isMapLoaded) {
            pushLocationToMap(currentLat, currentLng, currentAccuracy)
        }
    }

    private fun pushLocationToMap(lat: Double, lng: Double, acc: Float) {
        if (!isWebViewAvailable || webViewMap == null) {
            try {
                binding.tvFallbackCoordinates.text = String.format(Locale.US, "GPS: %.6f, %.6f (±%.0fm)", lat, lng, acc)
            } catch (_: Throwable) {}
            return
        }
        try {
            val js = String.format(Locale.US, "javascript:updateLocation(%.6f, %.6f, %.1f);", lat, lng, acc)
            webViewMap?.post {
                try {
                    webViewMap?.evaluateJavascript(js, null)
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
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

        lifecycleScope.launch {
            val result = api.getTodayAttendance()
            binding.progressBar.visibility = View.GONE

            result.onSuccess { data ->
                renderAttendanceUI(data)
            }.onFailure { err ->
                Toast.makeText(this@AttendanceActivity, "Gagal memuat absensi: ${err.message}", Toast.LENGTH_SHORT).show()
                renderAttendanceUI(null)
            }
        }
    }

    private fun loadAttendanceHistory() {
        lifecycleScope.launch {
            val result = api.getAttendanceHistory()
            result.onSuccess { records ->
                renderAttendanceHistory(records)
            }.onFailure {
                // Diam: riwayat bersifat pelengkap, status absensi utama tetap ditampilkan.
            }
        }
    }

    private fun renderAttendanceHistory(records: List<com.genieacs.client.data.model.DsBillingAttendanceRecord>) {
        binding.llAttendanceHistory.removeAllViews()
        if (records.isEmpty()) {
            binding.tvHistoryEmpty.visibility = View.VISIBLE
            return
        }
        binding.tvHistoryEmpty.visibility = View.GONE

        val inputFmt = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val outputFmt = java.text.SimpleDateFormat("EEE, d MMM yyyy", Locale("id", "ID"))

        records.forEach { rec ->
            val row = ItemAttendanceHistoryBinding.inflate(layoutInflater, binding.llAttendanceHistory, false)
            val hasCheckIn = !rec.checked_in_time.isNullOrBlank()
            row.ivHistoryIcon.setImageResource(
                if (hasCheckIn) R.drawable.ic_check_circle else R.drawable.ic_pending_circle
            )
            row.tvHistoryStatus.text = historyStatusLabel(rec.status)
            row.tvHistoryDate.text = formatHistoryDate(rec.date, inputFmt, outputFmt)
            row.tvHistoryTimes.text = buildString {
                append("Masuk ").append(rec.checked_in_time ?: "--:--")
                append(" · Pulang ").append(rec.checked_out_time ?: "--:--")
            }
            binding.llAttendanceHistory.addView(row.root)
        }
    }

    private fun formatHistoryDate(
        raw: String?,
        inputFmt: java.text.SimpleDateFormat,
        outputFmt: java.text.SimpleDateFormat
    ): String {
        if (raw.isNullOrBlank()) return "-"
        return try {
            inputFmt.parse(raw)?.let { outputFmt.format(it) } ?: raw
        } catch (_: Exception) {
            raw
        }
    }

    private fun historyStatusLabel(status: String?): String = when (status?.lowercase()) {
        "checked_out" -> "Selesai"
        "checked_in" -> "Bertugas"
        "late" -> "Terlambat"
        "absent" -> "Alpha"
        null, "" -> "-"
        else -> status.replaceFirstChar { it.uppercase() }
    }

    private fun renderAttendanceUI(data: com.genieacs.client.data.model.DsBillingAttendanceTodayData?) {
        val safeData = data ?: com.genieacs.client.data.model.DsBillingAttendanceTodayData()
        val att = safeData.attendance
        val brandPurple = ContextCompat.getColor(this, R.color.brand_purple)
        val disabledBg = ContextCompat.getColor(this, R.color.btn_disabled_bg)
        val disabledText = ContextCompat.getColor(this, R.color.btn_disabled_text)
        val white = Color.WHITE

        val textPrimary = ContextCompat.getColor(this, R.color.genie_text_primary)
        val textSecondary = ContextCompat.getColor(this, R.color.genie_text_secondary)

        if (safeData.is_active_shift) {
            // STATE B: SUDAH ABSEN MASUK, SEDANG BERTUGAS
            binding.ivStatusIcon.setImageResource(R.drawable.ic_check_circle)
            binding.tvStatusTitle.text = "Sudah Absen"
            binding.tvStatusTitle.setTextColor(textPrimary)
            binding.tvStatusTime.text = "Masuk: ${att?.checked_in_time ?: '-'} WIB"

            // Absen Masuk Button (Disabled)
            binding.btnAbsenMasuk.isEnabled = false
            binding.btnAbsenMasuk.backgroundTintList = ColorStateList.valueOf(disabledBg)
            binding.btnAbsenMasuk.setTextColor(disabledText)
            binding.btnAbsenMasuk.elevation = 0f

            // Absen Pulang Button (Active Purple)
            binding.btnAbsenPulang.isEnabled = true
            binding.btnAbsenPulang.backgroundTintList = ColorStateList.valueOf(brandPurple)
            binding.btnAbsenPulang.setTextColor(white)
            binding.btnAbsenPulang.elevation = 6f

            // Timeline Items
            binding.ivTimelineInIcon.setImageResource(R.drawable.ic_check_circle)
            binding.tvTimelineInTime.text = "${att?.checked_in_time ?: '-'} WIB"
            binding.tvTimelineInNote.text = if (!att?.notes.isNullOrEmpty()) att.notes else "Shift telah dimulai"

            binding.ivTimelineOutIcon.setImageResource(R.drawable.ic_pending_circle)
            binding.tvTimelineOutTime.text = "Belum absen"
            binding.tvTimelineOutNote.text = "Shift operasional sedang berjalan"

        } else if (safeData.has_checked_out) {
            // STATE C: SHIFT SELESAI
            binding.ivStatusIcon.setImageResource(R.drawable.ic_check_circle)
            binding.tvStatusTitle.text = "Shift Selesai"
            binding.tvStatusTitle.setTextColor(textPrimary)
            binding.tvStatusTime.text = "Masuk: ${att?.checked_in_time ?: '-'} · Pulang: ${att?.checked_out_time ?: '-'} WIB"

            // Both buttons disabled
            binding.btnAbsenMasuk.isEnabled = false
            binding.btnAbsenMasuk.backgroundTintList = ColorStateList.valueOf(disabledBg)
            binding.btnAbsenMasuk.setTextColor(disabledText)
            binding.btnAbsenMasuk.elevation = 0f

            binding.btnAbsenPulang.isEnabled = false
            binding.btnAbsenPulang.backgroundTintList = ColorStateList.valueOf(disabledBg)
            binding.btnAbsenPulang.setTextColor(disabledText)
            binding.btnAbsenPulang.elevation = 0f

            // Timeline Items
            binding.ivTimelineInIcon.setImageResource(R.drawable.ic_check_circle)
            binding.tvTimelineInTime.text = "${att?.checked_in_time ?: '-'} WIB"
            binding.tvTimelineInNote.text = if (!att?.notes.isNullOrEmpty()) att.notes else "Dinas tercatat"

            binding.ivTimelineOutIcon.setImageResource(R.drawable.ic_check_circle)
            binding.tvTimelineOutTime.text = "${att?.checked_out_time ?: '-'} WIB"
            binding.tvTimelineOutNote.text = "Selesai dinas harian dsBilling"

        } else {
            // STATE A: BELUM ABSEN MASUK
            binding.ivStatusIcon.setImageResource(R.drawable.ic_pending_circle)
            binding.tvStatusTitle.text = "Belum Absen Masuk"
            binding.tvStatusTitle.setTextColor(textSecondary)
            binding.tvStatusTime.text = "Masuk: --:-- WIB"

            // Absen Masuk Button (Active Purple)
            binding.btnAbsenMasuk.isEnabled = true
            binding.btnAbsenMasuk.backgroundTintList = ColorStateList.valueOf(brandPurple)
            binding.btnAbsenMasuk.setTextColor(white)
            binding.btnAbsenMasuk.elevation = 6f

            // Absen Pulang Button (Disabled)
            binding.btnAbsenPulang.isEnabled = false
            binding.btnAbsenPulang.backgroundTintList = ColorStateList.valueOf(disabledBg)
            binding.btnAbsenPulang.setTextColor(disabledText)
            binding.btnAbsenPulang.elevation = 0f

            // Timeline Items
            binding.ivTimelineInIcon.setImageResource(R.drawable.ic_pending_circle)
            binding.tvTimelineInTime.text = "--:-- WIB"
            binding.tvTimelineInNote.text = "Belum absen masuk hari ini"

            binding.ivTimelineOutIcon.setImageResource(R.drawable.ic_pending_circle)
            binding.tvTimelineOutTime.text = "Belum absen"
            binding.tvTimelineOutNote.text = "Shift operasional belum dimulai"
        }
    }

    private fun executeCheckIn() {
        val notes = binding.etAttendanceNotes.text?.toString()?.trim()
        val isField = binding.switchFieldAssignment.isChecked

        binding.progressBar.visibility = View.VISIBLE
        binding.btnAbsenMasuk.isEnabled = false

        lifecycleScope.launch {
            val res = api.checkInAttendance(
                lat = currentLat,
                lng = currentLng,
                notes = if (notes.isNullOrEmpty()) "Absen Masuk Mobile dsBilling" else notes,
                isField = isField
            )
            binding.progressBar.visibility = View.GONE
            binding.btnAbsenMasuk.isEnabled = true

            res.onSuccess { msg ->
                Toast.makeText(this@AttendanceActivity, "✅ $msg", Toast.LENGTH_LONG).show()
                loadAttendanceData()
            }.onFailure { err ->
                Toast.makeText(this@AttendanceActivity, "Check-In Gagal: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun executeCheckOut() {
        val notes = binding.etAttendanceNotes.text?.toString()?.trim()

        binding.progressBar.visibility = View.VISIBLE
        binding.btnAbsenPulang.isEnabled = false

        lifecycleScope.launch {
            val res = api.checkOutAttendance(
                lat = currentLat,
                lng = currentLng,
                notes = if (notes.isNullOrEmpty()) "Shift Selesai via Mobile" else notes
            )
            binding.progressBar.visibility = View.GONE
            binding.btnAbsenPulang.isEnabled = true

            res.onSuccess { msg ->
                Toast.makeText(this@AttendanceActivity, "🚪 $msg", Toast.LENGTH_LONG).show()
                loadAttendanceData()
            }.onFailure { err ->
                Toast.makeText(this@AttendanceActivity, "Check-Out Gagal: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        removeLocationUpdates()
        try {
            if (isWebViewAvailable) {
                webViewMap?.destroy()
                webViewMap = null
            }
        } catch (_: Throwable) {}
    }
}
