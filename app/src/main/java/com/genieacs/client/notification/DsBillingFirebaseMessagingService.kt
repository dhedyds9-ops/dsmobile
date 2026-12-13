package com.genieacs.client.notification

import android.content.Intent
import android.os.Build
import android.util.Log
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import com.genieacs.client.ui.MainActivity
import com.genieacs.client.ui.TicketsActivity
import com.genieacs.client.ui.WorkOrderActivity
import com.genieacs.client.ui.WorkOrderDetailActivity
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Firebase Cloud Messaging (FCM) Service for dsBilling Mobile Operations.
 * Handles background push notifications, token rotation, and intent deep linking
 * for tickets, work orders, SLA warnings, and QC approval/rejection events.
 */
class DsBillingFirebaseMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    companion object {
        private const val TAG = "DsBillingFCM"
    }

    /**
     * Called whenever a new token is generated or rotated by Firebase.
     */
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.i(TAG, "FCM token baru atau rotasi diterima: ${token.take(15)}...")

        val prefs = AppPreferences(applicationContext)
        val oldToken = prefs.fcmToken
        prefs.fcmToken = token

        // Jika user sedang aktif login, segera daftarkan atau rotasikan token ke server Laravel
        if (prefs.isLoggedIn) {
            serviceScope.launch {
                try {
                    val api = DsBillingApiService(prefs.dsBillingUrl, prefs.dsBillingToken)
                    val result = if (oldToken.isNotBlank() && oldToken != token) {
                        api.refreshDeviceToken(
                            deviceId = prefs.deviceId,
                            newToken = token,
                            oldToken = oldToken
                        )
                    } else {
                        api.registerDeviceToken(
                            deviceId = prefs.deviceId,
                            fcmToken = token,
                            deviceName = "Android ${Build.MODEL}",
                            appVersion = com.genieacs.client.BuildConfig.VERSION_NAME
                        )
                    }

                    result.onSuccess {
                        Log.i(TAG, "Token FCM berhasil disinkronisasikan ke backend dsBilling")
                    }.onFailure { e ->
                        Log.w(TAG, "Gagal sinkronisasi token FCM: ${e.message}")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Exception sinkronisasi token FCM: ${e.message}")
                }
            }
        }
    }

    /**
     * Called when a message is received from Firebase Cloud Messaging.
     * Extracts payload data and presents a native notification with deep-link navigation.
     */
    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)

        val prefs = AppPreferences(applicationContext)
        if (!prefs.isNotificationsEnabled) {
            Log.d(TAG, "FCM notification ignored: user disabled notifications in settings")
            return
        }

        val data = remoteMessage.data
        val title = data["title"]
            ?: remoteMessage.notification?.title
            ?: "Notifikasi dsBilling"
        val body = data["body"]
            ?: remoteMessage.notification?.body
            ?: ""
        val type = data["type"] ?: "general"
        val channelId = data["channel_id"] ?: remoteMessage.notification?.channelId
        val entityType = data["entity_type"] ?: ""
        val entityId = data["entity_id"] ?: ""
        val workOrderId = data["work_order_id"] ?: ""

        Log.i(TAG, "Menerima pesan FCM [type=$type, entity=$entityType:$entityId, channel=$channelId]")

        // Bangun Intent deep link sesuai tipe dan entitas operasional
        val targetIntent = resolveTargetIntent(type, entityType, entityId, workOrderId)

        val notificationId = ((System.currentTimeMillis() + (entityId.toIntOrNull() ?: 0)) % 100000).toInt()

        NotificationHelper.showNotification(
            context = applicationContext,
            notificationId = notificationId,
            title = title,
            message = body,
            type = type,
            customIntent = targetIntent,
            channelIdOverride = channelId
        )
    }

    /**
     * Resolve deep-link Activity based on entity type and ID.
     */
    private fun resolveTargetIntent(
        type: String,
        entityType: String,
        entityId: String,
        workOrderId: String
    ): Intent {
        val context = applicationContext

        // 1. Work Order / Instalasi / QC / SLA yang berkaitan dengan Work Order
        val parsedWoId = (workOrderId.toLongOrNull() ?: (if (entityType == "work_order") entityId.toLongOrNull() else null)) ?: 0L
        if (parsedWoId > 0L) {
            return Intent(context, WorkOrderDetailActivity::class.java).apply {
                putExtra(WorkOrderDetailActivity.EXTRA_WORK_ORDER_ID, parsedWoId)
                putExtra("extra_from_fcm", true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }

        // 2. Work Order umum tanpa ID spesifik
        if (type.contains("wo") || type.contains("installation") || type.contains("qc")) {
            return Intent(context, WorkOrderActivity::class.java).apply {
                putExtra("extra_from_fcm", true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }

        // 3. Support Ticket
        if (entityType == "ticket" || type.contains("ticket")) {
            return Intent(context, TicketsActivity::class.java).apply {
                if (entityId.isNotBlank()) {
                    putExtra("extra_ticket_id", entityId)
                }
                putExtra("extra_from_fcm", true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }

        // 4. Default: Dashboard / MainActivity
        return Intent(context, MainActivity::class.java).apply {
            putExtra("extra_from_fcm", true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
    }
}
