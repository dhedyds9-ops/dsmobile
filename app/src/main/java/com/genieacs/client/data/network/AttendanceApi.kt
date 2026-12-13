package com.genieacs.client.data.network

import com.genieacs.client.data.model.DsBillingAttendanceRecord
import com.genieacs.client.data.model.DsBillingAttendanceTodayData
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Domain: Attendance (Absensi Lapangan).
 * Delegasi internal untuk DsBillingApiService — memisahkan logika absensi dari god class
 * tanpa mengubah API publik (pemanggil tetap memakai DsBillingApiService.*).
 * Helper bersama (client, gson, jsonMediaType, newRequestBuilder, extractErrorMessage)
 * diakses melalui instance DsBillingApiService.
 */
internal class AttendanceApi(private val api: DsBillingApiService) {

    suspend fun getTodayAttendance(): Result<DsBillingAttendanceTodayData> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/attendance/today").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = try { JsonParser.parseString(bodyStr).asJsonObject } catch (_: Exception) { null }
                    val dataObj = root?.getAsJsonObject("data")
                    val res = if (dataObj != null && !dataObj.isJsonNull) {
                        try {
                            api.gson.fromJson(dataObj, DsBillingAttendanceTodayData::class.java)
                        } catch (_: Exception) {
                            DsBillingAttendanceTodayData()
                        }
                    } else {
                        DsBillingAttendanceTodayData()
                    } ?: DsBillingAttendanceTodayData()
                    Result.success(res)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getAttendanceHistory(): Result<List<DsBillingAttendanceRecord>> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/attendance/history").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = try { JsonParser.parseString(bodyStr).asJsonObject } catch (_: Exception) { null }
                    val dataArray = root?.getAsJsonArray("data")
                    val list: List<DsBillingAttendanceRecord> =
                        if (dataArray != null && !dataArray.isJsonNull) {
                            try {
                                api.gson.fromJson(
                                    dataArray,
                                    object : TypeToken<List<DsBillingAttendanceRecord>>() {}.type
                                ) ?: emptyList()
                            } catch (_: Exception) {
                                emptyList()
                            }
                        } else {
                            emptyList()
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

    suspend fun checkInAttendance(
        lat: Double,
        lng: Double,
        notes: String? = null,
        isField: Boolean = true
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val json = JsonObject().apply {
                addProperty("latitude", lat)
                addProperty("longitude", lng)
                addProperty("notes", notes)
                addProperty("is_field_assignment", isField)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/attendance/check-in").post(json).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root.get("message")?.asString ?: "Absen masuk berhasil")
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun checkOutAttendance(
        lat: Double,
        lng: Double,
        notes: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val json = JsonObject().apply {
                addProperty("latitude", lat)
                addProperty("longitude", lng)
                addProperty("notes", notes)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/attendance/check-out").post(json).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root.get("message")?.asString ?: "Absen pulang berhasil")
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
