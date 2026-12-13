package com.genieacs.client.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.RequestBody.Companion.toRequestBody

internal class VoucherApi(private val api: DsBillingApiService) {

    suspend fun getVouchers(
        status: String? = null,
        search: String? = null
    ): Result<com.genieacs.client.data.model.DsBillingVoucherResponse> = withContext(Dispatchers.IO) {
        try {
            val qParams = mutableListOf<String>()
            if (!status.isNullOrBlank() && status != "all") {
                qParams.add("status=" + java.net.URLEncoder.encode(status, "UTF-8"))
            }
            if (!search.isNullOrBlank()) {
                qParams.add("q=" + java.net.URLEncoder.encode(search, "UTF-8"))
            }
            val qStr = if (qParams.isNotEmpty()) "?" + qParams.joinToString("&") else ""
            val request = api.newRequestBuilder("/api/mobile/vouchers$qStr").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val parsed = api.gson.fromJson(bodyStr, com.genieacs.client.data.model.DsBillingVoucherResponse::class.java)
                    Result.success(parsed)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getVoucherPackages(): Result<com.genieacs.client.data.model.DsBillingVoucherPackagesResponse> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/vouchers/packages").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val parsed = api.gson.fromJson(bodyStr, com.genieacs.client.data.model.DsBillingVoucherPackagesResponse::class.java)
                    Result.success(parsed)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getVoucherRequests(
        status: String? = null
    ): Result<com.genieacs.client.data.model.DsBillingVoucherRequestsResponse> = withContext(Dispatchers.IO) {
        try {
            val qParams = mutableListOf<String>()
            if (!status.isNullOrBlank() && status != "all") {
                qParams.add("status=" + java.net.URLEncoder.encode(status, "UTF-8"))
            }
            val qStr = if (qParams.isNotEmpty()) "?" + qParams.joinToString("&") else ""
            val request = api.newRequestBuilder("/api/mobile/vouchers/requests$qStr").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val parsed = api.gson.fromJson(bodyStr, com.genieacs.client.data.model.DsBillingVoucherRequestsResponse::class.java)
                    Result.success(parsed)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun submitVoucherRequest(
        serviceProfileId: Long,
        quantity: Int,
        deliveryType: String = "physical_print",
        paymentMethod: String = "deposit",
        notes: String? = null
    ): Result<com.genieacs.client.data.model.DsBillingCreateVoucherRequestResponse> = withContext(Dispatchers.IO) {
        try {
            val jsonMap = mutableMapOf<String, Any>(
                "service_profile_id" to serviceProfileId,
                "quantity" to quantity,
                "delivery_type" to deliveryType,
                "payment_method" to paymentMethod
            )
            if (!notes.isNullOrBlank()) {
                jsonMap["notes"] = notes
            }
            val requestBody = api.gson.toJson(jsonMap).toRequestBody(api.jsonMediaType)
            val request = api.newRequestBuilder("/api/mobile/vouchers/requests").post(requestBody).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val parsed = api.gson.fromJson(bodyStr, com.genieacs.client.data.model.DsBillingCreateVoucherRequestResponse::class.java)
                    Result.success(parsed)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
