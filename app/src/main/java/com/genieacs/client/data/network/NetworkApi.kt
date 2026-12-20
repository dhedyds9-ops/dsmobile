package com.genieacs.client.data.network

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal class NetworkApi(private val api: DsBillingApiService) {

    /**
     * Mengambil SELURUH daftar perangkat secara aman berhalaman.
     *
     * Backend kini membatasi maksimum 200 baris/permintaan (menggantikan tarik 5000 sekaligus).
     * Agar daftar tidak terpotong, halaman pertama diambil dulu untuk membaca `meta.last_page`,
     * lalu sisa halaman diambil PARALEL sehingga latensi mendekati satu round-trip.
     */
    private suspend fun fetchAllDevicePages(
        params: Map<String, String>
    ): Result<List<com.genieacs.client.data.model.DsBillingOnuDevice>> = withContext(Dispatchers.IO) {
        try {
            val first = fetchDevicePage(params, page = 1)
            val all = ArrayList(first.items)
            if (first.hasMore && first.lastPage in 2..MAX_DEVICE_PAGES) {
                val rest = coroutineScope {
                    (2..first.lastPage).map { p ->
                        async(Dispatchers.IO) {
                            try {
                                fetchDevicePage(params, p).items
                            } catch (_: Exception) {
                                emptyList()
                            }
                        }
                    }.awaitAll()
                }
                rest.forEach { all.addAll(it) }
            }
            Result.success(all)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fetchDevicePage(
        params: Map<String, String>,
        page: Int
    ): DevicePage {
        val sb = StringBuilder("/api/mobile/network/devices?")
        for ((key, value) in params) {
            sb.append(key).append('=').append(java.net.URLEncoder.encode(value, "UTF-8")).append('&')
        }
        sb.append("per_page=").append(DEVICES_PAGE_SIZE).append('&')
        sb.append("page=").append(page)

        val request = api.newRequestBuilder(sb.toString()).get().build()
        api.client.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                throw Exception(api.extractErrorMessage(bodyStr, response.code))
            }
            val root = JsonParser.parseString(bodyStr).asJsonObject
            val dataArr = root.getAsJsonArray("data") ?: com.google.gson.JsonArray()
            val list = dataArr.map { el ->
                api.gson.fromJson(el, com.genieacs.client.data.model.DsBillingOnuDevice::class.java)
            }
            val meta = root.getAsJsonObject("meta")
            val hasMore = meta?.get("has_more")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
            val lastPage = meta?.get("last_page")?.takeIf { it.isJsonPrimitive }?.asInt ?: 1
            return DevicePage(list, hasMore, if (lastPage < 1) 1 else lastPage)
        }
    }

    private data class DevicePage(
        val items: List<com.genieacs.client.data.model.DsBillingOnuDevice>,
        val hasMore: Boolean,
        val lastPage: Int
    )

    suspend fun searchDevices(
        query: String? = null,
        status: String? = null,
        oltId: Long? = null,
        ponPortId: Long? = null,
        limit: Int = 5000,
        source: String? = null
    ): Result<List<com.genieacs.client.data.model.DsBillingOnuDevice>> {
        // `limit` dipertahankan demi kompatibilitas pemanggil; backend kini memakai paginasi
        // (per_page maks 200) dan helper di bawah menarik seluruh halaman.
        val params = LinkedHashMap<String, String>()
        if (!query.isNullOrBlank()) params["q"] = query
        if (!status.isNullOrBlank()) params["status"] = status
        if (oltId != null) params["olt_id"] = oltId.toString()
        if (ponPortId != null) params["pon_port_id"] = ponPortId.toString()
        if (!source.isNullOrBlank()) params["source"] = source
        return fetchAllDevicePages(params)
    }

    suspend fun getOlts(
        query: String? = null
    ): Result<List<com.genieacs.client.data.model.DsBillingOlt>> = withContext(Dispatchers.IO) {
        try {
            val path = StringBuilder("/api/mobile/network/olts?")
            if (!query.isNullOrBlank()) path.append("q=").append(java.net.URLEncoder.encode(query, "UTF-8")).append("&")
            val request = api.newRequestBuilder(path.toString().trimEnd('&', '?')).get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArr = root.getAsJsonArray("data") ?: com.google.gson.JsonArray()
                    val list = mutableListOf<com.genieacs.client.data.model.DsBillingOlt>()
                    dataArr.forEach { el ->
                        list.add(api.gson.fromJson(el, com.genieacs.client.data.model.DsBillingOlt::class.java))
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

    suspend fun syncOlt(
        oltId: Long
    ): Result<Pair<String, List<com.genieacs.client.data.model.DsBillingOnuDevice>>> = withContext(Dispatchers.IO) {
        try {
            val emptyBody = okhttp3.RequestBody.create(null as okhttp3.MediaType?, ByteArray(0))
            val request = api.newRequestBuilder("/api/mobile/network/olts/$oltId/sync").post(emptyBody).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val msg = root.get("message")?.asString ?: "Sinkronisasi OLT berhasil."
                    val dataArr = root.getAsJsonArray("data") ?: com.google.gson.JsonArray()
                    val list = mutableListOf<com.genieacs.client.data.model.DsBillingOnuDevice>()
                    dataArr.forEach { el ->
                        list.add(api.gson.fromJson(el, com.genieacs.client.data.model.DsBillingOnuDevice::class.java))
                    }
                    Result.success(Pair(msg, list))
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun searchNetworkDevices(
        query: String,
        source: String? = null
    ): Result<List<com.genieacs.client.data.model.DsBillingOnuDevice>> {
        val params = LinkedHashMap<String, String>()
        if (query.isNotBlank()) params["q"] = query
        if (!source.isNullOrBlank()) params["source"] = source
        return fetchAllDevicePages(params)
    }

    suspend fun getPonPorts(
        oltId: Long
    ): Result<List<com.genieacs.client.data.model.DsBillingPonPort>> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/network/olts/$oltId/pon-ports").get().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArr = root.getAsJsonArray("data")
                    val list = mutableListOf<com.genieacs.client.data.model.DsBillingPonPort>()
                    dataArr.forEach { el ->
                        list.add(api.gson.fromJson(el, com.genieacs.client.data.model.DsBillingPonPort::class.java))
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

    suspend fun rebootAcsDevice(
        deviceId: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val enc = java.net.URLEncoder.encode(deviceId, "UTF-8")
            val emptyBody = okhttp3.RequestBody.create(null as okhttp3.MediaType?, ByteArray(0))
            val request = api.newRequestBuilder("/api/mobile/acs/devices/$enc/reboot").post(emptyBody).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root.get("message")?.asString ?: "Perintah restart berhasil dikirim.")
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getDeviceBySn(
        serialNumber: String
    ): Result<com.genieacs.client.data.model.DsBillingOnuDevice> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/network/devices/$serialNumber")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = root.getAsJsonObject("data")
                    val dev = api.gson.fromJson(dataObj, com.genieacs.client.data.model.DsBillingOnuDevice::class.java)
                    Result.success(dev)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getOdps(
        query: String? = null,
        latitude: Double? = null,
        longitude: Double? = null
    ): Result<List<com.genieacs.client.data.model.DsBillingOdp>> = withContext(Dispatchers.IO) {
        try {
            val path = StringBuilder("/api/mobile/network/odps?")
            if (!query.isNullOrBlank()) path.append("q=").append(java.net.URLEncoder.encode(query, "UTF-8")).append("&")
            if (latitude != null) path.append("latitude=").append(latitude).append("&")
            if (longitude != null) path.append("longitude=").append(longitude).append("&")

            val request = api.newRequestBuilder(path.toString().trimEnd('&', '?'))
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArr = root.getAsJsonArray("data")
                    val list = mutableListOf<com.genieacs.client.data.model.DsBillingOdp>()
                    dataArr.forEach { el ->
                        list.add(api.gson.fromJson(el, com.genieacs.client.data.model.DsBillingOdp::class.java))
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

    suspend fun getVendors(
        query: String? = null
    ): Result<List<com.genieacs.client.data.model.DsBillingVendor>> = withContext(Dispatchers.IO) {
        try {
            val path = StringBuilder("/api/mobile/network/vendors?")
            if (!query.isNullOrBlank()) path.append("q=").append(java.net.URLEncoder.encode(query, "UTF-8")).append("&")

            val request = api.newRequestBuilder(path.toString().trimEnd('&', '?'))
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArr = root.getAsJsonArray("data") ?: com.google.gson.JsonArray()
                    val list = mutableListOf<com.genieacs.client.data.model.DsBillingVendor>()
                    dataArr.forEach { el ->
                        list.add(api.gson.fromJson(el, com.genieacs.client.data.model.DsBillingVendor::class.java))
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

    suspend fun getUnregisteredOnus(
        oltId: Long,
        ponPort: Int? = null
    ): Result<List<com.genieacs.client.data.model.UnregisteredOnuItem>> = withContext(Dispatchers.IO) {
        try {
            val path = if (ponPort != null) {
                "/api/mobile/network/olts/$oltId/unregistered-onus?pon_port=$ponPort"
            } else {
                "/api/mobile/network/olts/$oltId/unregistered-onus"
            }

            val request = api.newRequestBuilder(path)
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataArr = root.getAsJsonArray("data")
                    val list = mutableListOf<com.genieacs.client.data.model.UnregisteredOnuItem>()
                    dataArr?.forEach { el ->
                        val obj = el.asJsonObject
                        list.add(
                            com.genieacs.client.data.model.UnregisteredOnuItem(
                                ponPort = if (obj.has("pon_port") && !obj.get("pon_port").isJsonNull) obj.get("pon_port").asInt else null,
                                onuId = if (obj.has("onu_id") && !obj.get("onu_id").isJsonNull) obj.get("onu_id").asInt else null,
                                serialNumber = if (obj.has("serial_number") && !obj.get("serial_number").isJsonNull) obj.get("serial_number").asString else "",
                                vendorOui = if (obj.has("vendor_oui") && !obj.get("vendor_oui").isJsonNull) obj.get("vendor_oui").asString else null,
                                source = if (obj.has("source") && !obj.get("source").isJsonNull) obj.get("source").asString else "olt"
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

    suspend fun provisionOnt(
        serialNumber: String,
        macAddress: String? = null,
        model: String? = null,
        onuVendorId: Long? = null,
        workOrderId: Long? = null,
        customerId: Long? = null,
        customerName: String? = null,
        customerPhone: String? = null,
        customerAddress: String? = null,
        serviceProfileId: Long? = null,
        odpId: Long? = null,
        odpPort: Int? = null,
        oltId: Long? = null,
        ponPort: Int? = null,
        wifiSecurityMode: String? = "wpa2",
        wifiSsid: String? = null,
        wifiPassword: String? = null,
        pppoeUsername: String? = null,
        pppoePassword: String? = null,
        opticalPower: Double? = null,
        dropcoreMeters: Int? = null,
        fastConnectorQty: Int? = null,
        enableTr069IpHost: Boolean? = true,
        tr069Mode: String? = "dhcp",
        tr069Vlan: Int? = 901,
        tr069StaticIp: String? = null,
        tr069Netmask: String? = null,
        tr069Gateway: String? = null,
        tr069AcsUrl: String? = null,
        latitude: Double? = null,
        longitude: Double? = null
    ): Result<com.genieacs.client.data.model.DsBillingProvisionResult> = withContext(Dispatchers.IO) {
        try {
            val cleanPhone = com.genieacs.client.utils.CustomerFieldSanitizer.cleanPhone(customerPhone)
            val cleanAddr = com.genieacs.client.utils.CustomerFieldSanitizer.cleanAddress(customerAddress)

            val jsonBody = JsonObject().apply {
                addProperty("serial_number", serialNumber)
                if (!macAddress.isNullOrBlank()) addProperty("mac_address", macAddress)
                if (!model.isNullOrBlank()) addProperty("model", model)
                if (onuVendorId != null) addProperty("onu_vendor_id", onuVendorId)
                if (workOrderId != null) addProperty("work_order_id", workOrderId)
                if (customerId != null) addProperty("customer_id", customerId)
                if (!customerName.isNullOrBlank()) addProperty("customer_name", customerName)
                if (!cleanPhone.isNullOrBlank()) addProperty("customer_phone", cleanPhone)
                if (!cleanAddr.isNullOrBlank()) addProperty("customer_address", cleanAddr)
                if (latitude != null) addProperty("latitude", latitude)
                if (longitude != null) addProperty("longitude", longitude)
                if (serviceProfileId != null) addProperty("service_profile_id", serviceProfileId)
                if (odpId != null) addProperty("odp_id", odpId)
                if (odpPort != null) addProperty("odp_port", odpPort)
                if (oltId != null) addProperty("olt_id", oltId)
                if (ponPort != null) addProperty("pon_port", ponPort)
                if (!wifiSecurityMode.isNullOrBlank()) addProperty("wifi_security_mode", wifiSecurityMode)
                if (!wifiSsid.isNullOrBlank()) addProperty("wifi_ssid", wifiSsid)
                if (!wifiPassword.isNullOrBlank()) addProperty("wifi_password", wifiPassword)
                if (!pppoeUsername.isNullOrBlank()) addProperty("pppoe_username", pppoeUsername)
                if (!pppoePassword.isNullOrBlank()) addProperty("pppoe_password", pppoePassword)
                if (opticalPower != null) addProperty("optical_power", opticalPower)
                if (dropcoreMeters != null) addProperty("dropcore_meters", dropcoreMeters)
                if (fastConnectorQty != null) addProperty("fast_connector_qty", fastConnectorQty)
                if (enableTr069IpHost != null) addProperty("enable_tr069_iphost", enableTr069IpHost)
                if (!tr069Mode.isNullOrBlank()) addProperty("tr069_mode", tr069Mode)
                if (tr069Vlan != null) addProperty("tr069_vlan", tr069Vlan)
                if (!tr069StaticIp.isNullOrBlank()) addProperty("tr069_static_ip", tr069StaticIp)
                if (!tr069Netmask.isNullOrBlank()) addProperty("tr069_netmask", tr069Netmask)
                if (!tr069Gateway.isNullOrBlank()) addProperty("tr069_gateway", tr069Gateway)
                if (!tr069AcsUrl.isNullOrBlank()) addProperty("tr069_acs_url", tr069AcsUrl)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/network/devices/provision-ont")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val dataObj = root.getAsJsonObject("data")
                    val parsed = api.gson.fromJson(dataObj, com.genieacs.client.data.model.DsBillingProvisionResult::class.java)
                    val hwWarning = if (root.has("hardware_warning") && !root.get("hardware_warning").isJsonNull) {
                        root.get("hardware_warning").asString
                    } else null
                    val msg = if (root.has("message") && !root.get("message").isJsonNull) {
                        root.get("message").asString
                    } else null
                    val result = parsed.copy(
                        hardware_warning = hwWarning ?: parsed.hardware_warning,
                        message = msg ?: parsed.message
                    )
                    Result.success(result)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getDeviceDiagnostics(
        serialNumber: String
    ): Result<com.genieacs.client.data.model.DsBillingDeviceDiagnostics> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/network/devices/$serialNumber/diagnostics")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = try { JsonParser.parseString(bodyStr).asJsonObject } catch (_: Exception) { null }
                    val dataObj = if (root != null && root.has("data") && !root.get("data").isJsonNull && root.get("data").isJsonObject) {
                        root.getAsJsonObject("data")
                    } else root

                    if (dataObj != null) {
                        val diag = api.gson.fromJson(dataObj, com.genieacs.client.data.model.DsBillingDeviceDiagnostics::class.java)
                        Result.success(diag)
                    } else {
                        Result.failure(Exception("Data diagnostik kosong"))
                    }
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sensusOnt(
        serialNumber: String,
        oltId: Long,
        ponPort: Int = 1,
        odpId: Long,
        odpPort: Int? = null,
        customerId: Long? = null,
        isTitipan: Boolean = false,
        titipanName: String? = null,
        titipanNotes: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
        transactionId: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val json = JsonObject().apply {
                addProperty("transaction_id", transactionId ?: ("SENSUS-" + java.util.UUID.randomUUID().toString()))
                addProperty("serial_number", serialNumber)
                addProperty("olt_id", oltId)
                addProperty("pon_port", ponPort)
                addProperty("odp_id", odpId)
                if (odpPort != null) addProperty("odp_port", odpPort)
                if (customerId != null) addProperty("customer_id", customerId)
                addProperty("is_titipan", isTitipan)
                if (!titipanName.isNullOrBlank()) addProperty("titipan_name", titipanName)
                if (!titipanNotes.isNullOrBlank()) addProperty("titipan_notes", titipanNotes)
                if (latitude != null) addProperty("latitude", latitude)
                if (longitude != null) addProperty("longitude", longitude)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/network/devices/sensus").post(json).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root.get("message")?.asString ?: "Data Sensus ONU & Audit ODP berhasil disimpan!")
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun swapOnt(
        oldSn: String,
        newSn: String,
        newMac: String? = null,
        newModel: String? = null,
        notes: String? = null,
        oldCondition: String? = null,
        workOrderId: Long? = null,
        ticketId: Long? = null,
        customerId: Long? = null,
        transactionId: String? = null,
        oldOnuId: Long? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val json = JsonObject().apply {
                addProperty("transaction_id", transactionId ?: ("SWAP-" + java.util.UUID.randomUUID().toString()))
                addProperty("old_serial_number", oldSn)
                addProperty("new_serial_number", newSn)
                if (!newMac.isNullOrBlank()) addProperty("new_mac_address", newMac)
                if (!newModel.isNullOrBlank()) addProperty("new_model", newModel)
                if (!notes.isNullOrBlank()) addProperty("notes", notes)
                if (!oldCondition.isNullOrBlank()) addProperty("old_device_condition", oldCondition)
                if (workOrderId != null) addProperty("work_order_id", workOrderId)
                if (ticketId != null) addProperty("ticket_id", ticketId)
                if (customerId != null) addProperty("customer_id", customerId)
                if (oldOnuId != null) addProperty("old_onu_id", oldOnuId)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/network/devices/swap-ont").post(json).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root.get("message")?.asString ?: "Swap ONT berhasil")
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun dismantle(
        sn: String,
        condition: String,
        reason: String? = null,
        notes: String? = null,
        workOrderId: Long? = null,
        ticketId: Long? = null,
        transactionId: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val json = JsonObject().apply {
                addProperty("transaction_id", transactionId ?: ("DISM-" + java.util.UUID.randomUUID().toString()))
                addProperty("serial_number", sn)
                addProperty("device_condition", condition)
                if (!reason.isNullOrBlank()) addProperty("dismantle_reason", reason)
                if (!notes.isNullOrBlank()) addProperty("notes", notes)
                if (workOrderId != null) addProperty("work_order_id", workOrderId)
                if (ticketId != null) addProperty("ticket_id", ticketId)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/network/devices/dismantle").post(json).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root.get("message")?.asString ?: "Dismantle ONT berhasil")
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateOnuName(id: Long, name: String, customerId: Long? = null): Result<String> = api.updateOnuName(id.toString(), name, customerId)

    suspend fun updateOnuName(identifier: String, name: String, customerId: Long? = null): Result<String> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("name", name.trim())
                if (customerId != null) {
                    addProperty("customer_id", customerId)
                }
            }.toString().toRequestBody("application/json".toMediaType())

            val safeId = java.net.URLEncoder.encode(identifier.trim(), "UTF-8")
            val request = api.newRequestBuilder("/api/mobile/network/devices/$safeId/name").put(jsonBody).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val msg = root.get("message")?.asString ?: "Nama ONU berhasil diperbarui."
                    Result.success(msg)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteOnu(identifier: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val safeId = java.net.URLEncoder.encode(identifier.trim(), "UTF-8")
            val request = api.newRequestBuilder("/api/mobile/network/devices/$safeId").delete().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val msg = root.get("message")?.asString ?: "ONU berhasil dihapus."
                    Result.success(msg)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteAcsDevice(deviceId: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val safeId = java.net.URLEncoder.encode(deviceId.trim(), "UTF-8")
            val request = api.newRequestBuilder("/api/mobile/acs/devices/$safeId").delete().build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val msg = root.get("message")?.asString ?: "Perangkat berhasil dihapus dari GenieACS."
                    Result.success(msg)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun purgeOfflineAcsDevices(): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val emptyBody = "".toRequestBody("application/json".toMediaType())
            val request = api.newRequestBuilder("/api/mobile/acs/devices/purge-offline").post(emptyBody).build()
            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val count = root.get("purged_count")?.asInt ?: 0
                    Result.success(count)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        /** Ukuran halaman yang diterima backend (maksimum yang diizinkan server). */
        private const val DEVICES_PAGE_SIZE = 200

        /** Batas aman jumlah halaman agar tidak menarik data tak terbatas (200 x 50 = 10.000 baris). */
        private const val MAX_DEVICE_PAGES = 50
    }
}
