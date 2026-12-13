package com.genieacs.client.data.network

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal class CustomerApi(private val api: DsBillingApiService) {

    suspend fun getCustomers(
        search: String? = null,
        status: String? = null,
        serviceType: String? = null
    ): Result<List<com.genieacs.client.data.model.DsBillingCustomerItem>> = withContext(Dispatchers.IO) {
        try {
            val params = mutableListOf<String>()
            if (!search.isNullOrBlank()) params.add("q=" + java.net.URLEncoder.encode(search, "UTF-8"))
            if (!status.isNullOrBlank()) params.add("status=" + java.net.URLEncoder.encode(status, "UTF-8"))
            if (!serviceType.isNullOrBlank() && serviceType != "all") params.add("service_type=" + java.net.URLEncoder.encode(serviceType, "UTF-8"))
            params.add("per_page=100")
            val queryString = "?" + params.joinToString("&")
            val request = api.newRequestBuilder("/api/mobile/customers$queryString").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArr = root.getAsJsonArray("data")
                    val list = mutableListOf<com.genieacs.client.data.model.DsBillingCustomerItem>()
                    dataArr.forEach { el ->
                        list.add(api.gson.fromJson(el, com.genieacs.client.data.model.DsBillingCustomerItem::class.java))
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

    suspend fun getServiceProfiles(): Result<List<com.genieacs.client.data.model.DsBillingServiceProfileItem>> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/customers/service-profiles").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArr = root.getAsJsonArray("data")
                    val list = mutableListOf<com.genieacs.client.data.model.DsBillingServiceProfileItem>()
                    dataArr.forEach { el ->
                        list.add(api.gson.fromJson(el, com.genieacs.client.data.model.DsBillingServiceProfileItem::class.java))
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

    suspend fun getRouters(): Result<List<com.genieacs.client.data.model.DsBillingRouterItem>> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/customers/routers").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArr = root.getAsJsonArray("data")
                    val list = mutableListOf<com.genieacs.client.data.model.DsBillingRouterItem>()
                    dataArr.forEach { el ->
                        val obj = el.asJsonObject
                        list.add(
                            com.genieacs.client.data.model.DsBillingRouterItem(
                                id = obj.get("id").asLong,
                                name = obj.get("name").asString,
                                ip_address = obj.get("ip_address")?.asString,
                                status = obj.get("status")?.asString ?: "online"
                            )
                        )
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

    suspend fun createCustomer(req: com.genieacs.client.data.model.DsBillingCreateCustomerRequest): Result<String> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = api.gson.toJson(req).toRequestBody("application/json".toMediaType())
            val request = api.newRequestBuilder("/api/mobile/customers").post(jsonBody).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val msg = root.get("message")?.asString ?: "Pelanggan berhasil didaftarkan."
                    Result.success(msg)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateCustomer(
        id: Long,
        name: String,
        phone: String,
        address: String?,
        status: String,
        serviceProfileId: Long? = null,
        username: String? = null,
        password: String? = null,
        email: String? = null,
        dueDate: String? = null,
        dueDateReason: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("name", name.trim())
                addProperty("phone", phone.trim())
                if (!email.isNullOrBlank()) addProperty("email", email.trim())
                if (!address.isNullOrBlank()) addProperty("address", address.trim())
                addProperty("status", status.trim().lowercase())
                if (serviceProfileId != null) addProperty("service_profile_id", serviceProfileId)
                if (!username.isNullOrBlank()) addProperty("username", username.trim())
                if (!password.isNullOrBlank()) addProperty("password", password.trim())
                if (!dueDate.isNullOrBlank()) addProperty("due_date", dueDate.trim())
                if (!dueDateReason.isNullOrBlank()) addProperty("due_date_reason", dueDateReason.trim())
            }.toString().toRequestBody("application/json".toMediaType())

            val request = api.newRequestBuilder("/api/mobile/customers/$id").put(jsonBody).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val msg = root.get("message")?.asString ?: "Data pelanggan berhasil diperbarui."
                    Result.success(msg)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getCustomerInvoices(customerId: Long): Result<List<com.genieacs.client.data.model.DsBillingInvoiceItem>> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/customers/$customerId/invoices").get().build()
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
}
