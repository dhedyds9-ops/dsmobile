package com.genieacs.client.data.network

import com.genieacs.client.data.model.DsBillingLoginResponse
import com.genieacs.client.data.model.DsBillingUser
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.RequestBody.Companion.toRequestBody

internal class AuthApi(private val api: DsBillingApiService) {
    suspend fun login(loginInput: String, pass: String): Result<DsBillingLoginResponse> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("email", loginInput.trim())
                addProperty("password", pass)
                addProperty("device_info", "Android ${android.os.Build.MODEL}")
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/login")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val parsed = api.gson.fromJson(bodyStr, DsBillingLoginResponse::class.java)
                    Result.success(parsed)
                } else {
                    val errMsg = api.extractErrorMessage(bodyStr, response.code)
                    if (response.code == 403) {
                        Result.failure(AccessDeniedException(errMsg))
                    } else {
                        Result.failure(Exception(errMsg))
                    }
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun requestPasswordReset(emailOrUsername: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("email", emailOrUsername.trim())
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/auth/password/forgot")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    Result.success("Permintaan reset telah dikirimkan ke Administrator cabang.")
                } else {
                    val errMsg = api.extractErrorMessage(bodyStr, response.code)
                    Result.failure(Exception(errMsg))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun logout(): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/logout")
                .post("{}".toRequestBody(api.jsonMediaType))
                .build()

            api.client.newCall(request).execute().use { response ->
                Result.success(response.isSuccessful)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getProfile(): Result<DsBillingUser> = withContext(Dispatchers.IO) {
        try {
            val request = api.newRequestBuilder("/api/mobile/me")
                .get()
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val userObj = root.getAsJsonObject("user")
                    val user = api.gson.fromJson(userObj, DsBillingUser::class.java)
                    Result.success(user)
                } else if (response.code == 401) {
                    Result.failure(SessionExpiredException())
                } else {
                    Result.failure(Exception("Gagal mengambil profil (HTTP ${response.code})"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getSsoLoginUrl(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val emptyBody = "{}".toRequestBody(api.jsonMediaType)
            val request = api.newRequestBuilder("/api/mobile/auth/sso-token")
                .post(emptyBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val redirectUrl = root.get("redirect_url")?.asString
                        ?: throw Exception("Redirect URL SSO tidak ditemukan pada respon server.")
                    Result.success(redirectUrl)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun changePassword(currentPassword: String, newPassword: String, confirmPassword: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val json = JsonObject().apply {
                addProperty("current_password", currentPassword)
                addProperty("password", newPassword)
                addProperty("password_confirmation", confirmPassword)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/auth/change-password")
                .post(json)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    val msg = root.get("message")?.asString ?: "Kata sandi berhasil diperbarui."
                    Result.success(msg)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateProfile(name: String?, username: String?, phone: String?): Result<JsonObject> = withContext(Dispatchers.IO) {
        try {
            val json = JsonObject().apply {
                if (!name.isNullOrBlank()) addProperty("name", name)
                if (!username.isNullOrBlank()) addProperty("username", username)
                if (!phone.isNullOrBlank()) {
                    addProperty("phone", phone)
                    addProperty("whatsapp", phone)
                }
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/auth/update-profile")
                .post(json)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val root = JsonParser.parseString(bodyStr).asJsonObject
                    Result.success(root)
                } else {
                    Result.failure(Exception(api.extractErrorMessage(bodyStr, response.code)))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun registerDeviceToken(
        deviceId: String,
        fcmToken: String,
        deviceName: String? = null,
        appVersion: String? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("device_id", deviceId)
                addProperty("fcm_token", fcmToken)
                addProperty("device_name", deviceName ?: "Android ${android.os.Build.MODEL}")
                addProperty("app_version", appVersion ?: com.genieacs.client.BuildConfig.VERSION_NAME)
                addProperty("platform", "android")
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/device-tokens/register")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    Result.success(true)
                } else {
                    Result.failure(api.parseException(bodyStr, response.code))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun refreshDeviceToken(
        deviceId: String,
        newToken: String,
        oldToken: String? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("device_id", deviceId)
                addProperty("new_token", newToken)
                if (!oldToken.isNullOrBlank()) {
                    addProperty("old_token", oldToken)
                }
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/device-tokens/refresh")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    Result.success(true)
                } else {
                    Result.failure(api.parseException(bodyStr, response.code))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun unregisterDeviceToken(
        deviceId: String,
        fcmToken: String? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("device_id", deviceId)
                if (!fcmToken.isNullOrBlank()) {
                    addProperty("fcm_token", fcmToken)
                }
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/device-tokens/unregister")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    Result.success(true)
                } else {
                    Result.failure(api.parseException(bodyStr, response.code))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun pingDeviceToken(deviceId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val jsonBody = JsonObject().apply {
                addProperty("device_id", deviceId)
            }.toString().toRequestBody(api.jsonMediaType)

            val request = api.newRequestBuilder("/api/mobile/device-tokens/ping")
                .post(jsonBody)
                .build()

            api.client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    Result.success(true)
                } else {
                    Result.failure(api.parseException(bodyStr, response.code))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
