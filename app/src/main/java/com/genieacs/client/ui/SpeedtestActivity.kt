package com.genieacs.client.ui

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.telephony.TelephonyManager
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.R
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.network.SpeedTestEngine
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivitySpeedtestBinding
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.max

class SpeedtestActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySpeedtestBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService
    private var speedTestEngine: SpeedTestEngine? = null

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private var isTesting = false

    // Last result values
    private var lastDownload = 0f
    private var lastUpload = 0f
    private var lastPing = 0L
    private var lastJitter = 0L
    private var lastPacketLoss = 0

    private var detectedServerName = "Auto Server Detection"
    private var detectedServerHost = ""
    private var detectedGatewayIp: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySpeedtestBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            binding.root.setPadding(0, statusBars.top, 0, navBars.bottom)
            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
        speedTestEngine = SpeedTestEngine(prefs.dsBillingUrl)

        setupButtons()
        loadNetworkAndHardwareInfo()
        runNetworkLatencyTests()
    }

    private fun setupButtons() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnRefreshHeader.setOnClickListener {
            loadNetworkAndHardwareInfo()
            runNetworkLatencyTests()
            Toast.makeText(this, "Informasi jaringan diperbarui", Toast.LENGTH_SHORT).show()
        }

        binding.btnStartSpeedTest.setOnClickListener {
            if (!isTesting) {
                startSpeedTest()
            }
        }

        binding.btnCancelTest.setOnClickListener {
            cancelSpeedTest()
        }

        binding.btnShareResult.setOnClickListener {
            shareTestResult()
        }

        binding.btnSaveResult.setOnClickListener {
            saveTestResultLocally()
            Toast.makeText(this, "Hasil pengujian berhasil disimpan!", Toast.LENGTH_SHORT).show()
        }

        binding.btnAllResults.setOnClickListener {
            showAllResultsDialog()
        }

        binding.btnServerSelect.setOnClickListener {
            val brand = prefs.brandName?.ifBlank { null } ?: "dsBilling ISP"
            val host = try { URI(prefs.dsBillingUrl).host ?: prefs.dsBillingUrl } catch (_: Exception) { prefs.dsBillingUrl }
            val serverDisplay = detectedServerName.ifBlank { "$brand Edge Node" }

            AlertDialog.Builder(this)
                .setTitle("Pilih Server Pengujian")
                .setItems(arrayOf(
                    "$serverDisplay (Auto - Rekomendasi)",
                    "$brand Gateway ($host)",
                    "Cloudflare Global Anycast (1.1.1.1)",
                    "Google DNS Edge Node (8.8.8.8)"
                )) { _, which ->
                    val chosen = when (which) {
                        1 -> "$brand Gateway ($host)"
                        2 -> "Cloudflare Global Anycast"
                        3 -> "Google DNS Edge Node"
                        else -> serverDisplay
                    }
                    binding.tvSelectedServer.text = chosen
                    binding.tvTestingServerFooter.text = "$chosen\n$host"
                }
                .setNegativeButton("Tutup", null)
                .show()
        }
    }

    // ========================================================
    // 1. LOAD ACCURATE NETWORK TOPOLOGY & HARDWARE (ZERO DUMMY)
    // ========================================================
    private fun loadNetworkAndHardwareInfo() {
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiInfo: WifiInfo? = try { wifiManager?.connectionInfo } catch (_: Exception) { null }

        // 1. DEVICE NODE: Accurate Manufacturer & Model
        val manufacturer = Build.MANUFACTURER.orEmpty().replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }
        val model = Build.MODEL.orEmpty()
        val deviceName = if (model.startsWith(manufacturer, ignoreCase = true)) {
            model
        } else {
            "$manufacturer $model"
        }.trim().ifBlank { "Android Device" }
        binding.tvTopologyDeviceName.text = deviceName

        // Local IP Resolution
        val localIp = getLocalIpAddress() ?: "-"
        binding.tvTopologyLocalIp.text = localIp

        // 2. ACCESS POINT NODE: Accurate Gateway & SSID
        val rawSsid = wifiInfo?.ssid?.replace("\"", "").orEmpty()
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val isCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true

        val ssid = when {
            rawSsid.isNotBlank() && rawSsid != "<unknown ssid>" -> rawSsid
            isWifi -> "Wi-Fi Network"
            isCellular -> "Cellular Network"
            else -> "Tidak terhubung"
        }
        binding.tvHeaderSsid.text = ssid
        binding.tvTopologyApName.text = if (isWifi && ssid != "Wi-Fi Network" && ssid != "Tidak terhubung") ssid else "Access Point"

        // Gateway Resolution (Accurate, zero fake gateway)
        val gatewayIp = getGatewayIpAddress()
        detectedGatewayIp = gatewayIp
        binding.tvTopologyApDetail.text = "Gateway: ${gatewayIp ?: "-"}"

        // Wi-Fi Hardware Factors (Accurate real metrics)
        val rssi = wifiInfo?.rssi ?: 0
        val freq = wifiInfo?.frequency ?: 0
        val linkSpeed = wifiInfo?.linkSpeed ?: 0
        val rawBssid = wifiInfo?.bssid
        val bssid = if (!rawBssid.isNullOrBlank() && rawBssid != "02:00:00:00:00:00") rawBssid else "-"

        val band = when {
            freq >= 5920 -> "6 GHz"
            freq >= 4900 -> "5 GHz"
            freq > 0 -> "2.4 GHz"
            else -> "-"
        }
        val channel = when {
            freq >= 5920 -> (freq - 5940) / 5
            freq >= 4900 -> (freq - 5000) / 5
            freq > 2400 -> (freq - 2407) / 5
            else -> 0
        }

        // Wi-Fi Standard Resolution (API 30+)
        val wifiStdStr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            when (wifiInfo?.wifiStandard) {
                6 -> "Wi-Fi 6 (802.11ax)"
                5 -> "Wi-Fi 5 (802.11ac)"
                4 -> "Wi-Fi 4 (802.11n)"
                1 -> "Wi-Fi Legacy (802.11a/b/g)"
                else -> if (band == "5 GHz") "Wi-Fi 5" else if (band == "2.4 GHz") "Wi-Fi 4" else "-"
            }
        } else {
            if (band == "5 GHz") "Wi-Fi 5" else if (band == "2.4 GHz") "Wi-Fi 4" else "-"
        }

        // Spectrum card (Real band & link speed)
        binding.tvSpectrumDetail.text = "Wi-Fi Band $band   Link Speed ${if (linkSpeed > 0) "$linkSpeed Mbps" else "-"}"

        // Radio Potential card (Real standard, RSSI & BSSID)
        val signalStr = if (rssi != 0) "$rssi dBm" else "-"
        binding.tvRadioPotentialDetail.text = "Standard $wifiStdStr   Signal $signalStr   BSSID $bssid"

        // Channel Health card (Real channel & frequency without fake math)
        binding.tvChannelHealthDetail.text = if (channel > 0) "Channel $channel   Frekuensi $freq MHz" else "Wi-Fi Tidak Aktif"

        // Overall Quality Badge based on real RSSI
        val quality = when {
            rssi == 0 -> "-"
            rssi >= -60 -> "Sangat Baik"
            rssi >= -70 -> "Baik"
            rssi >= -82 -> "Sedang"
            else -> "Buruk"
        }
        binding.tvWifiQualityOverall.text = quality
        binding.tvWifiQualityOverall.setTextColor(
            when (quality) {
                "Sangat Baik", "Baik" -> ContextCompat.getColor(this, R.color.wifiman_green)
                "Sedang" -> ContextCompat.getColor(this, R.color.wifiman_orange)
                "Buruk" -> ContextCompat.getColor(this, R.color.wifiman_red)
                else -> ContextCompat.getColor(this, R.color.wifiman_text_secondary)
            }
        )

        // Cellular Factors
        try {
            val telephonyManager = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            val simOperator = telephonyManager?.networkOperatorName?.ifBlank { null }
            if (!simOperator.isNullOrBlank()) {
                binding.tvCellularSimTitle.text = "SIM / Cellular ($simOperator)"
                binding.tvCellularDetail.text = "Operator $simOperator   Status Aktif"
            } else {
                binding.tvCellularSimTitle.text = "SIM / Cellular"
                binding.tvCellularDetail.text = "Cellular tidak aktif / No SIM"
            }
        } catch (_: Exception) {
            binding.tvCellularSimTitle.text = "SIM / Cellular"
            binding.tvCellularDetail.text = "Cellular: -"
        }

        // 3. INTERNET NODE & SERVER RESOLUTION
        loadPublicIpAndServerInfo()
    }

    private fun getGatewayIpAddress(): String? {
        // Method 1: ConnectivityManager LinkProperties default route
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val activeNet = cm?.activeNetwork
            if (activeNet != null) {
                val lp = cm.getLinkProperties(activeNet)
                val defaultRoute = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
                val gw = defaultRoute?.gateway?.hostAddress
                if (!gw.isNullOrBlank() && gw != "0.0.0.0") {
                    return gw
                }
            }
        } catch (_: Exception) {}

        // Method 2: WifiManager DhcpInfo
        try {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val gwInt = wifiManager?.dhcpInfo?.gateway ?: 0
            if (gwInt != 0) {
                val gw = String.format(
                    Locale.US,
                    "%d.%d.%d.%d",
                    gwInt and 0xff,
                    (gwInt shr 8) and 0xff,
                    (gwInt shr 16) and 0xff,
                    (gwInt shr 24) and 0xff
                )
                if (gw != "0.0.0.0") return gw
            }
        } catch (_: Exception) {}

        return null
    }

    private fun getLocalIpAddress(): String? {
        // Method 1: ConnectivityManager LinkProperties
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val activeNet = cm?.activeNetwork
            if (activeNet != null) {
                val lp = cm.getLinkProperties(activeNet)
                val ip = lp?.linkAddresses?.firstOrNull {
                    it.address is Inet4Address && !it.address.isLoopbackAddress
                }?.address?.hostAddress
                if (!ip.isNullOrBlank()) return ip
            }
        } catch (_: Exception) {}

        // Method 2: NetworkInterface traversal
        try {
            val interfaces = java.util.Collections.list(NetworkInterface.getNetworkInterfaces())
            for (intf in interfaces) {
                if (intf.isLoopback || !intf.isUp) continue
                val addrs = java.util.Collections.list(intf.inetAddresses)
                for (addr in addrs) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val host = addr.hostAddress
                        if (!host.isNullOrBlank() && !host.startsWith("127.")) {
                            return host
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        return null
    }

    private fun loadPublicIpAndServerInfo() {
        binding.tvTopologyPublicIp.text = "Mendeteksi..."
        binding.tvTopologyIsp.text = "Mendeteksi..."
        binding.tvTopologyStatus.text = "Memeriksa..."
        binding.tvTopologyStatus.setTextColor(ContextCompat.getColor(this, R.color.wifiman_orange))

        lifecycleScope.launch(Dispatchers.IO) {
            var publicIp: String? = null
            var ispName: String? = null
            var serverName: String? = null
            var serverLocation: String? = null

            val cleanBase = prefs.dsBillingUrl.trimEnd('/')
            val host = try { URI(cleanBase).host ?: cleanBase } catch (_: Exception) { cleanBase }

            // 1. Query dsBilling /speedtest/info
            try {
                val req = Request.Builder()
                    .url("$cleanBase/speedtest/info")
                    .header("Cache-Control", "no-cache")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val json = JsonParser.parseString(body).asJsonObject
                        val clientIp = json.get("client_ip")?.takeIf { it.isJsonPrimitive }?.asString
                        val isPrivate = json.get("is_private_ip")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
                        val clientIsp = json.get("client_isp")?.takeIf { it.isJsonPrimitive }?.asString
                        serverName = json.get("server_name")?.takeIf { it.isJsonPrimitive }?.asString
                        serverLocation = json.get("server_location")?.takeIf { it.isJsonPrimitive }?.asString

                        if (!clientIp.isNullOrBlank() && !isPrivate && !clientIp.startsWith("127.") && !clientIp.startsWith("192.168.") && !clientIp.startsWith("10.")) {
                            publicIp = clientIp
                        }
                        if (!clientIsp.isNullOrBlank()) {
                            ispName = clientIsp
                        }
                    }
                }
            } catch (_: Exception) {}

            // 2. Query /api/customer/speedtest/config if still missing
            if (publicIp.isNullOrBlank() || ispName.isNullOrBlank()) {
                try {
                    val configRes = api.getSpeedtestConfig()
                    configRes.onSuccess { (pubIp, isp) ->
                        if (publicIp.isNullOrBlank() && pubIp.isNotBlank() && !pubIp.startsWith("192.168.") && !pubIp.startsWith("10.") && !pubIp.startsWith("127.")) {
                            publicIp = pubIp
                        }
                        if (ispName.isNullOrBlank() && isp.isNotBlank()) {
                            ispName = isp
                        }
                    }
                } catch (_: Exception) {}
            }

            // 3. Direct public IP check (if behind local NAT/Wi-Fi router)
            if (publicIp.isNullOrBlank()) {
                val ipServices = listOf(
                    "https://api.ipify.org",
                    "https://icanhazip.com",
                    "https://ifconfig.me/ip"
                )
                for (serviceUrl in ipServices) {
                    try {
                        val req = Request.Builder().url(serviceUrl).build()
                        httpClient.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) {
                                val ip = resp.body?.string()?.trim()
                                if (!ip.isNullOrBlank() && ip.contains(".") && !ip.startsWith("192.168.") && !ip.startsWith("10.")) {
                                    publicIp = ip
                                    return@use
                                }
                            }
                        }
                        if (!publicIp.isNullOrBlank()) break
                    } catch (_: Exception) {}
                }
            }

            // 4. GeoIP lookup for ISP organization name if missing
            if (ispName.isNullOrBlank() && !publicIp.isNullOrBlank()) {
                try {
                    val req = Request.Builder().url("http://ip-api.com/json/$publicIp?fields=status,isp,org,as").build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body?.string().orEmpty()
                            val json = JsonParser.parseString(body).asJsonObject
                            if (json.get("status")?.takeIf { it.isJsonPrimitive }?.asString == "success") {
                                val org = json.get("org")?.takeIf { it.isJsonPrimitive }?.asString
                                val isp = json.get("isp")?.takeIf { it.isJsonPrimitive }?.asString
                                ispName = when {
                                    !org.isNullOrBlank() -> org
                                    !isp.isNullOrBlank() -> isp
                                    else -> null
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }

            val finalPublicIp = publicIp ?: "-"
            val finalIspName = ispName ?: "Internet Network"
            val finalServerName = serverName ?: "${prefs.brandName ?: "dsBilling"} Server"
            val finalServerLoc = serverLocation ?: host

            detectedServerName = finalServerName
            detectedServerHost = host

            withContext(Dispatchers.Main) {
                binding.tvTopologyPublicIp.text = finalPublicIp
                binding.tvTopologyIsp.text = finalIspName

                val isOnline = finalPublicIp != "-" && finalPublicIp.isNotBlank()
                binding.tvTopologyStatus.text = if (isOnline) "Online" else "Offline"
                binding.tvTopologyStatus.setTextColor(
                    ContextCompat.getColor(this@SpeedtestActivity, if (isOnline) R.color.wifiman_green else R.color.wifiman_red)
                )

                // Update Auto Server Detection header and footer
                binding.tvSelectedServer.text = "$finalServerName ($finalServerLoc)"
                binding.tvTestingServerFooter.text = "$finalServerName\n$host"
            }
        }
    }

    // ========================================================
    // 2. LIVE NETWORK LATENCY PROBING (Real Socket & HTTP Pings)
    // ========================================================
    private fun runNetworkLatencyTests() {
        val targets = listOf(
            Triple("Server", "server", binding.tvLatencyServer),
            Triple("Gateway", detectedGatewayIp ?: "gateway", binding.tvLatencyGateway),
            Triple("Google", "google.com", binding.tvLatencyGoogle),
            Triple("Facebook", "facebook.com", binding.tvLatencyFacebook),
            Triple("YouTube", "youtube.com", binding.tvLatencyYoutube),
            Triple("TikTok", "tiktok.com", binding.tvLatencyTiktok),
            Triple("WhatsApp", "whatsapp.com", binding.tvLatencyWhatsapp),
            Triple("WebWhatsApp", "web.whatsapp.com", binding.tvLatencyWebWhatsapp),
            Triple("X", "x.com", binding.tvLatencyX),
            Triple("MobileLegends", "mobilelegends.com", binding.tvLatencyMobileLegends)
        )

        // Set initial loading indicator
        targets.forEach { (_, _, tv) ->
            tv.text = "..."
            tv.setTextColor(ContextCompat.getColor(this, R.color.wifiman_text_secondary))
        }

        lifecycleScope.launch(Dispatchers.IO) {
            targets.forEach { (name, host, targetTextView) ->
                launch {
                    val latencyMs = when (name) {
                        "Server" -> {
                            val pingUrl = "${prefs.dsBillingUrl.trimEnd('/')}/speedtest/ping"
                            val serverHost = try { URI(prefs.dsBillingUrl).host ?: prefs.dsBillingUrl } catch (_: Exception) { prefs.dsBillingUrl }
                            measureHttpPing(pingUrl)
                                ?: measureSocketPing(serverHost, 443, 2000)
                                ?: measureSocketPing(serverHost, 80, 2000)
                        }
                        "Gateway" -> {
                            val gw = detectedGatewayIp ?: getGatewayIpAddress()
                            if (!gw.isNullOrBlank() && gw != "gateway") {
                                measureSocketPing(gw, 80, 1500)
                                    ?: measureSocketPing(gw, 53, 1500)
                                    ?: measureSocketPing(gw, 443, 1500)
                            } else null
                        }
                        "Google" -> {
                            measureSocketPing("8.8.8.8", 53, 2000)
                                ?: measureSocketPing("google.com", 443, 2000)
                        }
                        else -> {
                            measureSocketPing(host, 443, 2000)
                                ?: measureSocketPing(host, 80, 2000)
                        }
                    }

                    withContext(Dispatchers.Main) {
                        if (latencyMs != null && latencyMs > 0) {
                            targetTextView.text = "$latencyMs ms"
                            val colorRes = when {
                                latencyMs <= 50 -> R.color.wifiman_green
                                latencyMs <= 100 -> R.color.wifiman_orange
                                else -> R.color.wifiman_red
                            }
                            targetTextView.setTextColor(ContextCompat.getColor(this@SpeedtestActivity, colorRes))
                        } else {
                            targetTextView.text = "--"
                            targetTextView.setTextColor(ContextCompat.getColor(this@SpeedtestActivity, R.color.wifiman_text_secondary))
                        }
                    }
                }
            }
        }
    }

    private fun measureSocketPing(host: String, port: Int = 443, timeoutMs: Int = 2000): Long? {
        val startNs = System.nanoTime()
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                max(1L, elapsedMs)
            }
        } catch (_: Exception) {
            try {
                val addr = java.net.InetAddress.getByName(host)
                val startReachNs = System.nanoTime()
                if (addr.isReachable(timeoutMs)) {
                    val elapsedMs = (System.nanoTime() - startReachNs) / 1_000_000L
                    max(1L, elapsedMs)
                } else null
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun measureHttpPing(url: String): Long? {
        val startNs = System.nanoTime()
        return try {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("Cache-Control", "no-cache")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    max(1L, elapsedMs)
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    // ========================================================
    // 3. SPEED TEST FLOW (Interactive Speed Engine)
    // ========================================================
    private fun startSpeedTest() {
        isTesting = true

        binding.layoutTestingOverlay.visibility = View.VISIBLE
        binding.speedWaveGraph.resetGraph(upload = false)

        binding.tvTestingLiveDownload.text = "↓ --- Mbps"
        binding.tvTestingLiveUpload.text = "↑ --- Mbps"
        binding.tvTestingBigSpeed.text = "0.0"
        binding.tvTestingPhaseLabel.text = "Download"
        binding.tvTestingPhaseLabel.setTextColor(ContextCompat.getColor(this, R.color.wifiman_cyan))
        binding.tvTestingLatencyJitter.text = "Testing Latency & Jitter..."

        lifecycleScope.launch {
            val engine = speedTestEngine ?: SpeedTestEngine(prefs.dsBillingUrl)

            engine.executeFullTest(object : SpeedTestEngine.SpeedTestListener {
                override fun onPingProgress(attempt: Int, total: Int, currentPingMs: Long) {
                    runOnUiThread {
                        binding.tvTestingLatencyJitter.text = "Ping attempt $attempt/$total: $currentPingMs ms"
                    }
                }

                override fun onPingComplete(avgPingMs: Long, jitterMs: Long, packetLossPct: Int) {
                    lastPing = avgPingMs
                    lastJitter = jitterMs
                    lastPacketLoss = packetLossPct

                    runOnUiThread {
                        binding.tvTestingLatencyJitter.text = "Latency $avgPingMs ms   Jitter $jitterMs ms"
                        binding.tvSummaryPing.text = "$avgPingMs ms"
                        binding.tvSummaryJitter.text = "$jitterMs ms"
                    }
                }

                override fun onDownloadProgress(currentMbps: Float, peakMbps: Float, totalBytes: Long) {
                    runOnUiThread {
                        val formatted = String.format(Locale.US, "%.1f", currentMbps)
                        binding.tvTestingLiveDownload.text = "↓ $formatted Mbps"
                        binding.tvTestingBigSpeed.text = formatted
                        binding.speedWaveGraph.addSpeedPoint(currentMbps)
                    }
                }

                override fun onDownloadComplete(finalMbps: Float) {
                    lastDownload = finalMbps
                    runOnUiThread {
                        val formatted = String.format(Locale.US, "%.1f", finalMbps)
                        binding.tvTestingLiveDownload.text = "↓ $formatted Mbps"
                        binding.tvSummaryDownload.text = "$formatted Mbps"

                        binding.tvTestingPhaseLabel.text = "Upload"
                        binding.tvTestingPhaseLabel.setTextColor(ContextCompat.getColor(this@SpeedtestActivity, R.color.wifiman_purple))
                        binding.tvTestingBigSpeed.text = "0.0"
                        binding.speedWaveGraph.resetGraph(upload = true)
                    }
                }

                override fun onUploadProgress(currentMbps: Float, peakMbps: Float, totalBytes: Long) {
                    runOnUiThread {
                        val formatted = String.format(Locale.US, "%.1f", currentMbps)
                        binding.tvTestingLiveUpload.text = "↑ $formatted Mbps"
                        binding.tvTestingBigSpeed.text = formatted
                        binding.speedWaveGraph.addSpeedPoint(currentMbps)
                    }
                }

                override fun onUploadComplete(finalMbps: Float) {
                    lastUpload = finalMbps
                    runOnUiThread {
                        val formatted = String.format(Locale.US, "%.1f", finalMbps)
                        binding.tvTestingLiveUpload.text = "↑ $formatted Mbps"
                        binding.tvSummaryUpload.text = "$formatted Mbps"

                        finishSpeedTest()
                    }
                }

                override fun onError(phase: String, message: String) {
                    runOnUiThread {
                        Toast.makeText(this@SpeedtestActivity, "Error $phase: $message", Toast.LENGTH_SHORT).show()
                    }
                }
            })
        }
    }

    private fun cancelSpeedTest() {
        speedTestEngine?.cancel()
        isTesting = false
        binding.layoutTestingOverlay.visibility = View.GONE
        Toast.makeText(this, "Pengujian dibatalkan", Toast.LENGTH_SHORT).show()
    }

    private fun finishSpeedTest() {
        isTesting = false

        lifecycleScope.launch {
            delay(500)
            binding.layoutTestingOverlay.visibility = View.GONE
            binding.layoutLastResultSummary.visibility = View.VISIBLE

            val sdf = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault())
            binding.tvResultTimestamp.text = sdf.format(Date())

            saveTestResultLocally()
            Toast.makeText(this@SpeedtestActivity, "Pengujian Kecepatan Selesai!", Toast.LENGTH_SHORT).show()
        }
    }

    // ========================================================
    // 4. RESULTS HISTORY & SHARING
    // ========================================================
    private fun saveTestResultLocally() {
        val sp = getSharedPreferences("speedtest_history", Context.MODE_PRIVATE)
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        val dateStr = sdf.format(Date())
        val ssid = binding.tvHeaderSsid.text.toString()

        val record = "$dateStr|$lastDownload|$lastUpload|$lastPing|$lastJitter|$ssid"
        val existing = sp.getString("history_records", "").orEmpty()
        val updated = if (existing.isBlank()) record else "$record\n$existing"
        sp.edit().putString("history_records", updated).apply()
    }

    private fun shareTestResult() {
        val text = """
            ⚡ Hasil Uji Kecepatan dsBilling ⚡
            ----------------------------------------------
            📅 Tanggal: ${binding.tvResultTimestamp.text}
            📶 Jaringan: ${binding.tvHeaderSsid.text}
            🌐 ISP: ${binding.tvTopologyIsp.text} (${binding.tvTopologyPublicIp.text})
            
            📥 Download: ${String.format(Locale.US, "%.1f", lastDownload)} Mbps
            📤 Upload: ${String.format(Locale.US, "%.1f", lastUpload)} Mbps
            ⏱ Ping: $lastPing ms
            〰 Jitter: $lastJitter ms
            📦 Packet Loss: $lastPacketLoss%
            ----------------------------------------------
            Diuji via dsBilling Mobile Operations
        """.trimIndent()

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(intent, "Bagikan Hasil Speed Test"))
    }

    private fun showAllResultsDialog() {
        val sp = getSharedPreferences("speedtest_history", Context.MODE_PRIVATE)
        val records = sp.getString("history_records", "")
            ?.split("\n")
            ?.filter { it.isNotBlank() }
            .orEmpty()

        if (records.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Riwayat Speed Test")
                .setMessage("Belum ada riwayat pengujian kecepatan. Silakan jalankan speed test.")
                .setPositiveButton("OK", null)
                .show()
            return
        }

        val displayItems = records.take(10).map { rec ->
            val parts = rec.split("|")
            if (parts.size >= 6) {
                "${parts[0]} • ${parts[5]}\n↓ ${parts[1]} Mbps   ↑ ${parts[2]} Mbps   Ping: ${parts[3]} ms"
            } else {
                rec
            }
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("All Results (${records.size} Pengujian)")
            .setItems(displayItems, null)
            .setPositiveButton("Tutup", null)
            .setNeutralButton("Hapus Riwayat") { _, _ ->
                sp.edit().remove("history_records").apply()
                Toast.makeText(this, "Riwayat pengujian dihapus", Toast.LENGTH_SHORT).show()
            }
            .show()
    }
}
