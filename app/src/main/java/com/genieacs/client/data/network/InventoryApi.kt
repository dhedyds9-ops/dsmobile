package com.genieacs.client.data.network

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.RequestBody.Companion.toRequestBody

internal class InventoryApi(private val api: DsBillingApiService) {

    suspend fun getMyStock(search: String? = null): Result<List<com.genieacs.client.data.model.DsBillingCustodyItem>> = withContext(Dispatchers.IO) {
        try {
            val queryParam = if (!search.isNullOrBlank()) "?search=" + java.net.URLEncoder.encode(search, "UTF-8") else ""
            val request = api.newRequestBuilder("/api/mobile/inventory/my-stock$queryParam")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArray = root.getAsJsonArray("data")
                    val type = object : TypeToken<List<com.genieacs.client.data.model.DsBillingCustodyItem>>() {}.type
                    val list: List<com.genieacs.client.data.model.DsBillingCustodyItem> = api.gson.fromJson(dataArray, type)
                    Result.success(list)
                } else if (response.code == 401) {
                    Result.failure(SessionExpiredException())
                } else {
                    val errMsg = api.extractErrorMessage(bodyStr, response.code)
                    Result.failure(Exception(errMsg))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getWarehouseItems(search: String? = null, category: String? = null): Result<List<com.genieacs.client.data.model.DsBillingWarehouseItem>> = withContext(Dispatchers.IO) {
        try {
            val queryParams = mutableListOf<String>()
            queryParams.add("per_page=all")
            if (!search.isNullOrBlank()) {
                queryParams.add("search=" + java.net.URLEncoder.encode(search, "UTF-8"))
            }
            if (!category.isNullOrBlank()) {
                queryParams.add("category=" + java.net.URLEncoder.encode(category, "UTF-8"))
            }
            val queryString = if (queryParams.isNotEmpty()) "?" + queryParams.joinToString("&") else ""
            val request = api.newRequestBuilder("/api/mobile/inventory/items$queryString")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArray = root.getAsJsonArray("data")
                    val type = object : TypeToken<List<com.genieacs.client.data.model.DsBillingWarehouseItem>>() {}.type
                    val list: List<com.genieacs.client.data.model.DsBillingWarehouseItem> = api.gson.fromJson(dataArray, type)
                    Result.success(list)
                } else if (response.code == 401) {
                    Result.failure(SessionExpiredException())
                } else {
                    val errMsg = api.extractErrorMessage(bodyStr, response.code)
                    Result.failure(Exception(errMsg))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createRequisition(
        items: List<Pair<Long, Double>>,
        notes: String? = null,
        requisitionType: String = "dispatch_request",
        urgency: String = "normal",
        warehouseId: Long? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val jsonArray = com.google.gson.JsonArray()
            items.forEach { (itemId, qty) ->
                val obj = JsonObject().apply {
                    addProperty("item_id", itemId)
                    addProperty("quantity", qty)
                }
                jsonArray.add(obj)
            }
            val jsonBody = JsonObject().apply {
                add("items", jsonArray)
                addProperty("requisition_type", requisitionType)
                addProperty("urgency", urgency)
                if (warehouseId != null) {
                    addProperty("warehouse_id", warehouseId)
                }
                if (!notes.isNullOrBlank()) {
                    addProperty("notes", notes)
                }
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/inventory/requisitions")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    Result.success(true)
                } else {
                    val bodyStr = response.body?.string() ?: ""
                    val errMsg = api.extractErrorMessage(bodyStr, response.code)
                    Result.failure(Exception(errMsg))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun transferCustody(custodyId: Long, toUserId: Long, quantity: Double, notes: String? = null): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("custody_id", custodyId)
                addProperty("to_user_id", toUserId)
                addProperty("quantity", quantity)
                if (!notes.isNullOrBlank()) {
                    addProperty("notes", notes)
                }
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/inventory/custody/transfer")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    Result.success(true)
                } else {
                    val bodyStr = response.body?.string() ?: ""
                    val errMsg = api.extractErrorMessage(bodyStr, response.code)
                    Result.failure(Exception(errMsg))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun returnMaterial(custodyId: Long, quantity: Double, condition: String, notes: String? = null): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("custody_id", custodyId)
                addProperty("quantity", quantity)
                addProperty("condition", condition)
                if (!notes.isNullOrBlank()) {
                    addProperty("notes", notes)
                }
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/inventory/returns")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    Result.success(true)
                } else {
                    val bodyStr = response.body?.string() ?: ""
                    val errMsg = api.extractErrorMessage(bodyStr, response.code)
                    Result.failure(Exception(errMsg))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun recordCustomerMaterialUsage(
        customerId: Long? = null,
        serialNumber: String? = null,
        materialType: String? = null,
        itemId: Long? = null,
        quantity: Double = 1.0,
        notes: String? = null,
        ticketId: Long? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val json = JsonObject().apply {
                if (customerId != null) addProperty("customer_id", customerId)
                if (!serialNumber.isNullOrBlank()) addProperty("serial_number", serialNumber)
                if (!materialType.isNullOrBlank()) addProperty("material_type", materialType)
                if (itemId != null) addProperty("item_id", itemId)
                addProperty("quantity", quantity)
                if (!notes.isNullOrBlank()) addProperty("notes", notes)
                if (ticketId != null) addProperty("ticket_id", ticketId)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/inventory/customer-usage").post(json).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root.get("message")?.asString ?: "Pemakaian material berhasil dicatat")
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
