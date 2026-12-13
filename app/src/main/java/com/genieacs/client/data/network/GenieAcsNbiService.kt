package com.genieacs.client.data.network

import com.genieacs.client.data.model.ConnectedClient
import com.genieacs.client.data.model.DeviceDetail
import com.genieacs.client.data.model.DeviceItem
import com.genieacs.client.data.model.DeviceTask
import com.genieacs.client.data.model.PingDiagResult
import com.genieacs.client.data.model.WlanInstance
import com.genieacs.client.data.model.WanItem
import com.genieacs.client.data.model.WanConfigParams
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.log10
import kotlin.math.round

class GenieAcsNbiService(
    private val baseUrl: String,
    private val username: String = "",
    private val password: String = "",
    private val authToken: String = ""
) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(DsBillingApiService.createSessionExpiredInterceptor(authToken))
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun encodePathSegment(raw: String): String =
        URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    private fun newRequestBuilder(url: String): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
        if (authToken.isNotBlank()) {
            builder.header("Authorization", "Bearer $authToken")
        } else if (username.isNotBlank() && password.isNotBlank()) {
            builder.header("Authorization", Credentials.basic(username, password))
        }
        return builder
    }

    private suspend fun executeProxyPost(
        endpoint: String,
        jsonBody: JsonObject,
        defaultSuccessMsg: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (authToken.isBlank()) {
            return@withContext Result.failure(Exception("Autentikasi dsBilling diperlukan. Silakan login kembali."))
        }
        try {
            val url = "${baseUrl.trimEnd('/')}$endpoint"
            val request = newRequestBuilder(url)
                .post(jsonBody.toString().toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { response ->
                val body = response.body?.string() ?: ""
                val json = try { JsonParser.parseString(body).asJsonObject } catch (_: Exception) { null }

                if (response.isSuccessful) {
                    if (json != null && json.has("success") && json.get("success")?.asSafeBoolean() == false) {
                        val errMsg = json.get("message")?.asSafeString() ?: "Permintaan gagal diproses oleh server."
                        Result.failure(Exception(errMsg))
                    } else {
                        val msg = json?.get("message")?.asSafeString()?.takeIf { it.isNotBlank() } ?: defaultSuccessMsg
                        Result.success(msg)
                    }
                } else {
                    val errMsg = json?.get("message")?.asSafeString()?.takeIf { it.isNotBlank() }
                        ?: json?.get("error")?.asSafeString()?.takeIf { it.isNotBlank() }
                        ?: if (body.isNotBlank() && body.length < 200 && !body.trim().startsWith("<")) body.trim()
                           else if (response.code >= 500) "Server Error (HTTP ${response.code})"
                           else "Permintaan gagal (HTTP ${response.code})"
                    Result.failure(Exception(errMsg))
                }
            }
        } catch (e: java.net.SocketTimeoutException) {
            Result.failure(Exception("Koneksi ke server/modem timeout. Coba lagi beberapa saat."))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun testConnection(): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val url = if (authToken.isNotBlank()) {
                "${baseUrl.trimEnd('/')}/api/mobile/acs/devices?limit=1"
            } else {
                "${baseUrl.trimEnd('/')}/api/mobile/version/check"
            }
            val request = newRequestBuilder(url).get().build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    Result.success(1)
                } else {
                    Result.failure(Exception("HTTP ${response.code}: ${response.message}"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun authenticate(user: String, pass: String): Result<Boolean> = withContext(Dispatchers.IO) {
        if (user.isBlank()) {
            return@withContext Result.failure(Exception("Username / Email staf tidak boleh kosong"))
        }
        if (pass.isBlank()) {
            return@withContext Result.failure(Exception("Password staf tidak boleh kosong"))
        }

        try {
            val jsonBody = JsonObject().apply {
                addProperty("email", user.trim())
                addProperty("password", pass)
                addProperty("device_info", "Android Configuration Test")
            }.toString().toRequestBody(jsonMediaType)

            val testUrl = "${baseUrl.trimEnd('/')}/api/mobile/login"
            val req = Request.Builder()
                .url(testUrl)
                .addHeader("Accept", "application/json")
                .post(jsonBody)
                .build()

            client.newCall(req).execute().use { res ->
                val body = res.body?.string() ?: ""
                val json = try { JsonParser.parseString(body).asJsonObject } catch (_: Exception) { null }
                if (res.isSuccessful && json?.get("success")?.asSafeBoolean() == true) {
                    Result.success(true)
                } else {
                    val msg = json?.get("message")?.asSafeString() ?: "Autentikasi gagal (HTTP ${res.code})"
                    Result.failure(Exception(msg))
                }
            }
        } catch (e: Exception) {
            Result.failure(Exception("Tidak dapat terhubung ke server dsBilling: ${e.localizedMessage}"))
        }
    }

    companion object {
        fun hashPbkdf2(password: String, salt: String): String {
            val spec = PBEKeySpec(password.toCharArray(), salt.toByteArray(Charsets.UTF_8), 10000, 128 * 8)
            val skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
            val hashBytes = skf.generateSecret(spec).encoded
            val sb = java.lang.StringBuilder()
            for (b in hashBytes) {
                sb.append(String.format("%02x", b))
            }
            return sb.toString()
        }
    }

    suspend fun getDevices(): Result<List<DeviceItem>> = withContext(Dispatchers.IO) {
        try {
            if (authToken.isBlank()) {
                return@withContext Result.failure(Exception("Autentikasi dsBilling diperlukan. Silakan login kembali."))
            }
            val url = "${baseUrl.trimEnd('/')}/api/mobile/acs/devices?source=acs&limit=5000"
            val request = newRequestBuilder(url).get().build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("Gagal mengambil data perangkat (HTTP ${response.code})"))
                }
                val body = response.body?.string() ?: return@withContext Result.success(emptyList())
                val parsed = JsonParser.parseString(body)
                val jsonArr = when {
                    parsed.isJsonObject && parsed.asJsonObject.has("data") && parsed.asJsonObject.get("data") != null && !parsed.asJsonObject.get("data").isJsonNull && parsed.asJsonObject.get("data").isJsonArray -> {
                        parsed.asJsonObject.getAsJsonArray("data")
                    }
                    parsed.isJsonArray -> parsed.asJsonArray
                    else -> JsonArray()
                }
                val list = mutableListOf<DeviceItem>()

                for (el in jsonArr) {
                    if (el == null || el.isJsonNull || !el.isJsonObject) continue
                    val obj = el.asJsonObject
                    try {
                        val item = parseDeviceItem(obj)
                        list.add(item)
                    } catch (e: Throwable) {
                        android.util.Log.w("GenieAcsNbiService", "Skip unparsable device item: ${e.message}")
                    }
                }
                Result.success(list)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getDeviceDetail(deviceId: String): Result<DeviceDetail> = withContext(Dispatchers.IO) {
        try {
            if (authToken.isBlank()) {
                return@withContext Result.failure(Exception("Sesi login berakhir. Harap login kembali ke dsBilling."))
            }
            val encodedId = encodePathSegment(deviceId)
            val url = "${baseUrl.trimEnd('/')}/api/mobile/acs/devices/$encodedId"
            val request = newRequestBuilder(url).get().build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("HTTP ${response.code}: ${response.message}"))
                }
                val body = response.body?.string() ?: return@withContext Result.failure(Exception("Data kosong"))
                val parsed = JsonParser.parseString(body)

                if (parsed.isJsonObject && parsed.asJsonObject.has("success") && parsed.asJsonObject.get("success")?.asSafeBoolean() == false) {
                    val msg = parsed.asJsonObject.get("message")?.asSafeString() ?: "Perangkat '$deviceId' tidak ditemukan"
                    return@withContext Result.failure(Exception(msg))
                }

                val obj = when {
                    parsed.isJsonObject && parsed.asJsonObject.has("data") && parsed.asJsonObject.get("data") != null && !parsed.asJsonObject.get("data").isJsonNull && parsed.asJsonObject.get("data").isJsonObject -> {
                        parsed.asJsonObject.getAsJsonObject("data")
                    }
                    parsed.isJsonArray && parsed.asJsonArray.size() > 0 && parsed.asJsonArray.get(0).isJsonObject -> {
                        parsed.asJsonArray.get(0).asJsonObject
                    }
                    parsed.isJsonObject && !parsed.asJsonObject.has("data") -> parsed.asJsonObject
                    else -> null
                }
                if (obj == null) {
                    return@withContext Result.failure(Exception("Perangkat '$deviceId' tidak ditemukan"))
                }
                if (parsed.isJsonObject && parsed.asJsonObject.has("connected_devices") && !obj.has("connected_devices")) {
                    obj.add("connected_devices", parsed.asJsonObject.get("connected_devices"))
                }
                if (parsed.isJsonObject && parsed.asJsonObject.has("wifi_details") && !obj.has("wifi_details")) {
                    obj.add("wifi_details", parsed.asJsonObject.get("wifi_details"))
                }
                if (parsed.isJsonObject && parsed.asJsonObject.has("wlans") && !obj.has("wlans")) {
                    obj.add("wlans", parsed.asJsonObject.get("wlans"))
                }
                val detail = parseDeviceDetail(deviceId, obj)
                Result.success(detail)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun commitWifi(deviceId: String, ssid: String, password: String, wlanIndex: Int = 1): Result<String> {
        val encodedId = encodePathSegment(deviceId)
        val json = JsonObject().apply {
            addProperty("wlan_index", wlanIndex)
            if (ssid.isNotBlank()) addProperty("ssid", ssid.trim())
            if (password.isNotBlank()) addProperty("password", password)
            addProperty("enabled", true)
        }
        return executeProxyPost(
            "/api/mobile/acs/devices/$encodedId/wifi",
            json,
            "Perubahan WiFi berhasil dikirim ke modem!"
        )
    }

    suspend fun setWlanEnable(
        deviceId: String,
        wlanIndex: Int,
        isEnabled: Boolean,
        ssid: String? = null,
        securityMode: String? = null
    ): Result<String> {
        val encodedId = encodePathSegment(deviceId)
        val json = JsonObject().apply {
            addProperty("wlan_index", wlanIndex)
            addProperty("enabled", isEnabled)
            if (isEnabled && !ssid.isNullOrBlank()) {
                addProperty("ssid", ssid.trim())
            }
            if (isEnabled && !securityMode.isNullOrBlank()) {
                addProperty("security_mode", securityMode)
            }
        }
        val statusText = if (isEnabled) "diaktifkan" else "dinonaktifkan"
        return executeProxyPost(
            "/api/mobile/acs/devices/$encodedId/wifi",
            json,
            "SSID $wlanIndex berhasil $statusText!"
        )
    }

    suspend fun setWlanSsid(
        deviceId: String,
        wlanIndex: Int,
        newSsid: String,
        isEnabled: Boolean? = null
    ): Result<String> {
        val encodedId = encodePathSegment(deviceId)
        val json = JsonObject().apply {
            addProperty("wlan_index", wlanIndex)
            addProperty("ssid", newSsid.trim())
            if (isEnabled != null) {
                addProperty("enabled", isEnabled)
            }
        }
        return executeProxyPost(
            "/api/mobile/acs/devices/$encodedId/wifi",
            json,
            "Nama SSID $wlanIndex berhasil disimpan!"
        )
    }

    suspend fun setWlanPassword(deviceId: String, wlanIndex: Int, newPassword: String): Result<String> {
        val encodedId = encodePathSegment(deviceId)
        val json = JsonObject().apply {
            addProperty("wlan_index", wlanIndex)
            addProperty("password", newPassword)
        }
        return executeProxyPost(
            "/api/mobile/acs/devices/$encodedId/wifi",
            json,
            "Password SSID $wlanIndex berhasil disimpan!"
        )
    }

    suspend fun setWlanSecurity(
        deviceId: String,
        wlanIndex: Int,
        securityMode: String,
        newPassword: String,
        isHidden: Boolean,
        ssid: String? = null,
        isEnabled: Boolean? = null
    ): Result<String> {
        val encodedId = encodePathSegment(deviceId)
        val json = JsonObject().apply {
            addProperty("wlan_index", wlanIndex)
            addProperty("security_mode", securityMode)
            if (newPassword.isNotBlank()) addProperty("password", newPassword)
            addProperty("hide_ssid", isHidden)
            if (!ssid.isNullOrBlank()) addProperty("ssid", ssid.trim())
            if (isEnabled != null) addProperty("enabled", isEnabled)
        }
        return executeProxyPost(
            "/api/mobile/acs/devices/$encodedId/wifi",
            json,
            "Keamanan & Password SSID $wlanIndex berhasil disimpan!"
        )
    }

    suspend fun setAdminAccount(
        deviceId: String,
        username: String,
        password: String,
        manufacturer: String = ""
    ): Result<String> {
        val encodedId = encodePathSegment(deviceId)
        val json = JsonObject().apply {
            addProperty("username", username.trim())
            addProperty("password", password)
        }
        return executeProxyPost(
            "/api/mobile/acs/devices/$encodedId/admin-account",
            json,
            "Akun administrator web ONU berhasil diperbarui!"
        )
    }

    suspend fun addObject(deviceId: String, objectName: String): Result<Boolean> {
        // Handled safely by dsBilling backend proxy during WAN creation
        return Result.success(true)
    }

    suspend fun configureWan(
        deviceId: String,
        params: WanConfigParams
    ): Result<String> {
        val encodedId = encodePathSegment(deviceId)
        val json = JsonObject().apply {
            addProperty("is_new_instance", params.isNewInstance)
            addProperty("wan_slot", params.wanSlot)
            addProperty("wan_index", params.wanIndex)
            addProperty("connection_type", params.connectionType)
            addProperty("username", params.username.trim())
            addProperty("password", params.password)
            addProperty("vlan_id", params.vlanId)
            addProperty("vlan_enabled", params.vlanEnabled)
            addProperty("service_list", params.serviceList)
            addProperty("bind_lan1", params.bindLan1)
            addProperty("bind_lan2", params.bindLan2)
            addProperty("bind_lan3", params.bindLan3)
            addProperty("bind_lan4", params.bindLan4)
            addProperty("bind_wlan1", params.bindWlan1)
            addProperty("bind_wlan2", params.bindWlan2)
            addProperty("bind_wlan3", params.bindWlan3)
            addProperty("bind_wlan4", params.bindWlan4)
            addProperty("manufacturer", params.manufacturer)
        }
        return executeProxyPost(
            "/api/mobile/acs/devices/$encodedId/wan",
            json,
            "Konfigurasi WAN berhasil dikirim ke modem via proxy dsBilling!"
        )
    }



    suspend fun rebootDevice(deviceId: String): Result<String> {
        val encodedId = encodePathSegment(deviceId)
        return executeProxyPost(
            "/api/mobile/acs/devices/$encodedId/reboot",
            JsonObject(),
            "Perintah restart modem berhasil dikirim via proxy server!"
        )
    }

    suspend fun refreshDevice(deviceId: String): Result<String> {
        val encodedId = encodePathSegment(deviceId)
        return executeProxyPost(
            "/api/mobile/acs/devices/$encodedId/summon",
            JsonObject(),
            "Sinkronisasi parameter modem berhasil dijadwalkan via proxy server!"
        )
    }

    suspend fun summonDevice(deviceId: String): Result<String> {
        val encodedId = encodePathSegment(deviceId)
        return executeProxyPost(
            "/api/mobile/acs/devices/$encodedId/summon",
            JsonObject(),
            "Summon berhasil dikirim! Modem sedang mengirim data live..."
        )
    }

    suspend fun runPingDiagnostics(
        deviceId: String,
        targetHost: String,
        repetitions: Int = 4
    ): Result<String> {
        val encodedId = encodePathSegment(deviceId)
        val json = JsonObject().apply {
            addProperty("target_host", targetHost.trim())
            addProperty("repetitions", repetitions)
        }
        return executeProxyPost(
            "/api/mobile/acs/devices/$encodedId/ping",
            json,
            "Tes Ping ke $targetHost sedang dijalankan oleh modem via proxy..."
        )
    }

    suspend fun addTag(deviceId: String, tag: String): Result<Boolean> = withContext(Dispatchers.IO) {
        if (authToken.isBlank()) {
            return@withContext Result.failure(Exception("Autentikasi dsBilling diperlukan."))
        }
        try {
            val encodedId = encodePathSegment(deviceId)
            val cleanTag = tag.trim()
            val url = "${baseUrl.trimEnd('/')}/api/mobile/acs/devices/$encodedId/tags"
            val json = JsonObject().apply {
                addProperty("tag", cleanTag)
            }
            val request = newRequestBuilder(url)
                .post(json.toString().toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code in 200..299) {
                    Result.success(true)
                } else {
                    Result.failure(Exception("Gagal menambah tag '$cleanTag' (HTTP ${response.code})"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun removeTag(deviceId: String, tag: String): Result<Boolean> = withContext(Dispatchers.IO) {
        if (authToken.isBlank()) {
            return@withContext Result.failure(Exception("Autentikasi dsBilling diperlukan."))
        }
        try {
            val encodedId = encodePathSegment(deviceId)
            val cleanTag = tag.trim()
            val encodedTag = URLEncoder.encode(cleanTag, "UTF-8")
            val url = "${baseUrl.trimEnd('/')}/api/mobile/acs/devices/$encodedId/tags/$encodedTag"
            val request = newRequestBuilder(url).delete().build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code in 200..299 || response.code == 404) {
                    Result.success(true)
                } else {
                    Result.failure(Exception("Gagal menghapus tag '$cleanTag' (HTTP ${response.code})"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setCustomerName(
        deviceId: String,
        currentTags: List<String>,
        customerName: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val oldNameTags = currentTags.filter { isCustomerNameTag(it) }
            for (oldTag in oldNameTags) {
                removeTag(deviceId, oldTag)
            }

            val cleanInput = customerName.trim()
            if (cleanInput.isNotEmpty()) {
                val safeTagValue = cleanInput
                    .replace(Regex("\\s+"), "-")
                    .replace(Regex("[^a-zA-Z0-9\\-_]"), "")
                if (safeTagValue.isNotBlank()) {
                    val res = addTag(deviceId, "NAMA_$safeTagValue")
                    if (res.isFailure) return@withContext res
                }
            }
            Result.success(true)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getDeviceTasks(deviceId: String): Result<List<DeviceTask>> = withContext(Dispatchers.IO) {
        if (authToken.isBlank()) {
            return@withContext Result.failure(Exception("Autentikasi dsBilling diperlukan."))
        }
        try {
            val encodedId = encodePathSegment(deviceId)
            val url = "${baseUrl.trimEnd('/')}/api/mobile/acs/devices/$encodedId/tasks"
            val request = newRequestBuilder(url).get().build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("HTTP ${response.code}: ${response.message}"))
                }
                val body = response.body?.string() ?: return@withContext Result.success(emptyList())
                val parsed = JsonParser.parseString(body)
                val arr = when {
                    parsed.isJsonObject && parsed.asJsonObject.has("data") -> parsed.asJsonObject.getAsJsonArray("data")
                    parsed.isJsonArray -> parsed.asJsonArray
                    else -> JsonArray()
                }
                val tasks = mutableListOf<DeviceTask>()

                for (el in arr) {
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    val id = obj.get("_id")?.asSafeString() ?: continue
                    val name = obj.get("name")?.asSafeString() ?: "task"
                    val ts = obj.get("timestamp")?.asSafeString()

                    var faultCode: String? = null
                    var faultMsg: String? = null
                    if (obj.has("fault") && !obj.get("fault").isJsonNull) {
                        val faultEl = obj.get("fault")
                        if (faultEl.isJsonObject) {
                            val fObj = faultEl.asJsonObject
                            faultCode = fObj.get("code")?.asSafeString()
                            faultMsg = fObj.get("message")?.asSafeString()
                            if (fObj.has("detail") && fObj.get("detail").isJsonArray) {
                                val dArr = fObj.getAsJsonArray("detail")
                                if (dArr.size() > 0 && dArr.get(0).isJsonObject) {
                                    val firstDetail = dArr.get(0).asJsonObject
                                    val pFault = firstDetail.get("faultString")?.asSafeString()
                                        ?: firstDetail.get("faultCode")?.asSafeString()
                                    if (!pFault.isNullOrBlank()) {
                                        faultMsg = "$faultMsg ($pFault)"
                                    }
                                }
                            }
                        } else if (faultEl.isJsonPrimitive) {
                            faultMsg = faultEl.asSafeString()
                        }
                    }

                    val detailText = when (name) {
                        "setParameterValues" -> {
                            val pv = obj.get("parameterValues")
                            val count = if (pv != null && pv.isJsonArray) pv.asJsonArray.size() else 0
                            "Ubah $count parameter TR-069"
                        }
                        "refreshObject" -> {
                            val objName = obj.get("objectName")?.asSafeString() ?: ""
                            if (objName.isBlank()) "Summon / Refresh Root" else "Refresh $objName"
                        }
                        "addObject" -> {
                            val objName = obj.get("objectName")?.asSafeString() ?: ""
                            "Tambah objek $objName"
                        }
                        "reboot" -> "Restart / Reboot Modem"
                        "factoryReset" -> "Factory Reset Modem"
                        else -> name
                    }

                    tasks.add(
                        DeviceTask(
                            id = id,
                            name = name,
                            timestamp = formatTimeAgo(ts),
                            faultCode = faultCode,
                            faultMessage = faultMsg,
                            detail = detailText
                        )
                    )
                }
                Result.success(tasks)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteTask(taskId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        if (authToken.isBlank()) {
            return@withContext Result.failure(Exception("Autentikasi dsBilling diperlukan."))
        }
        try {
            val encodedTaskId = URLEncoder.encode(taskId, "UTF-8")
            val url = "${baseUrl.trimEnd('/')}/api/mobile/acs/devices/all/tasks/$encodedTaskId"
            val request = newRequestBuilder(url).delete().build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code in 200..299 || response.code == 404) {
                    Result.success(true)
                } else {
                    Result.failure(Exception("Gagal menghapus tugas (HTTP ${response.code})"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun retryTask(taskId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        if (authToken.isBlank()) {
            return@withContext Result.failure(Exception("Autentikasi dsBilling diperlukan."))
        }
        try {
            val encodedTaskId = URLEncoder.encode(taskId, "UTF-8")
            val url = "${baseUrl.trimEnd('/')}/api/mobile/acs/devices/all/tasks/$encodedTaskId/retry"
            val request = newRequestBuilder(url).post("".toRequestBody(null)).build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code in 200..299) {
                    Result.success(true)
                } else {
                    Result.failure(Exception("Gagal mengulang tugas (HTTP ${response.code})"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveDeviceLocation(
        deviceId: String,
        currentTags: List<String>,
        lat: Double,
        lng: Double,
        odpName: String? = null,
        odpLat: Double? = null,
        odpLng: Double? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            // Fetch live tags from server to guarantee all old tags are found & cleaned
            val liveTags = try {
                val encodedId = encodePathSegment(deviceId)
                val qUrl = "${baseUrl.trimEnd('/')}/api/mobile/acs/devices/$encodedId"
                val req = newRequestBuilder(qUrl).get().build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string() ?: ""
                        val parsed = JsonParser.parseString(body)
                        val obj = when {
                            parsed.isJsonObject && parsed.asJsonObject.has("data") -> parsed.asJsonObject.getAsJsonObject("data")
                            parsed.isJsonObject -> parsed.asJsonObject
                            else -> null
                        }
                        if (obj != null) parseTags(obj) else currentTags
                    } else currentTags
                }
            } catch (_: Exception) {
                currentTags
            }
            val allTags = (currentTags + liveTags).distinct()

            // 1. Remove old LOC tags (clean LOC:, LOC_, LOC-)
            val oldLocTags = allTags.filter {
                it.startsWith("LOC:", ignoreCase = true) ||
                it.startsWith("LOC_", ignoreCase = true) ||
                it.startsWith("LOC-", ignoreCase = true)
            }
            for (oldTag in oldLocTags) {
                removeTag(deviceId, oldTag)
            }

            // 2. Add new LOC tag using micro-degrees integer to satisfy router regex: [a-zA-Z0-9\-_%]+
            // (Colons, commas, and dots are cleaned for tag compliance)
            val latE6 = Math.round(lat * 1_000_000)
            val lngE6 = Math.round(lng * 1_000_000)
            val newLocTag = "LOC_${latE6}_${lngE6}"
            val locRes = addTag(deviceId, newLocTag)
            if (locRes.isFailure) {
                return@withContext Result.failure(
                    locRes.exceptionOrNull() ?: Exception("Gagal menyimpan tag lokasi")
                )
            }

            // 3. Handle ODP tag if specified
            val oldOdpTags = allTags.filter {
                it.startsWith("ODP:", ignoreCase = true) ||
                it.startsWith("ODP_", ignoreCase = true) ||
                it.startsWith("ODP-", ignoreCase = true)
            }
            for (oldOdp in oldOdpTags) {
                removeTag(deviceId, oldOdp)
            }

            if (!odpName.isNullOrBlank()) {
                val cleanOdpName = odpName.trim()
                    .replace(" ", "-")
                    .replace(Regex("[^a-zA-Z0-9\\-_]"), "")

                val newOdpTag = if (odpLat != null && odpLng != null && odpLat != 0.0 && odpLng != 0.0) {
                    val oLatE6 = Math.round(odpLat * 1_000_000)
                    val oLngE6 = Math.round(odpLng * 1_000_000)
                    "ODP_${cleanOdpName}_${oLatE6}_${oLngE6}"
                } else {
                    "ODP_${cleanOdpName}"
                }
                val odpRes = addTag(deviceId, newOdpTag)
                if (odpRes.isFailure) {
                    return@withContext Result.failure(
                        odpRes.exceptionOrNull() ?: Exception("Gagal menyimpan tag ODP")
                    )
                }
            }
            Result.success(true)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun removeDeviceLocation(deviceId: String, currentTags: List<String>): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val liveTags = try {
                val encodedId = encodePathSegment(deviceId)
                val qUrl = "${baseUrl.trimEnd('/')}/api/mobile/acs/devices/$encodedId"
                val req = newRequestBuilder(qUrl).get().build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string() ?: ""
                        val parsed = JsonParser.parseString(body)
                        val obj = when {
                            parsed.isJsonObject && parsed.asJsonObject.has("data") -> parsed.asJsonObject.getAsJsonObject("data")
                            parsed.isJsonObject -> parsed.asJsonObject
                            else -> null
                        }
                        if (obj != null) parseTags(obj) else currentTags
                    } else currentTags
                }
            } catch (_: Exception) {
                currentTags
            }
            val allTags = (currentTags + liveTags).distinct()

            val oldLocTags = allTags.filter {
                it.startsWith("LOC:", ignoreCase = true) ||
                it.startsWith("LOC_", ignoreCase = true) ||
                it.startsWith("LOC-", ignoreCase = true)
            }
            for (oldTag in oldLocTags) {
                removeTag(deviceId, oldTag)
            }
            Result.success(true)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Helper parsing functions ---

    private fun parseTags(obj: JsonObject): List<String> {
        val list = mutableListOf<String>()
        val arr = when {
            obj.has("_tags") && obj.get("_tags") != null && !obj.get("_tags").isJsonNull && obj.get("_tags").isJsonArray -> obj.getAsJsonArray("_tags")
            obj.has("tags") && obj.get("tags") != null && !obj.get("tags").isJsonNull && obj.get("tags").isJsonArray -> obj.getAsJsonArray("tags")
            else -> null
        }
        if (arr != null) {
            for (t in arr) {
                if (t != null && !t.isJsonNull && t.isJsonPrimitive) {
                    list.add(t.asString)
                }
            }
        }
        return list
    }

    private fun com.google.gson.JsonElement?.asSafeString(): String? {
        return if (this != null && !this.isJsonNull && this.isJsonPrimitive) {
            try { this.asString } catch (_: Exception) { null }
        } else null
    }

    private fun com.google.gson.JsonElement?.asSafeDouble(): Double? {
        return if (this != null && !this.isJsonNull && this.isJsonPrimitive) {
            try { this.asDouble } catch (_: Exception) { null }
        } else null
    }

    private fun com.google.gson.JsonElement?.asSafeInt(): Int? {
        return if (this != null && !this.isJsonNull && this.isJsonPrimitive) {
            try { this.asInt } catch (_: Exception) { null }
        } else null
    }

    private fun com.google.gson.JsonElement?.asSafeBoolean(): Boolean? {
        return if (this != null && !this.isJsonNull && this.isJsonPrimitive) {
            try { this.asBoolean } catch (_: Exception) { null }
        } else null
    }

    private fun com.google.gson.JsonObject.getSafeString(key: String): String? {
        return this.get(key)?.asSafeString()
    }

    private fun com.google.gson.JsonObject.getSafeDouble(key: String): Double? {
        return this.get(key)?.asSafeDouble()
    }

    private fun com.google.gson.JsonObject.getSafeInt(key: String): Int? {
        return this.get(key)?.asSafeInt()
    }

    private fun com.google.gson.JsonElement?.asSafeLong(): Long? {
        return if (this != null && !this.isJsonNull && this.isJsonPrimitive) {
            try { this.asLong } catch (_: Exception) { null }
        } else null
    }

    private fun com.google.gson.JsonObject.getSafeLong(key: String): Long? {
        return this.get(key)?.asSafeLong()
    }

    private fun com.google.gson.JsonObject.getSafeBoolean(key: String): Boolean? {
        return this.get(key)?.asSafeBoolean()
    }

    private fun com.google.gson.JsonObject.getSafeObject(key: String): JsonObject? {
        return if (this.has(key) && this.get(key) != null && !this.get(key).isJsonNull && this.get(key).isJsonObject) {
            this.getAsJsonObject(key)
        } else null
    }

    private fun isCustomerNameTag(tag: String): Boolean {
        val t = tag.trim()
        return t.startsWith("NAMA:", true) || t.startsWith("NAMA_", true) || t.startsWith("NAMA-", true) ||
            t.startsWith("NAME:", true) || t.startsWith("NAME_", true) ||
            t.startsWith("PLG:", true) || t.startsWith("PLG_", true) ||
            t.startsWith("CUST:", true) || t.startsWith("CUST_", true) ||
            t.startsWith("CLIENT:", true) || t.startsWith("CLIENT_", true)
    }

    private fun extractCustomerNameFromTags(tags: List<String>): String? {
        val match = tags.firstOrNull { isCustomerNameTag(it) } ?: return null
        val raw = when {
            match.contains(":") -> match.substringAfter(":")
            match.contains("_") -> match.substringAfter("_")
            match.contains("-") -> match.substringAfter("-")
            else -> ""
        }
        return raw.replace("-", " ").replace("_", " ").trim().takeIf { it.isNotBlank() }
    }

    private data class ParsedGeo(
        val lat: Double?,
        val lng: Double?,
        val odpName: String?,
        val odpLat: Double?,
        val odpLng: Double?
    )

    private fun parseCoordValue(str: String): Double? {
        val clean = str.trim()
        val num = clean.toDoubleOrNull() ?: return null
        return if (Math.abs(num) > 360.0) {
            num / 1_000_000.0
        } else {
            num
        }
    }

    private fun extractGeoFromTags(tags: List<String>): ParsedGeo {
        var lat: Double? = null
        var lng: Double? = null
        var odpName: String? = null
        var odpLat: Double? = null
        var odpLng: Double? = null

        for (tag in tags) {
            val t = tag.trim()
            if (t.startsWith("LOC:", ignoreCase = true) ||
                t.startsWith("LOC_", ignoreCase = true) ||
                t.startsWith("LOC-", ignoreCase = true)) {

                val remainder = t.substring(4).trim()
                val tokens = if (remainder.contains(",")) {
                    remainder.split(",")
                } else {
                    remainder.split("_")
                }
                if (tokens.size == 2) {
                    val pLat = parseCoordValue(tokens[0])
                    val pLng = parseCoordValue(tokens[1])
                    if (pLat != null && pLng != null) {
                        lat = pLat
                        lng = pLng
                    }
                }
            } else if (t.startsWith("ODP:", ignoreCase = true) ||
                       t.startsWith("ODP_", ignoreCase = true) ||
                       t.startsWith("ODP-", ignoreCase = true)) {

                val remainder = t.substring(4).trim()
                if (remainder.contains("@")) {
                    val split = remainder.split("@")
                    odpName = split[0].trim()
                    val coords = split.getOrNull(1)?.split(",")
                    if (coords != null && coords.size == 2) {
                        odpLat = parseCoordValue(coords[0])
                        odpLng = parseCoordValue(coords[1])
                    }
                } else {
                    val parts = remainder.split("_")
                    if (parts.size >= 3) {
                        val cLng = parseCoordValue(parts.last())
                        val cLat = parseCoordValue(parts[parts.size - 2])
                        if (cLat != null && cLng != null && Math.abs(cLat) <= 90.0 && Math.abs(cLng) <= 180.0) {
                            odpLat = cLat
                            odpLng = cLng
                            odpName = parts.dropLast(2).joinToString("_")
                        } else {
                            odpName = remainder
                        }
                    } else {
                        odpName = remainder
                    }
                }
            }
        }
        return ParsedGeo(lat, lng, odpName, odpLat, odpLng)
    }

    private fun getVpString(vpObj: JsonObject?, key: String): String? {
        if (vpObj == null) return null
        val target = vpObj.getAsJsonObject(key) ?: return null
        val v = target.get("_value") ?: return null
        if (v.isJsonNull) return null
        val str = v.asString.trim()
        return if (str.isNotBlank()) str else null
    }

    private fun getNestedString(root: JsonObject, vararg keys: String): String? {
        var curr: JsonElement = root
        for (k in keys) {
            if (!curr.isJsonObject) return null
            curr = curr.asJsonObject.get(k) ?: return null
        }
        if (curr.isJsonObject) {
            val v = curr.asJsonObject.get("_value")
            if (v != null && !v.isJsonNull) {
                val str = v.asString.trim()
                if (str.isNotBlank()) return str
            }
        } else if (curr.isJsonPrimitive) {
            val str = curr.asString.trim()
            if (str.isNotBlank()) return str
        }
        return null
    }

    private fun findFirstMatchingValue(element: JsonElement, predicate: (String) -> Boolean, maxDepth: Int = 6): String? {
        if (maxDepth <= 0 || !element.isJsonObject) return null
        val obj = element.asJsonObject
        if (obj.has("_value")) {
            val v = obj.get("_value")
            if (v != null && !v.isJsonNull) {
                val str = v.asString.trim()
                if (str.isNotBlank()) return str
            }
        }
        for ((key, value) in obj.entrySet()) {
            if (key.startsWith("_") && key != "_value") continue
            if (predicate(key) && value.isJsonObject) {
                val v = value.asJsonObject.get("_value")
                if (v != null && !v.isJsonNull) {
                    val str = v.asString.trim()
                    if (str.isNotBlank()) return str
                }
            }
            val res = findFirstMatchingValue(value, predicate, maxDepth - 1)
            if (res != null) return res
        }
        return null
    }

    private fun parseDeviceItem(obj: JsonObject): DeviceItem {
        val id = obj.getSafeString("_id") ?: ""

        val deviceIdObj = obj.getSafeObject("_deviceId")
        val manufacturer = deviceIdObj?.getSafeString("_Manufacturer") ?: "Unknown"
        val productClass = deviceIdObj?.getSafeString("_ProductClass") ?: "Modem"
        val serialNumber = deviceIdObj?.getSafeString("_SerialNumber") ?: id

        val lastInformStr = obj.getSafeString("_lastInform")
        val ponStatus = obj.getSafeString("pon_status")
        val tr069Status = obj.getSafeString("tr069_status")
        val managementStatus = obj.getSafeString("management_status") ?: obj.getSafeString("status_label")
        val isOnline = when {
            managementStatus != null -> managementStatus.equals("ONLINE", true) || managementStatus.equals("LOW_RX", true)
            obj.has("is_online") && !obj.get("is_online").isJsonNull -> obj.get("is_online").asSafeBoolean() == true
            obj.has("status") && !obj.get("status").isJsonNull -> obj.get("status").asSafeString().equals("online", ignoreCase = true)
            else -> checkIsOnline(lastInformStr)
        }

        val tags = parseTags(obj)
        val geo = extractGeoFromTags(tags)

        val vp = obj.getSafeObject("VirtualParameters")

        // PPPoE Username: Direct O(1) lookups
        val pppoeUser = getVpString(vp, "pppoeUsername")
            ?: getVpString(vp, "pppoeUsername2")
            ?: getVpString(vp, "pppUsername")
            ?: getVpString(vp, "pppUsername2")
            ?: getVpString(vp, "pppoe_username")
            ?: getVpString(vp, "pppoe_username2")
            ?: getVpString(vp, "Username")
            ?: getVpString(vp, "getpppoeuser")
            ?: obj.getSafeString("pppoe_username")
            ?: getNestedString(obj, "InternetGatewayDevice", "WANDevice", "1", "WANConnectionDevice", "1", "WANPPPConnection", "1", "Username")
            ?: getNestedString(obj, "InternetGatewayDevice", "WANDevice", "1", "WANConnectionDevice", "1", "WANPPPConnection", "2", "Username")
            ?: getNestedString(obj, "InternetGatewayDevice", "WANDevice", "1", "WANConnectionDevice", "2", "WANPPPConnection", "1", "Username")
            ?: getNestedString(obj, "InternetGatewayDevice", "WANDevice", "1", "WANConnectionDevice", "2", "WANPPPConnection", "2", "Username")
            ?: getNestedString(obj, "InternetGatewayDevice", "WANDevice", "1", "WANConnectionDevice", "3", "WANPPPConnection", "1", "Username")
            ?: getNestedString(obj, "InternetGatewayDevice", "WANDevice", "1", "WANConnectionDevice", "4", "WANPPPConnection", "1", "Username")
            ?: getNestedString(obj, "Device", "PPP", "Interface", "1", "Username")
            ?: getNestedString(obj, "Device", "PPP", "Interface", "2", "Username")
            ?: findFirstMatchingValue(obj, { it.equals("Username", true) })
            ?: "-"

        // Customer Name
        val customerName = obj.getSafeString("customer_name")?.takeIf { it.isNotBlank() }
            ?: getVpString(vp, "customerName")
            ?: getVpString(vp, "CustomerName")
            ?: getVpString(vp, "customer")
            ?: getVpString(vp, "Customer")
            ?: getVpString(vp, "namaPelanggan")
            ?: getVpString(vp, "nama_pelanggan")
            ?: getVpString(vp, "nama")
            ?: getVpString(vp, "clientName")
            ?: extractCustomerNameFromTags(tags)

        // WiFi SSID
        val ssid = getVpString(vp, "SSID")
            ?: getVpString(vp, "WlanSSID")
            ?: getVpString(vp, "wlan_ssid")
            ?: obj.getSafeString("primary_ssid")
            ?: obj.getSafeString("ssid")
            ?: getNestedString(obj, "InternetGatewayDevice", "LANDevice", "1", "WLANConfiguration", "1", "SSID")
            ?: getNestedString(obj, "InternetGatewayDevice", "LANDevice", "1", "WLANConfiguration", "2", "SSID")
            ?: getNestedString(obj, "InternetGatewayDevice", "LANDevice", "1", "WLANConfiguration", "3", "SSID")
            ?: getNestedString(obj, "InternetGatewayDevice", "LANDevice", "1", "WLANConfiguration", "4", "SSID")
            ?: getNestedString(obj, "InternetGatewayDevice", "LANDevice", "1", "WLANConfiguration", "5", "SSID")
            ?: getNestedString(obj, "Device", "WiFi", "SSID", "1", "SSID")
            ?: getNestedString(obj, "Device", "WiFi", "SSID", "2", "SSID")
            ?: findFirstMatchingValue(obj, { it.equals("SSID", true) })
            ?: "-"

        val primarySsid = obj.getSafeString("primary_ssid") ?: ssid
        val multiSsids = mutableListOf<com.genieacs.client.data.model.WifiSsidItem>()
        if (obj.has("ssids") && obj.get("ssids").isJsonArray) {
            for (sElem in obj.getAsJsonArray("ssids")) {
                if (sElem.isJsonObject) {
                    val sObj = sElem.asJsonObject
                    multiSsids.add(
                        com.genieacs.client.data.model.WifiSsidItem(
                            index = sObj.getSafeInt("index") ?: 1,
                            ssid = sObj.getSafeString("ssid") ?: "",
                            band = sObj.getSafeString("band") ?: "2.4GHz",
                            security = sObj.getSafeString("security") ?: "WPA2-PSK",
                            isEnabled = sObj.getSafeBoolean("is_enabled") ?: true,
                            isHidden = sObj.getSafeBoolean("is_hidden") ?: false
                        )
                    )
                }
            }
        }

        // Optical RX Power
        val rxStr = getVpString(vp, "RXPower")
            ?: getVpString(vp, "redaman")
            ?: obj.getSafeDouble("rx_power")?.toString()
            ?: getNestedString(obj, "InternetGatewayDevice", "WANDevice", "1", "WANOFTCommonInterfaceConfig", "RxPower")
            ?: getNestedString(obj, "InternetGatewayDevice", "WANDevice", "1", "X_CT-COM_GponInterfaceConfig", "RxPower")
            ?: getNestedString(obj, "InternetGatewayDevice", "WANDevice", "1", "X_ZTE-COM_WANPONInterfaceConfig", "RxPower")
            ?: findFirstMatchingValue(obj, { it.contains("RXPower", true) || it.contains("OpticalRxPower", true) })

        val rxPower = parseRxPower(rxStr)
        val rxPowerSource = obj.getSafeString("rx_power_source")
        val txPower = obj.getSafeDouble("tx_power") ?: obj.getSafeDouble("tx_power_dbm")
        val txPowerStatus = obj.getSafeString("tx_power_status")
        val opticalQuality = obj.getSafeString("optical_quality")
        val rxTxPowerFormatted = obj.getSafeString("rx_tx_power")

        val cleanMfg = if (manufacturer != "Unknown" && manufacturer != "ONT" && manufacturer != "Modem") {
            manufacturer
        } else {
            val snUpper = serialNumber.uppercase()
            when {
                snUpper.startsWith("HWTC") || snUpper.startsWith("48575443") -> "Huawei"
                snUpper.startsWith("ZTEG") || snUpper.startsWith("5A544547") || snUpper.startsWith("ZICG") -> "ZTE"
                snUpper.startsWith("FHTT") || snUpper.startsWith("46485454") -> "FiberHome"
                snUpper.startsWith("VSOL") || snUpper.startsWith("56534F4C") -> "V-SOL"
                snUpper.startsWith("CDAT") || snUpper.startsWith("43444154") -> "C-Data"
                snUpper.startsWith("ALCL") || snUpper.startsWith("414C434C") -> "Alcatel-Lucent"
                snUpper.startsWith("TPLG") -> "TP-Link"
                snUpper.startsWith("HSGQ") -> "HSGQ"
                else -> "ONT"
            }
        }

        val resolvedLat = obj.getSafeDouble("latitude") ?: geo.lat
        val resolvedLng = obj.getSafeDouble("longitude") ?: geo.lng
        val resolvedOdp = obj.getSafeString("odp_name")?.takeIf { it.isNotBlank() } ?: geo.odpName

        val oltId = obj.getSafeLong("olt_id")
        val oltName = obj.getSafeString("olt_name")
        val oltPon = obj.getSafeString("olt_pon")
        val branchName = obj.getSafeString("branch_name")
        val onuId = obj.getSafeLong("onu_id") ?: obj.getSafeLong("id")
        val macAddress = obj.getSafeString("mac_address")
        val ipAddress = obj.getSafeString("ip_address")
        val dataSource = obj.getSafeString("data_source") ?: "genieacs"

        return DeviceItem(
            id = id,
            serialNumber = serialNumber,
            productClass = productClass,
            manufacturer = cleanMfg,
            pppoeUsername = pppoeUser,
            customerName = customerName,
            ssid = ssid,
            rxPower = rxPower,
            lastInform = formatTimeAgo(lastInformStr),
            isOnline = isOnline,
            tags = tags,
            lat = resolvedLat,
            lng = resolvedLng,
            odpName = resolvedOdp,
            odpLat = geo.odpLat,
            odpLng = geo.odpLng,
            onuId = onuId,
            statusLabel = managementStatus ?: if (isOnline) "ONLINE" else "OFFLINE",
            macAddress = macAddress,
            ipAddress = ipAddress,
            oltPon = oltPon,
            branchName = branchName,
            txPower = txPower,
            rxTxPowerFormatted = rxTxPowerFormatted,
            oltId = oltId,
            oltName = oltName,
            ponStatus = ponStatus,
            tr069Status = tr069Status,
            managementStatus = managementStatus,
            rxPowerSource = rxPowerSource,
            txPowerStatus = txPowerStatus,
            opticalQuality = opticalQuality,
            primarySsid = primarySsid,
            ssids = multiSsids,
            dataSource = dataSource
        )
    }

    private fun parseDeviceDetail(deviceId: String, obj: JsonObject): DeviceDetail {
        val deviceIdObj = obj.getSafeObject("_deviceId")
        val manufacturer = deviceIdObj?.getSafeString("_Manufacturer") ?: "Unknown"
        val productClass = deviceIdObj?.getSafeString("_ProductClass") ?: "Modem"
        val serialNumber = deviceIdObj?.getSafeString("_SerialNumber") ?: deviceId

        val lastInformStr = obj.getSafeString("_lastInform")
        val isOnline = when {
            obj.has("is_online") && !obj.get("is_online").isJsonNull -> obj.get("is_online").asSafeBoolean() == true
            obj.has("status") && !obj.get("status").isJsonNull -> obj.get("status").asSafeString().equals("online", ignoreCase = true)
            else -> checkIsOnline(lastInformStr)
        }

        val tags = parseTags(obj)
        val geo = extractGeoFromTags(tags)

        val flat = mutableMapOf<String, String>()
        flattenJson(obj, "", flat)

        val ssid24 = flat["VirtualParameters.SSID"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.SSID1"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.WlanSSID"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.wlan_ssid"]?.takeIf { it.isNotBlank() }
            ?: obj.getSafeString("ssid")?.takeIf { it.isNotBlank() }
            ?: flat["InternetGatewayDevice.LANDevice.1.WLANConfiguration.1.SSID"]?.takeIf { it.isNotBlank() }
            ?: flat.entries.firstOrNull { it.key.contains("WLANConfiguration.1.SSID", true) && it.value.isNotBlank() }?.value
            ?: flat.entries.firstOrNull { it.key.contains("WiFi.SSID", true) && it.key.endsWith("SSID", true) && it.value.isNotBlank() }?.value
            ?: ""

        val pass24 = flat["VirtualParameters.WlanPassword"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.WlanPassphrase"]?.takeIf { it.isNotBlank() }
            ?: flat["InternetGatewayDevice.LANDevice.1.WLANConfiguration.1.PreSharedKey.1.KeyPassphrase"]?.takeIf { it.isNotBlank() }
            ?: flat["InternetGatewayDevice.LANDevice.1.WLANConfiguration.1.KeyPassphrase"]?.takeIf { it.isNotBlank() }
            ?: flat.entries.firstOrNull { it.key.contains("WLANConfiguration.1", true) && (it.key.contains("KeyPassphrase", true) || it.key.contains("PreSharedKey", true)) && it.value.isNotBlank() }?.value
            ?: flat.entries.firstOrNull { it.key.contains("Security.KeyPassphrase", true) && it.value.isNotBlank() }?.value
            ?: ""

        val ssid5 = flat["InternetGatewayDevice.LANDevice.1.WLANConfiguration.5.SSID"]?.takeIf { it.isNotBlank() }
            ?: flat["InternetGatewayDevice.LANDevice.2.WLANConfiguration.1.SSID"]?.takeIf { it.isNotBlank() }
            ?: flat["InternetGatewayDevice.LANDevice.1.WLANConfiguration.2.SSID"]?.takeIf { it.isNotBlank() }
            ?: flat.entries.firstOrNull { (it.key.contains("LANDevice.2", true) || it.key.contains("WLANConfiguration.5", true)) && it.key.endsWith("SSID", true) && it.value.isNotBlank() }?.value
            ?: ""

        val pass5 = flat["InternetGatewayDevice.LANDevice.1.WLANConfiguration.5.PreSharedKey.1.KeyPassphrase"]?.takeIf { it.isNotBlank() }
            ?: flat["InternetGatewayDevice.LANDevice.2.WLANConfiguration.1.PreSharedKey.1.KeyPassphrase"]?.takeIf { it.isNotBlank() }
            ?: flat["InternetGatewayDevice.LANDevice.1.WLANConfiguration.2.PreSharedKey.1.KeyPassphrase"]?.takeIf { it.isNotBlank() }
            ?: flat.entries.firstOrNull { (it.key.contains("LANDevice.2", true) || it.key.contains("WLANConfiguration.5", true)) && (it.key.contains("KeyPassphrase", true) || it.key.contains("PreSharedKey", true)) && it.value.isNotBlank() }?.value
            ?: ""

        // RX Power
        val rxFromObj = obj.getSafeDouble("rx_power")
        var rxPower = if (rxFromObj != null && rxFromObj in -45.0..-5.0) {
            rxFromObj
        } else {
            val rxStr = flat["VirtualParameters.RXPower"]
                ?: flat["VirtualParameters.rxPower"]
                ?: flat["VirtualParameters.redaman"]
                ?: obj.getSafeDouble("rx_power")?.toString()
                ?: flat.entries.firstOrNull { it.key.contains("RXPower", true) || it.key.contains("OpticalRxPower", true) }?.value
            parseRxPower(rxStr)
        }

        // TX Power
        val txFromObj = obj.getSafeDouble("tx_power")
        var txPower = if (txFromObj != null && txFromObj in -5.0..10.0) {
            txFromObj
        } else {
            val txStr = flat["VirtualParameters.TXPower"]
                ?: flat["VirtualParameters.txPower"]
                ?: flat.entries.firstOrNull { it.key.contains("TXPower", true) || it.key.contains("OpticalTxPower", true) }?.value
            parseTxPower(txStr)
        }

        // Deteksi Anomali Vendor ZTE (Parameter TR-069 tertukar antara Tx dan Rx)
        if (rxPower != null && txPower != null && rxPower > -5.0 && Math.abs(txPower) >= 8.0) {
            val realTx = if (rxPower < 0.0) -rxPower else rxPower
            val realRx = -Math.abs(if (txPower in 10.0..50.0) txPower / 10.0 else (if (txPower >= 50.0) txPower / 100.0 else txPower))
            rxPower = realRx
            txPower = realTx
        }

        val pppoeUser = obj.getSafeString("pppoe_username")?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.pppoeUsername"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.pppoeUsername2"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.pppUsername"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.pppUsername2"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.pppoe_username"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.pppoe_username2"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.Username"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.getpppoeuser"]?.takeIf { it.isNotBlank() }
            ?: flat.entries.firstOrNull { it.key.contains("WANPPPConnection", true) && it.key.endsWith("Username", true) && it.value.isNotBlank() }?.value
            ?: flat.entries.firstOrNull { it.key.contains("PPP.Interface", true) && it.key.endsWith("Username", true) && it.value.isNotBlank() }?.value
            ?: "-"

        val customerName = obj.getSafeString("customer_name")?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.customerName"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.CustomerName"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.namaPelanggan"]?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.nama"]?.takeIf { it.isNotBlank() }
            ?: extractCustomerNameFromTags(tags)

        val wanIp = obj.getSafeString("wan_ip")?.takeIf { it.isNotBlank() }
            ?: obj.getSafeString("pppoe_ip")?.takeIf { it.isNotBlank() }
            ?: obj.getSafeString("tr069_ip")?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.pppoeIP"]
            ?: flat.entries.firstOrNull { it.key.contains("ExternalIPAddress", true) }?.value ?: "-"

        val mac = obj.getSafeString("mac_address")?.takeIf { it.isNotBlank() }
            ?: flat["VirtualParameters.PonMac"]
            ?: flat["VirtualParameters.MacAddress"]
            ?: flat.entries.firstOrNull { it.key.contains("MACAddress", true) && !it.key.contains("Host", true) }?.value ?: "-"

        // Modem Condition Metrics (CPU, RAM, Temperature)
        val cpuUsage = obj.getSafeString("cpu_usage")?.takeIf { it.isNotBlank() && it != "-" }
            ?: flat["InternetGatewayDevice.DeviceInfo.X_ZTE-COM_CpuUsed"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["VirtualParameters.CpuUsed"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["VirtualParameters.cpuused"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["VirtualParameters.cpu"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["VirtualParameters.cpu_usage"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["VirtualParameters.CPU"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["VirtualParameters.CPUUsage"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["InternetGatewayDevice.DeviceInfo.ProcessStatus.CPUUsage"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["InternetGatewayDevice.DeviceInfo.X_ZTE-COM_CPUUsage"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["InternetGatewayDevice.DeviceInfo.X_HW_CPUUsage"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat.entries.firstOrNull { it.key.contains("CPUUsage", true) && it.value.isNotBlank() }?.value?.let { if (it.endsWith("%")) it else "$it%" }

        val ramUsage = obj.getSafeString("ram_usage")?.takeIf { it.isNotBlank() && it != "-" }
            ?: flat["InternetGatewayDevice.DeviceInfo.X_ZTE-COM_MemUsed"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["VirtualParameters.MemUsed"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["VirtualParameters.memused"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["VirtualParameters.ram"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["VirtualParameters.ram_usage"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["VirtualParameters.RAM"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["VirtualParameters.MemoryUsage"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["InternetGatewayDevice.DeviceInfo.X_ZTE-COM_MemoryUsage"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: flat["InternetGatewayDevice.DeviceInfo.X_HW_MemoryUsage"]?.let { if (it.endsWith("%")) it else "$it%" }
            ?: run {
                val total = flat["InternetGatewayDevice.DeviceInfo.MemoryStatus.Total"]?.toDoubleOrNull()
                val free = flat["InternetGatewayDevice.DeviceInfo.MemoryStatus.Free"]?.toDoubleOrNull()
                if (total != null && free != null && total > 0) {
                    val pct = Math.round(((total - free) / total * 100.0) * 10.0) / 10.0
                    "$pct%"
                } else null
            }

        val rawTemp = obj.getSafeString("temperature")?.takeIf { it.isNotBlank() && it != "-" }
            ?: flat["VirtualParameters.gettemp"]
            ?: flat["VirtualParameters.getTemp"]
            ?: flat["VirtualParameters.GetTemp"]
            ?: flat["VirtualParameters.temperature"]
            ?: flat["VirtualParameters.opticalTemperature"]
            ?: flat["VirtualParameters.suhu"]
            ?: flat["InternetGatewayDevice.DeviceInfo.X_ZTE-COM_Temperature"]
            ?: flat["InternetGatewayDevice.DeviceInfo.X_HW_Temperature"]
            ?: flat["InternetGatewayDevice.DeviceInfo.X_FH_Temperature"]
            ?: flat["InternetGatewayDevice.DeviceInfo.Temperature"]
            ?: flat["InternetGatewayDevice.DeviceInfo.TemperatureStatus.TemperatureSensor.1.Value"]
            ?: flat["InternetGatewayDevice.WANDevice.1.WANPONInterfaceConfig.1.X_ZTE-COM_TransceiverTemperature"]
            ?: flat["InternetGatewayDevice.WANDevice.1.WANPONInterfaceConfig.1.TransceiverTemperature"]
        val temperature = if (rawTemp != null) {
            val num = rawTemp.replace("°C", "").trim().toDoubleOrNull()
            if (num != null && num != 0.0) {
                val t = when {
                    Math.abs(num) > 1000 -> Math.round((num / 1000.0) * 10.0) / 10.0
                    Math.abs(num) > 100 -> Math.round((num / 10.0) * 10.0) / 10.0
                    else -> Math.round(num * 10.0) / 10.0
                }
                "$t °C"
            } else {
                rawTemp
            }
        } else null

        // Admin Account (Web GUI)
        val adminUser = flat["VirtualParameters.superAdmin"]
            ?: flat["InternetGatewayDevice.DeviceInfo.X_CMCC_TeleComAccount.Username"]
            ?: flat["InternetGatewayDevice.UserInterface.X_HW_WebUserInfo.2.UserName"]
            ?: flat["InternetGatewayDevice.DeviceInfo.X_CT-COM_TeleComAccount.Username"]
            ?: flat["InternetGatewayDevice.UserInterface.X_ZTE-COM_WebUserInfo.AdminName"]
            ?: flat["InternetGatewayDevice.DeviceInfo.X_FH_Account.X_FH_WebUserInfo.WebSuperUsername"]
            ?: "admin"

        val adminPassword = flat["VirtualParameters.superPassword"]
            ?: flat["InternetGatewayDevice.DeviceInfo.X_CMCC_TeleComAccount.Password"]
            ?: flat["InternetGatewayDevice.UserInterface.X_HW_WebUserInfo.2.Password"]
            ?: flat["InternetGatewayDevice.DeviceInfo.X_CT-COM_TeleComAccount.Password"]
            ?: flat["InternetGatewayDevice.UserInterface.X_ZTE-COM_WebUserInfo.AdminPassword"]
            ?: flat["InternetGatewayDevice.DeviceInfo.X_FH_Account.X_FH_WebUserInfo.WebSuperPassword"]
            ?: flat["InternetGatewayDevice.UserInterface.Password"]
            ?: "admin"

        // Extract connected clients with RSSI & Interface Type
        val assocRssiByMac = mutableMapOf<String, Int>()
        val assocBandByMac = mutableMapOf<String, String>()
        val assocEntries = flat.keys.filter { it.contains("AssociatedDevice.") }
        val assocPrefixes = assocEntries.mapNotNull { key ->
            val m = Regex("(.*WLANConfiguration\\.(\\d+)\\.AssociatedDevice\\.\\d+)\\.").find(key)
            if (m != null) Pair(m.groupValues[1], m.groupValues[2].toIntOrNull() ?: 1) else null
        }.distinct()

        for ((prefix, wlanIdx) in assocPrefixes) {
            val macVal = (flat["$prefix.AssociatedDeviceMACAddress"] ?: "").uppercase().trim()
            val rssiStr = flat["$prefix.X_CMCC_RSSI"]
                ?: flat["$prefix.X_HW_RSSI"]
                ?: flat["$prefix.X_ZTE-COM_RSSI"]
                ?: flat["$prefix.X_CT-COM_RSSI"]
                ?: flat["$prefix.SignalStrength"]
                ?: flat["$prefix.RSSI"]
            val rssiVal = rssiStr?.replace("dBm", "", true)?.trim()?.toIntOrNull()
            if (macVal.isNotBlank()) {
                if (rssiVal != null && rssiVal in -110..-1) {
                    assocRssiByMac[macVal] = rssiVal
                }
                assocBandByMac[macVal] = if (wlanIdx <= 4) "WiFi 2.4G (SSID $wlanIdx)" else "WiFi 5G (SSID $wlanIdx)"
            }
        }

        val clients = mutableListOf<ConnectedClient>()
        val seenMacs = mutableSetOf<String>()
        val hostIndices = flat.keys
            .filter { it.contains("Hosts.Host.") || it.contains("AssociatedDevice.") }
            .mapNotNull {
                val parts = it.split(".")
                val idx = parts.indexOfFirst { p -> p == "Host" || p == "AssociatedDevice" }
                if (idx != -1 && idx + 1 < parts.size) parts[idx + 1] else null
            }
            .distinct()

        for (idx in hostIndices) {
            val rawName = flat.entries.firstOrNull { 
                it.key.contains("Host.$idx.HostName", true) || 
                (it.key.contains("AssociatedDevice.$idx.", true) && (it.key.endsWith("Name", true) || it.key.endsWith("descriptions", true)))
            }?.value
            val name = if (!rawName.isNullOrBlank()) rawName else "Perangkat #$idx"

            val ip = flat.entries.firstOrNull { 
                (it.key.contains("Host.$idx.", true) || it.key.contains("AssociatedDevice.$idx.", true)) && it.key.endsWith("IPAddress", true) 
            }?.value ?: "-"

            val clientMac = flat.entries.firstOrNull { 
                (it.key.contains("Host.$idx.", true) || it.key.contains("AssociatedDevice.$idx.", true)) && it.key.endsWith("MACAddress", true) 
            }?.value ?: "-"
            val normMac = clientMac.uppercase().trim()

            if (normMac != "-" && seenMacs.contains(normMac)) continue
            if (normMac != "-") seenMacs.add(normMac)

            val hostIfType = flat.entries.firstOrNull { it.key.contains(".Host.$idx.InterfaceType") }?.value
            val directRssi = flat.entries.firstOrNull {
                (it.key.contains(".Host.$idx.") || it.key.contains("AssociatedDevice.$idx.")) &&
                    (it.key.endsWith("RSSI", true) || it.key.endsWith("SignalStrength", true))
            }?.value?.replace("dBm", "", true)?.trim()?.toIntOrNull()?.takeIf { it in -110..-1 }

            val rssi = assocRssiByMac[normMac] ?: directRssi
            val ifLabel = assocBandByMac[normMac] ?: when {
                hostIfType.equals("Ethernet", true) -> "LAN (Kabel)"
                hostIfType.equals("802.11", true) -> "WiFi"
                rssi != null -> "WiFi"
                else -> null
            }

            if (ip != "-" || clientMac != "-") {
                clients.add(
                    ConnectedClient(
                        hostName = name,
                        ipAddress = ip,
                        macAddress = clientMac,
                        rssi = rssi,
                        interfaceType = ifLabel
                    )
                )
            }
        }

        // Also incorporate connected_devices array from backend proxy if available
        val connectedArr = if (obj.has("connected_devices") && obj.get("connected_devices").isJsonArray) {
            obj.getAsJsonArray("connected_devices")
        } else null

        if (connectedArr != null) {
            for (elem in connectedArr) {
                if (!elem.isJsonObject) continue
                val cObj = elem.asJsonObject
                val mac = cObj.getSafeString("MACAddress") ?: cObj.getSafeString("mac") ?: "-"
                val normMac = mac.uppercase().trim()
                if (normMac != "-" && seenMacs.contains(normMac)) continue
                if (normMac != "-") seenMacs.add(normMac)

                val name = cObj.getSafeString("HostName") ?: cObj.getSafeString("hostname") ?: cObj.getSafeString("name") ?: "Perangkat"
                val ip = cObj.getSafeString("IPAddress") ?: cObj.getSafeString("ip") ?: "-"
                val ifType = cObj.getSafeString("InterfaceType") ?: cObj.getSafeString("interface") ?: "WiFi"
                val rssi = if (cObj.has("RSSI") && !cObj.get("RSSI").isJsonNull) cObj.get("RSSI").asSafeInt() else null

                clients.add(
                    ConnectedClient(
                        hostName = name,
                        ipAddress = ip,
                        macAddress = mac,
                        rssi = rssi,
                        interfaceType = ifType
                    )
                )
            }
        }

        val wlanList = mutableListOf<WlanInstance>()

        // 1. Prioritaskan daftar WLAN terstruktur akurat yang dikirim dari backend dsBilling
        val wlansJsonArray = when {
            obj.has("wlans") && obj.get("wlans") != null && obj.get("wlans").isJsonArray -> obj.getAsJsonArray("wlans")
            obj.has("ssids") && obj.get("ssids") != null && obj.get("ssids").isJsonArray -> obj.getAsJsonArray("ssids")
            obj.has("wifi_details") && obj.get("wifi_details") != null && obj.get("wifi_details").isJsonObject &&
                obj.getAsJsonObject("wifi_details").has("all_ssids") && obj.getAsJsonObject("wifi_details").get("all_ssids").isJsonArray ->
                obj.getAsJsonObject("wifi_details").getAsJsonArray("all_ssids")
            else -> null
        }

        if (wlansJsonArray != null) {
            for (elem in wlansJsonArray) {
                if (elem.isJsonObject) {
                    val wObj = elem.asJsonObject
                    val wIdx = wObj.getSafeInt("instance") ?: wObj.getSafeInt("index") ?: 1
                    val wBand = wObj.getSafeString("band") ?: ""
                    val wLabel = wObj.getSafeString("label") ?: if (wBand.isNotBlank()) "SSID $wIdx ($wBand)" else "SSID $wIdx"
                    val wSsid = wObj.getSafeString("ssid") ?: ""
                    val wPass = wObj.getSafeString("password") ?: ""
                    val wEnabled = wObj.get("is_enabled")?.asSafeBoolean() ?: wObj.get("enabled")?.asSafeBoolean() ?: true
                    val wMode = wObj.getSafeString("security_mode") ?: "WPA_WPA2"
                    val wHidden = wObj.get("is_hidden")?.asSafeBoolean() ?: wObj.get("hidden")?.asSafeBoolean() ?: false
                    wlanList.add(
                        WlanInstance(
                            index = wIdx,
                            label = wLabel,
                            ssid = wSsid,
                            password = wPass,
                            isEnabled = wEnabled,
                            beaconType = wMode,
                            isHidden = wHidden
                        )
                    )
                }
            }
        }

        // 2. Jika tidak ada dari backend, dynamically parse dari flat parameters (TR-098 across all LANDevices, TR-181, & VirtualParameters)
        if (wlanList.isEmpty()) {
            val tr098Matches = flat.keys
                .filter { it.contains(".WLANConfiguration.") }
                .mapNotNull {
                    val m = Regex("(.*LANDevice\\.(\\d+)\\.WLANConfiguration\\.(\\d+))\\.").find(it)
                    if (m != null) {
                        Triple(m.groupValues[1], m.groupValues[2].toIntOrNull() ?: 1, m.groupValues[3].toIntOrNull() ?: 1)
                    } else null
                }.distinctBy { "${it.second}_${it.third}" }

            for ((prefix, ldIdx, rawIdx) in tr098Matches) {
                val fullPrefix = "$prefix."
                val is5GLan = ldIdx > 1 || rawIdx >= 5
                val wIdx = if (is5GLan && rawIdx < 5) rawIdx + 4 else rawIdx

                val wSsid = flat[fullPrefix + "SSID"]
                    ?: flat["VirtualParameters.SSID$wIdx"]
                    ?: flat["VirtualParameters.SSID$rawIdx"]
                    ?: ""
                val wPass = flat[fullPrefix + "PreSharedKey.1.KeyPassphrase"]
                    ?: flat[fullPrefix + "PreSharedKey.1.PreSharedKey"]
                    ?: flat[fullPrefix + "KeyPassphrase"]
                    ?: flat[fullPrefix + "X_ZTE-COM_WPAKey"]
                    ?: flat[fullPrefix + "X_HW_KeyPassphrase"]
                    ?: ""
                val defaultEnableStr = if (rawIdx == 1 && ldIdx == 1) "true" else "false"
                val enableVal = flat[fullPrefix + "Enable"] ?: defaultEnableStr
                val isEnabled = enableVal.equals("true", ignoreCase = true) || enableVal == "1"
                val beacon = flat[fullPrefix + "BeaconType"] ?: "WPA/WPA2"
                val ssidAd = flat[fullPrefix + "SSIDAdvertisementEnabled"]
                val isHidden = ssidAd?.equals("false", ignoreCase = true) == true || ssidAd == "0"

                val is5G = is5GLan || wSsid.contains("5G", true)
                val bandLabel = if (is5G) "5G" else "2.4G"
                val label = "SSID $wIdx ($bandLabel)"

                wlanList.add(
                    WlanInstance(
                        index = wIdx,
                        label = label,
                        ssid = wSsid,
                        password = wPass,
                        isEnabled = isEnabled,
                        beaconType = beacon,
                        isHidden = isHidden
                    )
                )
            }

            // TR-181 fallback if TR-098 had no entries
            if (wlanList.isEmpty()) {
                val tr181Indices = flat.keys
                    .filter { it.contains("Device.WiFi.SSID.") }
                    .mapNotNull {
                        val parts = it.split(".")
                        val idxPos = parts.indexOf("SSID")
                        if (idxPos != -1 && idxPos + 1 < parts.size) parts[idxPos + 1].toIntOrNull() else null
                    }.distinct().sorted()

                for (sIdx in tr181Indices) {
                    val tr181Prefix = "Device.WiFi.SSID.$sIdx."
                    val tr181ApPrefix = "Device.WiFi.AccessPoint.$sIdx."
                    val wSsid = flat[tr181Prefix + "SSID"] ?: ""
                    val wPass = flat[tr181ApPrefix + "Security.KeyPassphrase"] ?: ""
                    val defaultTr181Enable = if (sIdx == 1) "true" else "false"
                    val enableVal = flat[tr181Prefix + "Enable"] ?: defaultTr181Enable
                    val isEnabled = enableVal.equals("true", ignoreCase = true) || enableVal == "1"
                    val beacon = flat[tr181ApPrefix + "Security.ModeEnabled"] ?: "WPA/WPA2"
                    val is5G = sIdx >= 5 || wSsid.contains("5G", true)
                    val bandLabel = if (is5G) "5G" else "2.4G"

                    wlanList.add(
                        WlanInstance(
                            index = sIdx,
                            label = "SSID $sIdx ($bandLabel)",
                            ssid = wSsid,
                            password = wPass,
                            isEnabled = isEnabled,
                            beaconType = beacon,
                            isHidden = false
                        )
                    )
                }
            }
        }

        // 3. Fallback default jika tidak ada instance yang ditemukan
        if (wlanList.isEmpty()) {
            wlanList.add(
                WlanInstance(
                    index = 1,
                    label = "SSID 1 (2.4G)",
                    ssid = ssid24,
                    password = pass24,
                    isEnabled = true
                )
            )
            if (ssid5.isNotBlank()) {
                wlanList.add(
                    WlanInstance(
                        index = 5,
                        label = "SSID 5 (5G)",
                        ssid = ssid5,
                        password = pass5,
                        isEnabled = true
                    )
                )
            }
        }

        // Dynamically find all WANPPPConnection and WANIPConnection instances across all WANConnectionDevice instances
        val wanList = mutableListOf<WanItem>()
        var wanCounter = 1

        val wanKeys = flat.keys.filter {
            (it.contains("WANPPPConnection.") || it.contains("WANIPConnection.") || it.contains("PPP.Interface.")) &&
            !it.endsWith("Enable") && !it.endsWith("Name")
        }

        val prefixes = wanKeys.map { key ->
            when {
                key.contains("WANPPPConnection.") -> key.substringBefore("WANPPPConnection.") + "WANPPPConnection." + key.substringAfter("WANPPPConnection.").substringBefore(".") + "."
                key.contains("WANIPConnection.") -> key.substringBefore("WANIPConnection.") + "WANIPConnection." + key.substringAfter("WANIPConnection.").substringBefore(".") + "."
                else -> key.substringBefore("Interface.") + "Interface." + key.substringAfter("Interface.").substringBefore(".") + "."
            }
        }.distinct()

        for (prefix in prefixes) {
            val wName = flat[prefix + "Name"]
                ?: flat[prefix + "X_CT-COM_ServiceList"]
                ?: flat[prefix + "X_ZTE-COM_ServiceList"]
                ?: "WAN $wanCounter"
            val connType = flat[prefix + "ConnectionType"]
                ?: (if (prefix.contains("PPP")) "PPPoE_Routed" else "IP_Routed")
            val user = flat[prefix + "Username"] ?: ""
            val enableVal = flat[prefix + "Enable"] ?: "true"
            val isEnabled = enableVal.equals("true", ignoreCase = true) || enableVal == "1"
            val status = flat[prefix + "ConnectionStatus"] ?: flat[prefix + "Status"] ?: (if (flat[prefix + "ExternalIPAddress"] != null) "Connected" else "Unknown")
            val ip = flat[prefix + "ExternalIPAddress"] ?: flat[prefix + "IPAddress"] ?: "-"
            val vlan = flat[prefix + "X_ZTE-COM_VLANID"]?.toIntOrNull()
                ?: flat[prefix + "X_ZTE-COM_VlanID"]?.toIntOrNull()
                ?: flat[prefix + "X_CT-COM_WANGponLinkConfig.VLANIDMark"]?.toIntOrNull()
                ?: flat[prefix + "X_CT-COM_VLANIDMark"]?.toIntOrNull()
                ?: flat[prefix + "X_CT-COM_VlanID"]?.toIntOrNull()
                ?: flat[prefix + "X_CMCC_VLANIDMark"]?.toIntOrNull()
                ?: flat[prefix + "X_HW_VLAN"]?.toIntOrNull()
                ?: flat[prefix + "VLANID"]?.toIntOrNull()
                ?: flat[prefix + "VLAN_ID"]?.toIntOrNull()
                ?: flat[prefix + "VLANIDMark"]?.toIntOrNull()

            wanList.add(
                WanItem(
                    instanceIndex = wanCounter++,
                    name = wName,
                    connectionType = connType,
                    username = user,
                    isEnabled = isEnabled,
                    ipAddress = ip,
                    status = status,
                    vlanId = vlan
                )
            )
        }

        // If no WAN instances found in flat, create default WAN 1
        if (wanList.isEmpty()) {
            wanList.add(
                WanItem(
                    instanceIndex = 1,
                    name = "WAN 1 (PPPoE)",
                    connectionType = "PPPoE_Routed",
                    username = pppoeUser,
                    isEnabled = true,
                    ipAddress = wanIp,
                    status = if (wanIp != "-") "Connected" else "Disconnected",
                    vlanId = null
                )
            )
        }

        // Parse IPPingDiagnostics if available
        val pingState = flat["InternetGatewayDevice.IPPingDiagnostics.DiagnosticsState"]
            ?: flat["Device.IP.Diagnostics.IPPing.DiagnosticsState"]
        val pingHost = flat["InternetGatewayDevice.IPPingDiagnostics.Host"]
            ?: flat["Device.IP.Diagnostics.IPPing.Host"]
        val pingResult = if (!pingState.isNullOrBlank() && !pingState.equals("None", true) || !pingHost.isNullOrBlank()) {
            val pSuccess = (flat["InternetGatewayDevice.IPPingDiagnostics.SuccessCount"]
                ?: flat["Device.IP.Diagnostics.IPPing.SuccessCount"])?.toIntOrNull() ?: 0
            val pFail = (flat["InternetGatewayDevice.IPPingDiagnostics.FailureCount"]
                ?: flat["Device.IP.Diagnostics.IPPing.FailureCount"])?.toIntOrNull() ?: 0
            val pAvg = (flat["InternetGatewayDevice.IPPingDiagnostics.AverageResponseTime"]
                ?: flat["Device.IP.Diagnostics.IPPing.AverageResponseTime"])?.toIntOrNull()
            val pMin = (flat["InternetGatewayDevice.IPPingDiagnostics.MinimumResponseTime"]
                ?: flat["Device.IP.Diagnostics.IPPing.MinimumResponseTime"])?.toIntOrNull()
            val pMax = (flat["InternetGatewayDevice.IPPingDiagnostics.MaximumResponseTime"]
                ?: flat["Device.IP.Diagnostics.IPPing.MaximumResponseTime"])?.toIntOrNull()
            PingDiagResult(
                state = pingState ?: "Unknown",
                host = pingHost ?: "-",
                successCount = pSuccess,
                failureCount = pFail,
                avgResponseTime = pAvg,
                minResponseTime = pMin,
                maxResponseTime = pMax
            )
        } else null

        return DeviceDetail(
            id = deviceId,
            serialNumber = serialNumber,
            productClass = productClass,
            manufacturer = manufacturer,
            lastInform = formatTimeAgo(lastInformStr),
            isOnline = isOnline,
            statusLabel = obj.getSafeString("management_status")?.takeIf { it.isNotBlank() }
                ?: obj.getSafeString("status_label")?.takeIf { it.isNotBlank() },
            ssid24 = ssid24,
            password24 = pass24,
            ssid5 = ssid5,
            password5 = pass5,
            has5G = ssid5.isNotBlank() || wlanList.any { it.label.contains("5G", true) || it.index >= 5 },
            wlanList = wlanList,
            rxPower = rxPower,
            txPower = txPower,
            cpuUsage = cpuUsage,
            ramUsage = ramUsage,
            temperature = temperature,
            pppoeUsername = pppoeUser,
            customerName = customerName,
            wanIp = wanIp,
            macAddress = mac,
            wanList = wanList,
            tags = tags,
            lat = geo.lat,
            lng = geo.lng,
            odpName = obj.getSafeString("odp_name")?.takeIf { it.isNotBlank() } ?: geo.odpName,
            odpLat = geo.odpLat,
            odpLng = geo.odpLng,
            adminUser = adminUser,
            adminPassword = adminPassword,
            connectedClients = clients,
            pingResult = pingResult
        )
    }

    private fun flattenJson(element: JsonElement, path: String, target: MutableMap<String, String>) {
        if (element.isJsonObject) {
            val obj = element.asJsonObject
            if (obj.has("_value")) {
                val v = obj.get("_value")
                if (!v.isJsonNull) {
                    target[path] = v.asString
                }
            }
            for ((key, value) in obj.entrySet()) {
                if (key.startsWith("_") && key != "_value") continue
                val subPath = if (path.isEmpty()) key else "$path.$key"
                flattenJson(value, subPath, target)
            }
        } else if (element.isJsonPrimitive && path.isNotEmpty()) {
            target[path] = element.asString
        }
    }

    private fun checkIsOnline(timestampStr: String?): Boolean {
        if (timestampStr.isNullOrBlank()) return false
        return try {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val cleanStr = timestampStr.substring(0, minOf(19, timestampStr.length))
            val date = sdf.parse(cleanStr) ?: return false
            val diffMs = System.currentTimeMillis() - date.time
            // Web GenieACS Standard: Devices informing within 5 minutes (300s) are considered online
            diffMs < 300_000
        } catch (e: Exception) {
            false
        }
    }

    private fun formatTimeAgo(timestampStr: String?): String {
        if (timestampStr.isNullOrBlank()) return "Tidak diketahui"
        return try {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val cleanStr = timestampStr.substring(0, minOf(19, timestampStr.length))
            val date = sdf.parse(cleanStr) ?: return timestampStr
            val diffSec = (System.currentTimeMillis() - date.time) / 1000

            when {
                diffSec < 60 -> "Baru saja"
                diffSec < 3600 -> "${diffSec / 60} menit lalu"
                diffSec < 86400 -> "${diffSec / 3600} jam lalu"
                else -> "${diffSec / 86400} hari lalu"
            }
        } catch (e: Exception) {
            timestampStr
        }
    }

    /**
     * Accurate Optical RX Power Parser across all vendors (ZTE, Huawei, FiberHome, CMCC, GM220):
     * - Already in dBm: -5.0 to -45.0 dBm (e.g. -17.50, -21.4)
     * - Huawei 0.01 dBm scale: -500 to -4500 (e.g. -2140 -> -21.40 dBm)
     * - ZTE PON scale: 5000 to 9900 (e.g. 7860 -> 78.6 - 100 = -21.4 dBm)
     * - CMCC / Nanowatt scale: > 50 to 5000 (e.g. 159 -> 10 * log10(159 * 0.0001) = -17.98 dBm)
     */
    private fun parseRxPower(valStr: String?): Double? {
        if (valStr.isNullOrBlank() || valStr == "-" || valStr.equals("N/A", ignoreCase = true)) return null
        return try {
            val clean = valStr.replace("dBm", "").trim()
            val raw = clean.toDouble()

            val result = when {
                // 1. Direct dBm value (e.g. -17.50, -21.4, -25.8)
                raw in -45.0..-5.0 -> raw
                // 2. Huawei scale (e.g. -2140 -> -21.4)
                raw in -4500.0..-500.0 -> raw / 100.0
                // 3. ZTE PON scale (e.g. 7860 -> 78.6 - 100 = -21.4)
                raw in 5000.0..9900.0 -> (raw / 100.0) - 100.0
                // 4. CMCC raw microwatt (e.g. 159 -> -17.98 dBm)
                raw > 50.0 && raw <= 5000.0 -> 10.0 * log10(raw * 0.0001)
                // 5. Positive bogus reading reported without negative sign (e.g. 1.09 -> -1.09)
                raw > 0.0 && raw <= 50.0 -> -raw
                else -> raw
            }
            round(result * 100.0) / 100.0
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Accurate Optical TX Power Parser:
     * - Direct dBm: -5.0 to 10.0 dBm (e.g. 2.4, 2.5)
     * - Skala 10 tanpa desimal: 10.0 to 50.0 dBm (e.g. 17.21 atau 16.82 -> 1.72 dBm, 1.68 dBm)
     * - Huawei scale: 50 to 1000 (e.g. 240 -> 2.40 dBm)
     * - CMCC raw microwatt scale: 5000 to 40000 (e.g. 17378 -> 10 * log10(17378 * 0.0001) = +2.40 dBm)
     */
    private fun parseTxPower(valStr: String?): Double? {
        if (valStr.isNullOrBlank() || valStr == "-" || valStr.equals("N/A", ignoreCase = true)) return null
        return try {
            val clean = valStr.replace("dBm", "").trim()
            val raw = clean.toDouble()

            val result = when {
                // 1. Direct dBm
                raw in -5.0..10.0 -> raw
                // 2. Skala 10 tanpa desimal (e.g. 17.21 atau 16.82 -> 1.72 dBm, 1.68 dBm)
                raw in 10.0..50.0 -> raw / 10.0
                // 3. Huawei scale
                raw in 50.0..1000.0 -> raw / 100.0
                // 4. CMCC raw microwatt
                raw in 5000.0..40000.0 -> 10.0 * log10(raw * 0.0001)
                else -> raw
            }
            round(result * 100.0) / 100.0
        } catch (e: Exception) {
            null
        }
    }
}
