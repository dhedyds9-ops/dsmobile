package com.genieacs.client.data.network

import com.genieacs.client.data.model.DsBillingRevenueSummary
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal class BillingApi(private val api: DsBillingApiService) {

    suspend fun getRevenueSummary(
        period: String = "this_month",
        filterType: String = "all",
        startDate: String? = null,
        endDate: String? = null
    ): Result<DsBillingRevenueSummary> = withContext(Dispatchers.IO) {
        try {
            val urlBuilder = StringBuilder("/api/mobile/reports/revenue-summary?period=$period&filter_type=$filterType")
            if (!startDate.isNullOrBlank() && !endDate.isNullOrBlank()) {
                urlBuilder.append("&start_date=$startDate&end_date=$endDate")
            }
            val request = api.newRequestBuilder(urlBuilder.toString())
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val summary = api.gson.fromJson(root.getAsJsonObject("data"), DsBillingRevenueSummary::class.java)
                    Result.success(summary)
                } else if (response.code == 401) {
                    Result.failure(SessionExpiredException())
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getPayrollHistory(): Result<List<com.genieacs.client.data.model.DsBillingPayrollItem>> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/payroll").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArr = root.getAsJsonArray("data")
                    val list = mutableListOf<com.genieacs.client.data.model.DsBillingPayrollItem>()
                    dataArr.forEach { el ->
                        list.add(api.gson.fromJson(el, com.genieacs.client.data.model.DsBillingPayrollItem::class.java))
                    }
                    Result.success(list)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getInvoices(
        status: String? = null,
        search: String? = null,
        page: Int = 1,
        perPage: Int = 50
    ): Result<List<com.genieacs.client.data.model.DsBillingInvoiceItem>> = withContext(Dispatchers.IO) {
        try {
            val params = mutableListOf<String>()
            if (!status.isNullOrBlank() && !status.equals("all", true)) {
                params.add("status=" + java.net.URLEncoder.encode(status, "UTF-8"))
            }
            if (!search.isNullOrBlank()) {
                params.add("q=" + java.net.URLEncoder.encode(search, "UTF-8"))
            }
            params.add("page=$page")
            params.add("per_page=$perPage")
            val queryString = if (params.isNotEmpty()) "?" + params.joinToString("&") else ""

            val request = api.newRequestBuilder("/api/mobile/invoices$queryString").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArr = root.getAsJsonArray("data") ?: com.google.gson.JsonArray()
                    val list = mutableListOf<com.genieacs.client.data.model.DsBillingInvoiceItem>()
                    dataArr.forEach { el ->
                        list.add(api.gson.fromJson(el, com.genieacs.client.data.model.DsBillingInvoiceItem::class.java))
                    }
                    Result.success(list)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun payInvoiceCash(
        invoiceId: Long,
        amount: Double? = null,
        idempotencyKey: String? = null
    ): Result<com.genieacs.client.data.model.DsBillingCashPaymentResult> = withContext(Dispatchers.IO) {
        try {
            val jsonPayload = com.google.gson.JsonObject().apply {
                if (amount != null && amount > 0) {
                    addProperty("amount", amount)
                }
                if (!idempotencyKey.isNullOrBlank()) {
                    addProperty("idempotency_key", idempotencyKey)
                }
            }
            val body = jsonPayload.toString().toRequestBody("application/json".toMediaType())
            val reqBuilder = api.newRequestBuilder("/api/mobile/invoices/$invoiceId/pay-cash").post(body)
            if (!idempotencyKey.isNullOrBlank()) {
                reqBuilder.addHeader("X-Idempotency-Key", idempotencyKey)
            }
            val request = reqBuilder.build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val msg = root.get("message")?.asString ?: "Pembayaran cash berhasil dicatat."
                    val dataObj = if (root.has("data") && root.get("data").isJsonObject) {
                        root.getAsJsonObject("data")
                    } else null
                    val paidAmount = if (dataObj != null && dataObj.has("paid_amount") && !dataObj.get("paid_amount").isJsonNull) {
                        dataObj.get("paid_amount").asDouble
                    } else null
                    Result.success(
                        com.genieacs.client.data.model.DsBillingCashPaymentResult(
                            message = msg,
                            invoiceNumber = dataObj?.get("invoice_number")?.takeIf { !it.isJsonNull }?.asString,
                            status = dataObj?.get("status")?.takeIf { !it.isJsonNull }?.asString ?: "paid",
                            paidAmount = paidAmount,
                            paidAt = dataObj?.get("paid_at")?.takeIf { !it.isJsonNull }?.asString,
                            paymentMethod = dataObj?.get("payment_method")?.takeIf { !it.isJsonNull }?.asString,
                            cashierName = dataObj?.get("cashier_name")?.takeIf { !it.isJsonNull }?.asString
                        )
                    )
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
