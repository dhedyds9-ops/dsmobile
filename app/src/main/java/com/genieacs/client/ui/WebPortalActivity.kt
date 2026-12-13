package com.genieacs.client.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.databinding.ActivityWebPortalBinding
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

class WebPortalActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWebPortalBinding
    private lateinit var prefs: AppPreferences
    private lateinit var api: DsBillingApiService

    private var currentSsoUrl: String? = null
    private var uploadFilePathCallback: ValueCallback<Array<Uri>>? = null
    private var cameraImageUri: Uri? = null

    // For HTML5 Geolocation / GPS
    private var pendingGeoOrigin: String? = null
    private var pendingGeoCallback: GeolocationPermissions.Callback? = null

    // For HTML5 Camera / WebRTC Video Capture Scan
    private var pendingPermissionRequest: PermissionRequest? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (uploadFilePathCallback == null) return@registerForActivityResult
        var results: Array<Uri>? = null

        if (result.resultCode == RESULT_OK) {
            val intentData = result.data
            if (intentData != null && intentData.data != null) {
                results = arrayOf(intentData.data!!)
            } else if (cameraImageUri != null) {
                results = arrayOf(cameraImageUri!!)
            }
        }
        uploadFilePathCallback?.onReceiveValue(results)
        uploadFilePathCallback = null
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val isGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (pendingGeoCallback != null && pendingGeoOrigin != null) {
            pendingGeoCallback?.invoke(pendingGeoOrigin, isGranted, false)
            pendingGeoOrigin = null
            pendingGeoCallback = null
        }
        if (!isGranted) {
            Toast.makeText(this, "Izin Lokasi (GPS) diperlukan untuk fitur peta & lokasi web.", Toast.LENGTH_SHORT).show()
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        runOnUiThread {
            if (pendingPermissionRequest != null) {
                if (isGranted) {
                    pendingPermissionRequest?.grant(pendingPermissionRequest?.resources)
                } else {
                    pendingPermissionRequest?.deny()
                    Toast.makeText(this, "Izin Kamera diperlukan untuk fitur Scan barcode/ONU di web.", Toast.LENGTH_SHORT).show()
                }
                pendingPermissionRequest = null
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        binding = ActivityWebPortalBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())

            binding.layoutWebHeader.updatePadding(top = statusBars.top)
            binding.containerWebContent.updatePadding(bottom = navBars.bottom)

            insets
        }

        prefs = AppPreferences(this)
        api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)

        setupToolbar()
        setupWebView()
        setupBackNavigation()
        loadSsoWebPortal()
    }

    private fun setupToolbar() {
        binding.btnBack.setOnClickListener {
            handleBackPress()
        }

        binding.btnRefresh.setOnClickListener {
            binding.webViewPortal.reload()
        }

        binding.btnOpenExternal.setOnClickListener {
            openInExternalBrowser()
        }

        binding.btnRetry.setOnClickListener {
            loadSsoWebPortal()
        }
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val settings = binding.webViewPortal.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setGeolocationEnabled(true)
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            settings.safeBrowsingEnabled = true
        }
        settings.userAgentString = settings.userAgentString + " dsBillingMobileApp/1.0"

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(binding.webViewPortal, true)

        binding.webViewPortal.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                binding.progressBarLoading.progress = newProgress
                binding.progressBarLoading.isVisible = newProgress in 1..99

                if (newProgress >= 70) {
                    binding.layoutLoading.isVisible = false
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                super.onReceivedTitle(view, title)
                if (!title.isNullOrBlank() && !title.startsWith("http", ignoreCase = true)) {
                    binding.tvWebTitle.text = title
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                pendingGeoOrigin = origin
                pendingGeoCallback = callback

                if (hasLocationPermission()) {
                    callback?.invoke(origin, true, false)
                    pendingGeoOrigin = null
                    pendingGeoCallback = null
                } else {
                    locationPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                runOnUiThread {
                    val needsCamera = request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                    if (needsCamera && !hasCameraPermission()) {
                        pendingPermissionRequest = request
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    } else {
                        request.grant(request.resources)
                        pendingPermissionRequest = null
                    }
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                uploadFilePathCallback?.onReceiveValue(null)
                uploadFilePathCallback = filePathCallback

                try {
                    val takePictureIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                    var photoFile: File? = null
                    try {
                        photoFile = File.createTempFile("evidence_", ".jpg", getExternalFilesDir(Environment.DIRECTORY_PICTURES))
                    } catch (_: Exception) {}

                    if (photoFile != null) {
                        cameraImageUri = FileProvider.getUriForFile(
                            this@WebPortalActivity,
                            "${packageName}.fileprovider",
                            photoFile
                        )
                        takePictureIntent.putExtra(MediaStore.EXTRA_OUTPUT, cameraImageUri)
                    } else {
                        cameraImageUri = null
                    }

                    val contentSelectionIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }

                    val intentArray: Array<Intent> = if (photoFile != null && takePictureIntent.resolveActivity(packageManager) != null) {
                        arrayOf(takePictureIntent)
                    } else {
                        emptyArray()
                    }

                    val chooserIntent = Intent(Intent.ACTION_CHOOSER).apply {
                        putExtra(Intent.EXTRA_INTENT, contentSelectionIntent)
                        putExtra(Intent.EXTRA_TITLE, "Foto Bukti Lapangan (Kamera / Galeri)")
                        putExtra(Intent.EXTRA_INITIAL_INTENTS, intentArray)
                    }

                    fileChooserLauncher.launch(chooserIntent)
                    return true
                } catch (e: Exception) {
                    uploadFilePathCallback?.onReceiveValue(null)
                    uploadFilePathCallback = null
                    Toast.makeText(this@WebPortalActivity, "Gagal memilih foto: ${e.message}", Toast.LENGTH_SHORT).show()
                    return false
                }
            }
        }

        binding.webViewPortal.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                binding.progressBarLoading.isVisible = true
                binding.layoutError.isVisible = false

                url?.let {
                    try {
                        val host = Uri.parse(it).host
                        if (!host.isNullOrBlank()) {
                            binding.tvWebSubtitle.text = host
                        }
                    } catch (_: Exception) {}
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                binding.progressBarLoading.isVisible = false
                binding.layoutLoading.isVisible = false
                cookieManager.flush()

                // Inject CSS fix so modals and bottom action buttons (Selesaikan Tiket) never get cut off or overlap
                view?.evaluateJavascript("""
                    (function() {
                        var style = document.createElement('style');
                        style.innerHTML = '.modal-content, .modal-dialog, .modal, .swal2-popup, .popup-content { max-height: 85vh !important; overflow-y: auto !important; }';
                        document.head.appendChild(style);
                    })();
                """.trimIndent(), null)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    binding.layoutLoading.isVisible = false
                    binding.layoutError.isVisible = true
                    binding.tvErrorMessage.text = "Koneksi ke Web Terputus"
                    binding.tvErrorDetail.text = error?.description?.toString() ?: "Gagal memuat halaman portal."
                }
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: android.webkit.SslErrorHandler?,
                error: android.net.http.SslError?
            ) {
                // Strict SSL certificate enforcement: reject untrusted or invalid SSL certificates
                handler?.cancel()
                binding.layoutLoading.isVisible = false
                binding.layoutError.isVisible = true
                binding.tvErrorMessage.text = "Sertifikat Keamanan Web Tidak Valid"
                binding.tvErrorDetail.text = "Koneksi dibatalkan demi keamanan karena sertifikat SSL server tidak valid atau tidak terpercaya."
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                return handleUrlScheme(url)
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (url == null) return false
                return handleUrlScheme(url)
            }
        }
    }

    private fun isAllowedHost(url: String): Boolean {
        return try {
            val uri = Uri.parse(url)
            val host = uri.host?.lowercase() ?: return false

            val configuredHost = try {
                Uri.parse(prefs.dsBillingUrl).host?.lowercase()
            } catch (_: Exception) { null }
            if (!configuredHost.isNullOrBlank() && (host == configuredHost || host.endsWith(".$configuredHost"))) {
                return true
            }

            val ssoHost = try {
                currentSsoUrl?.let { Uri.parse(it).host?.lowercase() }
            } catch (_: Exception) { null }
            if (!ssoHost.isNullOrBlank() && (host == ssoHost || host.endsWith(".$ssoHost"))) {
                return true
            }

            host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" ||
            host == "dsbilling.id" || host.endsWith(".dsbilling.id")
        } catch (_: Exception) {
            false
        }
    }

    private fun handleUrlScheme(url: String): Boolean {
        val uri = try {
            Uri.parse(url)
        } catch (_: Exception) {
            return true
        }

        val scheme = uri.scheme?.lowercase() ?: return true

        // 1. HTTP and HTTPS validation
        if (scheme == "http" || scheme == "https") {
            if (isAllowedHost(url)) {
                return false // Allowed in internal WebView
            } else {
                // Untrusted domain -> open externally
                try {
                    val externalIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                        addCategory(Intent.CATEGORY_BROWSABLE)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(externalIntent)
                } catch (_: Exception) {
                    Toast.makeText(this, "Tidak dapat membuka tautan eksternal.", Toast.LENGTH_SHORT).show()
                }
                return true
            }
        }

        // 2. Safe external app schemes (Maps, WhatsApp, Tel, Mailto)
        if (scheme == "geo" || scheme == "google.navigation" || scheme == "tel" || scheme == "mailto" ||
            scheme == "whatsapp" || url.contains("wa.me") || url.contains("maps.google.com") || url.contains("goo.gl/maps")
        ) {
            return try {
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
                true
            } catch (e: Exception) {
                if (scheme == "geo" || url.contains("google")) {
                    try {
                        val coords = url.substringAfter("geo:").substringBefore("?")
                        val fallbackUri = Uri.parse("https://www.google.com/maps/search/?api=1&query=$coords")
                        val browserIntent = Intent(Intent.ACTION_VIEW, fallbackUri).apply {
                            addCategory(Intent.CATEGORY_BROWSABLE)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(browserIntent)
                        return true
                    } catch (_: Exception) {}
                }
                Toast.makeText(this, "Tidak ada aplikasi untuk membuka tautan ini.", Toast.LENGTH_SHORT).show()
                true
            }
        }

        // 3. Android Intent scheme (intent://) with Intent Redirection protection
        if (scheme == "intent") {
            return try {
                val parsedIntent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                parsedIntent.addCategory(Intent.CATEGORY_BROWSABLE)
                parsedIntent.component = null
                parsedIntent.selector = null
                parsedIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

                if (packageManager.resolveActivity(parsedIntent, 0) != null) {
                    startActivity(parsedIntent)
                } else {
                    val fallbackUrl = parsedIntent.getStringExtra("browser_fallback_url")
                    if (!fallbackUrl.isNullOrBlank() && (fallbackUrl.startsWith("http://") || fallbackUrl.startsWith("https://"))) {
                        handleUrlScheme(fallbackUrl)
                    } else {
                        Toast.makeText(this, "Aplikasi pendukung tidak ditemukan.", Toast.LENGTH_SHORT).show()
                    }
                }
                true
            } catch (e: Exception) {
                Toast.makeText(this, "Gagal memproses intent tautan.", Toast.LENGTH_SHORT).show()
                true
            }
        }

        // 4. Block all other unknown / dangerous schemes
        return true
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackPress()
            }
        })
    }

    private fun handleBackPress() {
        if (binding.webViewPortal.canGoBack()) {
            binding.webViewPortal.goBack()
        } else {
            finish()
        }
    }

    private fun loadSsoWebPortal() {
        binding.layoutLoading.isVisible = true
        binding.layoutError.isVisible = false
        binding.tvLoadingMessage.text = "Menyiapkan sesi SSO 1-Klik..."

        lifecycleScope.launch {
            val result = api.getSsoLoginUrl()
            result.onSuccess { redirectUrl ->
                currentSsoUrl = redirectUrl
                try {
                    val host = Uri.parse(redirectUrl).host
                    binding.tvWebSubtitle.text = host ?: "Web Portal"
                } catch (_: Exception) {}

                binding.webViewPortal.loadUrl(redirectUrl)
            }.onFailure { err ->
                binding.layoutLoading.isVisible = false
                binding.layoutError.isVisible = true
                binding.tvErrorMessage.text = "Gagal Menghubungkan SSO Web"
                binding.tvErrorDetail.text = err.message ?: "Silakan periksa koneksi internet atau login ulang aplikasi."
            }
        }
    }

    private fun openInExternalBrowser() {
        Toast.makeText(this, "Membuka di browser eksternal...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = api.getSsoLoginUrl()
            val targetUrl = result.getOrNull() ?: (binding.webViewPortal.url ?: currentSsoUrl)
            if (!targetUrl.isNullOrBlank()) {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))
                    startActivity(intent)
                } catch (e: Exception) {
                    Toast.makeText(this@WebPortalActivity, "Gagal membuka browser: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onDestroy() {
        try {
            binding.webViewPortal.stopLoading()
            binding.webViewPortal.destroy()
        } catch (_: Exception) {}
        super.onDestroy()
    }
}
