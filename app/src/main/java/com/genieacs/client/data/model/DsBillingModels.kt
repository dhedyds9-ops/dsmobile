package com.genieacs.client.data.model

data class DsBillingLoginResponse(
    val success: Boolean,
    val message: String? = null,
    val token: String,
    val token_type: String? = "Bearer",
    val user: DsBillingUser,
    val acs_config: DsBillingAcsConfig? = null,
    val server_time: String? = null,
    val server_url: String? = null
)

data class DsBillingUser(
    val id: Long,
    val name: String,
    val username: String? = null,
    val email: String,
    val role: String = "STAFF",
    val job_title: String? = null,
    val branch_id: Long? = null,
    val reseller_id: Long? = null,
    val wilayah: String? = null,
    val branch_name: String? = null,
    val brand_name: String? = null,
    val logo_url: String? = null,
    val company_id: Long? = null,
    val permissions: List<String> = emptyList()
)

data class DsBillingAcsConfig(
    val url: String?,
    val username: String?
)

data class DsBillingWorkOrder(
    val id: Long,
    val uuid: String?,
    val title: String?,
    val description: String?,
    val notes: String? = null,
    val type: String?,
    val source_type: String? = null,
    val status: String,
    val priority: String?,
    val scheduled_at: String?,
    val started_at: String?,
    val completed_at: String?,
    val approved_at: String? = null,
    val customer_id: Long?,
    val customer: DsBillingCustomer?,
    val assigned_to: Long? = null,
    val assigned_technician: DsBillingTechnician? = null,
    val approver: DsBillingApprover? = null,
    val ticket_id: Long? = null,
    val ticket_code: String? = null,
    val reseller_id: Long? = null,
    val reseller_name: String? = null,
    val odp_name: String? = null,
    val network_object: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val maps_url: String? = null,
    val photos: List<String>? = emptyList(),
    val ticket: DsBillingTicket? = null,
    val checklists_count: Int = 0,
    val checklists_completed_count: Int = 0,
    val materials_count: Int = 0,
    val optical_rx_power: Double? = null,
    val optical_tx_power: Double? = null,
    val has_signature: Boolean = false,
    val customer_signature: String? = null,
    val evidence_photos_count: Int = 0,
    val evidence_photos: List<DsBillingEvidencePhoto>? = emptyList(),
    val permissions: DsBillingWorkOrderPermissions? = null,
    val checklists: List<DsBillingChecklist>? = emptyList(),
    val materialUsages: List<DsBillingMaterialUsage>? = emptyList(),
    val sla_status: String? = null,
    val sla_due_at: String? = null,
    val sla_target_minutes: Int? = null,
    val root_cause: String? = null,
    val root_cause_label: String? = null,
    val resolution_code: String? = null,
    val resolution_code_label: String? = null,
    val rejection_reason: String? = null,
    val acknowledged_at: String? = null,
    val auto_close_status: String? = null,
    val auto_close_notes: String? = null,
    val auto_close_evaluated_at: String? = null,
    val inspection_result: String? = null,
    val has_critical_issue: Boolean = false,
    val corrective_ticket_id: Long? = null,
    val corrective_work_order_id: Long? = null,
    val recommendations: String? = null
) {
    val isPending: Boolean get() = status.equals("pending", true) || status.equals("open", true) || status.equals("pending_customer", true)
    val isAssigned: Boolean get() = status.equals("assigned", true) || status.equals("scheduled", true)
    val isAccepted: Boolean get() = status.equals("accepted", true)
    val isOnTheWay: Boolean get() = status.equals("on_the_way", true)
    val isCheckedIn: Boolean get() = status.equals("checked_in", true)
    val isInProgress: Boolean get() = status.equals("in_progress", true) || status.equals("started", true) || status.equals("checked_in", true) || status.equals("on_the_way", true) || status.equals("accepted", true)
    val isRevision: Boolean get() = status.equals("revision", true) || status.equals("rejected", true)
    val isPendingApproval: Boolean get() = status.equals("pending_approval", true)
    val isCompleted: Boolean get() = status.equals("completed", true) || status.equals("closed", true) || status.equals("approved", true)
    val isCancelled: Boolean get() = status.equals("cancelled", true) || status.equals("canceled", true)

    val isPsbJob: Boolean
        get() = source_type.equals("installation", true)
            || type?.contains("install", true) == true
            || type?.contains("psb", true) == true
            || type?.contains("pasang_baru", true) == true
            || title?.contains("psb", true) == true
            || title?.contains("instal", true) == true
            || title?.contains("pasang baru", true) == true

    val isMaintenanceJob: Boolean
        get() = source_type.equals("maintenance", true)
            || type?.contains("maint", true) == true
            || type?.contains("pelihara", true) == true
            || type?.contains("rawat", true) == true

    val isSurveyJob: Boolean
        get() = source_type.equals("survey", true)
            || type?.contains("survey", true) == true

    val isSwapJob: Boolean
        get() = type?.contains("swap", true) == true
            || type?.contains("ganti", true) == true
            || type?.equals("onu_replacement", true) == true

    val isDismantleJob: Boolean
        get() = type?.contains("dismantle", true) == true
            || type?.contains("cabut", true) == true

    val isTicketOrGangguanJob: Boolean
        get() = source_type.equals("ticket", true)
            || ticket_id != null
            || ticket != null
            || (!isPsbJob && !isMaintenanceJob && !isSurveyJob && !isSwapJob && !isDismantleJob && (
                type?.contains("repair", true) == true
                || type?.contains("trouble", true) == true
                || type?.contains("ticket", true) == true
                || type?.contains("gangguan", true) == true
                || type?.equals("internet", true) == true
                || type?.equals("los", true) == true
                || type?.equals("hardware", true) == true
                || type?.equals("cable", true) == true
                || type?.equals("optical", true) == true
                || type?.equals("kabel_putus", true) == true
                || type?.equals("ont_rusak", true) == true
                || type?.equals("network", true) == true
                || type?.equals("billing", true) == true
                || type?.equals("slow", true) == true
                || type?.equals("disconnect", true) == true
                || type?.equals("other", true) == true
            ))

    val typeDisplay: String
        get() = when {
            isPsbJob -> "Instalasi (PSB)"
            isSwapJob -> "Ganti ONT"
            isDismantleJob -> "Cabut ONT"
            isMaintenanceJob -> "Pemeliharaan"
            isSurveyJob -> "Survey"
            type.equals("upgrade", true) -> "Upgrade Paket"
            isTicketOrGangguanJob -> "Tiket Gangguan"
            else -> type?.replace('_', ' ')?.replaceFirstChar { it.uppercase() } ?: "Tugas Lapangan"
        }

    val isSlaBreached: Boolean get() = sla_status.equals("breached", true)
    val isSlaWarning: Boolean get() = sla_status.equals("warning", true)
    val isSlaOnTrack: Boolean get() = sla_status.equals("on_track", true)

    val slaDisplay: String
        get() = when (sla_status?.lowercase()) {
            "breached" -> "SLA Terlampaui"
            "warning" -> "SLA Peringatan"
            "on_track" -> "SLA Sesuai"
            else -> "SLA -"
        }

    val opticalQuality: String
        get() = when {
            optical_rx_power == null -> "Belum Diukur"
            optical_rx_power >= -23.0 && optical_rx_power <= -14.0 -> "Optimal (${optical_rx_power} dBm)"
            optical_rx_power >= -26.0 && optical_rx_power < -23.0 -> "Waspada (${optical_rx_power} dBm)"
            optical_rx_power < -26.0 -> "Kritis (${optical_rx_power} dBm)"
            else -> "Tinggi (${optical_rx_power} dBm)"
        }

    val statusDisplay: String
        get() = when (status.lowercase()) {
            "pending", "open" -> "Menunggu"
            "assigned", "scheduled" -> "Ditugaskan"
            "accepted" -> "Diterima Teknisi"
            "on_the_way" -> "Dalam Perjalanan"
            "checked_in" -> "Check-in Lokasi"
            "in_progress", "started" -> "Dikerjakan"
            "revision" -> "Perlu Revisi"
            "pending_approval" -> "Menunggu Approval"
            "approved" -> "Disetujui QC"
            "escalated" -> "Dieskalasi"
            "completed", "closed" -> "Selesai"
            "rejected" -> "Ditolak QC"
            "cancelled", "canceled" -> "Dibatalkan"
            else -> status.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }

    val priorityDisplay: String
        get() = when (priority?.lowercase()) {
            "urgent" -> "Mendesak"
            "high" -> "Tinggi"
            "medium" -> "Normal"
            "low" -> "Rendah"
            else -> priority ?: "Normal"
        }
}

data class DsBillingCustomer(
    val id: Long? = null,
    val name: String? = null,
    val email: String? = null,
    val phone: String? = null,
    val whatsapp: String? = null,
    val address: String? = null,
    val customer_code: String? = null,
    val pppoe_username: String? = null,
    val onu_sn: String? = null,
    val reseller_id: Long? = null,
    val reseller_name: String? = null,
    val package_name: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null
)

data class DsBillingTechnician(
    val id: Long,
    val name: String,
    val email: String? = null,
    val phone: String? = null,
    val whatsapp: String? = null,
    val job_title: String? = null,
    val branch_id: Long? = null
)

data class DsBillingApprover(
    val id: Long,
    val name: String
)

data class DsBillingTicket(
    val id: Long,
    val ticket_number: String?,
    val ticket_code: String? = null,
    val subject: String?,
    val status: String?,
    val priority: String?,
    val reseller_id: Long? = null,
    val reseller_name: String? = null,
    val object_name: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val photos: List<String>? = emptyList()
)

data class DsBillingWorkOrderPermissions(
    val can_start: Boolean = false,
    val can_request_approval: Boolean = false,
    val can_complete: Boolean = false,
    val can_approve: Boolean = false,
    val can_assign: Boolean = false,
    val can_cancel: Boolean = false,
    val can_accept: Boolean = false,
    val can_reject: Boolean = false
)

data class DsBillingChecklist(
    val id: Long,
    val item: String,
    val completed: Boolean = false,
    val completed_at: String? = null
) {
    val title: String get() = item
    val is_completed: Boolean get() = completed
}

data class DsBillingEvidencePhoto(
    val uuid: String? = null,
    val type: String = "evidence",
    val caption: String? = null,
    val url: String = "",
    val uploaded_at: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracy: Float? = null,
    val captured_at: String? = null,
    val uploaded_by: Long? = null,
    val technician_name: String? = null,
    val ticket_id: Long? = null,
    val work_order_id: Long? = null
) {
    val category: String get() = type
}

data class DsBillingMaterialUsage(
    val id: Long,
    val material_name: String,
    val quantity: Int,
    val serial_number: String?
)

data class DsBillingWorkOrderSummary(
    val total: Int = 0,
    val pending: Int = 0,
    val assigned: Int = 0,
    val in_progress: Int = 0,
    val pending_approval: Int = 0,
    val completed: Int = 0
)

data class DsBillingCustodyItem(
    val id: Long,
    val uuid: String?,
    val item_id: Long,
    val item_name: String,
    val sku: String,
    val category: String,
    val unit: String,
    val quantity: Double,
    val used_quantity: Double,
    val returned_quantity: Double,
    val available_quantity: Double,
    val is_serialized: Boolean = false,
    val serial_number: String? = null,
    val status: String,
    val notes: String? = null,
    val created_at: String? = null
)

data class DsBillingWarehouseItem(
    val id: Long,
    val uuid: String?,
    val name: String,
    val sku: String,
    val category: String,
    val unit: String,
    val brand: String? = null,
    val model: String? = null,
    val is_serialized: Boolean = false,
    val cost_price: Double = 0.0,
    val warehouse_id: Long? = null,
    val available_stock: Double = 0.0,
    val is_available: Boolean = false
)

data class DsBillingRequisition(
    val id: Long,
    val uuid: String?,
    val requisition_number: String,
    val requisition_type: String = "dispatch_request",
    val requisition_type_label: String? = null,
    val urgency: String = "normal",
    val status: String,
    val requester_name: String? = null,
    val approver_name: String? = null,
    val items_count: Int = 0,
    val notes: String? = null,
    val created_at: String? = null,
    val approved_at: String? = null,
    val items: List<DsBillingRequisitionLine>? = emptyList()
)

data class DsBillingRequisitionLine(
    val id: Long,
    val item_id: Long,
    val item_name: String?,
    val quantity_requested: Double,
    val quantity_approved: Double
)

data class DsBillingInventorySummary(
    val total_items: Int = 0,
    val total_units: Double = 0.0,
    val serialized_items: Int = 0
)

data class DsBillingOlt(
    val id: Long,
    val name: String,
    val code: String? = null,
    val ip_address: String? = null,
    val brand: com.google.gson.JsonElement? = null,
    val model: String? = null,
    val status: String? = null,
    val olt_status: String? = null,
    val last_polled_at: String? = null,
    val temperature: Double? = null,
    val uptime_text: String? = null,
    val last_error: String? = null,
    val pon_ports_count: Int = 0,
    val total_onus_count: Int = 0,
    val online_onus_count: Int = 0,
    val branch_id: Long? = null
) {
    val brandName: String?
        get() = when {
            brand == null || brand.isJsonNull -> null
            brand.isJsonPrimitive -> brand.asString
            brand.isJsonObject && brand.asJsonObject.has("name") -> brand.asJsonObject.get("name").asString
            else -> null
        }

    /** SSOT status badge (ONLINE/WARNING/OFFLINE/UNKNOWN) selaras dengan Web NOC /noc/olts. */
    val resolvedStatus: String
        get() = if (olt_status.isNullOrBlank()) {
            if (status.equals("active", true)) "ONLINE" else "OFFLINE"
        } else {
            olt_status.uppercase()
        }

    /** OLT dianggap "online" untuk ringkasan bila ONLINE atau WARNING (aktif & ter-polling). */
    val isOnline: Boolean
        get() = resolvedStatus == "ONLINE" || resolvedStatus == "WARNING"
}

data class DsBillingPonPort(
    val id: Long,
    val olt_id: Long? = null,
    val port_number: Int,
    val port_index: String? = null,
    val name: String? = null,
    val status: String? = null,
    val total_onus: Int = 0,
    val online_onus: Int = 0,
    val max_onus: Int = 128
)

data class DsBillingOnuDevice(
    val id: Long,
    val serial_number: String,
    val mac_address: String? = null,
    val ip_address: String? = null,
    val vendor: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val product_class: String? = null,
    val name: String? = null,
    val code: String? = null,
    val status: String? = null,
    val status_label: String? = null,
    val is_online: Boolean? = null,
    val pon_status: String? = null,
    val tr069_status: String? = null,
    val management_status: String? = null,
    val provision_status: String? = null,
    val pppoe_username: String? = null,
    val rx_power: Double? = null,
    val rx_power_dbm: Double? = null,
    val rx_power_source: String? = null,
    val tx_power: Double? = null,
    val tx_power_dbm: Double? = null,
    val tx_power_status: String? = null,
    val rx_tx_power: String? = null,
    val optical_quality: String? = null,
    val wifi_ssid: String? = null,
    val primary_ssid: String? = null,
    val ssids: List<WifiSsidItem>? = null,
    val odp_id: Long? = null,
    val odp_code: String? = null,
    val odp_name: String? = null,
    val olt_id: Long? = null,
    val olt_name: String? = null,
    val olt_code: String? = null,
    val pon_port_id: Long? = null,
    val pon_port_number: Int? = null,
    val olt_pon: String? = null,
    val branch_name: String? = null,
    val customer_name: String? = null,
    val customer_code: String? = null,
    val last_seen_at: String? = null,
    val data_source: String? = null
)

data class DsBillingOdp(
    val id: Long,
    val code: String,
    val name: String,
    val address: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val port_count: Int = 8,
    val used_port_count: Int = 0,
    val available_ports: Int = 8,
    val status: String? = null,
    val distance_meters: Long? = null,
    val is_full: Boolean = false
)

data class DsBillingVendor(
    val id: Long,
    val code: String? = null,
    val name: String,
    val status: String? = null
)

data class DsBillingProvisionResult(
    val onu: DsBillingOnuDevice?,
    val odp: DsBillingOdpInfo? = null,
    val customer: DsBillingCustomerInfo? = null,
    val work_order: DsBillingWorkOrderInfo? = null,
    val transaction_id: String? = null,
    val hardware_warning: String? = null,
    val message: String? = null
)

data class DsBillingOdpInfo(
    val id: Long,
    val code: String,
    val name: String?,
    val port: Int? = null
)

data class DsBillingCustomerInfo(
    val id: Long,
    val name: String?,
    val code: String? = null
)

data class DsBillingWorkOrderInfo(
    val id: Long,
    val title: String?,
    val status: String?
)

data class DsBillingOltInfo(
    val id: Long,
    val name: String,
    val code: String? = null
)

data class DsBillingPonPortInfo(
    val id: Long,
    val port_number: Int,
    val name: String? = null
)

data class DsBillingCustomerDetailInfo(
    val name: String?,
    val code: String? = null,
    val phone: String? = null,
    val address: String? = null
)

data class DsBillingConnectedClient(
    val mac_address: String? = null,
    val ip_address: String? = null,
    val host_name: String? = null,
    val active: Boolean = false,
    val interface_type: String? = "Wi-Fi",
    val signal_strength: String? = null,
    val connection_duration: String? = null
)

data class DsBillingDeviceDiagnostics(
    val serial_number: String,
    val mac_address: String? = null,
    val model: String? = null,
    val vendor: String? = null,
    val manufacturer: String? = null,
    val is_online: Boolean = false,
    val status: String = "unknown",
    val status_label: String? = null,
    val pon_status: String? = null,
    val tr069_status: String? = null,
    val management_status: String? = null,
    val rx_power_dbm: Double? = null,
    val tx_power_dbm: Double? = null,
    val optical_quality: String = "Belum Diukur",
    val last_seen_at: String? = null,
    val uptime: String? = null,
    val wifi_ssid: String? = null,
    val olt: DsBillingOltInfo? = null,
    val pon_port: DsBillingPonPortInfo? = null,
    val pon_port_name: String? = null,
    val odp: DsBillingOdpInfo? = null,
    val customer: DsBillingCustomerDetailInfo? = null,
    val customer_name: String? = null,
    val pppoe_username: String? = null,
    val pppoe_ip: String? = null,
    val tr069_ip: String? = null,
    val wan_ip: String? = null,
    val service_profile_name: String? = null,
    val cpu_usage: String? = null,
    val ram_usage: String? = null,
    val temperature: String? = null,
    val connected_clients: List<DsBillingConnectedClient>? = emptyList(),
    val connected_devices_count: Int = 0
)

// ================= OFFLINE SYNC & NOTIFICATIONS (PHASE 2E) =================

data class DsBillingNotification(
    val id: Long,
    val uuid: String? = null,
    val title: String,
    val message: String,
    val type: String = "in_app",
    val status: String = "pending",
    val sent_at: String? = null,
    val created_at: String? = null
) {
    val isRead: Boolean get() = status.equals("read", true)
}

data class DsBillingBootstrapData(
    val server_time: String,
    val unread_notifications: Int = 0,
    val work_orders_count: Int = 0,
    val work_orders: List<DsBillingWorkOrder> = emptyList(),
    val custody_count: Int = 0,
    val custody_items: List<DsBillingCustodyItem> = emptyList(),
    val odps_count: Int = 0,
    val odps: List<DsBillingOdp> = emptyList()
)

data class DsBillingOfflineAction(
    val uuid: String,
    val action_type: String,
    val work_order_id: Long? = null,
    val payload: Map<String, Any?> = emptyMap(),
    val client_timestamp: String = ""
)

data class DsBillingSyncBatchResponse(
    val success: Boolean,
    val message: String,
    val processed_count: Int = 0,
    val success_count: Int = 0,
    val failed_count: Int = 0,
    val results: List<DsBillingSyncActionResult> = emptyList()
)

data class DsBillingSyncActionResult(
    val uuid: String,
    val action_type: String,
    val status: String,
    val message: String? = null,
    val processed_at: String? = null
)

// ================= OPERATIONAL REPORTS & HISTORY (PHASE 2F) =================

data class DsBillingTechnicianPerformance(
    val technician_id: Long,
    val technician_name: String,
    val period: String,
    val period_label: String,
    val total_assigned: Int = 0,
    val total_completed: Int = 0,
    val in_progress: Int = 0,
    val pending_approval: Int = 0,
    val pending: Int = 0,
    val completion_rate_percent: Double = 0.0,
    val avg_duration_minutes: Int = 0,
    val avg_duration_formatted: String = "-",
    val score_label: String = "-",
    val breakdown_by_type: Map<String, Int> = emptyMap()
)

data class DsBillingMaterialConsumptionReport(
    val period: String,
    val period_label: String,
    val total_materials_used: Int = 0,
    val total_ont_installed: Int = 0,
    val total_dropcore_meters: Int = 0,
    val top_materials: List<DsBillingTopMaterial> = emptyList()
)

data class DsBillingTopMaterial(
    val material_name: String,
    val total_quantity: Double = 0.0,
    val usage_count: Int = 0
)

data class DsBillingActivityLogItem(
    val id: String,
    val category: String,
    val title: String,
    val description: String,
    val actor_name: String,
    val badge: String,
    val badge_color: String? = null,
    val timestamp: String
)

data class DsBillingAppUpdateResponse(
    val success: Boolean,
    val message: String? = null,
    val data: DsBillingAppUpdateInfo
)

data class DsBillingAppUpdateInfo(
    val platform: String = "android",
    val current_version_code: Int,
    val latest_version_code: Int,
    val latest_version_name: String,
    val minimum_supported_code: Int,
    val update_available: Boolean,
    val update_required: Boolean,
    val download_url: String?,
    val release_notes: String?,
    val checked_at: String?
)

data class DsBillingAttendanceTodayData(
    val has_checked_in: Boolean = false,
    val has_checked_out: Boolean = false,
    val is_active_shift: Boolean = false,
    val date: String? = null,
    val attendance: DsBillingAttendanceRecord? = null
)

data class DsBillingAttendanceRecord(
    val id: String? = null,
    val date: String? = null,
    val status: String? = null,
    val checked_in_at: String? = null,
    val checked_in_time: String? = null,
    val checked_out_at: String? = null,
    val checked_out_time: String? = null,
    val check_in_latitude: Double? = null,
    val check_in_longitude: Double? = null,
    val notes: String? = null
)

data class DsBillingPayrollItem(
    val id: Long,
    val period: String,
    val period_label: String,
    val base_salary: Double = 0.0,
    val allowances: Double = 0.0,
    val incentive_installation: Double = 0.0,
    val incentive_repair: Double = 0.0,
    val performance_bonus: Double = 0.0,
    val deductions: Double = 0.0,
    val net_salary: Double = 0.0,
    val net_salary_formatted: String = "-",
    val status: String = "paid",
    val payment_date: String? = null,
    val work_days: Int = 0,
    val present_days: Int = 0,
    val technician_name: String? = null,
    val branch_name: String? = null
)

data class DsBillingCustomerItem(
    val id: Long,
    val code: String? = null,
    val name: String? = null,
    val phone: String? = null,
    val email: String? = null,
    val address: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val status: String = "active",
    val reseller_id: Long? = null,
    val service: DsBillingCustomerPrimaryService? = null,
    val created_at: String? = null
)

data class DsBillingCustomerPrimaryService(
    val id: Long? = null,
    val username: String? = null,
    val password: String? = null,
    val status: String? = null,
    val profile_id: Long? = null,
    val profile_name: String? = null,
    val onu_serial: String? = null,
    val ip_address: String? = null,
    val mac_address: String? = null,
    val olt_name: String? = null,
    val service_type: String? = "pppoe",
    val is_online: Boolean = false,
    val due_date: String? = null
)

data class DsBillingCustomerListResponse(
    val success: Boolean,
    val data: List<DsBillingCustomerItem> = emptyList()
)

data class DsBillingServiceProfileItem(
    val id: Long,
    val name: String,
    val price: Double = 0.0,
    val speed_limit: String? = null,
    val category: String? = null,
    val billing_type: String? = null,
    val is_free: Boolean = false
) {
    val isHotspot: Boolean
        get() = category?.contains("hotspot", ignoreCase = true) == true ||
            name.contains("hotspot", ignoreCase = true)

    val isVoucher: Boolean
        get() = category?.contains("voucher", ignoreCase = true) == true ||
            name.contains("voucher", ignoreCase = true)

    val isPppoe: Boolean
        get() = !isHotspot && !isVoucher

    // Trust the server-side `is_free` flag. The cached `price` only reflects base_price,
    // so deriving "free" from price <= 0 wrongly hides paid packages (e.g. PPPoE/Hotspot)
    // whose tariff is stored on another price field.
    val isFreePackage: Boolean
        get() = is_free
}

data class DsBillingCreateCustomerRequest(
    val name: String,
    val phone: String,
    val email: String? = null,
    val address: String? = null,
    val username: String,
    val password: String,
    val login_method: String? = "username_and_password",
    val service_profile_id: Long,
    val router_id: Long? = null,
    val odp_id: Long? = null,
    val port_number: Int? = null,
    val onu_serial: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val billing_cycle: String? = "monthly",
    val setup_fee: Double? = null,
    val static_ip: String? = null,
    val mac_address: String? = null,
    val notes: String? = null,
    val activation_date: String? = null,
    val status: String? = "active"
)

data class DsBillingRouterItem(
    val id: Long,
    val name: String,
    val ip_address: String? = null,
    val status: String? = "online"
)

data class DsBillingInvoiceItem(
    val id: Long,
    val invoice_number: String? = null,
    val customer_id: Long? = null,
    val customer_name: String? = null,
    val customer_code: String? = null,
    val customer_phone: String? = null,
    val pppoe_username: String? = null,
    val service_profile_name: String? = null,
    val period: String? = null,
    val amount: Double = 0.0,
    val total_amount: Double? = null,
    val paid_amount: Double? = null,
    val status: String = "unpaid",
    val due_date: String? = null,
    val paid_at: String? = null,
    val payment_method: String? = null,
    val cashier_name: String? = null,
    val description: String? = null,
    val notes: String? = null
) {
    val isPaid: Boolean get() = status.equals("paid", true) || status.equals("lunas", true)
    val amountFormatted: String get() = "Rp " + String.format(java.util.Locale.US, "%,.0f", if (amount > 0) amount else (total_amount ?: 0.0))
}

data class DsBillingCashPaymentResult(
    val message: String,
    val invoiceNumber: String? = null,
    val status: String = "paid",
    val paidAmount: Double? = null,
    val paidAt: String? = null,
    val paymentMethod: String? = null,
    val cashierName: String? = null
)

/** Ringkasan pendapatan dari backend (GET /api/mobile/reports/revenue-summary). Angka dihitung server, bukan di aplikasi. */
data class DsBillingRevenuePayment(
    val id: String? = null,
    val reference_number: String? = null,
    val customer_id: String? = null,
    val customer_name: String? = null,
    val service_type: String? = null,
    val package_name: String? = null,
    val amount: Double = 0.0,
    val harga_ppn: Double = 0.0,
    val fee_seller: Double = 0.0,
    val profit: Double = 0.0,
    val method: String? = null,
    val paid_at: String? = null,
    val type: String? = "income",
    val title: String? = null,
    val subtitle: String? = null
)

data class DsBillingRevenueSummary(
    val period: String? = null,
    val period_label: String? = null,
    val paid_total: Double = 0.0,
    val paid_count: Int = 0,
    val today_income: Double = 0.0,
    val month_income: Double = 0.0,
    val balance: Double = 0.0,
    val growth_percentage: Double = 12.0,
    val gross_revenue: Double = 0.0,
    val net_margin: Double = 0.0,
    val reseller_commission: Double = 0.0,
    val total_cost: Double = 0.0,
    val setor_pusat: Double = 0.0,
    val margin_percentage: Double = 0.0,
    val pelanggan_revenue: Double = 0.0,
    val voucher_revenue: Double = 0.0,
    val pelanggan_commission: Double = 0.0,
    val voucher_commission: Double = 0.0,
    val pending_count: Int = 0,
    val failed_count: Int = 0,
    val unpaid_total: Double = 0.0,
    val unpaid_count: Int = 0,
    val suspended_count: Int = 0,
    val online_count: Int = 0,
    val pppoe_income: Double = 0.0,
    val hotspot_income: Double = 0.0,
    val pppoe_hotspot_total: Double = 0.0,
    val voucher_income: Double = 0.0,
    val recent_payments: List<DsBillingRevenuePayment> = emptyList(),
    val transactions: List<DsBillingRevenuePayment> = emptyList()
)

data class DsBillingVoucherItem(
    val id: Long,
    val code: String,
    val service_profile_id: Long? = null,
    val service_profile_name: String = "Paket Voucher",
    val price: Double = 0.0,
    val fee_seller: Double = 0.0,
    val status: String = "available",
    val validity_days: Int = 1,
    val activated_at: String? = null,
    val expires_at: String? = null,
    val created_at: String? = null,
    val notes: String? = null
)

data class DsBillingVoucherSummary(
    val total_vouchers: Int = 0,
    val total_commission: Double = 0.0,
    val available_count: Int = 0,
    val used_count: Int = 0,
    val expired_count: Int = 0
)

data class DsBillingVoucherResponse(
    val success: Boolean = true,
    val message: String? = null,
    val summary: DsBillingVoucherSummary = DsBillingVoucherSummary(),
    val count: Int = 0,
    val data: List<DsBillingVoucherItem> = emptyList()
)

data class DsBillingVoucherPackageItem(
    val id: Long,
    val name: String,
    val code: String? = null,
    val service_type: String = "Hotspot",
    val unit_price: Double = 0.0,
    val cost_price: Double = 0.0,
    val margin: Double = 0.0,
    val validity_days: Int = 1,
    val validity_hours: Int = 0,
    val quota_value: Double = 0.0,
    val quota_unit: String = "MB",
    val download_speed: Int = 0,
    val upload_speed: Int = 0,
    val description: String? = null
)

data class DsBillingVoucherPackagesResponse(
    val success: Boolean = true,
    val message: String? = null,
    val data: List<DsBillingVoucherPackageItem> = emptyList()
)

data class DsBillingVoucherRequestItem(
    val id: Long,
    val request_no: String,
    val service_profile_id: Long,
    val service_profile_name: String = "Paket",
    val quantity: Int = 0,
    val unit_price: Double = 0.0,
    val cost_price: Double = 0.0,
    val total_amount: Double = 0.0,
    val estimated_profit: Double = 0.0,
    val delivery_type: String = "physical_print",
    val delivery_type_label: String = "Cetak Fisik",
    val payment_method: String = "deposit",
    val payment_status: String = "unpaid",
    val status: String = "pending",
    val status_label: String = "Menunggu Review",
    val status_color: String = "amber",
    val rejection_reason: String? = null,
    val notes: String? = null,
    val created_at: String? = null,
    val approved_at: String? = null,
    val completed_at: String? = null,
    val has_generated_vouchers: Boolean = false,
    val voucher_count: Int = 0
)

data class DsBillingVoucherRequestsResponse(
    val success: Boolean = true,
    val message: String? = null,
    val count: Int = 0,
    val data: List<DsBillingVoucherRequestItem> = emptyList()
)

data class DsBillingCreateVoucherRequestResponse(
    val success: Boolean = true,
    val message: String? = null,
    val data: DsBillingVoucherRequestItem? = null
)

data class DsBillingTicketItem(
    val id: Long,
    val title: String,
    val description: String? = null,
    val status: String = "open",
    val priority: String = "medium",
    val category: String? = null,
    val customer_id: Long? = null,
    val customer_name: String? = null,
    val assigned_to: Long? = null,
    val created_at: String? = null,
    val work_order_id: Long? = null,
    val photos: List<String>? = null
)

data class DsBillingSessionItem(
    val id: Long,
    val type: String = "pppoe", // pppoe, hotspot, voucher
    val username: String? = null,
    val ip_address: String = "-",
    val mac_address: String = "-",
    val uptime: String = "0s",
    val bytes_in: Long = 0L,
    val bytes_out: Long = 0L,
    val router_id: Long? = null,
    val router_name: String = "Router",
    val customer_name: String? = null,
    val customer_code: String? = null,
    val service_profile: String? = null,
    val session_started_at: String? = null
)

data class DsBillingSessionStats(
    val total: Int = 0,
    val pppoe: Int = 0,
    val hotspot: Int = 0,
    val voucher: Int = 0
)

data class DsBillingSessionResponse(
    val success: Boolean,
    val tab: String = "all",
    val stats: DsBillingSessionStats = DsBillingSessionStats(),
    val data: List<DsBillingSessionItem> = emptyList()
)

data class UnregisteredOnuItem(
    val ponPort: Int? = null,
    val onuId: Int? = null,
    val serialNumber: String = "",
    val vendorOui: String? = null,
    val source: String? = null
)
