package com.genieacs.client.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.model.DeviceItem
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.network.GenieAcsNbiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityNetworkMapBinding
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NetworkMapActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNetworkMapBinding
    private lateinit var prefs: AppPreferences
    private lateinit var nbiService: GenieAcsNbiService
    private val gson = Gson()

    private var devicesList = listOf<DeviceItem>()
    private var isMapLoaded = false
    private var pendingFocusDeviceId: String? = null
    private var locationListener: LocationListener? = null
    private var latestGpsLocation: Location? = null
    private var tempPhotoFile: java.io.File? = null
    private var onPhotoCapturedCallback: ((java.io.File) -> Unit)? = null

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success && tempPhotoFile != null && tempPhotoFile!!.exists()) {
            onPhotoCapturedCallback?.invoke(tempPhotoFile!!)
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
        if (fineGranted || coarseGranted) {
            fetchGpsLocation()
        } else {
            Toast.makeText(this, "Izin lokasi diperlukan untuk navigasi GPS", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNetworkMapBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val statusBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            v.setPadding(0, statusBars.top, 0, 0)
            insets
        }

        prefs = AppPreferences(this)
        nbiService = GenieAcsNbiService(prefs.dsBillingUrl, authToken = prefs.dsBillingToken)

        pendingFocusDeviceId = intent.getStringExtra(EXTRA_FOCUS_DEVICE_ID)

        setupToolbar()
        setupWebView()
        loadDevices()
        checkLocationPermissionAndFetch()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnRefreshMap.setOnClickListener {
            loadDevices()
        }

        setupBottomNavigation()
    }

    private fun setupBottomNavigation() {
        binding.bottomNavigation.selectedItemId = R.id.nav_map
        binding.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> {
                    startActivity(Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    })
                    finish()
                    true
                }
                R.id.nav_devices -> {
                    startActivity(Intent(this, DeviceActivity::class.java))
                    finish()
                    true
                }
                R.id.nav_map -> true
                R.id.nav_settings -> {
                    startActivity(Intent(this, SettingsActivity::class.java))
                    finish()
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        binding.webViewMap.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.setGeolocationEnabled(true)
            settings.allowFileAccess = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true

            webChromeClient = object : WebChromeClient() {
                override fun onGeolocationPermissionsShowPrompt(
                    origin: String?,
                    callback: GeolocationPermissions.Callback?
                ) {
                    callback?.invoke(origin, true, false)
                }
            }

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    isMapLoaded = true
                    val baseUrl = prefs.dsBillingUrl.trimEnd('/')
                    view?.evaluateJavascript("window.backendBaseUrl = '$baseUrl';", null)
                    pushDevicesToMap()
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    val uriStr = uri.toString()

                    // Jangan pernah izinkan navigasi WebView internal ke URL data base64 atau storage lokal palsu
                    if (uriStr.startsWith("file:///storage/") || uriStr.startsWith("data:") || uriStr.contains("data:image/")) {
                        return true
                    }

                    if (uriStr.startsWith("http://") || uriStr.startsWith("https://")) {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, uri))
                        } catch (_: Exception) {}
                        return true
                    }
                    return false
                }
            }

            addJavascriptInterface(WebAppInterface(), "AndroidBridge")
            loadUrl("file:///android_asset/map/peta.html")
        }
    }

    private fun loadDevices() {
        binding.progressBar.visibility = View.VISIBLE
        binding.tvMapStatus.text = "Mengambil data jaringan..."

        lifecycleScope.launch {
            val dsBillingApi = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val dbDevicesRes = dsBillingApi.searchDevices()
            val dbOnus = dbDevicesRes.getOrNull().orEmpty()
            val custRes = dsBillingApi.getCustomers()
            val customers = custRes.getOrNull().orEmpty()

            // Index database coordinates and real optical power
            val onuBySn = dbOnus.associateBy { it.serial_number.uppercase().trim() }
            val custByUsername = customers.filter { !it.service?.username.isNullOrBlank() }
                .associateBy { it.service!!.username!!.lowercase().trim() }
            val custByName = customers.filter { !it.name.isNullOrBlank() }
                .associateBy { it.name!!.lowercase().trim() }

            val result = nbiService.getDevices()
            val rawList = result.getOrNull().orEmpty()

            val list = if (rawList.isNotEmpty()) {
                // Enrich GenieACS devices with database coordinates & real OLT telemetry if missing
                rawList.map { dev ->
                    val cleanSn = dev.serialNumber.uppercase().trim()
                    val snShort = if (cleanSn.contains("-")) cleanSn.substringAfterLast("-") else cleanSn
                    val matchedOnu = onuBySn[cleanSn] ?: onuBySn[snShort]

                    val cleanUser = dev.pppoeUsername.lowercase().trim()
                    val matchedCust = if (cleanUser.isNotBlank() && cleanUser != "-") {
                        custByUsername[cleanUser]
                    } else {
                        dev.customerName?.lowercase()?.trim()?.let { custByName[it] }
                    }

                    val resolvedLat = dev.lat 
                        ?: matchedCust?.latitude 
                        ?: dev.tags.firstOrNull { it.startsWith("geo:") }?.substringAfter("geo:")?.substringBefore(",")?.toDoubleOrNull()
                    val resolvedLng = dev.lng 
                        ?: matchedCust?.longitude 
                        ?: dev.tags.firstOrNull { it.startsWith("geo:") }?.substringAfter(",")?.toDoubleOrNull()
                    val resolvedOdp = dev.odpName 
                        ?: matchedOnu?.odp_name 
                        ?: dev.tags.firstOrNull { it.startsWith("odp:") }?.substringAfter("odp:")

                    val resolvedRx = dev.rxPower ?: matchedOnu?.rx_power_dbm

                    dev.copy(
                        lat = resolvedLat,
                        lng = resolvedLng,
                        odpName = resolvedOdp,
                        rxPower = resolvedRx,
                        customerName = dev.customerName ?: matchedCust?.name ?: matchedOnu?.customer_name
                    )
                }
            } else if (dbOnus.isNotEmpty()) {
                // Primary database fallback: Real OLT ONUs from dsBilling
                dbOnus.map { onu ->
                    val cleanUser = onu.pppoe_username.orEmpty().lowercase().trim()
                    val matchedCust = if (cleanUser.isNotBlank() && cleanUser != "-") {
                        custByUsername[cleanUser]
                    } else {
                        onu.customer_name?.lowercase()?.trim()?.let { custByName[it] }
                    }
                    val isOnline = onu.status_label.equals("ONLINE", true) || onu.status.equals("online", true)

                    DeviceItem(
                        id = onu.serial_number,
                        serialNumber = onu.serial_number,
                        productClass = onu.model ?: "Modem ONU",
                        manufacturer = onu.name ?: "ONT",
                        pppoeUsername = onu.pppoe_username ?: "-",
                        customerName = onu.customer_name ?: matchedCust?.name ?: "Belum Terikat",
                        ssid = onu.wifi_ssid ?: "Wi-Fi",
                        rxPower = onu.rx_power_dbm,
                        lastInform = onu.last_seen_at ?: "Aktif",
                        isOnline = isOnline,
                        odpName = onu.odp_name,
                        onuId = onu.id,
                        statusLabel = onu.status_label ?: if (isOnline) "ONLINE" else "OFFLINE",
                        macAddress = onu.mac_address,
                        ipAddress = onu.ip_address,
                        oltPon = onu.olt_pon ?: "${onu.olt_name ?: "OLT"} / PON ${onu.pon_port_number ?: "-"}",
                        branchName = onu.branch_name ?: "Cabang",
                        txPower = onu.tx_power_dbm,
                        rxTxPowerFormatted = onu.rx_tx_power,
                        oltId = onu.olt_id,
                        oltName = onu.olt_name,
                        lat = matchedCust?.latitude,
                        lng = matchedCust?.longitude
                    )
                }
            } else {
                // Secondary fallback: Customers
                customers.map { c ->
                    val isOnline = c.status.equals("active", true) || c.status.equals("online", true)
                    DeviceItem(
                        id = "cust-${c.id}",
                        serialNumber = c.service?.onu_serial ?: "ONU-${c.code ?: c.id}",
                        productClass = c.service?.profile_name ?: "Modem Fiber",
                        manufacturer = "ONT",
                        pppoeUsername = c.service?.username ?: c.name.orEmpty(),
                        customerName = c.name,
                        ssid = "Wi-Fi ${c.name?.split(" ")?.firstOrNull() ?: ""}",
                        rxPower = null,
                        lastInform = null,
                        isOnline = isOnline,
                        tags = listOf("dsBilling", if (isOnline) "online" else "offline"),
                        lat = c.latitude,
                        lng = c.longitude,
                        odpName = "ODP"
                    )
                }
            }

            binding.progressBar.visibility = View.GONE
            devicesList = list
            val mappedCount = list.count { it.isMapped }
            binding.tvMapStatus.text = "Total Node: ${list.size} | Terpetakan: $mappedCount"
            binding.tvMapFloatingDetails.text = "Online • ${list.count { it.isOnline }} Pelanggan"

            // Load Unified Topology (OLT, ODC, Closures, ODPs, ONUs)
            val topoRes = dsBillingApi.getNetworkTopology()
            if (topoRes.isSuccess && topoRes.getOrNull() != null) {
                val topoJson = topoRes.getOrNull().toString()
                binding.webViewMap.post {
                    binding.webViewMap.evaluateJavascript("javascript:renderUnifiedTopology($topoJson);", null)
                }
            }

            if (isMapLoaded) {
                pushDevicesToMap()
            }
        }
    }

    private fun pushDevicesToMap() {
        val json = gson.toJson(devicesList)
        val js = "javascript:renderMapDevices($json);"
        binding.webViewMap.post {
            binding.webViewMap.evaluateJavascript(js) {
                // If requested to focus on a specific device
                pendingFocusDeviceId?.let { devId ->
                    binding.webViewMap.postDelayed({
                        binding.webViewMap.evaluateJavascript("javascript:focusDevice('$devId');", null)
                    }, 400)
                    pendingFocusDeviceId = null
                }
            }
        }
    }

    private fun checkLocationPermissionAndFetch() {
        val fineGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        if (fineGranted || coarseGranted) {
            fetchGpsLocation()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun fetchGpsLocation() {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = lm.getProviders(true)
        var bestLocation: Location? = null

        for (provider in providers) {
            val l = lm.getLastKnownLocation(provider) ?: continue
            if (bestLocation == null || l.accuracy < bestLocation.accuracy) {
                bestLocation = l
            }
        }

        if (bestLocation != null) {
            latestGpsLocation = bestLocation
            sendGpsToMap(bestLocation.latitude, bestLocation.longitude, bestLocation.accuracy)
        }

        // Also register continuous listener to update accuracy
        removeGpsUpdates()
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                latestGpsLocation = loc
                sendGpsToMap(loc.latitude, loc.longitude, loc.accuracy)
            }
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        locationListener = listener

        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 5f, listener)
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 5f, listener)
            }
        } catch (_: Exception) {}
    }

    private fun removeGpsUpdates() {
        locationListener?.let { listener ->
            try {
                val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
                lm.removeUpdates(listener)
            } catch (_: Exception) {}
            locationListener = null
        }
    }

    override fun onPause() {
        super.onPause()
        removeGpsUpdates()
    }

    override fun onDestroy() {
        removeGpsUpdates()
        super.onDestroy()
    }

    private fun sendGpsToMap(lat: Double, lng: Double, accuracy: Float = 15f) {
        binding.webViewMap.post {
            binding.webViewMap.evaluateJavascript("javascript:setCurrentGpsLocation($lat, $lng, $accuracy);", null)
        }
    }

    inner class WebAppInterface {

        @JavascriptInterface
        fun requestGps() {
            runOnUiThread {
                checkLocationPermissionAndFetch()
            }
        }

        @JavascriptInterface
        fun openGoogleMapsRoute(lat: Double, lng: Double, label: String) {
            runOnUiThread {
                try {
                    val uri = Uri.parse("google.navigation:q=$lat,$lng")
                    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                        setPackage("com.google.android.apps.maps")
                    }
                    if (intent.resolveActivity(packageManager) != null) {
                        startActivity(intent)
                    } else {
                        // Fallback browser Google Maps
                        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$lat,$lng"))
                        startActivity(webIntent)
                    }
                } catch (e: Exception) {
                    Toast.makeText(this@NetworkMapActivity, "Gagal membuka Google Maps", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun openDeviceDetail(deviceId: String) {
            runOnUiThread {
                val dev = devicesList.find { it.id == deviceId }
                val intent = Intent(this@NetworkMapActivity, DeviceDetailActivity::class.java).apply {
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_ID, deviceId)
                    putExtra(DeviceDetailActivity.EXTRA_DEVICE_MODEL, dev?.productClass ?: "Modem")
                }
                startActivity(intent)
            }
        }

        @JavascriptInterface
        fun saveDeviceLocation(deviceId: String, lat: Double, lng: Double, odpName: String, odpLat: Double, odpLng: Double) {
            runOnUiThread {
                val dev = devicesList.find { it.id == deviceId }
                val currentTags = dev?.tags ?: emptyList()
                val cleanOdp = if (odpName.isNotBlank()) odpName else null
                val cleanOdpLat = if (odpLat != 0.0) odpLat else null
                val cleanOdpLng = if (odpLng != 0.0) odpLng else null

                binding.progressBar.visibility = View.VISIBLE
                binding.tvMapStatus.text = "Menyimpan titik lokasi ke sistem..."

                lifecycleScope.launch {
                    // 1. Simpan permanen ke database dsBilling (SSOT)
                    val dsBillingApi = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                    val backendRes = dsBillingApi.updateDeviceLocation(
                        deviceId = deviceId,
                        latitude = lat,
                        longitude = lng,
                        odpName = cleanOdp
                    )

                    // 2. Sinkronkan juga tag lokasi ke GenieACS NBI
                    val res = nbiService.saveDeviceLocation(
                        deviceId = deviceId,
                        currentTags = currentTags,
                        lat = lat,
                        lng = lng,
                        odpName = cleanOdp,
                        odpLat = cleanOdpLat,
                        odpLng = cleanOdpLng
                    )
                    binding.progressBar.visibility = View.GONE

                    if (backendRes.isSuccess || res.isSuccess) {
                        Toast.makeText(this@NetworkMapActivity, "Titik lokasi pelanggan berhasil disimpan ke database!", Toast.LENGTH_SHORT).show()
                        loadDevices() // Refresh data
                    } else {
                        val errMsg = backendRes.exceptionOrNull()?.message ?: res.exceptionOrNull()?.localizedMessage ?: "Gagal menyimpan"
                        Toast.makeText(this@NetworkMapActivity, "Gagal menyimpan: $errMsg", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        @JavascriptInterface
        fun editNode(type: String, id: Int) {
            runOnUiThread {
                showEditNodeDialog(type, id)
            }
        }

        @JavascriptInterface
        fun summonDevice(deviceId: String) {
            runOnUiThread {
                val dev = devicesList.find { it.id == deviceId }
                val devLabel = dev?.pppoeUsername ?: dev?.serialNumber ?: deviceId
                Toast.makeText(this@NetworkMapActivity, "⚡ Mengirim Summon ke $devLabel...", Toast.LENGTH_SHORT).show()
                binding.progressBar.visibility = View.VISIBLE
                lifecycleScope.launch {
                    val res = nbiService.summonDevice(deviceId)
                    res.onSuccess {
                        delay(2500)
                        loadDevices()
                        Toast.makeText(this@NetworkMapActivity, "Data $devLabel berhasil diperbarui!", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        binding.progressBar.visibility = View.GONE
                        Toast.makeText(this@NetworkMapActivity, "Gagal summon: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        @JavascriptInterface
        fun openAddNodeDialog(lat: Double, lng: Double) {
            runOnUiThread {
                showAddNodeDialog(lat, lng)
            }
        }

        @JavascriptInterface
        fun captureNodePhoto(type: String, id: Int) {
            runOnUiThread {
                this@NetworkMapActivity.captureNodePhoto(type, id)
            }
        }

        @JavascriptInterface
        fun removeDeviceLocation(deviceId: String) {
            runOnUiThread {
                val dev = devicesList.find { it.id == deviceId }
                val currentTags = dev?.tags ?: emptyList()

                binding.progressBar.visibility = View.VISIBLE
                lifecycleScope.launch {
                    val res = nbiService.removeDeviceLocation(deviceId, currentTags)
                    binding.progressBar.visibility = View.GONE

                    res.onSuccess {
                        Toast.makeText(this@NetworkMapActivity, "Titik lokasi dihapus", Toast.LENGTH_SHORT).show()
                        loadDevices()
                    }.onFailure { err ->
                        Toast.makeText(this@NetworkMapActivity, "Gagal menghapus: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun showAddNodeDialog(targetLat: Double?, targetLng: Double?) {
        val dialogBinding = com.genieacs.client.databinding.DialogAddNetworkNodeBinding.inflate(layoutInflater)
        val lat = targetLat ?: latestGpsLocation?.latitude ?: -6.2088
        val lng = targetLng ?: latestGpsLocation?.longitude ?: 106.8456

        dialogBinding.etNodeLat.setText(String.format(java.util.Locale.US, "%.6f", lat))
        dialogBinding.etNodeLng.setText(String.format(java.util.Locale.US, "%.6f", lng))

        val randomId = (1000..9999).random()
        dialogBinding.etNodeCode.setText("ODP-$randomId")
        dialogBinding.etNodeName.setText("ODP $randomId")

        dialogBinding.rgNodeType.setOnCheckedChangeListener { _, checkedId ->
            when (checkedId) {
                com.genieacs.client.R.id.rbClosure -> {
                    dialogBinding.tilClosureType.visibility = View.VISIBLE
                    dialogBinding.etNodeCode.setText("JC-$randomId")
                    dialogBinding.etNodeName.setText("Closure $randomId")
                    dialogBinding.etNodePortCount.setText("24")
                }
                com.genieacs.client.R.id.rbOdc -> {
                    dialogBinding.tilClosureType.visibility = View.GONE
                    dialogBinding.etNodeCode.setText("ODC-$randomId")
                    dialogBinding.etNodeName.setText("ODC $randomId")
                    dialogBinding.etNodePortCount.setText("48")
                }
                com.genieacs.client.R.id.rbOlt -> {
                    dialogBinding.tilClosureType.visibility = View.GONE
                    dialogBinding.etNodeCode.setText("OLT-$randomId")
                    dialogBinding.etNodeName.setText("OLT $randomId")
                    dialogBinding.etNodePortCount.setText("8")
                }
                else -> {
                    dialogBinding.tilClosureType.visibility = View.GONE
                    dialogBinding.etNodeCode.setText("ODP-$randomId")
                    dialogBinding.etNodeName.setText("ODP $randomId")
                    dialogBinding.etNodePortCount.setText("8")
                }
            }
        }

        var capturedFile: java.io.File? = null

        dialogBinding.btnTakePhoto.setOnClickListener {
            try {
                val f = java.io.File.createTempFile("node_photo_", ".jpg", cacheDir)
                tempPhotoFile = f
                val photoUri = androidx.core.content.FileProvider.getUriForFile(
                    this,
                    "$packageName.fileprovider",
                    f
                )
                onPhotoCapturedCallback = { savedFile ->
                    capturedFile = savedFile
                    dialogBinding.tvPhotoStatus.text = "Foto siap: ${savedFile.name}"
                    dialogBinding.tvPhotoStatus.setTextColor(android.graphics.Color.parseColor("#059669"))
                    dialogBinding.ivNodePreview.visibility = View.VISIBLE
                    dialogBinding.ivNodePreview.setImageURI(android.net.Uri.fromFile(savedFile))
                }
                cameraLauncher.launch(photoUri)
            } catch (e: Exception) {
                Toast.makeText(this, "Gagal membuka kamera: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .setPositiveButton("Simpan Titik", null)
            .setNegativeButton("Batal", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val type = when {
                    dialogBinding.rbClosure.isChecked -> "closure"
                    dialogBinding.rbOdc.isChecked -> "odc"
                    dialogBinding.rbOlt.isChecked -> "olt"
                    else -> "odp"
                }
                val code = dialogBinding.etNodeCode.text.toString().trim()
                val name = dialogBinding.etNodeName.text.toString().trim()
                val portCount = dialogBinding.etNodePortCount.text.toString().toIntOrNull() ?: 8
                val closureType = dialogBinding.etClosureType.text.toString().trim().ifBlank { "Dome" }
                val nodeLat = dialogBinding.etNodeLat.text.toString().toDoubleOrNull() ?: lat
                val nodeLng = dialogBinding.etNodeLng.text.toString().toDoubleOrNull() ?: lng
                val address = dialogBinding.etNodeAddress.text.toString().trim()

                if (code.isBlank() || name.isBlank()) {
                    Toast.makeText(this, "Kode dan Nama titik wajib diisi", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                binding.progressBar.visibility = View.VISIBLE
                binding.tvMapStatus.text = "Mendaftarkan titik $type..."

                lifecycleScope.launch {
                    val finalPhoto = withContext(Dispatchers.IO) {
                        capturedFile?.let { compressImageFile(it) }
                    }
                    val dsBillingApi = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                    val res = dsBillingApi.storeNetworkNode(
                        type = type,
                        code = code,
                        name = name,
                        latitude = nodeLat,
                        longitude = nodeLng,
                        address = address,
                        portCount = portCount,
                        closureType = closureType,
                        photoFile = finalPhoto
                    )
                    binding.progressBar.visibility = View.GONE
                    res.onSuccess { rootJson ->
                        Toast.makeText(this@NetworkMapActivity, "Titik ${type.uppercase()} berhasil disimpan!", Toast.LENGTH_LONG).show()
                        dialog.dismiss()
                        val nodeData = if (rootJson.has("data") && rootJson.get("data").isJsonObject) {
                            rootJson.getAsJsonObject("data")
                        } else {
                            rootJson
                        }
                        binding.webViewMap.post {
                            binding.webViewMap.evaluateJavascript("javascript:addSingleNodeToMap($nodeData);", null)
                        }
                        loadDevices()
                    }.onFailure { err ->
                        Toast.makeText(this@NetworkMapActivity, "Gagal: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        dialog.show()
    }

    private fun showEditNodeDialog(type: String, id: Int) {
        val dialogBinding = com.genieacs.client.databinding.DialogAddNetworkNodeBinding.inflate(layoutInflater)
        dialogBinding.rgNodeType.visibility = View.GONE // Jenis titik tetap saat diedit

        var capturedFile: java.io.File? = null

        dialogBinding.btnTakePhoto.setOnClickListener {
            try {
                val f = java.io.File.createTempFile("node_edit_${type}_${id}_", ".jpg", cacheDir)
                tempPhotoFile = f
                val photoUri = androidx.core.content.FileProvider.getUriForFile(
                    this,
                    "$packageName.fileprovider",
                    f
                )
                onPhotoCapturedCallback = { savedFile ->
                    capturedFile = savedFile
                    dialogBinding.tvPhotoStatus.text = "Foto baru siap: ${savedFile.name}"
                    dialogBinding.tvPhotoStatus.setTextColor(android.graphics.Color.parseColor("#059669"))
                    dialogBinding.ivNodePreview.visibility = View.VISIBLE
                    dialogBinding.ivNodePreview.setImageURI(android.net.Uri.fromFile(savedFile))
                }
                cameraLauncher.launch(photoUri)
            } catch (e: Exception) {
                Toast.makeText(this, "Gagal membuka kamera: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Edit Titik ${type.uppercase()}")
            .setView(dialogBinding.root)
            .setPositiveButton("Simpan Perubahan", null)
            .setNegativeButton("Batal", null)
            .create()

        // Ambil data terkini titik dari server dsBilling
        lifecycleScope.launch {
            val dsBillingApi = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
            val res = dsBillingApi.getNode(type, id)
            res.onSuccess { root ->
                val nodeObj = if (root.has("data") && !root.get("data").isJsonNull && root.get("data").isJsonObject) {
                    root.getAsJsonObject("data")
                } else {
                    root
                }
                val code = nodeObj.get("code").asSafeString()
                val name = nodeObj.get("name").asSafeString()
                val lat = nodeObj.get("latitude").asSafeString()
                val lng = nodeObj.get("longitude").asSafeString()
                val addr = nodeObj.get("address").asSafeString()
                val portCount = nodeObj.get("port_count").asSafeInt(8)
                val photosArr = nodeObj.get("photos")?.takeIf { !it.isJsonNull && it.isJsonArray }?.asJsonArray

                dialogBinding.etNodeCode.setText(code)
                dialogBinding.etNodeName.setText(name)
                dialogBinding.etNodeLat.setText(lat)
                dialogBinding.etNodeLng.setText(lng)
                dialogBinding.etNodeAddress.setText(addr)
                dialogBinding.etNodePortCount.setText(portCount.toString())

                if (type == "closure") {
                    dialogBinding.tilClosureType.visibility = View.VISIBLE
                    dialogBinding.etClosureType.setText(nodeObj.get("type").asSafeString("Dome"))
                } else {
                    dialogBinding.tilClosureType.visibility = View.GONE
                }

                if (photosArr != null && photosArr.size() > 0) {
                    dialogBinding.tvPhotoStatus.text = "Foto (${photosArr.size()}) tersimpan"
                    dialogBinding.tvPhotoStatus.setTextColor(android.graphics.Color.parseColor("#0284c7"))
                }
            }
        }

        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = dialogBinding.etNodeCode.text.toString().trim()
                val name = dialogBinding.etNodeName.text.toString().trim()
                val portCount = dialogBinding.etNodePortCount.text.toString().toIntOrNull()
                val closureType = if (type == "closure") dialogBinding.etClosureType.text.toString().trim() else null
                val nodeLat = dialogBinding.etNodeLat.text.toString().toDoubleOrNull()
                val nodeLng = dialogBinding.etNodeLng.text.toString().toDoubleOrNull()
                val address = dialogBinding.etNodeAddress.text.toString().trim()

                if (code.isBlank() || name.isBlank()) {
                    Toast.makeText(this, "Kode dan Nama titik wajib diisi", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                binding.progressBar.visibility = View.VISIBLE
                binding.tvMapStatus.text = "Memperbarui titik $type..."

                lifecycleScope.launch {
                    val finalPhoto = withContext(Dispatchers.IO) {
                        capturedFile?.let { compressImageFile(it) }
                    }
                    val dsBillingApi = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                    val res = dsBillingApi.updateNetworkNode(
                        type = type,
                        id = id,
                        code = code,
                        name = name,
                        latitude = nodeLat,
                        longitude = nodeLng,
                        address = address,
                        portCount = portCount,
                        closureType = closureType,
                        photoFile = finalPhoto
                    )
                    binding.progressBar.visibility = View.GONE
                    res.onSuccess {
                        Toast.makeText(this@NetworkMapActivity, "Titik ${type.uppercase()} berhasil diperbarui!", Toast.LENGTH_LONG).show()
                        dialog.dismiss()
                        loadDevices()
                    }.onFailure { err ->
                        Toast.makeText(this@NetworkMapActivity, "Gagal: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        dialog.show()
    }

    private fun captureNodePhoto(type: String, id: Int) {
        try {
            val f = java.io.File.createTempFile("node_doc_${type}_${id}_", ".jpg", cacheDir)
            tempPhotoFile = f
            val photoUri = androidx.core.content.FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                f
            )
            onPhotoCapturedCallback = { savedFile ->
                binding.progressBar.visibility = View.VISIBLE
                binding.tvMapStatus.text = "Mengompres & mengunggah foto tiang..."
                lifecycleScope.launch {
                    val compressed = withContext(Dispatchers.IO) {
                        compressImageFile(savedFile)
                    }
                    val dsBillingApi = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                    val res = dsBillingApi.uploadNetworkNodePhoto(type, id, compressed)
                    binding.progressBar.visibility = View.GONE
                    res.onSuccess {
                        Toast.makeText(this@NetworkMapActivity, "Foto tiang berhasil diunggah!", Toast.LENGTH_SHORT).show()
                        loadDevices()
                    }.onFailure { err ->
                        Toast.makeText(this@NetworkMapActivity, "Gagal unggah foto: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            cameraLauncher.launch(photoUri)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuka kamera: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun compressImageFile(srcFile: java.io.File): java.io.File {
        return try {
            val options = android.graphics.BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            android.graphics.BitmapFactory.decodeFile(srcFile.absolutePath, options)

            val maxDimension = 960
            var sampleSize = 1
            val origWidth = options.outWidth
            val origHeight = options.outHeight

            if (origWidth > maxDimension || origHeight > maxDimension) {
                val halfWidth = origWidth / 2
                val halfHeight = origHeight / 2
                while (halfWidth / sampleSize >= maxDimension || halfHeight / sampleSize >= maxDimension) {
                    sampleSize *= 2
                }
            }

            val decodeOptions = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
            }
            val originalBitmap = android.graphics.BitmapFactory.decodeFile(srcFile.absolutePath, decodeOptions)
                ?: return srcFile

            // Check Exif rotation
            val matrix = android.graphics.Matrix()
            try {
                val exif = android.media.ExifInterface(srcFile.absolutePath)
                val orientation = exif.getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL
                )
                when (orientation) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                }
            } catch (_: Throwable) {}

            val scaledWidth: Int
            val scaledHeight: Int
            if (originalBitmap.width > maxDimension || originalBitmap.height > maxDimension) {
                if (originalBitmap.width > originalBitmap.height) {
                    scaledWidth = maxDimension
                    scaledHeight = (originalBitmap.height * (maxDimension.toFloat() / originalBitmap.width)).toInt()
                } else {
                    scaledHeight = maxDimension
                    scaledWidth = (originalBitmap.width * (maxDimension.toFloat() / originalBitmap.height)).toInt()
                }
            } else {
                scaledWidth = originalBitmap.width
                scaledHeight = originalBitmap.height
            }

            val resizedBitmap = if (scaledWidth != originalBitmap.width || scaledHeight != originalBitmap.height) {
                android.graphics.Bitmap.createScaledBitmap(originalBitmap, scaledWidth, scaledHeight, true)
            } else {
                originalBitmap
            }

            val finalBitmap = if (matrix.isIdentity) resizedBitmap else {
                android.graphics.Bitmap.createBitmap(resizedBitmap, 0, 0, resizedBitmap.width, resizedBitmap.height, matrix, true)
            }

            val compressedFile = java.io.File.createTempFile("compressed_node_", ".jpg", cacheDir)
            val fos = java.io.FileOutputStream(compressedFile)
            finalBitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, fos)
            fos.flush()
            fos.close()

            if (originalBitmap != resizedBitmap && !originalBitmap.isRecycled) originalBitmap.recycle()
            if (resizedBitmap != finalBitmap && !resizedBitmap.isRecycled) resizedBitmap.recycle()
            if (!finalBitmap.isRecycled) finalBitmap.recycle()

            compressedFile
        } catch (_: Throwable) {
            srcFile
        }
    }

    private fun com.google.gson.JsonElement?.asSafeString(default: String = ""): String {
        return if (this != null && !this.isJsonNull) {
            try { this.asString } catch (_: Exception) { default }
        } else {
            default
        }
    }

    private fun com.google.gson.JsonElement?.asSafeInt(default: Int = 0): Int {
        return if (this != null && !this.isJsonNull) {
            try { this.asInt } catch (_: Exception) { default }
        } else {
            default
        }
    }

    companion object {
        const val EXTRA_FOCUS_DEVICE_ID = "extra_focus_device_id"
    }
}
