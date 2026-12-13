package com.genieacs.client.data.model

import java.time.Instant
import java.time.format.DateTimeFormatter

data class WifiSsidItem(
    val index: Int = 1,
    val ssid: String = "",
    val band: String = "2.4GHz",
    val security: String = "WPA2-PSK",
    val isEnabled: Boolean = true,
    val isHidden: Boolean = false
)

data class DeviceItem(
    val id: String,
    val serialNumber: String,
    val productClass: String,
    val manufacturer: String,
    val pppoeUsername: String,
    val customerName: String? = null,
    val ssid: String,
    val rxPower: Double?,
    val lastInform: String?,
    val isOnline: Boolean,
    val tags: List<String> = emptyList(),
    val lat: Double? = null,
    val lng: Double? = null,
    val odpName: String? = null,
    val odpLat: Double? = null,
    val odpLng: Double? = null,
    val onuId: Long? = null,
    val statusLabel: String? = null,
    val macAddress: String? = null,
    val ipAddress: String? = null,
    val oltPon: String? = null,
    val branchName: String? = null,
    val txPower: Double? = null,
    val rxTxPowerFormatted: String? = null,
    val oltId: Long? = null,
    val oltName: String? = null,
    val ponStatus: String? = null,
    val tr069Status: String? = null,
    val managementStatus: String? = null,
    val rxPowerSource: String? = null,
    val txPowerStatus: String? = null,
    val opticalQuality: String? = null,
    val primarySsid: String? = null,
    val ssids: List<WifiSsidItem> = emptyList(),
    val dataSource: String? = null
) {
    val isMapped: Boolean get() = lat != null && lng != null
}

data class OdpOutageAlert(
    val odpName: String,
    val totalModems: Int,
    val offlineModems: Int,
    val affectedUsernames: List<String>
) {
    val isOutage: Boolean get() = totalModems >= 2 && offlineModems == totalModems
}

data class ConnectedClient(
    val hostName: String,
    val ipAddress: String,
    val macAddress: String,
    val rssi: Int? = null,
    val interfaceType: String? = null
)

data class PingDiagResult(
    val state: String,
    val host: String,
    val successCount: Int,
    val failureCount: Int,
    val avgResponseTime: Int?,
    val minResponseTime: Int?,
    val maxResponseTime: Int?
)

data class DeviceTask(
    val id: String,
    val name: String,
    val timestamp: String?,
    val faultCode: String? = null,
    val faultMessage: String? = null,
    val detail: String = ""
) {
    val hasFault: Boolean get() = !faultCode.isNullOrBlank() || !faultMessage.isNullOrBlank()
}

data class WlanInstance(
    val index: Int,
    val label: String,
    var ssid: String,
    var password: String,
    var isEnabled: Boolean,
    var beaconType: String = "WPA/WPA2",
    var isHidden: Boolean = false
)

data class WanItem(
    val instanceIndex: Int,
    val name: String,
    val connectionType: String,
    val username: String,
    val isEnabled: Boolean,
    val ipAddress: String,
    val status: String,
    val vlanId: Int? = null
)

data class WanConfigParams(
    val isNewInstance: Boolean,
    val wanSlot: String = "PPP",
    val wanIndex: Int = 1,
    val connectionType: String = "PPPoE_Routed",
    val username: String = "",
    val password: String = "",
    val vlanEnabled: Boolean = false,
    val vlanId: Int = 0,
    val serviceList: String = "INTERNET",
    val bindLan1: Boolean = true,
    val bindLan2: Boolean = true,
    val bindLan3: Boolean = true,
    val bindLan4: Boolean = true,
    val bindWlan1: Boolean = true,
    val bindWlan2: Boolean = false,
    val bindWlan3: Boolean = false,
    val bindWlan4: Boolean = false,
    val manufacturer: String = "ZTE"
)

data class DeviceDetail(
    val id: String,
    val serialNumber: String,
    val productClass: String,
    val manufacturer: String,
    val lastInform: String?,
    val isOnline: Boolean,
    val statusLabel: String? = null,

    // WiFi
    var ssid24: String,
    var password24: String,
    var ssid5: String,
    var password5: String,
    val has5G: Boolean,
    val wlanList: List<WlanInstance> = emptyList(),
    
    // Optical & Signal
    val rxPower: Double?,
    val txPower: Double?,

    // Modem Condition (GenieACS TR-069)
    val cpuUsage: String? = null,
    val ramUsage: String? = null,
    val temperature: String? = null,
    
    // WAN & Network
    val pppoeUsername: String,
    val customerName: String? = null,
    val wanIp: String,
    val macAddress: String,
    val wanList: List<WanItem> = emptyList(),
    
    // Location & ODP
    val tags: List<String> = emptyList(),
    val lat: Double? = null,
    val lng: Double? = null,
    val odpName: String? = null,
    val odpLat: Double? = null,
    val odpLng: Double? = null,
    
    // Admin Account (Web GUI)
    var adminUser: String = "admin",
    var adminPassword: String = "admin",

    // Connected Clients
    val connectedClients: List<ConnectedClient>,

    // TR-069 IPPingDiagnostics
    val pingResult: PingDiagResult? = null
) {
    val isMapped: Boolean get() = lat != null && lng != null
}
