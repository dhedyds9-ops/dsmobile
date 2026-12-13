package com.genieacs.client.data.network

import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.RequestBody.Companion.toRequestBody

internal class SessionApi(private val api: DsBillingApiService) {

    suspend fun getSessions(tab: String? = null, search: String? = null): Result<com.genieacs.client.data.model.DsBillingSessionResponse> = withContext(Dispatchers.IO) {
        try {
            val qParams = mutableListOf<String>()
            if (!tab.isNullOrBlank() && !tab.equals("all", true)) {
                qParams.add("tab=" + java.net.URLEncoder.encode(tab.lowercase(), "UTF-8"))
            }
            if (!search.isNullOrBlank()) {
                qParams.add("q=" + java.net.URLEncoder.encode(search, "UTF-8"))
            }
            val qStr = if (qParams.isNotEmpty()) "?" + qParams.joinToString("&") else ""
            val request = api.newRequestBuilder("/api/mobile/sessions$qStr").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val parsed = api.gson.fromJson(bodyStr, com.genieacs.client.data.model.DsBillingSessionResponse::class.java)
                    Result.success(parsed)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun kickSession(type: String, id: Long): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/sessions/$type/$id/kick")
                .post("{}".toRequestBody(api.jsonMediaType))
                .build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root.get("success")?.asBoolean ?: true)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
