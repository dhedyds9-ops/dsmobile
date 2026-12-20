package com.genieacs.client.data.network

import com.genieacs.client.data.model.DsBillingApprover
import com.genieacs.client.data.model.DsBillingCustomer
import com.genieacs.client.data.model.DsBillingEvidencePhoto
import com.genieacs.client.data.model.DsBillingLoginResponse
import com.genieacs.client.data.model.DsBillingRevenueSummary
import com.genieacs.client.data.model.DsBillingTechnician
import com.genieacs.client.data.model.DsBillingTicket
import com.genieacs.client.data.model.DsBillingUser
import com.genieacs.client.data.model.DsBillingWorkOrder
import com.genieacs.client.data.model.DsBillingWorkOrderPermissions
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class SessionExpiredException(message: String = "Sesi telah berakhir. Silakan login kembali.") : Exception(message)
class AccessDeniedException(message: String) : Exception(message)
class AttendanceRequiredException(message: String = "Pengguna harus melakukan absensi masuk sebelum menjalankan aktivitas operasional.") : Exception(message)

/**
 * Facade klien REST API dsBilling Enterprise untuk aplikasi mobile.
 *
 * Kelas ini kini hanya bertindak sebagai facade tipis: helper HTTP bersama (client, gson,
 * jsonMediaType, newRequestBuilder, extractErrorMessage, parseException) tetap di sini dan
 * bersifat `internal`, sedangkan seluruh logika endpoint dipisah ke delegate per-domain
 * (AuthApi, WorkOrderApi, InventoryApi, NetworkApi, CustomerApi, TicketApi, BillingApi,
 * SessionApi, VoucherApi, ReportApi, SystemApi, AttendanceApi).
 *
 * API publik TIDAK berubah — semua pemanggil tetap memakai DsBillingApiService.<method>().
 */
class DsBillingApiService(
    private val baseUrl: String,
    private val authToken: String = ""
) {

    /**
     * Client per-instance dibuat dari [sharedClient] via newBuilder() sehingga
     * connection pool & thread pool OkHttp dipakai bersama lintas Activity
     * (menghindari pembuatan pool baru setiap Activity dibuka), sementara
     * interceptor token tetap spesifik per instance.
     */
    internal val client: OkHttpClient = sharedClient.newBuilder()
        .addInterceptor(createSessionExpiredInterceptor(authToken))
        .build()

    internal val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    internal val gson = createGson()

    private val authApi by lazy { AuthApi(this) }
    private val workOrderApi by lazy { WorkOrderApi(this) }
    private val inventoryApi by lazy { InventoryApi(this) }
    private val networkApi by lazy { NetworkApi(this) }
    private val customerApi by lazy { CustomerApi(this) }
    private val ticketApi by lazy { TicketApi(this) }
    private val billingApi by lazy { BillingApi(this) }
    private val sessionApi by lazy { SessionApi(this) }
    private val voucherApi by lazy { VoucherApi(this) }
    private val reportApi by lazy { ReportApi(this) }
    private val systemApi by lazy { SystemApi(this) }
    private val attendanceApi by lazy { AttendanceApi(this) }

    companion object {
        /**
         * OkHttpClient dasar bersama (singleton) — connection pool & thread pool
         * dipakai ulang oleh semua instance DsBillingApiService sehingga koneksi
         * TCP tetap hangat dan tidak dibuat ulang setiap Activity dibuka.
         */
        private val sharedClient: OkHttpClient by lazy {
            val builder = OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .callTimeout(90, TimeUnit.SECONDS)
                .connectionPool(okhttp3.ConnectionPool(10, 5, TimeUnit.MINUTES))
                .retryOnConnectionFailure(true)

            // Disk HTTP cache: respons GET yang cacheable (mis. daftar device/OLT/ODP) dapat
            // disajikan dari cache tanpa memanggil server. Aman karena backend menyertakan
            // Vary: Authorization sehingga cache tidak tertukar antar pengguna.
            try {
                val cacheDir = com.genieacs.client.GenieAcsApp.httpCacheDir()
                if (cacheDir != null) {
                    builder.cache(okhttp3.Cache(cacheDir, 20L * 1024 * 1024))
                }
            } catch (_: Throwable) {
                // Abaikan: bila cache tidak dapat dibuat, lanjut tanpa disk cache.
            }

            builder.build()
        }

        fun createSessionExpiredInterceptor(authToken: String): okhttp3.Interceptor {
            return okhttp3.Interceptor { chain ->
                val request = chain.request()
                val response = chain.proceed(request)
                val path = request.url.encodedPath
                if (
                    response.code == 401 &&
                    authToken.isNotBlank() &&
                    !path.endsWith("/login") &&
                    !path.endsWith("/auth/qr/authenticate")
                ) {
                    com.genieacs.client.GenieAcsApp.handleSessionExpired()
                }
                response
            }
        }
        fun createGson(): Gson {
            return GsonBuilder()
                .registerTypeAdapter(DsBillingCustomer::class.java, JsonDeserializer<DsBillingCustomer?> { json, _, _ ->
                    if (json == null || json.isJsonNull || !json.isJsonObject) {
                        null
                    } else {
                        try {
                            val obj = json.asJsonObject
                            DsBillingCustomer(
                                id = if (obj.has("id") && !obj.get("id").isJsonNull) {
                                    try { obj.get("id").asLong } catch (_: Exception) { null }
                                } else null,
                                name = if (obj.has("name") && !obj.get("name").isJsonNull) obj.get("name").asString else null,
                                email = if (obj.has("email") && !obj.get("email").isJsonNull) obj.get("email").asString else null,
                                phone = if (obj.has("phone") && !obj.get("phone").isJsonNull) obj.get("phone").asString else null,
                                whatsapp = if (obj.has("whatsapp") && !obj.get("whatsapp").isJsonNull) obj.get("whatsapp").asString else null,
                                address = if (obj.has("address") && !obj.get("address").isJsonNull) obj.get("address").asString else null,
                                customer_code = if (obj.has("customer_code") && !obj.get("customer_code").isJsonNull) obj.get("customer_code").asString else null,
                                pppoe_username = if (obj.has("pppoe_username") && !obj.get("pppoe_username").isJsonNull) obj.get("pppoe_username").asString else null,
                                onu_sn = if (obj.has("onu_sn") && !obj.get("onu_sn").isJsonNull) obj.get("onu_sn").asString else null,
                                reseller_id = if (obj.has("reseller_id") && !obj.get("reseller_id").isJsonNull) {
                                    try { obj.get("reseller_id").asLong } catch (_: Exception) { null }
                                } else null,
                                reseller_name = if (obj.has("reseller_name") && !obj.get("reseller_name").isJsonNull) obj.get("reseller_name").asString else null,
                                package_name = if (obj.has("package_name") && !obj.get("package_name").isJsonNull) obj.get("package_name").asString else null,
                                latitude = if (obj.has("latitude") && !obj.get("latitude").isJsonNull) {
                                    try { obj.get("latitude").asDouble } catch (_: Exception) { null }
                                } else null,
                                longitude = if (obj.has("longitude") && !obj.get("longitude").isJsonNull) {
                                    try { obj.get("longitude").asDouble } catch (_: Exception) { null }
                                } else null
                            )
                        } catch (_: Exception) {
                            null
                        }
                    }
                })
                .registerTypeAdapter(DsBillingTicket::class.java, JsonDeserializer<DsBillingTicket?> { json, _, _ ->
                    if (json == null || json.isJsonNull || !json.isJsonObject) {
                        null
                    } else {
                        try {
                            val obj = json.asJsonObject
                            val photosList = mutableListOf<String>()
                            if (obj.has("photos") && !obj.get("photos").isJsonNull) {
                                val photosElem = obj.get("photos")
                                if (photosElem.isJsonArray) {
                                    for (p in photosElem.asJsonArray) {
                                        if (p.isJsonPrimitive) {
                                            photosList.add(p.asString)
                                        } else if (p.isJsonObject) {
                                            val pObj = p.asJsonObject
                                            val url = when {
                                                pObj.has("url") && !pObj.get("url").isJsonNull -> pObj.get("url").asString
                                                pObj.has("path") && !pObj.get("path").isJsonNull -> pObj.get("path").asString
                                                else -> ""
                                            }
                                            if (url.isNotBlank()) photosList.add(url)
                                        }
                                    }
                                } else if (photosElem.isJsonObject) {
                                    for (entry in photosElem.asJsonObject.entrySet()) {
                                        if (entry.value.isJsonPrimitive) {
                                            photosList.add(entry.value.asString)
                                        } else if (entry.value.isJsonObject) {
                                            val pObj = entry.value.asJsonObject
                                            val url = when {
                                                pObj.has("url") && !pObj.get("url").isJsonNull -> pObj.get("url").asString
                                                pObj.has("path") && !pObj.get("path").isJsonNull -> pObj.get("path").asString
                                                else -> ""
                                            }
                                            if (url.isNotBlank()) photosList.add(url)
                                        }
                                    }
                                } else if (photosElem.isJsonPrimitive) {
                                    val str = photosElem.asString.trim()
                                    if (str.isNotBlank()) photosList.add(str)
                                }
                            }

                            DsBillingTicket(
                                id = if (obj.has("id") && !obj.get("id").isJsonNull) {
                                    try { obj.get("id").asLong } catch (_: Exception) { 0L }
                                } else 0L,
                                ticket_number = if (obj.has("ticket_number") && !obj.get("ticket_number").isJsonNull) obj.get("ticket_number").asString else null,
                                ticket_code = if (obj.has("ticket_code") && !obj.get("ticket_code").isJsonNull) obj.get("ticket_code").asString else null,
                                subject = if (obj.has("subject") && !obj.get("subject").isJsonNull) obj.get("subject").asString else null,
                                status = if (obj.has("status") && !obj.get("status").isJsonNull) obj.get("status").asString else null,
                                priority = if (obj.has("priority") && !obj.get("priority").isJsonNull) obj.get("priority").asString else null,
                                reseller_id = if (obj.has("reseller_id") && !obj.get("reseller_id").isJsonNull) {
                                    try { obj.get("reseller_id").asLong } catch (_: Exception) { null }
                                } else null,
                                reseller_name = if (obj.has("reseller_name") && !obj.get("reseller_name").isJsonNull) obj.get("reseller_name").asString else null,
                                object_name = if (obj.has("object_name") && !obj.get("object_name").isJsonNull) obj.get("object_name").asString else null,
                                latitude = if (obj.has("latitude") && !obj.get("latitude").isJsonNull) {
                                    try { obj.get("latitude").asDouble } catch (_: Exception) { null }
                                } else null,
                                longitude = if (obj.has("longitude") && !obj.get("longitude").isJsonNull) {
                                    try { obj.get("longitude").asDouble } catch (_: Exception) { null }
                                } else null,
                                photos = photosList
                            )
                        } catch (_: Exception) {
                            null
                        }
                    }
                })
                .registerTypeAdapter(DsBillingTechnician::class.java, JsonDeserializer<DsBillingTechnician?> { json, _, _ ->
                    if (json == null || json.isJsonNull || !json.isJsonObject) {
                        null
                    } else {
                        try {
                            val obj = json.asJsonObject
                            DsBillingTechnician(
                                id = if (obj.has("id") && !obj.get("id").isJsonNull) {
                                    try { obj.get("id").asLong } catch (_: Exception) { 0L }
                                } else 0L,
                                name = if (obj.has("name") && !obj.get("name").isJsonNull) obj.get("name").asString else "",
                                email = if (obj.has("email") && !obj.get("email").isJsonNull) obj.get("email").asString else null,
                                phone = if (obj.has("phone") && !obj.get("phone").isJsonNull) obj.get("phone").asString else null,
                                whatsapp = if (obj.has("whatsapp") && !obj.get("whatsapp").isJsonNull) obj.get("whatsapp").asString else null,
                                job_title = if (obj.has("job_title") && !obj.get("job_title").isJsonNull) obj.get("job_title").asString else null,
                                branch_id = if (obj.has("branch_id") && !obj.get("branch_id").isJsonNull) {
                                    try { obj.get("branch_id").asLong } catch (_: Exception) { null }
                                } else null
                            )
                        } catch (_: Exception) {
                            null
                        }
                    }
                })
                .registerTypeAdapter(DsBillingApprover::class.java, JsonDeserializer<DsBillingApprover?> { json, _, _ ->
                    if (json == null || json.isJsonNull || !json.isJsonObject) {
                        null
                    } else {
                        try {
                            val obj = json.asJsonObject
                            DsBillingApprover(
                                id = if (obj.has("id") && !obj.get("id").isJsonNull) {
                                    try { obj.get("id").asLong } catch (_: Exception) { 0L }
                                } else 0L,
                                name = if (obj.has("name") && !obj.get("name").isJsonNull) obj.get("name").asString else ""
                            )
                        } catch (_: Exception) {
                            null
                        }
                    }
                })
                .registerTypeAdapter(DsBillingWorkOrderPermissions::class.java, JsonDeserializer<DsBillingWorkOrderPermissions?> { json, _, _ ->
                    if (json == null || json.isJsonNull || !json.isJsonObject) {
                        DsBillingWorkOrderPermissions()
                    } else {
                        try {
                            val obj = json.asJsonObject
                            DsBillingWorkOrderPermissions(
                                can_start = if (obj.has("can_start") && !obj.get("can_start").isJsonNull) obj.get("can_start").asBoolean else false,
                                can_request_approval = if (obj.has("can_request_approval") && !obj.get("can_request_approval").isJsonNull) obj.get("can_request_approval").asBoolean else false,
                                can_complete = if (obj.has("can_complete") && !obj.get("can_complete").isJsonNull) obj.get("can_complete").asBoolean else false,
                                can_approve = if (obj.has("can_approve") && !obj.get("can_approve").isJsonNull) obj.get("can_approve").asBoolean else false,
                                can_assign = if (obj.has("can_assign") && !obj.get("can_assign").isJsonNull) obj.get("can_assign").asBoolean else false,
                                can_cancel = if (obj.has("can_cancel") && !obj.get("can_cancel").isJsonNull) obj.get("can_cancel").asBoolean else false,
                                can_accept = if (obj.has("can_accept") && !obj.get("can_accept").isJsonNull) obj.get("can_accept").asBoolean else false,
                                can_reject = if (obj.has("can_reject") && !obj.get("can_reject").isJsonNull) obj.get("can_reject").asBoolean else false
                            )
                        } catch (_: Exception) {
                            DsBillingWorkOrderPermissions()
                        }
                    }
                })
                .registerTypeAdapter(DsBillingEvidencePhoto::class.java, JsonDeserializer<DsBillingEvidencePhoto> { json, _, _ ->
                    if (json == null || json.isJsonNull) {
                        DsBillingEvidencePhoto(url = "", type = "evidence")
                    } else if (json.isJsonPrimitive) {
                        // If the backend returns a simple string URL array e.g. ["http://..."]
                        DsBillingEvidencePhoto(url = json.asString, type = "evidence")
                    } else if (json.isJsonObject) {
                        val obj = json.asJsonObject
                        val url = when {
                            obj.has("url") && !obj.get("url").isJsonNull -> obj.get("url").asString
                            obj.has("path") && !obj.get("path").isJsonNull -> obj.get("path").asString
                            else -> ""
                        }
                        DsBillingEvidencePhoto(
                            uuid = if (obj.has("uuid") && !obj.get("uuid").isJsonNull) obj.get("uuid").asString else null,
                            type = if (obj.has("type") && !obj.get("type").isJsonNull) obj.get("type").asString else "evidence",
                            caption = if (obj.has("caption") && !obj.get("caption").isJsonNull) obj.get("caption").asString else null,
                            url = url,
                            uploaded_at = if (obj.has("uploaded_at") && !obj.get("uploaded_at").isJsonNull) obj.get("uploaded_at").asString else null,
                            latitude = if (obj.has("latitude") && !obj.get("latitude").isJsonNull) {
                                try { obj.get("latitude").asDouble } catch (_: Exception) { null }
                            } else null,
                            longitude = if (obj.has("longitude") && !obj.get("longitude").isJsonNull) {
                                try { obj.get("longitude").asDouble } catch (_: Exception) { null }
                            } else null,
                            accuracy = if (obj.has("accuracy") && !obj.get("accuracy").isJsonNull) {
                                try { obj.get("accuracy").asFloat } catch (_: Exception) { null }
                            } else null,
                            captured_at = if (obj.has("captured_at") && !obj.get("captured_at").isJsonNull) obj.get("captured_at").asString else null,
                            uploaded_by = if (obj.has("uploaded_by") && !obj.get("uploaded_by").isJsonNull) {
                                try { obj.get("uploaded_by").asLong } catch (_: Exception) { null }
                            } else null,
                            technician_name = if (obj.has("technician_name") && !obj.get("technician_name").isJsonNull) obj.get("technician_name").asString else null,
                            ticket_id = if (obj.has("ticket_id") && !obj.get("ticket_id").isJsonNull) {
                                try { obj.get("ticket_id").asLong } catch (_: Exception) { null }
                            } else null,
                            work_order_id = if (obj.has("work_order_id") && !obj.get("work_order_id").isJsonNull) {
                                try { obj.get("work_order_id").asLong } catch (_: Exception) { null }
                            } else null
                        )
                    } else {
                        DsBillingEvidencePhoto(url = "", type = "evidence")
                    }
                })
                .create()
        }
    }

    internal fun newRequestBuilder(endpoint: String): Request.Builder {
        val cleanBase = baseUrl.trimEnd('/')
        val cleanEndpoint = if (endpoint.startsWith("/")) endpoint else "/$endpoint"
        val fullUrl = "$cleanBase$cleanEndpoint"

        val builder = Request.Builder()
            .url(fullUrl)
            .addHeader("Accept", "application/json")

        if (authToken.isNotBlank()) {
            builder.addHeader("Authorization", "Bearer $authToken")
        }
        return builder
    }

    // =========================================================================
    // Auth & Profile
    // =========================================================================

    suspend fun login(loginInput: String, pass: String): Result<DsBillingLoginResponse> = authApi.login(loginInput, pass)
    suspend fun requestPasswordReset(emailOrUsername: String): Result<String> = authApi.requestPasswordReset(emailOrUsername)
    suspend fun logout(): Result<Boolean> = authApi.logout()
    suspend fun getProfile(): Result<DsBillingUser> = authApi.getProfile()
    suspend fun getSsoLoginUrl(): Result<String> = authApi.getSsoLoginUrl()
    suspend fun changePassword(currentPassword: String, newPassword: String, confirmPassword: String): Result<String> = authApi.changePassword(currentPassword, newPassword, confirmPassword)
    suspend fun updateProfile(name: String?, username: String?, phone: String?): Result<JsonObject> = authApi.updateProfile(name, username, phone)

    // =========================================================================
    // Work Order / Workforce
    // =========================================================================

    suspend fun getWorkOrders(status: String? = null, priority: String? = null, search: String? = null): Result<List<DsBillingWorkOrder>> = workOrderApi.getWorkOrders(status, priority, search)
    suspend fun getWorkOrderDetail(id: Long): Result<DsBillingWorkOrder> = workOrderApi.getWorkOrderDetail(id)
    suspend fun updateWorkOrderStatus(id: Long, targetStatus: String, notes: String? = null, latitude: Double? = null, longitude: Double? = null, accuracy: Float? = null, force: Boolean = false, rootCause: String? = null, resolutionCode: String? = null): Result<DsBillingWorkOrder> = workOrderApi.updateWorkOrderStatus(id, targetStatus, notes, latitude, longitude, accuracy, force, rootCause, resolutionCode)
    suspend fun assignWorkOrder(id: Long, technicianId: Long, notes: String? = null): Result<DsBillingWorkOrder> = workOrderApi.assignWorkOrder(id, technicianId, notes)
    suspend fun acceptWorkOrder(id: Long, notes: String? = null): Result<DsBillingWorkOrder> = workOrderApi.acceptWorkOrder(id, notes)
    suspend fun rejectWorkOrder(id: Long, reason: String): Result<DsBillingWorkOrder> = workOrderApi.rejectWorkOrder(id, reason)
    suspend fun getTicketOptions(): Result<Map<String, Any>> = workOrderApi.getTicketOptions()
    suspend fun getMaintenanceOptions(): Result<Map<String, Any>> = workOrderApi.getMaintenanceOptions()
    suspend fun saveMaintenanceChecklist(workOrderId: Long, checklistResults: Map<String, Any>): Result<DsBillingWorkOrder> = workOrderApi.saveMaintenanceChecklist(workOrderId, checklistResults)
    suspend fun saveMaintenanceInspection(workOrderId: Long, inspectionResult: String, measurements: Map<String, Any>? = null, recommendations: String? = null, hasCriticalIssue: Boolean = false, criticalIssueTitle: String? = null, criticalIssueDescription: String? = null): Result<DsBillingWorkOrder> = workOrderApi.saveMaintenanceInspection(workOrderId, inspectionResult, measurements, recommendations, hasCriticalIssue, criticalIssueTitle, criticalIssueDescription)
    suspend fun getTechnicians(): Result<List<com.genieacs.client.data.model.DsBillingTechnician>> = workOrderApi.getTechnicians()
    suspend fun startWorkOrder(id: Long, latitude: Double? = null, longitude: Double? = null, accuracy: Float? = null): Result<Boolean> = workOrderApi.startWorkOrder(id, latitude, longitude, accuracy)
    suspend fun completeWorkOrder(id: Long, notes: String? = null, latitude: Double? = null, longitude: Double? = null, accuracy: Float? = null, force: Boolean = false): Result<Boolean> = workOrderApi.completeWorkOrder(id, notes, latitude, longitude, accuracy, force)
    suspend fun addMaterialUsage(workOrderId: Long, materialId: String, materialName: String, quantity: Int, serialNumber: String? = null): Result<Boolean> = workOrderApi.addMaterialUsage(workOrderId, materialId, materialName, quantity, serialNumber)
    suspend fun addChecklist(workOrderId: Long, item: String): Result<com.genieacs.client.data.model.DsBillingChecklist> = workOrderApi.addChecklist(workOrderId, item)
    suspend fun toggleChecklist(workOrderId: Long, checklistId: Long, completed: Boolean? = null): Result<com.genieacs.client.data.model.DsBillingChecklist> = workOrderApi.toggleChecklist(workOrderId, checklistId, completed)
    suspend fun saveMeasurements(workOrderId: Long, rxPower: Double, txPower: Double? = null, notes: String? = null): Result<String> = workOrderApi.saveMeasurements(workOrderId, rxPower, txPower, notes)
    suspend fun uploadEvidencePhoto(workOrderId: Long, photoType: String, imageBytes: ByteArray, filename: String, caption: String? = null, latitude: Double? = null, longitude: Double? = null, accuracy: Float? = null, uuid: String? = null): Result<String> = workOrderApi.uploadEvidencePhoto(workOrderId, photoType, imageBytes, filename, caption, latitude, longitude, accuracy, uuid)
    suspend fun saveSignature(workOrderId: Long, signatureBase64: String): Result<Boolean> = workOrderApi.saveSignature(workOrderId, signatureBase64)
    suspend fun logGPS(lat: Double, lng: Double): Result<Boolean> = workOrderApi.logGPS(lat, lng)
    suspend fun askAi(prompt: String, context: String = ""): Result<String> = workOrderApi.askAi(prompt, context)

    // =========================================================================
    // Inventory & Custody
    // =========================================================================

    suspend fun getMyStock(search: String? = null): Result<List<com.genieacs.client.data.model.DsBillingCustodyItem>> = inventoryApi.getMyStock(search)
    suspend fun getWarehouseItems(search: String? = null, category: String? = null): Result<List<com.genieacs.client.data.model.DsBillingWarehouseItem>> = inventoryApi.getWarehouseItems(search, category)
    suspend fun createRequisition(items: List<Pair<Long, Double>>, notes: String? = null, requisitionType: String = "dispatch_request", urgency: String = "normal", warehouseId: Long? = null): Result<Boolean> = inventoryApi.createRequisition(items, notes, requisitionType, urgency, warehouseId)
    suspend fun transferCustody(custodyId: Long, toUserId: Long, quantity: Double, notes: String? = null): Result<Boolean> = inventoryApi.transferCustody(custodyId, toUserId, quantity, notes)
    suspend fun returnMaterial(custodyId: Long, quantity: Double, condition: String, notes: String? = null): Result<Boolean> = inventoryApi.returnMaterial(custodyId, quantity, condition, notes)
    suspend fun recordCustomerMaterialUsage(customerId: Long? = null, serialNumber: String? = null, materialType: String? = null, itemId: Long? = null, quantity: Double = 1.0, notes: String? = null, ticketId: Long? = null): Result<String> = inventoryApi.recordCustomerMaterialUsage(customerId, serialNumber, materialType, itemId, quantity, notes, ticketId)

    // =========================================================================
    // Network / Device (OLT, ODP, ONT, ACS)
    // =========================================================================

    suspend fun searchDevices(query: String? = null, status: String? = null, oltId: Long? = null, ponPortId: Long? = null, limit: Int = 5000, source: String? = null): Result<List<com.genieacs.client.data.model.DsBillingOnuDevice>> = networkApi.searchDevices(query, status, oltId, ponPortId, limit, source)
    suspend fun getOlts(query: String? = null): Result<List<com.genieacs.client.data.model.DsBillingOlt>> = networkApi.getOlts(query)
    suspend fun syncOlt(oltId: Long): Result<Pair<String, List<com.genieacs.client.data.model.DsBillingOnuDevice>>> = networkApi.syncOlt(oltId)
    suspend fun searchNetworkDevices(query: String, source: String? = null): Result<List<com.genieacs.client.data.model.DsBillingOnuDevice>> = networkApi.searchNetworkDevices(query, source)
    suspend fun getPonPorts(oltId: Long): Result<List<com.genieacs.client.data.model.DsBillingPonPort>> = networkApi.getPonPorts(oltId)
    suspend fun rebootAcsDevice(deviceId: String): Result<String> = networkApi.rebootAcsDevice(deviceId)
    suspend fun getDeviceBySn(serialNumber: String): Result<com.genieacs.client.data.model.DsBillingOnuDevice> = networkApi.getDeviceBySn(serialNumber)
    suspend fun getOdps(query: String? = null, latitude: Double? = null, longitude: Double? = null): Result<List<com.genieacs.client.data.model.DsBillingOdp>> = networkApi.getOdps(query, latitude, longitude)
    suspend fun getVendors(query: String? = null): Result<List<com.genieacs.client.data.model.DsBillingVendor>> = networkApi.getVendors(query)
    suspend fun getUnregisteredOnus(oltId: Long, ponPort: Int? = null): Result<List<com.genieacs.client.data.model.UnregisteredOnuItem>> = networkApi.getUnregisteredOnus(oltId, ponPort)
    suspend fun provisionOnt(serialNumber: String, macAddress: String? = null, model: String? = null, onuVendorId: Long? = null, workOrderId: Long? = null, customerId: Long? = null, customerName: String? = null, customerPhone: String? = null, customerAddress: String? = null, serviceProfileId: Long? = null, odpId: Long? = null, odpPort: Int? = null, oltId: Long? = null, ponPort: Int? = null, wifiSecurityMode: String? = "wpa2", wifiSsid: String? = null, wifiPassword: String? = null, pppoeUsername: String? = null, pppoePassword: String? = null, opticalPower: Double? = null, dropcoreMeters: Int? = null, fastConnectorQty: Int? = null, enableTr069IpHost: Boolean? = true, tr069Mode: String? = "dhcp", tr069Vlan: Int? = 901, tr069StaticIp: String? = null, tr069Netmask: String? = null, tr069Gateway: String? = null, tr069AcsUrl: String? = null, latitude: Double? = null, longitude: Double? = null): Result<com.genieacs.client.data.model.DsBillingProvisionResult> = networkApi.provisionOnt(serialNumber, macAddress, model, onuVendorId, workOrderId, customerId, customerName, customerPhone, customerAddress, serviceProfileId, odpId, odpPort, oltId, ponPort, wifiSecurityMode, wifiSsid, wifiPassword, pppoeUsername, pppoePassword, opticalPower, dropcoreMeters, fastConnectorQty, enableTr069IpHost, tr069Mode, tr069Vlan, tr069StaticIp, tr069Netmask, tr069Gateway, tr069AcsUrl, latitude, longitude)
    suspend fun getDeviceDiagnostics(serialNumber: String): Result<com.genieacs.client.data.model.DsBillingDeviceDiagnostics> = networkApi.getDeviceDiagnostics(serialNumber)
    suspend fun sensusOnt(serialNumber: String, oltId: Long, ponPort: Int = 1, odpId: Long, odpPort: Int? = null, customerId: Long? = null, isTitipan: Boolean = false, titipanName: String? = null, titipanNotes: String? = null, latitude: Double? = null, longitude: Double? = null, transactionId: String? = null): Result<String> = networkApi.sensusOnt(serialNumber, oltId, ponPort, odpId, odpPort, customerId, isTitipan, titipanName, titipanNotes, latitude, longitude, transactionId)
    suspend fun swapOnt(oldSn: String, newSn: String, newMac: String? = null, newModel: String? = null, notes: String? = null, oldCondition: String? = null, workOrderId: Long? = null, ticketId: Long? = null, customerId: Long? = null, transactionId: String? = null, oldOnuId: Long? = null): Result<String> = networkApi.swapOnt(oldSn, newSn, newMac, newModel, notes, oldCondition, workOrderId, ticketId, customerId, transactionId, oldOnuId)
    suspend fun dismantle(sn: String, condition: String, reason: String? = null, notes: String? = null, workOrderId: Long? = null, ticketId: Long? = null, transactionId: String? = null): Result<String> = networkApi.dismantle(sn, condition, reason, notes, workOrderId, ticketId, transactionId)
    suspend fun updateOnuName(id: Long, name: String, customerId: Long? = null): Result<String> = networkApi.updateOnuName(id, name, customerId)
    suspend fun updateOnuName(identifier: String, name: String, customerId: Long? = null): Result<String> = networkApi.updateOnuName(identifier, name, customerId)
    suspend fun deleteOnu(identifier: String): Result<String> = networkApi.deleteOnu(identifier)
    suspend fun deleteAcsDevice(deviceId: String): Result<String> = networkApi.deleteAcsDevice(deviceId)
    suspend fun purgeOfflineAcsDevices(): Result<Int> = networkApi.purgeOfflineAcsDevices()

    // =========================================================================
    // Customer
    // =========================================================================

    suspend fun getCustomers(search: String? = null, status: String? = null, serviceType: String? = null): Result<List<com.genieacs.client.data.model.DsBillingCustomerItem>> = customerApi.getCustomers(search, status, serviceType)
    suspend fun getServiceProfiles(): Result<List<com.genieacs.client.data.model.DsBillingServiceProfileItem>> = customerApi.getServiceProfiles()
    suspend fun getRouters(): Result<List<com.genieacs.client.data.model.DsBillingRouterItem>> = customerApi.getRouters()
    suspend fun createCustomer(req: com.genieacs.client.data.model.DsBillingCreateCustomerRequest): Result<String> = customerApi.createCustomer(req)
    suspend fun updateCustomer(id: Long, name: String, phone: String, address: String?, status: String, serviceProfileId: Long? = null, username: String? = null, password: String? = null, email: String? = null, dueDate: String? = null, dueDateReason: String? = null): Result<String> = customerApi.updateCustomer(id, name, phone, address, status, serviceProfileId, username, password, email, dueDate, dueDateReason)
    suspend fun getCustomerInvoices(customerId: Long): Result<List<com.genieacs.client.data.model.DsBillingInvoiceItem>> = customerApi.getCustomerInvoices(customerId)

    // =========================================================================
    // Ticket
    // =========================================================================

    suspend fun uploadTicketEvidencePhoto(ticketId: Long, photoType: String, imageBytes: ByteArray, filename: String, caption: String? = null, latitude: Double? = null, longitude: Double? = null, accuracy: Float? = null, uuid: String? = null): Result<String> = ticketApi.uploadTicketEvidencePhoto(ticketId, photoType, imageBytes, filename, caption, latitude, longitude, accuracy, uuid)
    suspend fun getTickets(status: String? = null, search: String? = null): Result<List<com.genieacs.client.data.model.DsBillingTicketItem>> = ticketApi.getTickets(status, search)
    suspend fun createTicket(title: String, description: String, customerId: Long? = null, priority: String = "medium", category: String? = null): Result<Long?> = ticketApi.createTicket(title, description, customerId, priority, category)

    // =========================================================================
    // Billing & Payroll
    // =========================================================================

    suspend fun getRevenueSummary(period: String = "this_month", filterType: String = "all", startDate: String? = null, endDate: String? = null): Result<DsBillingRevenueSummary> = billingApi.getRevenueSummary(period, filterType, startDate, endDate)
    suspend fun getPayrollHistory(): Result<List<com.genieacs.client.data.model.DsBillingPayrollItem>> = billingApi.getPayrollHistory()
    suspend fun getInvoices(status: String? = null, search: String? = null, page: Int = 1, perPage: Int = 50): Result<List<com.genieacs.client.data.model.DsBillingInvoiceItem>> = billingApi.getInvoices(status, search, page, perPage)
    suspend fun payInvoiceCash(invoiceId: Long, amount: Double? = null, idempotencyKey: String? = null): Result<com.genieacs.client.data.model.DsBillingCashPaymentResult> = billingApi.payInvoiceCash(invoiceId, amount, idempotencyKey)

    // =========================================================================
    // Session / PPPoE
    // =========================================================================

    suspend fun getSessions(tab: String? = null, search: String? = null): Result<com.genieacs.client.data.model.DsBillingSessionResponse> = sessionApi.getSessions(tab, search)
    suspend fun kickSession(type: String, id: Long): Result<Boolean> = sessionApi.kickSession(type, id)

    // =========================================================================
    // Voucher
    // =========================================================================

    suspend fun getVouchers(status: String? = null, search: String? = null): Result<com.genieacs.client.data.model.DsBillingVoucherResponse> = voucherApi.getVouchers(status, search)
    suspend fun getVoucherPackages(): Result<com.genieacs.client.data.model.DsBillingVoucherPackagesResponse> = voucherApi.getVoucherPackages()
    suspend fun getVoucherRequests(status: String? = null): Result<com.genieacs.client.data.model.DsBillingVoucherRequestsResponse> = voucherApi.getVoucherRequests(status)
    suspend fun submitVoucherRequest(serviceProfileId: Long, quantity: Int, deliveryType: String = "physical_print", paymentMethod: String = "deposit", notes: String? = null): Result<com.genieacs.client.data.model.DsBillingCreateVoucherRequestResponse> = voucherApi.submitVoucherRequest(serviceProfileId, quantity, deliveryType, paymentMethod, notes)

    // =========================================================================
    // Reports
    // =========================================================================

    suspend fun getTechnicianPerformance(period: String = "this_month", technicianId: Long? = null): Result<com.genieacs.client.data.model.DsBillingTechnicianPerformance> = reportApi.getTechnicianPerformance(period, technicianId)
    suspend fun getMaterialConsumption(period: String = "this_month"): Result<com.genieacs.client.data.model.DsBillingMaterialConsumptionReport> = reportApi.getMaterialConsumption(period)
    suspend fun getActivityLogs(limit: Int = 30): Result<List<com.genieacs.client.data.model.DsBillingActivityLogItem>> = reportApi.getActivityLogs(limit)
    suspend fun getControlCenter(branchId: Long? = null): Result<JsonObject> = reportApi.getControlCenter(branchId)

    // =========================================================================
    // System / Sync / Notifications
    // =========================================================================

    suspend fun getBootstrapData(): Result<com.genieacs.client.data.model.DsBillingBootstrapData> = systemApi.getBootstrapData()
    suspend fun syncOfflineBatch(actions: List<com.genieacs.client.data.model.DsBillingOfflineAction>): Result<com.genieacs.client.data.model.DsBillingSyncBatchResponse> = systemApi.syncOfflineBatch(actions)
    suspend fun getNotifications(): Result<Pair<Int, List<com.genieacs.client.data.model.DsBillingNotification>>> = systemApi.getNotifications()
    suspend fun markNotificationRead(id: Long): Result<Boolean> = systemApi.markNotificationRead(id)
    suspend fun markAllNotificationsRead(): Result<Boolean> = systemApi.markAllNotificationsRead()
    suspend fun checkUpdate(versionCode: Int = 1): Result<com.genieacs.client.data.model.DsBillingAppUpdateInfo> = systemApi.checkUpdate(versionCode)
    suspend fun getSpeedtestConfig(): Result<Pair<String, String>> = systemApi.getSpeedtestConfig()
    suspend fun getNetworkTopology(): Result<JsonObject> = systemApi.getNetworkTopology()
    suspend fun storeNetworkNode(type: String, code: String, name: String, latitude: Double, longitude: Double, address: String? = null, portCount: Int = 8, closureType: String? = null, photoFile: java.io.File? = null): Result<JsonObject> = systemApi.storeNetworkNode(type, code, name, latitude, longitude, address, portCount, closureType, photoFile)
    suspend fun uploadNetworkNodePhoto(type: String, id: Int, photoFile: java.io.File): Result<JsonObject> = systemApi.uploadNetworkNodePhoto(type, id, photoFile)
    suspend fun updateDeviceLocation(deviceId: String, latitude: Double? = null, longitude: Double? = null, odpId: Long? = null, odpName: String? = null): Result<JsonObject> = systemApi.updateDeviceLocation(deviceId, latitude, longitude, odpId, odpName)
    suspend fun getNode(type: String, id: Int): Result<JsonObject> = systemApi.getNode(type, id)
    suspend fun updateNetworkNode(type: String, id: Int, code: String? = null, name: String? = null, latitude: Double? = null, longitude: Double? = null, address: String? = null, portCount: Int? = null, closureType: String? = null, ipAddress: String? = null, model: String? = null, photoFile: java.io.File? = null): Result<JsonObject> = systemApi.updateNetworkNode(type, id, code, name, latitude, longitude, address, portCount, closureType, ipAddress, model, photoFile)
    suspend fun getPartnerInfo(): Result<PartnerInfoData> = systemApi.getPartnerInfo()

    // =========================================================================
    // Attendance (Absensi Lapangan)
    // =========================================================================

    suspend fun getTodayAttendance(): Result<com.genieacs.client.data.model.DsBillingAttendanceTodayData> = attendanceApi.getTodayAttendance()
    suspend fun getAttendanceHistory(): Result<List<com.genieacs.client.data.model.DsBillingAttendanceRecord>> = attendanceApi.getAttendanceHistory()
    suspend fun checkInAttendance(lat: Double, lng: Double, notes: String? = null, isField: Boolean = true): Result<String> = attendanceApi.checkInAttendance(lat, lng, notes, isField)
    suspend fun checkOutAttendance(lat: Double, lng: Double, notes: String? = null): Result<String> = attendanceApi.checkOutAttendance(lat, lng, notes)

    // =========================================================================
    // FCM Device Token Management (Phase 4.3)
    // =========================================================================

    suspend fun registerDeviceToken(deviceId: String, fcmToken: String, deviceName: String? = null, appVersion: String? = null): Result<Boolean> = authApi.registerDeviceToken(deviceId, fcmToken, deviceName, appVersion)
    suspend fun refreshDeviceToken(deviceId: String, newToken: String, oldToken: String? = null): Result<Boolean> = authApi.refreshDeviceToken(deviceId, newToken, oldToken)
    suspend fun unregisterDeviceToken(deviceId: String, fcmToken: String? = null): Result<Boolean> = authApi.unregisterDeviceToken(deviceId, fcmToken)
    suspend fun pingDeviceToken(deviceId: String): Result<Boolean> = authApi.pingDeviceToken(deviceId)

    // =========================================================================
    // Shared HTTP helpers
    // =========================================================================

    internal fun extractErrorMessage(bodyStr: String, code: Int): String {
        return try {
            val root = JsonParser.parseString(bodyStr).asJsonObject
            val errorsObj = if (root.has("errors") && root.get("errors").isJsonObject) root.getAsJsonObject("errors") else null
            if (errorsObj != null && !errorsObj.isEmpty) {
                val errorList = mutableListOf<String>()
                for (entry in errorsObj.entrySet()) {
                    if (entry.value.isJsonArray) {
                        for (item in entry.value.asJsonArray) {
                            if (!item.isJsonNull) errorList.add(item.asString)
                        }
                    } else if (entry.value.isJsonPrimitive) {
                        errorList.add(entry.value.asString)
                    }
                }
                if (errorList.isNotEmpty()) {
                    return errorList.joinToString("\n")
                }
            }
            root.get("message")?.takeIf { it.isJsonPrimitive }?.asString ?: "HTTP $code"
        } catch (_: Exception) {
            if (code == 401) "Sesi berakhir atau kredensial salah."
            else if (code == 403) "Akses ditolak. Anda tidak memiliki izin untuk tindakan ini."
            else "Terjadi kendala pada server (HTTP $code)"
        }
    }

    fun parseException(bodyStr: String, code: Int): Exception {
        return try {
            val root = JsonParser.parseString(bodyStr).asJsonObject
            val codeStr = root.get("code")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
            val isAttendanceRequired = root.get("attendance_required")?.takeIf { it.isJsonPrimitive }?.asBoolean == true || codeStr == "ATTENDANCE_REQUIRED"
            val message = root.get("message")?.takeIf { it.isJsonPrimitive }?.asString ?: "HTTP $code"

            if (isAttendanceRequired) {
                AttendanceRequiredException(message)
            } else if (code == 403) {
                AccessDeniedException(message)
            } else if (code == 401) {
                SessionExpiredException(message)
            } else {
                Exception(message)
            }
        } catch (_: Exception) {
            if (code == 401) SessionExpiredException()
            else if (code == 403) AccessDeniedException("Akses ditolak. Anda tidak memiliki izin untuk tindakan ini.")
            else Exception("Terjadi kendala pada server (HTTP $code)")
        }
    }
}

data class PartnerInfoData(
    val partner_name: String,
    val partner_legal_name: String? = null,
    val partner_logo_url: String? = null,
    val partner_service_type: String? = null,
    val partner_license_no: String? = null,
    val partner_description: String? = null,
    val partner_website: String? = null,
    val partner_phone: String? = null,
    val partner_email: String? = null,
    val partner_backup: String? = null,
    val company_name: String? = null,
    val server_cluster: String? = null
)

data class PartnerInfoResponse(
    val success: Boolean,
    val data: PartnerInfoData? = null
)
