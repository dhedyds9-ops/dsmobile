package com.genieacs.client.notification

import android.content.Context
import android.util.Log
import com.genieacs.client.data.network.DsBillingApiService
import com.genieacs.client.data.pref.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * Background & Real-Time Notification Poller for dsBilling Mobile Operations.
 * Regularly synchronizes notifications from Laravel backend and dispatches
 * urgent Status Bar notifications (Outage, Tickets, Installations, Resolutions).
 */
object NotificationPoller {

    private const val TAG = "NotificationPoller"
    private const val POLL_INTERVAL_MS = 25_000L // 25 seconds interval

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var pollerJob: Job? = null
    private var isInitialized = false

    /**
     * Start periodic notification polling when technician is logged in.
     */
    @Synchronized
    fun start(context: Context) {
        val appContext = context.applicationContext
        val prefs = AppPreferences(appContext)

        NotificationHelper.createNotificationChannels(appContext)

        if (!prefs.isLoggedIn || !prefs.isNotificationsEnabled) {
            Log.d(TAG, "Poller deferred: user not logged in or notifications disabled")
            return
        }

        if (pollerJob?.isActive == true) {
            return
        }

        Log.i(TAG, "Starting NotificationPoller service (interval: ${POLL_INTERVAL_MS}ms)")
        pollerJob = scope.launch {
            // Initial check on start
            checkNewNotifications(appContext)

            while (isActive) {
                delay(POLL_INTERVAL_MS)
                if (prefs.isLoggedIn && prefs.isNotificationsEnabled) {
                    checkNewNotifications(appContext)
                }
            }
        }
    }

    /**
     * Stop poller (e.g. on user logout).
     */
    @Synchronized
    fun stop() {
        pollerJob?.cancel()
        pollerJob = null
        Log.i(TAG, "NotificationPoller stopped")
    }

    /**
     * Trigger an immediate check (called on Dashboard onResume or login).
     */
    fun triggerImmediateCheck(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            checkNewNotifications(appContext)
        }
    }

    /**
     * Execute notification fetch, compare against last seen ID, and fire Android system notifications.
     */
    suspend fun checkNewNotifications(context: Context) {
        val prefs = AppPreferences(context)
        if (!prefs.isLoggedIn) return

        try {
            val api = DsBillingApiService(baseUrl = prefs.dsBillingUrl, authToken = prefs.dsBillingToken)
            val res = api.getNotifications()

            res.onSuccess { (unreadCount, list) ->
                if (list.isEmpty()) return@onSuccess

                val lastSeenId = prefs.lastSeenNotifId

                // First run initialization: surface up to 3 most recent unread items so fresh logins don't silently miss urgent tasks
                if (lastSeenId == 0L) {
                    val maxId = list.maxOfOrNull { it.id } ?: 0L
                    val recentUnread = list.filter { !it.isRead }
                        .sortedBy { it.id }
                        .takeLast(3)
                    for (item in recentUnread) {
                        val resolvedType = resolveNotificationCategory(item.title, item.message, item.type)
                        NotificationHelper.showNotification(
                            context = context,
                            notificationId = item.id.toInt(),
                            title = item.title,
                            message = item.message,
                            type = resolvedType,
                            customIntent = null
                        )
                    }
                    prefs.lastSeenNotifId = maxId
                    Log.d(TAG, "Baseline established at notification ID $maxId (surfaced ${recentUnread.size} unread)")
                    return@onSuccess
                }

                // Filter new notifications that haven't been alerted
                val newItems = list.filter { it.id > lastSeenId && !it.isRead }
                    .sortedBy { it.id }

                for (item in newItems) {
                    val resolvedType = resolveNotificationCategory(item.title, item.message, item.type)

                    NotificationHelper.showNotification(
                        context = context,
                        notificationId = item.id.toInt(),
                        title = item.title,
                        message = item.message,
                        type = resolvedType,
                        customIntent = null
                    )

                    Log.i(TAG, "Dispatched system notification: #${item.id} [${resolvedType}] ${item.title}")
                }

                // Update last seen pointer
                val highestId = list.maxOfOrNull { it.id } ?: lastSeenId
                if (highestId > lastSeenId) {
                    prefs.lastSeenNotifId = highestId
                }
            }.onFailure { err ->
                Log.w(TAG, "Polling check failed: ${err.message}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Polling error: ${e.message}", e)
        }
    }

    /**
     * Categorize notification text into appropriate channel:
     * - outage: Alarm & Gangguan Jaringan
     * - ticket: Tiket Gangguan & Perbaikan
     * - installation: Pasang Baru & SPK Instalasi
     * - general: Umum
     */
    private fun resolveNotificationCategory(title: String, message: String, rawType: String?): String {
        val text = "${title} ${message} ${rawType ?: ""}".lowercase()

        return when {
            text.contains("outage") || text.contains("alarm") || text.contains("down") || text.contains("putus") || text.contains("redaman") || text.contains("offline") || text.contains("kritis") || text.contains("aktivasi gagal") -> "outage"
            text.contains("tiket") || text.contains("ticket") || text.contains("gangguan") || text.contains("troubleshoot") || text.contains("resolusi") -> "ticket"
            text.contains("instalasi") || text.contains("pasang baru") || text.contains("psb") || text.contains("spk") || text.contains("work order") || text.contains("maintenance") -> "installation"
            else -> rawType ?: "general"
        }
    }
}
