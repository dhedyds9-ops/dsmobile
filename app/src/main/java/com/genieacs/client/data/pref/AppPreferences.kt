package com.genieacs.client.data.pref

import android.content.Context
import android.content.SharedPreferences
import com.genieacs.client.data.security.KeyStoreManager
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * AppPreferences for dsBilling Staff.
 * Sensitive data (token) is encrypted with AES-256 GCM via Android Keystore.
 * No hardcoded API keys or plaintext passwords.
 */
class AppPreferences(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("dsbilling_staff_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()

    companion object {
        private const val KEY_DSBILLING_URL = "dsbilling_url"
        private const val KEY_DSBILLING_TOKEN_ENCRYPTED = "dsbilling_token_enc"
        private const val KEY_USER_ID = "staff_user_id"
        private const val KEY_USER_NAME = "staff_user_name"
        private const val KEY_LOGIN_USERNAME = "staff_login_username"
        private const val KEY_USER_EMAIL = "staff_user_email"
        private const val KEY_USER_ROLE = "staff_user_role"
        private const val KEY_JOB_TITLE = "staff_job_title"
        private const val KEY_BRANCH_ID = "staff_branch_id"
        private const val KEY_USER_WILAYAH = "staff_user_wilayah"
        private const val KEY_BRANCH_NAME = "staff_branch_name"
        private const val KEY_BRAND_NAME = "staff_brand_name"
        private const val KEY_BRAND_LOGO_URL = "staff_brand_logo_url"
        private const val KEY_COMPANY_ID = "staff_company_id"
        private const val KEY_PERMISSIONS = "staff_permissions_json"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_LANGUAGE = "app_language"
        private const val KEY_CACHED_DEVICES = "cached_devices_json"
        private const val KEY_SAVED_PROFILES = "saved_server_profiles_json"
        private const val KEY_LAST_SEEN_NOTIF_ID = "last_seen_notif_id"
        private const val KEY_NOTIF_ENABLED = "notifications_enabled"
        private const val KEY_PARTNER_NAME = "partner_name"
        private const val KEY_PARTNER_LEGAL_NAME = "partner_legal_name"
        private const val KEY_PARTNER_LICENSE_NO = "partner_license_no"
        private const val KEY_PARTNER_SERVICE_TYPE = "partner_service_type"
        private const val KEY_PARTNER_DESCRIPTION = "partner_description"
        private const val KEY_PARTNER_WEBSITE = "partner_website"
        private const val KEY_PARTNER_LOGO_URL = "partner_logo_url"
        private const val KEY_FCM_TOKEN = "fcm_token"
        private const val KEY_DEVICE_ID = "app_device_id"
        private const val KEY_PENDING_UPDATE_APK = "pending_update_apk_path"
        private const val KEY_PENDING_UPDATE_VERSION = "pending_update_version_code"
        private const val KEY_PENDING_UPDATE_SAVED_AT = "pending_update_saved_at"

        const val DEFAULT_DSBILLING_URL = "https://mstore.mstore.id"
        val DEFAULT_CLUSTER_SERVERS = listOf(
            "https://mstore.mstore.id",
            "https://winets.mstore.id"
        )
        const val THEME_LIGHT = 1
        const val THEME_DARK = 2
        const val LANG_SYSTEM = "system"
        const val LANG_EN = "en"
        const val LANG_ID = "in"

        fun sanitizeServerUrl(rawUrl: String): String {
            var clean = rawUrl.trim().removeSuffix("/")
            if (clean.isBlank()) return DEFAULT_DSBILLING_URL
            if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
                clean = "https://$clean"
            }
            if (clean.startsWith("http://", ignoreCase = true)) {
                val host = try {
                    android.net.Uri.parse(clean).host?.lowercase().orEmpty()
                } catch (_: Exception) {
                    ""
                }
                val isLocalDev = host == "10.0.2.2" || host == "localhost" || host == "127.0.0.1"
                if (!isLocalDev) {
                    clean = "https://" + clean.substring(7)
                }
            }
            return clean
        }
    }

    var dsBillingUrl: String
        get() = sanitizeServerUrl(prefs.getString(KEY_DSBILLING_URL, DEFAULT_DSBILLING_URL) ?: DEFAULT_DSBILLING_URL)
        set(value) = prefs.edit().putString(KEY_DSBILLING_URL, sanitizeServerUrl(value)).apply()

    /**
     * Auth Bearer Token - Always encrypted via Android Keystore before storing.
     */
    var dsBillingToken: String
        get() {
            val encrypted = prefs.getString(KEY_DSBILLING_TOKEN_ENCRYPTED, "") ?: ""
            if (encrypted.isBlank()) return ""
            return KeyStoreManager.decrypt(encrypted) ?: ""
        }
        set(value) {
            if (value.isBlank()) {
                prefs.edit().remove(KEY_DSBILLING_TOKEN_ENCRYPTED).apply()
            } else {
                val encrypted = KeyStoreManager.encrypt(value)
                prefs.edit().putString(KEY_DSBILLING_TOKEN_ENCRYPTED, encrypted).apply()
            }
        }

    val isLoggedIn: Boolean
        get() = dsBillingToken.isNotBlank()

    var userId: Long
        get() = prefs.getLong(KEY_USER_ID, 0L)
        set(value) = prefs.edit().putLong(KEY_USER_ID, value).apply()

    var userName: String
        get() = prefs.getString(KEY_USER_NAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_USER_NAME, value.trim()).apply()

    var userEmail: String
        get() = prefs.getString(KEY_USER_EMAIL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_USER_EMAIL, value.trim()).apply()

    var userRole: String
        get() = prefs.getString(KEY_USER_ROLE, "STAFF") ?: "STAFF"
        set(value) = prefs.edit().putString(KEY_USER_ROLE, value.trim().uppercase()).apply()

    var jobTitle: String
        get() = prefs.getString(KEY_JOB_TITLE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_JOB_TITLE, value.trim()).apply()

    var branchId: Long?
        get() {
            val v = prefs.getLong(KEY_BRANCH_ID, -1L)
            return if (v != -1L) v else null
        }
        set(value) {
            if (value != null) {
                prefs.edit().putLong(KEY_BRANCH_ID, value).apply()
            } else {
                prefs.edit().remove(KEY_BRANCH_ID).apply()
            }
        }

    var userWilayah: String?
        get() = prefs.getString(KEY_USER_WILAYAH, null)
        set(value) {
            if (value != null) {
                prefs.edit().putString(KEY_USER_WILAYAH, value.trim()).apply()
            } else {
                prefs.edit().remove(KEY_USER_WILAYAH).apply()
            }
        }

    var branchName: String?
        get() = prefs.getString(KEY_BRANCH_NAME, null)
        set(value) {
            if (value != null) {
                prefs.edit().putString(KEY_BRANCH_NAME, value.trim()).apply()
            } else {
                prefs.edit().remove(KEY_BRANCH_NAME).apply()
            }
        }

    var brandName: String?
        get() {
            val stored = prefs.getString(KEY_BRAND_NAME, null)
            if (!stored.isNullOrBlank()) return stored
            // Auto-detect brand from server domain (e.g., https://winets.mstore.id -> "Winets")
            val host = try { android.net.Uri.parse(dsBillingUrl).host } catch (_: Exception) { null }
            if (!host.isNullOrBlank()) {
                val parts = host.split(".")
                if (parts.isNotEmpty()) {
                    val sub = parts[0]
                    if (sub != "www" && sub != "localhost" && sub != "127" && sub != "api") {
                        return sub.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                    }
                }
            }
            return "dsBilling"
        }
        set(value) {
            if (value != null) {
                prefs.edit().putString(KEY_BRAND_NAME, value.trim()).apply()
            } else {
                prefs.edit().remove(KEY_BRAND_NAME).apply()
            }
        }

    var brandLogoUrl: String?
        get() = prefs.getString(KEY_BRAND_LOGO_URL, null)
        set(value) {
            if (value != null) {
                prefs.edit().putString(KEY_BRAND_LOGO_URL, value.trim()).apply()
            } else {
                prefs.edit().remove(KEY_BRAND_LOGO_URL).apply()
            }
        }

    var companyId: Long
        get() = prefs.getLong(KEY_COMPANY_ID, 1L)
        set(value) = prefs.edit().putLong(KEY_COMPANY_ID, value).apply()

    var partnerName: String
        get() = prefs.getString(KEY_PARTNER_NAME, "PT MSTORE DIGITAL NUSANTARA") ?: "PT MSTORE DIGITAL NUSANTARA"
        set(value) = prefs.edit().putString(KEY_PARTNER_NAME, value).apply()

    var partnerLegalName: String
        get() = prefs.getString(KEY_PARTNER_LEGAL_NAME, partnerName) ?: partnerName
        set(value) = prefs.edit().putString(KEY_PARTNER_LEGAL_NAME, value).apply()

    var partnerLicenseNo: String
        get() = prefs.getString(KEY_PARTNER_LICENSE_NO, "Izin Penyelenggara Jasa Internet (ISP) Kominfo RI") ?: "Izin Penyelenggara Jasa Internet (ISP) Kominfo RI"
        set(value) = prefs.edit().putString(KEY_PARTNER_LICENSE_NO, value).apply()

    var partnerServiceType: String
        get() = prefs.getString(KEY_PARTNER_SERVICE_TYPE, "Dedicated Internet & FTTH Backbone") ?: "Dedicated Internet & FTTH Backbone"
        set(value) = prefs.edit().putString(KEY_PARTNER_SERVICE_TYPE, value).apply()

    var partnerDescription: String
        get() = prefs.getString(KEY_PARTNER_DESCRIPTION, "Layanan internet diselenggarakan secara resmi bekerja sama dengan penyedia ISP berlisensi untuk menjamin kepatuhan regulasi dan stabilitas transmisi data.") ?: ""
        set(value) = prefs.edit().putString(KEY_PARTNER_DESCRIPTION, value).apply()

    var partnerWebsite: String
        get() = prefs.getString(KEY_PARTNER_WEBSITE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PARTNER_WEBSITE, value).apply()

    var partnerLogoUrl: String?
        get() = prefs.getString(KEY_PARTNER_LOGO_URL, null)
        set(value) = prefs.edit().putString(KEY_PARTNER_LOGO_URL, value).apply()

    fun savePartnerInfo(data: com.genieacs.client.data.network.PartnerInfoData) {
        prefs.edit()
            .putString(KEY_PARTNER_NAME, data.partner_name)
            .putString(KEY_PARTNER_LEGAL_NAME, data.partner_legal_name ?: data.partner_name)
            .putString(KEY_PARTNER_LICENSE_NO, data.partner_license_no ?: "Izin Penyelenggara Jasa Internet (ISP) Kominfo RI")
            .putString(KEY_PARTNER_SERVICE_TYPE, data.partner_service_type ?: "Dedicated Internet & FTTH Backbone")
            .putString(KEY_PARTNER_DESCRIPTION, data.partner_description ?: "")
            .putString(KEY_PARTNER_WEBSITE, data.partner_website ?: "")
            .putString(KEY_PARTNER_LOGO_URL, data.partner_logo_url)
            .apply()
    }

    var permissions: List<String>
        get() {
            val json = prefs.getString(KEY_PERMISSIONS, "") ?: ""
            if (json.isBlank()) return emptyList()
            return try {
                val type = object : TypeToken<List<String>>() {}.type
                gson.fromJson<List<String>>(json, type) ?: emptyList()
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            prefs.edit().putString(KEY_PERMISSIONS, gson.toJson(value)).apply()
        }

    fun hasPermission(permission: String): Boolean {
        val role = userRole.uppercase()
        if (role == "ADMINISTRATOR" || role == "MANAGER") return true
        if (role == "TECHNICIAN" || role == "NOC" || role == "RESELLER") {
            if (permission == "acs.view" || permission == "workforce.view" || permission == "acs.manage") return true
        }
        return permissions.contains(permission)
    }

    // Role check helpers
    val isTechnician: Boolean get() {
        val r = userRole.uppercase()
        return r == "TECHNICIAN" || r == "ADMINISTRATOR" || r == "MANAGER"
    }
    val isNoc: Boolean get() {
        val r = userRole.uppercase()
        return r == "NOC" || r == "ADMINISTRATOR" || r == "MANAGER"
    }
    val isWarehouse: Boolean get() {
        val r = userRole.uppercase()
        return r == "WAREHOUSE" || r == "ADMIN_GUDANG" || r == "ADMINISTRATOR" || r == "MANAGER"
    }
    val isAdministrator: Boolean
        get() {
            val r = userRole.uppercase()
            return r == "ADMINISTRATOR" || r == "SUPERADMIN" || r == "ADMIN"
        }
    val isManager: Boolean get() = userRole.equals("MANAGER", ignoreCase = true) || isAdministrator
    val isReseller: Boolean get() = userRole.equals("RESELLER", ignoreCase = true)

    var themeMode: Int
        get() = prefs.getInt(KEY_THEME_MODE, THEME_LIGHT)
        set(value) = prefs.edit().putInt(KEY_THEME_MODE, value).apply()

    var language: String
        get() = prefs.getString(KEY_LANGUAGE, LANG_SYSTEM) ?: LANG_SYSTEM
        set(value) = prefs.edit().putString(KEY_LANGUAGE, value).apply()

    var cachedDevicesJson: String
        get() = prefs.getString(KEY_CACHED_DEVICES, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CACHED_DEVICES, value).apply()

    val isDsBillingConnected: Boolean get() = dsBillingToken.isNotBlank()

    var dsBillingUserName: String
        get() = userName
        set(value) { userName = value }

    var dsBillingUserEmail: String
        get() = userEmail
        set(value) { userEmail = value }

    // Backward-compatibility properties for existing components
    var serverUrl: String
        get() = dsBillingUrl
        set(value) { dsBillingUrl = value }

    var username: String
        get() = prefs.getString(KEY_LOGIN_USERNAME, "")?.ifBlank { userEmail.ifBlank { userName } } ?: (userEmail.ifBlank { userName })
        set(value) = prefs.edit().putString(KEY_LOGIN_USERNAME, value.trim()).apply()

    val hasConfiguredServer: Boolean get() = dsBillingUrl.isNotBlank()

    var rememberMe: Boolean
        get() = prefs.getBoolean("remember_me", true)
        set(value) = prefs.edit().putBoolean("remember_me", value).apply()

    /**
     * Safely updates server URL.
     * If the server changes, automatically wipes old session tokens
     * so they are never leaked or transmitted to the new server.
     */
    fun setServerUrlSafely(newUrl: String) {
        val clean = newUrl.trim().removeSuffix("/")
        if (clean.isNotBlank() && clean != dsBillingUrl) {
            clearSession()
            dsBillingUrl = clean
        }
    }

    var lastSeenNotifId: Long
        get() = prefs.getLong(KEY_LAST_SEEN_NOTIF_ID, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SEEN_NOTIF_ID, value).apply()

    var isNotificationsEnabled: Boolean
        get() = prefs.getBoolean(KEY_NOTIF_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_NOTIF_ENABLED, value).apply()

    var fcmToken: String
        get() = prefs.getString(KEY_FCM_TOKEN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_FCM_TOKEN, value.trim()).apply()

    var deviceId: String
        get() {
            var id = prefs.getString(KEY_DEVICE_ID, "") ?: ""
            if (id.isBlank()) {
                id = java.util.UUID.randomUUID().toString()
                prefs.edit().putString(KEY_DEVICE_ID, id).apply()
            }
            return id
        }
        set(value) = prefs.edit().putString(KEY_DEVICE_ID, value.trim()).apply()

    var pendingUpdateApkPath: String
        get() = prefs.getString(KEY_PENDING_UPDATE_APK, "") ?: ""
        set(value) {
            if (value.isBlank()) {
                prefs.edit().remove(KEY_PENDING_UPDATE_APK).apply()
            } else {
                prefs.edit().putString(KEY_PENDING_UPDATE_APK, value).apply()
            }
        }

    var pendingUpdateVersionCode: Int
        get() = prefs.getInt(KEY_PENDING_UPDATE_VERSION, 0)
        set(value) {
            if (value <= 0) {
                prefs.edit().remove(KEY_PENDING_UPDATE_VERSION).apply()
            } else {
                prefs.edit().putInt(KEY_PENDING_UPDATE_VERSION, value).apply()
            }
        }

    var pendingUpdateSavedAt: Long
        get() = prefs.getLong(KEY_PENDING_UPDATE_SAVED_AT, 0L)
        set(value) {
            if (value <= 0L) {
                prefs.edit().remove(KEY_PENDING_UPDATE_SAVED_AT).apply()
            } else {
                prefs.edit().putLong(KEY_PENDING_UPDATE_SAVED_AT, value).apply()
            }
        }

    fun clearPendingUpdate() {
        prefs.edit()
            .remove(KEY_PENDING_UPDATE_APK)
            .remove(KEY_PENDING_UPDATE_VERSION)
            .remove(KEY_PENDING_UPDATE_SAVED_AT)
            .apply()
    }

    /**
     * Clear all session data securely on logout.
     */
    fun clearSession() {
        prefs.edit()
            .remove(KEY_DSBILLING_TOKEN_ENCRYPTED)
            .remove(KEY_USER_ID)
            .remove(KEY_USER_NAME)
            .remove(KEY_LOGIN_USERNAME)
            .remove(KEY_USER_EMAIL)
            .remove(KEY_USER_ROLE)
            .remove(KEY_JOB_TITLE)
            .remove(KEY_BRANCH_ID)
            .remove(KEY_BRANCH_NAME)
            .remove(KEY_BRAND_NAME)
            .remove(KEY_BRAND_LOGO_URL)
            .remove(KEY_COMPANY_ID)
            .remove(KEY_PERMISSIONS)
            .remove(KEY_CACHED_DEVICES)
            .apply()
    }

    fun clearDsBillingSession() {
        clearSession()
    }
}
