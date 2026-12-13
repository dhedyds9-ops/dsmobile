package com.genieacs.client.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.genieacs.client.R
import com.genieacs.client.ui.MainActivity
import com.genieacs.client.ui.TicketsActivity
import com.genieacs.client.ui.WorkOrderActivity

/**
 * System Notification Helper for dsBilling Mobile Operations.
 * Manages notification channels (Android 8.0+) and displays status-bar
 * system notifications with vibration, sound, and deep-link intents.
 */
object NotificationHelper {

    const val CHANNEL_OUTAGES = "channel_outages"
    const val CHANNEL_TICKETS = "channel_tickets"
    const val CHANNEL_INSTALLATIONS = "channel_installations"
    const val CHANNEL_SLA = "channel_sla"
    const val CHANNEL_QC = "channel_qc"
    const val CHANNEL_GENERAL = "channel_general"

    /**
     * Create all notification channels required by dsBilling Mobile.
     * Safe to call multiple times (idempotent).
     */
    fun createNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        val defaultSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        // 1. Channel Gangguan / Alarm Jaringan (Paling Kritis)
        val outageChannel = NotificationChannel(
            CHANNEL_OUTAGES,
            "Alarm & Gangguan Jaringan",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Peringatan darurat gangguan jaringan, outage massal, dan redaman kritis."
            enableLights(true)
            lightColor = Color.RED
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 300, 200, 300, 200, 300)
            setSound(defaultSound, null)
            setShowBadge(true)
        }

        // 2. Channel Tiket Gangguan & Penugasan
        val ticketChannel = NotificationChannel(
            CHANNEL_TICKETS,
            "Tiket Gangguan & Perbaikan",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifikasi penugasan tiket baru, pembaruan tiket, dan tiket selesai."
            enableLights(true)
            lightColor = Color.parseColor("#F59E0B")
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 150, 250)
            setSound(defaultSound, null)
            setShowBadge(true)
        }

        // 3. Channel Penugasan Instalasi & PSB
        val installChannel = NotificationChannel(
            CHANNEL_INSTALLATIONS,
            "Instalasi & Pasang Baru (PSB)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifikasi SPK instalasi baru dan penugasan pasang baru pelanggan."
            enableLights(true)
            lightColor = Color.parseColor("#0866F5")
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 150, 250)
            setSound(defaultSound, null)
            setShowBadge(true)
        }

        // 4. Channel SLA Monitoring & Escalation (Kritis)
        val slaChannel = NotificationChannel(
            CHANNEL_SLA,
            "Peringatan & Eskalasi SLA",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Peringatan SLA mendekati batas (80%) dan eskalasi keterlambatan penanganan."
            enableLights(true)
            lightColor = Color.parseColor("#DC2626")
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 350, 150, 350, 150, 350)
            setSound(defaultSound, null)
            setShowBadge(true)
        }

        // 5. Channel Quality Control (QC Approval & Revisi)
        val qcChannel = NotificationChannel(
            CHANNEL_QC,
            "Quality Control (QC)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Pemberitahuan persetujuan dan pengembalian revisi hasil pekerjaan lapangan."
            enableLights(true)
            lightColor = Color.parseColor("#7C3AED")
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 200, 100, 200)
            setSound(defaultSound, null)
            setShowBadge(true)
        }

        // 6. Channel Notifikasi Umum
        val generalChannel = NotificationChannel(
            CHANNEL_GENERAL,
            "Notifikasi Operasional dsBilling",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Pemberitahuan sistem, slip gaji, dan pengumuman operasional."
            setShowBadge(true)
        }

        notificationManager.createNotificationChannels(
            listOf(outageChannel, ticketChannel, installChannel, slaChannel, qcChannel, generalChannel)
        )
    }

    /**
     * Dispatch an urgent or operational system notification to the status bar.
     */
    fun showNotification(
        context: Context,
        notificationId: Int,
        title: String,
        message: String,
        type: String = "general",
        customIntent: Intent? = null,
        channelIdOverride: String? = null
    ) {
        // Ensure channels are created
        createNotificationChannels(context)

        // Resolve target channel and default intent based on notification type
        val (resolvedChannelId, fallbackIntent, accentColor) = when (type.lowercase()) {
            "outage", "gangguan", "alarm", "network_alarm" -> Triple(
                CHANNEL_OUTAGES,
                Intent(context, MainActivity::class.java),
                Color.parseColor("#EF4444") // Danger Red
            )
            "ticket", "ticket_created", "ticket_assigned", "ticket_resolved", "troubleshoot" -> Triple(
                CHANNEL_TICKETS,
                Intent(context, TicketsActivity::class.java),
                Color.parseColor("#F59E0B") // Amber
            )
            "installation", "work_order", "psb", "installation_assigned", "wo_assigned" -> Triple(
                CHANNEL_INSTALLATIONS,
                Intent(context, WorkOrderActivity::class.java),
                Color.parseColor("#0866F5") // Primary Blue
            )
            "sla_warning", "sla_breached", "sla_escalation", "sla" -> Triple(
                CHANNEL_SLA,
                Intent(context, WorkOrderActivity::class.java),
                if (type.lowercase().contains("breached")) Color.parseColor("#DC2626") else Color.parseColor("#F59E0B")
            )
            "qc_approved", "qc_rejected", "qc_revision", "qc", "wo_approved", "wo_rejected" -> Triple(
                CHANNEL_QC,
                Intent(context, WorkOrderActivity::class.java),
                if (type.lowercase().contains("rejected")) Color.parseColor("#DC2626") else Color.parseColor("#10B981")
            )
            else -> Triple(
                CHANNEL_GENERAL,
                Intent(context, MainActivity::class.java),
                Color.parseColor("#0B1B55") // Navy
            )
        }

        val channelId = channelIdOverride ?: resolvedChannelId

        val targetIntent = customIntent ?: fallbackIntent
        targetIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP

        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            targetIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_notification)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setColor(accentColor)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setAutoCancel(true)
            .setSound(soundUri)
            .setContentIntent(pendingIntent)

        try {
            val managerCompat = NotificationManagerCompat.from(context)
            if (managerCompat.areNotificationsEnabled()) {
                managerCompat.notify(notificationId, builder.build())
            }
        } catch (_: SecurityException) {
            // Android 13+ permission not yet granted by user
        } catch (_: Throwable) {
            // Failsafe catch
        }
    }
}
