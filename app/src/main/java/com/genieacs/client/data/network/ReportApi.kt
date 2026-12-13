package com.genieacs.client.data.network

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class ReportApi(private val api: DsBillingApiService) {

    suspend fun getTechnicianPerformance(
        period: String = "this_month",
        technicianId: Long? = null
    ): Result<com.genieacs.client.data.model.DsBillingTechnicianPerformance> = withContext(Dispatchers.IO) {
        try {
            val path = StringBuilder("/api/mobile/reports/technician-performance?period=$period")
            if (technicianId != null) path.append("&technician_id=$technicianId")

            val request = api.newRequestBuilder(path.toString())
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = root.getAsJsonObject("data")
                    val perf = api.gson.fromJson(dataObj, com.genieacs.client.data.model.DsBillingTechnicianPerformance::class.java)
                    Result.success(perf)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getMaterialConsumption(
        period: String = "this_month"
    ): Result<com.genieacs.client.data.model.DsBillingMaterialConsumptionReport> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/reports/material-consumption?period=$period")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = root.getAsJsonObject("data")
                    val matReport = api.gson.fromJson(dataObj, com.genieacs.client.data.model.DsBillingMaterialConsumptionReport::class.java)
                    Result.success(matReport)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getActivityLogs(
        limit: Int = 30
    ): Result<List<com.genieacs.client.data.model.DsBillingActivityLogItem>> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/reports/activity-logs?limit=$limit")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArr = root.getAsJsonArray("data")
                    val list = mutableListOf<com.genieacs.client.data.model.DsBillingActivityLogItem>()
                    dataArr.forEach { el ->
                        list.add(api.gson.fromJson(el, com.genieacs.client.data.model.DsBillingActivityLogItem::class.java))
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

    suspend fun getControlCenter(branchId: Long? = null): Result<JsonObject> = withContext(Dispatchers.IO) {
        try {
            val endpoint = if (branchId != null) "/api/mobile/workforce/control-center?branch_id=$branchId" else "/api/mobile/workforce/control-center"
            val request = api.newRequestBuilder(endpoint).get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val data = root.getAsJsonObject("data") ?: root
                    Result.success(data)
                } else {
                    Result.failure(api.parseException(bodyStr, response.code))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
