package com.genieacs.client.data.network

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

internal class SystemApi(private val api: DsBillingApiService) {

    suspend fun getBootstrapData(): Result<com.genieacs.client.data.model.DsBillingBootstrapData> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/sync/bootstrap")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = root.getAsJsonObject("data")
                    val boot = api.gson.fromJson(dataObj, com.genieacs.client.data.model.DsBillingBootstrapData::class.java)
                    Result.success(boot)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun syncOfflineBatch(
        actions: List<com.genieacs.client.data.model.DsBillingOfflineAction>
    ): Result<com.genieacs.client.data.model.DsBillingSyncBatchResponse> = withContext(Dispatchers.IO) {
        try {
            val jsonRoot = JsonObject().apply {
                addProperty("device_id", android.os.Build.MODEL ?: "Android-Staff")
                addProperty("synced_at", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).format(java.util.Date()))
                add("actions", api.gson.toJsonTree(actions))
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/sync/offline-batch")
                .post(jsonRoot)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val batchRes = api.gson.fromJson(bodyStr, com.genieacs.client.data.model.DsBillingSyncBatchResponse::class.java)
                    Result.success(batchRes)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getNotifications(): Result<Pair<Int, List<com.genieacs.client.data.model.DsBillingNotification>>> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/notifications")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val unread = root.get("unread_count")?.asInt ?: 0
                    val dataArr = root.getAsJsonArray("data")
                    val list = mutableListOf<com.genieacs.client.data.model.DsBillingNotification>()
                    dataArr.forEach { el ->
                        list.add(api.gson.fromJson(el, com.genieacs.client.data.model.DsBillingNotification::class.java))
                    }
                    Result.success(Pair(unread, list))
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun markNotificationRead(id: Long): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/notifications/$id/read")
                .post("{}".toRequestBody(api.jsonMediaType))
                .build()

            api.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    Result.success(true)
                } else {
                    val bodyStr = response.body?.string() ?: ""
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun markAllNotificationsRead(): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/notifications/mark-all-read")
                .post("{}".toRequestBody(api.jsonMediaType))
                .build()

            api.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    Result.success(true)
                } else {
                    val bodyStr = response.body?.string() ?: ""
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun checkUpdate(
        versionCode: Int = 1
    ): Result<com.genieacs.client.data.model.DsBillingAppUpdateInfo> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/app/check-update?version_code=$versionCode&platform=android")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = root.getAsJsonObject("data")
                    val updateInfo = api.gson.fromJson(dataObj, com.genieacs.client.data.model.DsBillingAppUpdateInfo::class.java)
                    Result.success(updateInfo)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getSpeedtestConfig(): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/customer/speedtest/config").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val data = root.getAsJsonObject("data")
                    val publicIp = data?.get("public_ip")?.asString.orEmpty()
                    val ispName = data?.get("isp_name")?.asString.orEmpty()
                    Result.success(Pair(publicIp, ispName))
                } else {
                    Result.failure(IOException("HTTP ${response.code}"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getNetworkTopology(): Result<JsonObject> = withContext(Dispatchers.IO) {
        try {
            val req = api.newRequestBuilder("/api/mobile/network/topology")
                .get()
                .build()

            api.client.newCall(req).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root)
                } else {
                    Result.failure(api.parseException(bodyStr, response.code))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun storeNetworkNode(
        type: String,
        code: String,
        name: String,
        latitude: Double,
        longitude: Double,
        address: String? = null,
        portCount: Int = 8,
        closureType: String? = null,
        photoFile: java.io.File? = null
    ): Result<JsonObject> = withContext(Dispatchers.IO) {
        try {
            val multipartBuilder = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
                .addFormDataPart("type", type)
                .addFormDataPart("code", code)
                .addFormDataPart("name", name)
                .addFormDataPart("latitude", latitude.toString())
                .addFormDataPart("longitude", longitude.toString())
                .addFormDataPart("port_count", portCount.toString())

            if (!address.isNullOrBlank()) {
                multipartBuilder.addFormDataPart("address", address)
            }
            if (!closureType.isNullOrBlank()) {
                multipartBuilder.addFormDataPart("closure_type", closureType)
            }
            if (photoFile != null && photoFile.exists()) {
                val mediaType = "image/jpeg".toMediaType()
                val body = okhttp3.RequestBody.create(mediaType, photoFile)
                multipartBuilder.addFormDataPart("photo", photoFile.name, body)
            }

            val req = api.newRequestBuilder("/api/mobile/network/nodes/store")
                .post(multipartBuilder.build())
                .build()

            api.client.newCall(req).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root)
                } else {
                    Result.failure(api.parseException(bodyStr, response.code))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun uploadNetworkNodePhoto(
        type: String,
        id: Int,
        photoFile: java.io.File
    ): Result<JsonObject> = withContext(Dispatchers.IO) {
        try {
            val mediaType = "image/jpeg".toMediaType()
            val body = okhttp3.RequestBody.create(mediaType, photoFile)
            val multipart = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
                .addFormDataPart("photo", photoFile.name, body)
                .build()

            val req = api.newRequestBuilder("/api/mobile/network/nodes/$type/$id/photo")
                .post(multipart)
                .build()

            api.client.newCall(req).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root)
                } else {
                    Result.failure(api.parseException(bodyStr, response.code))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateDeviceLocation(
        deviceId: String,
        latitude: Double? = null,
        longitude: Double? = null,
        odpId: Long? = null,
        odpName: String? = null
    ): Result<JsonObject> = withContext(Dispatchers.IO) {
        try {
            val json = JsonObject().apply {
                addProperty("device_id", deviceId)
                if (latitude != null) addProperty("latitude", latitude)
                if (longitude != null) addProperty("longitude", longitude)
                if (odpId != null && odpId > 0) addProperty("odp_id", odpId)
                if (!odpName.isNullOrBlank()) addProperty("odp_name", odpName)
            }
            val body = json.toString().toRequestBody(api.jsonMediaType)
            val req = api.newRequestBuilder("/api/mobile/network/devices/location")
                .post(body)
                .build()

            api.client.newCall(req).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root)
                } else {
                    Result.failure(api.parseException(bodyStr, response.code))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getNode(type: String, id: Int): Result<JsonObject> = withContext(Dispatchers.IO) {
        try {
            val req = api.newRequestBuilder("/api/mobile/network/nodes/$type/$id")
                .get()
                .build()

            api.client.newCall(req).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root)
                } else {
                    Result.failure(api.parseException(bodyStr, response.code))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateNetworkNode(
        type: String,
        id: Int,
        code: String? = null,
        name: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
        address: String? = null,
        portCount: Int? = null,
        closureType: String? = null,
        ipAddress: String? = null,
        model: String? = null,
        photoFile: java.io.File? = null
    ): Result<JsonObject> = withContext(Dispatchers.IO) {
        try {
            val multipartBuilder = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            if (!code.isNullOrBlank()) multipartBuilder.addFormDataPart("code", code)
            if (!name.isNullOrBlank()) multipartBuilder.addFormDataPart("name", name)
            if (latitude != null) multipartBuilder.addFormDataPart("latitude", latitude.toString())
            if (longitude != null) multipartBuilder.addFormDataPart("longitude", longitude.toString())
            if (!address.isNullOrBlank()) multipartBuilder.addFormDataPart("address", address)
            if (portCount != null) multipartBuilder.addFormDataPart("port_count", portCount.toString())
            if (!closureType.isNullOrBlank()) multipartBuilder.addFormDataPart("closure_type", closureType)
            if (!ipAddress.isNullOrBlank()) multipartBuilder.addFormDataPart("ip_address", ipAddress)
            if (!model.isNullOrBlank()) multipartBuilder.addFormDataPart("model", model)

            if (photoFile != null && photoFile.exists()) {
                val mediaType = "image/jpeg".toMediaType()
                val body = okhttp3.RequestBody.create(mediaType, photoFile)
                multipartBuilder.addFormDataPart("photo", photoFile.name, body)
            }

            val req = api.newRequestBuilder("/api/mobile/network/nodes/$type/$id/update")
                .post(multipartBuilder.build())
                .build()

            api.client.newCall(req).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root)
                } else {
                    Result.failure(api.parseException(bodyStr, response.code))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getPartnerInfo(): Result<PartnerInfoData> = withContext(Dispatchers.IO) {
        try {
            val req = api.newRequestBuilder("/api/mobile/partner")
                .get()
                .build()

            api.client.newCall(req).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val parsed = api.gson.fromJson(bodyStr, PartnerInfoResponse::class.java)
                    if (parsed?.success == true && parsed.data != null) {
                        Result.success(parsed.data)
                    } else {
                        Result.failure(Exception("Format respon mitra tidak valid."))
                    }
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
