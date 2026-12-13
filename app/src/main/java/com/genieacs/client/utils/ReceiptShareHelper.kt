package com.genieacs.client.utils

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.View
import androidx.core.content.FileProvider
import com.genieacs.client.data.model.DsBillingInvoiceItem
import java.io.File
import java.io.FileOutputStream
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Helper for generating DANA-style digital payment receipt images (PNG)
 * and sharing paid invoice receipts directly via WhatsApp using FileProvider.
 */
object ReceiptShareHelper {

    private val WHATSAPP_PACKAGES = listOf("com.whatsapp", "com.whatsapp.w4b")

    fun normalizeWhatsAppPhone(rawPhone: String?): String? {
        if (rawPhone.isNullOrBlank()) return null
        val digitsOnly = rawPhone.replace(Regex("[^0-9]"), "")
        if (digitsOnly.length < 9) return null

        return when {
            digitsOnly.startsWith("0") -> "62" + digitsOnly.substring(1)
            digitsOnly.startsWith("62") -> digitsOnly
            digitsOnly.startsWith("8") -> "62$digitsOnly"
            else -> digitsOnly
        }
    }

    fun formatRupiah(amount: Double): String {
        val formatter = NumberFormat.getNumberInstance(Locale("in", "ID"))
        formatter.maximumFractionDigits = 0
        return "Rp ${formatter.format(Math.round(amount))}"
    }

    fun formatPaymentMethodLabel(method: String?): String {
        return when (method?.trim()?.lowercase(Locale.ROOT)) {
            null, "", "cash", "tunai" -> "Tunai (Cash)"
            "qris" -> "QRIS"
            "va", "virtual_account" -> "Virtual Account"
            "transfer", "bank_transfer" -> "Transfer Bank"
            "ewallet", "e-wallet" -> "E-Wallet"
            else -> method.trim().replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
            }
        }
    }

    fun currentDateTimeFormatted(): String {
        return SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("in", "ID")).format(Date())
    }

    fun buildWhatsAppCaption(invoice: DsBillingInvoiceItem, brandName: String): String {
        return if (invoice.isPaid) {
            "Bukti pembayaran Lunas"
        } else {
            val invNo = invoice.invoice_number?.ifBlank { null } ?: "INV-${invoice.id}"
            "Tagihan $invNo"
        }
    }

    /**
     * Renders any receipt View (even an inflated offscreen View) into a crisp PNG-ready Bitmap.
     */
    fun renderViewToReceiptBitmap(view: View, fallbackWidthPx: Int = 1080): Bitmap {
        val width = if (view.width > 0) {
            view.width
        } else {
            val dmWidth = view.resources.displayMetrics.widthPixels
            if (dmWidth > 0) (dmWidth * 0.92f).toInt().coerceAtLeast(720) else fallbackWidthPx
        }

        val widthSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)

        val targetWidth = view.measuredWidth.coerceAtLeast(width)
        val targetHeight = view.measuredHeight.coerceAtLeast(1)
        view.layout(0, 0, targetWidth, targetHeight)

        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        view.draw(canvas)
        return bitmap
    }

    fun saveReceiptBitmapToCache(context: Context, bitmap: Bitmap, invoiceNumber: String): Uri {
        val receiptsDir = File(context.cacheDir, "receipts").apply {
            if (!exists()) mkdirs()
        }
        val safeInv = invoiceNumber.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(receiptsDir, "struk_${safeInv}.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.flush()
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun findWhatsAppPackage(context: Context): String? {
        val pm = context.packageManager
        for (pkg in WHATSAPP_PACKAGES) {
            val installed = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
                true
            } catch (_: Exception) {
                false
            }
            if (installed) return pkg
        }
        return null
    }

    fun shareReceiptImageToWhatsApp(
        context: Context,
        imageUri: Uri,
        caption: String,
        customerPhone: String?
    ): Boolean {
        val normalizedPhone = normalizeWhatsAppPhone(customerPhone)
        val waPackage = findWhatsAppPackage(context)

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, imageUri)
            putExtra(Intent.EXTRA_TEXT, caption)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (!normalizedPhone.isNullOrBlank()) {
                putExtra("jid", "$normalizedPhone@s.whatsapp.net")
            }
        }

        if (waPackage != null) {
            shareIntent.setPackage(waPackage)
            try {
                context.startActivity(shareIntent)
                return true
            } catch (_: ActivityNotFoundException) {
                shareIntent.setPackage(null)
            }
        }

        return try {
            val chooser = Intent.createChooser(shareIntent, "Kirim Struk Pembayaran via WhatsApp")
            chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(chooser)
            true
        } catch (_: Exception) {
            false
        }
    }
}
