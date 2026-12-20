package com.genieacs.client.data.network

import com.genieacs.client.data.model.DsBillingWorkOrder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal class WorkOrderApi(private val api: DsBillingApiService) {

    suspend fun getWorkOrders(
        status: String? = null,
        priority: String? = null,
        search: String? = null
    ): Result<List<DsBillingWorkOrder>> = withContext(Dispatchers.IO) {
        try {
            val queryParams = mutableListOf<String>()
            if (!status.isNullOrBlank() && !status.equals("ALL", true)) {
                queryParams.add("status=" + java.net.URLEncoder.encode(status, "UTF-8"))
            }
            if (!priority.isNullOrBlank()) {
                queryParams.add("priority=" + java.net.URLEncoder.encode(priority, "UTF-8"))
            }
            if (!search.isNullOrBlank()) {
                queryParams.add("search=" + java.net.URLEncoder.encode(search, "UTF-8"))
            }

            val queryString = if (queryParams.isNotEmpty()) "?" + queryParams.joinToString("&") else ""
            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders$queryString")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr)
                    val dataArray: com.google.gson.JsonArray? = when {
                        root.isJsonObject && root.asJsonObject.has("data") -> {
                            val dataElem = root.asJsonObject.get("data")
                            when {
                                dataElem.isJsonArray -> dataElem.asJsonArray
                                dataElem.isJsonObject -> {
                                    val dataObj = dataElem.asJsonObject
                                    if (dataObj.has("data") && dataObj.get("data").isJsonArray) {
                                        dataObj.getAsJsonArray("data")
                                    } else {
                                        val arr = com.google.gson.JsonArray()
                                        for (entry in dataObj.entrySet()) {
                                            if (entry.value.isJsonObject) {
                                                arr.add(entry.value)
                                            }
                                        }
                                        arr
                                    }
                                }
                                else -> null
                            }
                        }
                        root.isJsonArray -> root.asJsonArray
                        else -> null
                    }

                    if (dataArray != null) {
                        val list = mutableListOf<DsBillingWorkOrder>()
                        for (elem in dataArray) {
                            if (elem != null && elem.isJsonObject) {
                                try {
                                    val item = api.gson.fromJson(elem, DsBillingWorkOrder::class.java)
                                    if (item != null) {
                                        list.add(item)
                                    }
                                } catch (e: Exception) {
                                    // Tolerant skip to protect operational continuity
                                }
                            }
                        }
                        Result.success(list)
                    } else {
                        Result.success(emptyList())
                    }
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

    suspend fun getWorkOrderDetail(id: Long): Result<DsBillingWorkOrder> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$id")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr)
                    val order = if (root.isJsonObject) {
                        val rootObj = root.asJsonObject
                        val dataElem = if (rootObj.has("data")) rootObj.get("data") else rootObj
                        if (dataElem != null && dataElem.isJsonObject) {
                            api.gson.fromJson(dataElem.asJsonObject, DsBillingWorkOrder::class.java)
                        } else {
                            api.gson.fromJson(rootObj, DsBillingWorkOrder::class.java)
                        }
                    } else {
                        api.gson.fromJson(root, DsBillingWorkOrder::class.java)
                    }
                    Result.success(order)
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

    suspend fun updateWorkOrderStatus(
        id: Long,
        targetStatus: String,
        notes: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
        accuracy: Float? = null,
        force: Boolean = false,
        rootCause: String? = null,
        resolutionCode: String? = null
    ): Result<DsBillingWorkOrder> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("status", targetStatus)
                if (!notes.isNullOrBlank()) {
                    addProperty("notes", notes)
                }
                if (latitude != null) {
                    addProperty("latitude", latitude)
                }
                if (longitude != null) {
                    addProperty("longitude", longitude)
                }
                if (accuracy != null) {
                    addProperty("accuracy", accuracy)
                }
                if (force) {
                    addProperty("force", true)
                }
                if (!rootCause.isNullOrBlank()) {
                    addProperty("root_cause", rootCause)
                }
                if (!resolutionCode.isNullOrBlank()) {
                    addProperty("resolution_code", resolutionCode)
                }
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$id/status")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = if (root.has("data") && root.get("data").isJsonObject) {
                        root.getAsJsonObject("data")
                    } else null
                    if (dataObj != null) {
                        val order = api.gson.fromJson(dataObj, DsBillingWorkOrder::class.java)
                        Result.success(order)
                    } else {
                        // Fallback simple success
                        Result.success(DsBillingWorkOrder(id = id, uuid = null, title = null, description = null, type = null, status = targetStatus, priority = null, scheduled_at = null, started_at = null, completed_at = null, customer_id = null, customer = null))
                    }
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

    suspend fun assignWorkOrder(
        id: Long,
        technicianId: Long,
        notes: String? = null
    ): Result<DsBillingWorkOrder> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("technician_id", technicianId)
                if (!notes.isNullOrBlank()) {
                    addProperty("notes", notes)
                }
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$id/assign")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = root.getAsJsonObject("data")
                    val order = api.gson.fromJson(dataObj, DsBillingWorkOrder::class.java)
                    Result.success(order)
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

    suspend fun acceptWorkOrder(
        id: Long,
        notes: String? = null
    ): Result<DsBillingWorkOrder> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                if (!notes.isNullOrBlank()) {
                    addProperty("notes", notes)
                }
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$id/accept")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = if (root.has("data") && root.get("data").isJsonObject) {
                        root.getAsJsonObject("data")
                    } else null
                    if (dataObj != null) {
                        val order = api.gson.fromJson(dataObj, DsBillingWorkOrder::class.java)
                        Result.success(order)
                    } else {
                        Result.success(DsBillingWorkOrder(id = id, uuid = null, title = null, description = null, type = null, status = "accepted", priority = null, scheduled_at = null, started_at = null, completed_at = null, customer_id = null, customer = null))
                    }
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

    suspend fun rejectWorkOrder(
        id: Long,
        reason: String
    ): Result<DsBillingWorkOrder> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("reason", reason)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$id/reject")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = if (root.has("data") && root.get("data").isJsonObject) {
                        root.getAsJsonObject("data")
                    } else null
                    if (dataObj != null) {
                        val order = api.gson.fromJson(dataObj, DsBillingWorkOrder::class.java)
                        Result.success(order)
                    } else {
                        Result.success(DsBillingWorkOrder(id = id, uuid = null, title = null, description = null, type = null, status = "open", priority = null, scheduled_at = null, started_at = null, completed_at = null, customer_id = null, customer = null))
                    }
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

    suspend fun getTicketOptions(): Result<Map<String, Any>> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/workforce/tickets/options")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = if (root.has("data") && root.get("data").isJsonObject) {
                        root.getAsJsonObject("data")
                    } else root
                    val mapType = object : com.google.gson.reflect.TypeToken<Map<String, Any>>() {}.type
                    val map = api.gson.fromJson<Map<String, Any>>(dataObj, mapType)
                    Result.success(map)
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

    suspend fun getMaintenanceOptions(): Result<Map<String, Any>> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/workforce/maintenance/options")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = if (root.has("data") && root.get("data").isJsonObject) {
                        root.getAsJsonObject("data")
                    } else root
                    val mapType = object : com.google.gson.reflect.TypeToken<Map<String, Any>>() {}.type
                    val map = api.gson.fromJson<Map<String, Any>>(dataObj, mapType)
                    Result.success(map)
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

    suspend fun saveMaintenanceChecklist(workOrderId: Long, checklistResults: Map<String, Any>): Result<DsBillingWorkOrder> = withContext(Dispatchers.IO) {
        try {
            val json = JsonObject().apply {
                add("checklist_results", api.gson.toJsonTree(checklistResults))
            }
            val body = json.toString().toRequestBody("application/json".toMediaType())
            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$workOrderId/maintenance/checklist")
                .post(body)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = if (root.has("data") && root.get("data").isJsonObject) {
                        root.getAsJsonObject("data")
                    } else root
                    val wo = api.gson.fromJson(dataObj, DsBillingWorkOrder::class.java)
                    Result.success(wo)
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

    suspend fun saveMaintenanceInspection(
        workOrderId: Long,
        inspectionResult: String,
        measurements: Map<String, Any>? = null,
        recommendations: String? = null,
        hasCriticalIssue: Boolean = false,
        criticalIssueTitle: String? = null,
        criticalIssueDescription: String? = null
    ): Result<DsBillingWorkOrder> = withContext(Dispatchers.IO) {
        try {
            val json = JsonObject().apply {
                addProperty("inspection_result", inspectionResult)
                if (measurements != null) {
                    add("measurements", api.gson.toJsonTree(measurements))
                }
                if (!recommendations.isNullOrBlank()) {
                    addProperty("recommendations", recommendations)
                }
                addProperty("has_critical_issue", hasCriticalIssue)
                if (!criticalIssueTitle.isNullOrBlank()) {
                    addProperty("critical_issue_title", criticalIssueTitle)
                }
                if (!criticalIssueDescription.isNullOrBlank()) {
                    addProperty("critical_issue_description", criticalIssueDescription)
                }
            }
            val body = json.toString().toRequestBody("application/json".toMediaType())
            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$workOrderId/maintenance/inspection")
                .post(body)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = if (root.has("data") && root.get("data").isJsonObject) {
                        root.getAsJsonObject("data").getAsJsonObject("work_order")
                    } else root
                    val wo = api.gson.fromJson(dataObj, DsBillingWorkOrder::class.java)
                    Result.success(wo)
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

    suspend fun getTechnicians(): Result<List<com.genieacs.client.data.model.DsBillingTechnician>> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/workforce/technicians")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArray = root.getAsJsonArray("data")
                    val type = object : TypeToken<List<com.genieacs.client.data.model.DsBillingTechnician>>() {}.type
                    val list: List<com.genieacs.client.data.model.DsBillingTechnician> = api.gson.fromJson(dataArray, type)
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

    suspend fun startWorkOrder(
        id: Long,
        latitude: Double? = null,
        longitude: Double? = null,
        accuracy: Float? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        updateWorkOrderStatus(id, "in_progress", null, latitude, longitude, accuracy).map { true }
    }

    suspend fun completeWorkOrder(
        id: Long,
        notes: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
        accuracy: Float? = null,
        force: Boolean = false
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        updateWorkOrderStatus(id, "completed", notes, latitude, longitude, accuracy, force).map { true }
    }

    suspend fun addMaterialUsage(
        workOrderId: Long,
        materialId: String,
        materialName: String,
        quantity: Int,
        serialNumber: String? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("material_id", materialId)
                addProperty("material_name", materialName)
                addProperty("quantity", quantity)
                if (!serialNumber.isNullOrBlank()) {
                    addProperty("serial_number", serialNumber)
                }
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$workOrderId/materials")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code in 200..299) {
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

    suspend fun addChecklist(
        workOrderId: Long,
        item: String
    ): Result<com.genieacs.client.data.model.DsBillingChecklist> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("item", item)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$workOrderId/checklists")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = root.getAsJsonObject("data")
                    val checklist = api.gson.fromJson(dataObj, com.genieacs.client.data.model.DsBillingChecklist::class.java)
                    Result.success(checklist)
                } else {
                    val errMsg = api.extractErrorMessage(bodyStr, response.code)
                    Result.failure(Exception(errMsg))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun toggleChecklist(
        workOrderId: Long,
        checklistId: Long,
        completed: Boolean? = null
    ): Result<com.genieacs.client.data.model.DsBillingChecklist> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                if (completed != null) {
                    addProperty("completed", completed)
                }
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$workOrderId/checklists/$checklistId/toggle")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = root.getAsJsonObject("data")
                    val checklist = api.gson.fromJson(dataObj, com.genieacs.client.data.model.DsBillingChecklist::class.java)
                    Result.success(checklist)
                } else {
                    val errMsg = api.extractErrorMessage(bodyStr, response.code)
                    Result.failure(Exception(errMsg))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveMeasurements(
        workOrderId: Long,
        rxPower: Double,
        txPower: Double? = null,
        notes: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("optical_rx_power", rxPower)
                if (txPower != null) {
                    addProperty("optical_tx_power", txPower)
                }
                if (!notes.isNullOrBlank()) {
                    addProperty("notes", notes)
                }
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$workOrderId/measurements")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val quality = root.getAsJsonObject("data")?.get("quality")?.asString ?: "Tersimpan"
                    Result.success(quality)
                } else {
                    val errMsg = api.extractErrorMessage(bodyStr, response.code)
                    Result.failure(Exception(errMsg))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun uploadEvidencePhoto(
        workOrderId: Long,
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

            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$workOrderId/evidence")
                .post(multipartBuilder.build())
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    Result.success("Foto berhasil diunggah")
                } else {
                    val errMsg = api.extractErrorMessage(bodyStr, response.code)
                    Result.failure(Exception(errMsg))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveSignature(
        workOrderId: Long,
        signatureBase64: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("signature", signatureBase64)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/workforce/work-orders/$workOrderId/sign")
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

    suspend fun logGPS(lat: Double, lng: Double): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("latitude", lat)
                addProperty("longitude", lng)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/workforce/gps/log")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                Result.success(response.isSuccessful)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun askAi(prompt: String, context: String = ""): Result<String> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("prompt", prompt)
                addProperty("network_context", context)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/ai/ask")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val answer = root.get("answer")?.asString ?: "Perintah diproses."
                    Result.success(answer)
                } else {
                    Result.failure(Exception("Gagal menghubungi asisten AI (HTTP ${response.code})"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
