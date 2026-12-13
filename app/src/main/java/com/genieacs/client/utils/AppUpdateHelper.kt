package com.genieacs.client.utils

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.genieacs.client.data.model.DsBillingAppUpdateInfo
import com.genieacs.client.data.pref.AppPreferences
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

object AppUpdateHelper {

    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    private const val MIN_VALID_APK_BYTES = 500_000L
    private const val PENDING_INSTALL_TTL_MS = 2 * 60 * 60 * 1000L // 2 hours

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private var downloadJob: Job? = null

    fun showUpdateDialog(activity: AppCompatActivity, info: DsBillingAppUpdateInfo) {
        if (activity.isFinishing || activity.isDestroyed) return

        val title = if (info.update_required) "⚠️ Pembaruan Wajib" else "🚀 Pembaruan Tersedia"
        val notes = if (!info.release_notes.isNullOrBlank()) info.release_notes else "Peningkatan stabilitas dan perbaikan performa sistem."
        val prefs = AppPreferences(activity)

        val resolvedUrl = resolveDownloadUrl(info.download_url, prefs.dsBillingUrl)

        MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setMessage("Versi terbaru dsBilling (v${info.latest_version_name} • Build ${info.latest_version_code}) telah tersedia.\n\nCatatan Perubahan:\n$notes\n\nApakah Anda ingin memperbarui aplikasi sekarang?")
            .setCancelable(!info.update_required)
            .setPositiveButton("Unduh & Pasang Otomatis") { _, _ ->
                if (!resolvedUrl.isNullOrBlank()) {
                    startInAppDownload(activity, resolvedUrl, info)
                } else {
                    Toast.makeText(activity, "URL unduhan tidak valid", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Buka di Browser") { _, _ ->
                if (!resolvedUrl.isNullOrBlank()) {
                    openInBrowser(activity, resolvedUrl)
                }
            }
            .apply {
                if (!info.update_required) {
                    setNegativeButton("Nanti Saja", null)
                }
            }
            .show()
    }

    fun resolveDownloadUrl(rawUrl: String?, baseUrl: String): String? {
        if (rawUrl.isNullOrBlank()) return null
        val cleanBase = baseUrl.trimEnd('/')

        if (rawUrl.startsWith("/")) {
            return "$cleanBase$rawUrl"
        }

        if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
            val uri = try { Uri.parse(rawUrl) } catch (_: Exception) { null }
            val host = uri?.host ?: ""
            if (host == "127.0.0.1" || host.equals("localhost", ignoreCase = true)) {
                val baseUri = try { Uri.parse(cleanBase) } catch (_: Exception) { null }
                if (baseUri != null && !baseUri.host.isNullOrBlank() && baseUri.host != "127.0.0.1" && baseUri.host != "localhost") {
                    val path = uri?.path ?: "/download-app/staff.apk"
                    val query = if (!uri?.query.isNullOrBlank()) "?${uri.query}" else ""
                    return "${cleanBase}${path}${query}"
                }
            }
            return rawUrl
        }

        return "$cleanBase/$rawUrl"
    }

    /**
     * Automatically resumes pending APK installation after user grants
     * "Install unknown apps" permission in Android Settings (even if Android 11-15
     * restarted the application process upon permission toggle).
     */
    fun resumePendingInstallIfAllowed(activity: AppCompatActivity) {
        if (activity.isFinishing || activity.isDestroyed) return

        val prefs = AppPreferences(activity)
        val pendingPath = prefs.pendingUpdateApkPath
        if (pendingPath.isBlank()) return

        val savedAt = prefs.pendingUpdateSavedAt
        val targetVersion = prefs.pendingUpdateVersionCode
        val apkFile = File(pendingPath)

        // Already expired or file deleted
        if (!apkFile.exists() || (savedAt > 0L && System.currentTimeMillis() - savedAt > PENDING_INSTALL_TTL_MS)) {
            prefs.clearPendingUpdate()
            return
        }

        // Already installed the target version (or newer) -> clean up APK and pending state
        val installedCode = getInstalledVersionCode(activity)
        if (targetVersion > 0 && installedCode >= targetVersion) {
            try { apkFile.delete() } catch (_: Exception) {}
            prefs.clearPendingUpdate()
            return
        }

        // Only auto-resume once permission is granted; avoids nagging loop if user pressed Back without enabling
        val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity.packageManager.canRequestPackageInstalls()
        if (!canInstall) return

        prefs.clearPendingUpdate()

        val (valid, errorMsg) = validateDownloadedApk(activity, apkFile)
        if (!valid) {
            try { apkFile.delete() } catch (_: Exception) {}
            Toast.makeText(activity, errorMsg ?: "Paket pembaruan tidak valid.", Toast.LENGTH_LONG).show()
            return
        }

        Toast.makeText(activity, "Izin aktif — melanjutkan pemasangan pembaruan...", Toast.LENGTH_SHORT).show()
        launchInstallIntent(activity, apkFile)
    }

    private fun startInAppDownload(activity: AppCompatActivity, downloadUrl: String, info: DsBillingAppUpdateInfo) {
        if (activity.isFinishing || activity.isDestroyed) return

        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * activity.resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        val tvStatus = TextView(activity).apply {
            text = "Menghubungkan ke server..."
            textSize = 14f
            setPadding(0, 0, 0, (12 * activity.resources.displayMetrics.density).toInt())
        }

        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        layout.addView(tvStatus)
        layout.addView(progressBar)

        var dialog: AlertDialog? = null
        dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Mengunduh dsBilling v${info.latest_version_name}")
            .setView(layout)
            .setCancelable(false)
            .setNegativeButton("Batal") { d, _ ->
                downloadJob?.cancel()
                d.dismiss()
            }
            .setNeutralButton("Buka di Browser") { d, _ ->
                downloadJob?.cancel()
                d.dismiss()
                openInBrowser(activity, downloadUrl)
            }
            .create()

        dialog.show()

        downloadJob = activity.lifecycleScope.launch(Dispatchers.IO) {
            val targetDir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: activity.cacheDir
            cleanupOldUpdateApks(targetDir)
            val apkFile = File(targetDir, "dsbilling-update-${info.latest_version_code}.apk")
            try {
                if (apkFile.exists()) {
                    apkFile.delete()
                }

                val request = Request.Builder()
                    .url(downloadUrl)
                    .addHeader("Accept", "$APK_MIME_TYPE, application/octet-stream, */*")
                    .addHeader("Cache-Control", "no-cache")
                    .addHeader("User-Agent", "dsBilling-Mobile/${info.current_version_code}")
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw Exception("Server merespons kode ${response.code}: ${response.message}")
                    }

                    val contentType = response.header("Content-Type")?.lowercase() ?: ""
                    if (contentType.contains("text/html") || contentType.contains("application/json")) {
                        throw Exception("Server tidak mengembalikan file APK (Content-Type: $contentType). Pastikan server sudah diperbarui.")
                    }

                    val body = response.body ?: throw Exception("Respons server kosong")
                    val contentLength = body.contentLength()
                    body.byteStream().use { inputStream ->
                        FileOutputStream(apkFile).use { outputStream ->
                            val buffer = ByteArray(16384)
                            var bytesRead: Int
                            var totalRead = 0L
                            var lastUiUpdateMs = 0L

                            while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                                outputStream.write(buffer, 0, bytesRead)
                                totalRead += bytesRead

                                val nowMs = System.currentTimeMillis()
                                if (nowMs - lastUiUpdateMs >= 80L || (contentLength > 0 && totalRead >= contentLength)) {
                                    lastUiUpdateMs = nowMs
                                    val percent = if (contentLength > 0) ((totalRead * 100) / contentLength).toInt().coerceIn(0, 100) else -1
                                    val readMb = totalRead / (1024f * 1024f)
                                    val totalMb = if (contentLength > 0) contentLength / (1024f * 1024f) else 0f

                                    withContext(Dispatchers.Main) {
                                        if (percent >= 0) {
                                            progressBar.isIndeterminate = false
                                            progressBar.progress = percent
                                            tvStatus.text = String.format("Mengunduh: %.1f MB / %.1f MB (%d%%)", readMb, totalMb, percent)
                                        } else {
                                            progressBar.isIndeterminate = true
                                            tvStatus.text = String.format("Mengunduh: %.1f MB", readMb)
                                        }
                                    }
                                }
                            }
                            outputStream.flush()
                        }
                    }

                    val (isValid, validationError) = validateDownloadedApk(activity, apkFile)
                    if (!isValid) {
                        try { apkFile.delete() } catch (_: Exception) {}
                        throw Exception(validationError ?: "File APK tidak valid atau rusak.")
                    }

                    withContext(Dispatchers.Main) {
                        try { dialog?.dismiss() } catch (_: Exception) {}
                        triggerInstall(activity, apkFile, info.latest_version_code, downloadUrl)
                    }
                }
            } catch (e: Exception) {
                try { if (apkFile.exists()) apkFile.delete() } catch (_: Exception) {}
                withContext(Dispatchers.Main) {
                    try { dialog?.dismiss() } catch (_: Exception) {}
                    if (e !is kotlinx.coroutines.CancellationException && !activity.isFinishing && !activity.isDestroyed) {
                        MaterialAlertDialogBuilder(activity)
                            .setTitle("Gagal Mengunduh Pembaruan")
                            .setMessage("Terjadi kendala saat mengunduh:\n${e.message}\n\nSilakan coba unduh langsung melalui browser.")
                            .setPositiveButton("Buka di Browser") { _, _ ->
                                openInBrowser(activity, downloadUrl)
                            }
                            .setNegativeButton("Tutup", null)
                            .show()
                    }
                }
            }
        }
    }

    fun triggerInstall(
        context: Context,
        apkFile: File,
        targetVersionCode: Int = 0,
        fallbackDownloadUrl: String? = null
    ) {
        try {
            val (isValid, errorMsg) = validateDownloadedApk(context, apkFile)
            if (!isValid) {
                AppPreferences(context).clearPendingUpdate()
                try { apkFile.delete() } catch (_: Exception) {}
                Toast.makeText(context, errorMsg ?: "File APK rusak atau tidak cocok.", Toast.LENGTH_LONG).show()
                return
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!context.packageManager.canRequestPackageInstalls()) {
                    val prefs = AppPreferences(context)
                    prefs.pendingUpdateApkPath = apkFile.absolutePath
                    prefs.pendingUpdateVersionCode = targetVersionCode
                    prefs.pendingUpdateSavedAt = System.currentTimeMillis()

                    MaterialAlertDialogBuilder(context)
                        .setTitle("Izin Pemasangan Aplikasi Diperlukan")
                        .setMessage("dsBilling memerlukan izin untuk memasang pembaruan langsung.\n\n1. Tekan 'Buka Pengaturan'\n2. Aktifkan 'Izinkan dari sumber ini'\n3. Tekan tombol Kembali — pemasangan akan dilanjutkan otomatis.")
                        .setPositiveButton("Buka Pengaturan") { _, _ ->
                            try {
                                val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                    if (context !is Activity) {
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                    }
                                }
                                context.startActivity(settingsIntent)
                            } catch (_: Exception) {
                                launchInstallIntent(context, apkFile, fallbackDownloadUrl)
                            }
                        }
                        .setNegativeButton("Batal") { _, _ ->
                            prefs.clearPendingUpdate()
                        }
                        .show()
                    return
                }
            }

            AppPreferences(context).clearPendingUpdate()
            launchInstallIntent(context, apkFile, fallbackDownloadUrl)
        } catch (e: Exception) {
            Toast.makeText(context, "Gagal meluncurkan installer: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun launchInstallIntent(context: Context, apkFile: File, fallbackDownloadUrl: String? = null) {
        try {
            val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)

            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, APK_MIME_TYPE)
                clipData = ClipData.newRawUri("dsBilling APK", apkUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            grantUriPermissionsToResolvers(context, viewIntent, apkUri)

            try {
                context.startActivity(viewIntent)
                return
            } catch (_: ActivityNotFoundException) {
                // Fallback to ACTION_INSTALL_PACKAGE on OEM ROMs where ACTION_VIEW is restricted
            } catch (_: SecurityException) {
                // Fallback below
            }

            @Suppress("DEPRECATION")
            val installPackageIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                data = apkUri
                clipData = ClipData.newRawUri("dsBilling APK", apkUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                putExtra(Intent.EXTRA_RETURN_RESULT, false)
                putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, context.packageName)
            }

            grantUriPermissionsToResolvers(context, installPackageIntent, apkUri)
            context.startActivity(installPackageIntent)
        } catch (e: Exception) {
            Toast.makeText(context, "Gagal membuka installer APK: ${e.message}", Toast.LENGTH_LONG).show()
            if (!fallbackDownloadUrl.isNullOrBlank()) {
                openInBrowser(context, fallbackDownloadUrl)
            }
        }
    }

    private fun grantUriPermissionsToResolvers(context: Context, intent: Intent, uri: Uri) {
        try {
            val resolvers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            for (info in resolvers) {
                val pkgName = info.activityInfo?.packageName ?: continue
                context.grantUriPermission(pkgName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (_: Exception) {
            // Intent flags + ClipData still grant read permission to resolved target
        }
    }

    private fun validateDownloadedApk(context: Context, apkFile: File): Pair<Boolean, String?> {
        if (!apkFile.exists() || apkFile.length() < MIN_VALID_APK_BYTES) {
            return false to "File APK terlalu kecil atau tidak lengkap (${apkFile.length()} bytes)."
        }

        // Check ZIP/APK magic header: PK\x03\x04
        val header = ByteArray(4)
        val read = try {
            FileInputStream(apkFile).use { it.read(header) }
        } catch (_: Exception) {
            -1
        }
        if (read < 4 || header[0] != 0x50.toByte() || header[1] != 0x4B.toByte() || header[2] != 0x03.toByte() || header[3] != 0x04.toByte()) {
            return false to "File unduhan bukan paket APK yang valid (header korup atau halaman HTML)."
        }

        val archiveInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }
        } catch (_: Exception) {
            null
        } ?: return false to "Manifest APK tidak dapat dibaca. Unduhan kemungkinan terpotong."

        if (archiveInfo.packageName != context.packageName) {
            return false to "Paket APK tidak cocok (${archiveInfo.packageName} != ${context.packageName})."
        }

        // Verifikasi tanda tangan: tolak APK yang ditandatangani dengan kunci berbeda
        // (mis. APK hasil repackaging) demi mencegah pembaruan berbahaya.
        val installedSignatures = getInstalledSignatureHashes(context)
        val archiveSignatures = getApkSignatureHashes(context, apkFile.absolutePath)
        if (installedSignatures.isNotEmpty() && archiveSignatures.isNotEmpty() &&
            installedSignatures.intersect(archiveSignatures).isEmpty()
        ) {
            return false to "Tanda tangan APK tidak cocok dengan aplikasi terpasang. Pembaruan ditolak demi keamanan."
        }

        val archiveVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archiveInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            archiveInfo.versionCode.toLong()
        }
        val installedVersionCode = getInstalledVersionCode(context).toLong()
        if (archiveVersionCode < installedVersionCode) {
            return false to "Versi APK server ($archiveVersionCode) lebih lama dari aplikasi terpasang ($installedVersionCode)."
        }

        return true to null
    }

    private fun getInstalledSignatureHashes(context: Context): Set<String> {
        val info = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(signatureFlags().toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, signatureFlags())
            }
        } catch (_: Exception) {
            null
        } ?: return emptySet()
        return extractSignatureHashes(info)
    }

    private fun getApkSignatureHashes(context: Context, apkPath: String): Set<String> {
        val info = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageArchiveInfo(
                    apkPath,
                    PackageManager.PackageInfoFlags.of(signatureFlags().toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(apkPath, signatureFlags())
            }
        } catch (_: Exception) {
            null
        } ?: return emptySet()
        return extractSignatureHashes(info)
    }

    private fun signatureFlags(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
    }

    private fun extractSignatureHashes(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        return signatures?.map { sha256Hex(it.toByteArray()) }?.toSet().orEmpty()
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun getInstalledVersionCode(context: Context): Int {
        return try {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pInfo.versionCode
            }
        } catch (_: Exception) {
            1
        }
    }

    private fun cleanupOldUpdateApks(dir: File) {
        try {
            dir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith("dsbilling") && file.name.endsWith(".apk")) {
                    file.delete()
                }
            }
        } catch (_: Exception) {}
    }

    private fun openInBrowser(context: Context, downloadUrl: String) {
        try {
            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(browserIntent)
        } catch (e: Exception) {
            Toast.makeText(context, "Gagal membuka browser: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
