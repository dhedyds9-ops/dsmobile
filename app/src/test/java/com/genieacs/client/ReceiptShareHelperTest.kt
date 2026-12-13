package com.genieacs.client

import com.genieacs.client.data.model.DsBillingInvoiceItem
import com.genieacs.client.utils.ReceiptShareHelper
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptShareHelperTest {

    @Test
    fun normalizeWhatsAppPhoneConvertsIndonesianFormats() {
        assertEquals("6281234567890", ReceiptShareHelper.normalizeWhatsAppPhone("0812-3456-7890"))
        assertEquals("6281234567890", ReceiptShareHelper.normalizeWhatsAppPhone("+62 812 3456 7890"))
        assertEquals("6281234567890", ReceiptShareHelper.normalizeWhatsAppPhone("6281234567890"))
        assertEquals("6281234567890", ReceiptShareHelper.normalizeWhatsAppPhone("81234567890"))
        assertNull(ReceiptShareHelper.normalizeWhatsAppPhone(""))
        assertNull(ReceiptShareHelper.normalizeWhatsAppPhone("08123"))
        assertNull(ReceiptShareHelper.normalizeWhatsAppPhone(null))
    }

    @Test
    fun formatPaymentMethodAndRupiahMatchIndonesianLocale() {
        assertEquals("Tunai (Cash)", ReceiptShareHelper.formatPaymentMethodLabel("cash"))
        assertEquals("Tunai (Cash)", ReceiptShareHelper.formatPaymentMethodLabel(null))
        assertEquals("QRIS", ReceiptShareHelper.formatPaymentMethodLabel("qris"))
        assertEquals("Rp 150.000", ReceiptShareHelper.formatRupiah(150000.0))
    }

    @Test
    fun deserializesPaidInvoiceReceiptFieldsAndBuildsCaption() {
        val json = """
            {
                "id": 42,
                "invoice_number": "INV-20261207-0042",
                "customer_id": 10,
                "customer_name": "Budi Santoso",
                "customer_code": "CUST-042",
                "customer_phone": "081234567890",
                "pppoe_username": "budi_home",
                "service_profile_name": "Home 20 Mbps",
                "period": "Desember 2026",
                "amount": 150000,
                "total_amount": 150000,
                "paid_amount": 150000,
                "status": "paid",
                "paid_at": "07/12/2026 16:30",
                "payment_method": "cash",
                "cashier_name": "Reseller Lebak"
            }
        """.trimIndent()

        val item = Gson().fromJson(json, DsBillingInvoiceItem::class.java)
        assertEquals("081234567890", item.customer_phone)
        assertEquals("cash", item.payment_method)
        assertEquals("Reseller Lebak", item.cashier_name)
        assertTrue(item.isPaid)

        val caption = ReceiptShareHelper.buildWhatsAppCaption(item, "Winets")
        assertEquals("Bukti pembayaran Lunas", caption)
    }
}
