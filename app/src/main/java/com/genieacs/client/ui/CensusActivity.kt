package com.genieacs.client.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.model.DsBillingCustomerItem
import com.genieacs.client.data.model.DsBillingOdp
import com.genieacs.client.data.model.DsBillingOlt
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityCensusBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanIntentResult
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.launch

class CensusActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCensusBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService

    private var customerList: List<DsBillingCustomerItem> = emptyList()
    private var oltList: List<DsBillingOlt> = emptyList()
    private var odpList: List<DsBillingOdp> = emptyList()

    private var selectedCustomer: DsBillingCustomerItem? = null
    private var selectedOlt: DsBillingOlt? = null
    private var selectedOdp: DsBillingOdp? = null

    private var currentLat: Double? = null
    private var currentLng: Double? = null
    private var transactionId: String = "SENSUS-" + java.util.UUID.randomUUID().toString()

    private val barcodeLauncher = registerForActivityResult(ScanContract()) { result: ScanIntentResult ->
        val scanned = result.contents?.trim()
        if (!scanned.isNullOrBlank()) {
            binding.etCensusSn.setText(scanned.uppercase())
            Toast.makeText(this, "SN ONT terbaca: ${scanned.uppercase()}", Toast.LENGTH_SHORT).show()
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            launchScanner()
        } else {
            Toast.makeText(this, "Izin kamera diperlukan untuk memindai barcode ONT", Toast.LENGTH_SHORT).show()
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
        if (fineGranted || coarseGranted) {
            captureCurrentGpsLocation()
        } else {
            Toast.makeText(this, "Izin lokasi diperlukan untuk merekam posisi GPS rumah pelanggan", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCensusBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupToolbar()
        setupFormControls()
        loadDropdownData()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnThemeToggle.setOnClickListener {
            val newTheme = if (prefs.themeMode == AppPreferences.THEME_DARK) AppPreferences.THEME_LIGHT else AppPreferences.THEME_DARK
            prefs.themeMode = newTheme
            com.genieacs.client.GenieAcsApp.applyTheme(newTheme)
        }
    }

    private fun setupFormControls() {
        binding.btnScanCamera.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                launchScanner()
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }

        binding.btnGetGps.setOnClickListener {
            val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (hasFine || hasCoarse) {
                captureCurrentGpsLocation()
            } else {
                locationPermissionLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            }
        }

        binding.btnSubmitCensus.setOnClickListener {
            validateAndSubmitCensus()
        }
    }

    private var customerSearchJob: kotlinx.coroutines.Job? = null
    private var isSelectingCustomer = false

    private fun formatCustomerDisplay(c: DsBillingCustomerItem): String {
        val name = c.name?.takeIf { it.isNotBlank() } ?: "Pelanggan #${c.id}"
        val code = c.code ?: "PLG"
        return "$name ($code)"
    }

    private fun updateCustomerAutoComplete(list: List<DsBillingCustomerItem>) {
        val names = list.map { formatCustomerDisplay(it) }
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, names)
        binding.autoCustomer.setAdapter(adapter)
        binding.autoCustomer.threshold = 1

        binding.autoCustomer.setOnItemClickListener { parent, _, position: Int, _ ->
            isSelectingCustomer = true
            val clickedLabel = parent.getItemAtPosition(position) as? String
            val matched = customerList.firstOrNull { formatCustomerDisplay(it) == clickedLabel }
                ?: if (position in list.indices) list[position] else null
            selectedCustomer = matched
        }

        binding.autoCustomer.setOnClickListener {
            if (binding.autoCustomer.text.isNullOrBlank() && list.isNotEmpty()) {
                binding.autoCustomer.showDropDown()
            }
        }
    }

    private fun loadDropdownData() {
        binding.progressBarCensus.visibility = View.VISIBLE

        lifecycleScope.launch {
            // 1. Load Customers with AutoComplete
            val custRes = api.getCustomers()
            custRes.onSuccess { list ->
                customerList = list
                updateCustomerAutoComplete(list)
            }.onFailure { err ->
                Toast.makeText(this@CensusActivity, "Gagal memuat pelanggan: ${err.message}", Toast.LENGTH_LONG).show()
            }

            // Setup dynamic search for Customer AutoComplete
            binding.autoCustomer.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (isSelectingCustomer) {
                        isSelectingCustomer = false
                        return
                    }

                    val query = s?.toString()?.trim().orEmpty()
                    val matched = customerList.firstOrNull {
                        val label = formatCustomerDisplay(it)
                        label.equals(query, ignoreCase = true) || (it.name != null && it.name.equals(query, ignoreCase = true))
                    }
                    selectedCustomer = matched

                    if (query.length >= 2 && matched == null) {
                        customerSearchJob?.cancel()
                        customerSearchJob = lifecycleScope.launch {
                            kotlinx.coroutines.delay(400)
                            val res = api.getCustomers(search = query)
                            res.onSuccess { remoteList ->
                                if (remoteList.isNotEmpty()) {
                                    customerList = remoteList
                                    updateCustomerAutoComplete(remoteList)
                                }
                            }
                        }
                    }
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })

            // 2. Load OLTs
            val oltRes = api.getOlts()
            oltRes.onSuccess { list ->
                val activeList = list.filter { it.status.equals("active", true) || (it.status.isNullOrBlank() && !it.name.contains("hapus", true)) }
                oltList = activeList
                val names = mutableListOf<String>()
                if (activeList.isEmpty()) {
                    names.add("-- Belum Ada OLT Aktif --")
                } else {
                    names.add("-- OLT (${activeList.size}) --")
                    names.addAll(activeList.map { "${it.name} (${it.code ?: it.ip_address})" })
                }
                val adapter = ArrayAdapter(this@CensusActivity, R.layout.item_spinner_olt, names).apply {
                    setDropDownViewResource(R.layout.item_spinner_olt_dropdown)
                }
                binding.spinnerOlt.adapter = adapter
                binding.spinnerOlt.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        selectedOlt = if (position > 0 && position <= oltList.size) oltList[position - 1] else null
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) { selectedOlt = null }
                }
                if (oltList.size == 1) {
                    binding.spinnerOlt.setSelection(1)
                    selectedOlt = oltList[0]
                }
            }

            // 3. Load ODPs (Optical Distribution Points)
            val odpRes = api.getOdps()
            binding.progressBarCensus.visibility = View.GONE
            odpRes.onSuccess { list ->
                odpList = list
                val names = mutableListOf<String>()
                if (list.isEmpty()) {
                    names.add("-- Belum Ada ODP --")
                } else {
                    names.add("-- Pilih ODP (${list.size}) --")
                    names.addAll(list.map { "${it.name} (${it.code})" })
                }
                val adapter = ArrayAdapter(this@CensusActivity, R.layout.item_spinner_olt, names).apply {
                    setDropDownViewResource(R.layout.item_spinner_olt_dropdown)
                }
                binding.spinnerOdp.adapter = adapter
                binding.spinnerOdp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        selectedOdp = if (position > 0 && position <= odpList.size) odpList[position - 1] else null
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) { selectedOdp = null }
                }
            }
        }
    }

    private fun launchScanner() {
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.ALL_CODE_TYPES)
            setPrompt("Arahkan kamera ke Barcode / QR Code SN Modem Pelanggan")
            setCameraId(0)
            setBeepEnabled(true)
            setBarcodeImageEnabled(false)
            setOrientationLocked(false)
        }
        try {
            barcodeLauncher.launch(options)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuka kamera: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun captureCurrentGpsLocation() {
        try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val locGps: Location? = try { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) } catch (_: SecurityException) { null }
            val locNet: Location? = try { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) } catch (_: SecurityException) { null }

            val bestLoc = locGps ?: locNet
            if (bestLoc != null) {
                currentLat = bestLoc.latitude
                currentLng = bestLoc.longitude
                val formatted = String.format(java.util.Locale.US, "%.6f, %.6f", bestLoc.latitude, bestLoc.longitude)
                binding.etGpsCoords.setText(formatted)
                Toast.makeText(this, "Koordinat GPS berhasil terekam", Toast.LENGTH_SHORT).show()
            } else {
                binding.etGpsCoords.setText("GPS Tidak Terdeteksi")
                Toast.makeText(this, "Nyalakan GPS HP Anda untuk mengambil koordinat presisi", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal mengambil lokasi: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun validateAndSubmitCensus() {
        val customer = selectedCustomer
        val typedCustomerName = binding.autoCustomer.text?.toString()?.trim().orEmpty()
        val olt = selectedOlt
        val odp = selectedOdp
        val ponPortStr = binding.etPonPort.text?.toString()?.trim().orEmpty()
        val sn = binding.etCensusSn.text?.toString()?.trim()?.uppercase().orEmpty()

        if (olt == null) {
            Toast.makeText(this, "Silakan pilih OLT wilayah terlebih dahulu.", Toast.LENGTH_SHORT).show()
            return
        }

        if (odp == null) {
            Toast.makeText(this, "Silakan pilih ODP jalur terlebih dahulu.", Toast.LENGTH_SHORT).show()
            return
        }

        if (sn.isBlank()) {
            binding.etCensusSn.error = "Scan / ketik Serial Number ONT wajib diisi"
            binding.etCensusSn.requestFocus()
            return
        }

        val displayName: String = when {
            !customer?.name.isNullOrBlank() -> customer!!.name
            typedCustomerName.isNotBlank() -> "Titip ONU - $typedCustomerName"
            else -> "Titip ONU (Tanpa Langganan)"
        }

        val ponPort = ponPortStr.toIntOrNull() ?: 1

        MaterialAlertDialogBuilder(this)
            .setTitle("Konfirmasi Pendataan Sensus ONU")
            .setMessage("Apakah Anda yakin ingin memetakan ONU online ini:\n\n• Pemilik / Rumah: $displayName\n• OLT: ${olt.name} (PON Port $ponPort)\n• ODP: ${odp?.name ?: "Standar"}\n• Serial Number ONT: $sn\n• Lokasi GPS: ${if (currentLat != null) "$currentLat, $currentLng" else "Tanpa Koordinat"}\n\nPendataan perangkat akan disimpan ke sistem tanpa memerlukan paket berlangganan bulanan.")
            .setPositiveButton("Simpan Pendataan") { _, _ ->
                executeSubmitCensus(customer, displayName, olt, ponPort, odp, sn)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun executeSubmitCensus(
        customer: DsBillingCustomerItem?,
        displayName: String,
        olt: DsBillingOlt,
        ponPort: Int,
        odp: DsBillingOdp?,
        sn: String
    ) {
        binding.btnSubmitCensus.isEnabled = false
        binding.progressBarCensus.visibility = View.VISIBLE

        lifecycleScope.launch {
            val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val isTitipan = customer == null
            val res = api.sensusOnt(
                serialNumber = sn,
                oltId = olt.id,
                ponPort = ponPort,
                odpId = odp?.id ?: 0L,
                customerId = customer?.id,
                isTitipan = isTitipan,
                titipanName = if (isTitipan) displayName else null,
                latitude = currentLat,
                longitude = currentLng,
                transactionId = transactionId
            )
            binding.progressBarCensus.visibility = View.GONE
            binding.btnSubmitCensus.isEnabled = true

            res.onSuccess { resultMsg ->
                transactionId = "SENSUS-" + java.util.UUID.randomUUID().toString()
                MaterialAlertDialogBuilder(this@CensusActivity)
                    .setTitle("Pendataan Sensus Berhasil")
                    .setMessage("Modem ONT SN '$sn' ($displayName) berhasil terdata di sistem.\n\n$resultMsg")
                    .setPositiveButton("Selesai") { _, _ ->
                        finish()
                    }
                    .setCancelable(false)
                    .show()
            }.onFailure { err ->
                MaterialAlertDialogBuilder(this@CensusActivity)
                    .setTitle("Gagal Menyimpan Pendataan")
                    .setMessage(err.message ?: "Terjadi kesalahan saat mendata pelanggan lama.")
                    .setPositiveButton("Tutup", null)
                    .show()
            }
        }
    }
}
