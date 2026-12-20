package com.genieacs.client.data.network

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal class TicketApi(private val api: DsBillingApiService) {

    suspend fun uploadTicketEvidencePhoto(
        ticketId: Long,
        photoType: String,
        imageBytes: ByteArray,
        filename: String,
        caption: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
        accuracy: Float? = null,
        uuid: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val mediaType = "image/jpeg".toMediaType()
            val fileBody = imageBytes.toRequestBody(mediaType)
            val multipartBuilder = okhttp3.MultipartBody.Builder()
                .setType(okhttp3.MultipartBody.FORM)
                .addFormDataPart("photo", filename, fileBody)
                .addFormDataPart("type", photoType)
            if (!caption.isNullOrBlank()) {
                multipartBuilder.addFormDataPart("caption", caption)
            }
            if (latitude != null) {
                multipartBuilder.addFormDataPart("latitude", latitude.toString())
            }
            if (longitude != null) {
                multipartBuilder.addFormDataPart("longitude", longitude.toString())
            }
            if (accuracy != null) {
                multipartBuilder.addFormDataPart("accuracy", accuracy.toString())
            }
            if (!uuid.isNullOrBlank()) {
                multipartBuilder.addFormDataPart("uuid", uuid)
            }

            val request = api.newRequestBuilder("/api/mobile/tickets/$ticketId/evidence")
                .post(multipartBuilder.build())
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    Result.success("Foto kendala tiket berhasil diunggah")
                } else {
                    val errMsg = api.extractErrorMessage(bodyStr, response.code)
                    Result.failure(Exception(errMsg))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getTickets(
        status: String? = null,
        search: String? = null
    ): Result<List<com.genieacs.client.data.model.DsBillingTicketItem>> = withContext(Dispatchers.IO) {
        try {
            val qParams = mutableListOf<String>()
            if (!status.isNullOrBlank()) {
                qParams.add("status=" + java.net.URLEncoder.encode(status, "UTF-8"))
            }
            if (!search.isNullOrBlank()) {
                qParams.add("q=" + java.net.URLEncoder.encode(search, "UTF-8"))
            }
            val qStr = if (qParams.isNotEmpty()) "?" + qParams.joinToString("&") else ""
            val request = api.newRequestBuilder("/api/mobile/tickets$qStr").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArr = root.getAsJsonArray("data") ?: com.google.gson.JsonArray()
                    val typeToken = object : com.google.gson.reflect.TypeToken<List<com.genieacs.client.data.model.DsBillingTicketItem>>() {}.type
                    val list: List<com.genieacs.client.data.model.DsBillingTicketItem> = api.gson.fromJson(dataArr, typeToken) ?: emptyList()
                    Result.success(list)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createTicket(
        title: String,
        description: String,
        customerId: Long? = null,
        priority: String = "medium",
        category: String? = null
    ): Result<Long?> = withContext(Dispatchers.IO) {
        try {
            val json = JsonObject().apply {
                addProperty("title", title)
                addProperty("description", description)
                if (customerId != null && customerId > 0) {
                    addProperty("customer_id", customerId)
                }
                addProperty("priority", priority)
                if (!category.isNullOrBlank()) {
                    addProperty("category", category)
                }
            }
            val request = api.newRequestBuilder("/api/mobile/tickets")
                .post(json.toString().toRequestBody(api.jsonMediaType))
                .build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val createdId = try {
                        val root = JsonParser.parseString(bodyStr).asJsonObject
                        val dataObj = when {
                            root.has("data") && root.get("data").isJsonObject -> root.getAsJsonObject("data")
                            root.has("ticket") && root.get("ticket").isJsonObject -> root.getAsJsonObject("ticket")
                            else -> root
                        }
                        if (dataObj.has("id") && !dataObj.get("id").isJsonNull) dataObj.get("id").asLong else null
                    } catch (_: Exception) {
                        null
                    }
                    Result.success(createdId)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
