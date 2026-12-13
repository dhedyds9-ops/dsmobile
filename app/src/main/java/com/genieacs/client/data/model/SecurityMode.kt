package com.genieacs.client.data.model

/**
 * SSOT kanonik mode keamanan Wi-Fi yang dipertukarkan antara backend dsBilling dan aplikasi.
 * Nilai kanonik: OPEN | WPA | WPA2 | WPA_WPA2
 */
object SecurityMode {
    const val OPEN = "OPEN"
    const val WPA = "WPA"
    const val WPA2 = "WPA2"
    const val WPA_WPA2 = "WPA_WPA2"

    /**
     * Normalisasi nilai apapun (kanonik maupun legacy seperti "WPA/WPA2-PSK", "Open",
     * "WPA2-PSK", "WPAand11i", "11i", "None", "Basic") menjadi token kanonik.
     */
    fun canonical(raw: String?): String {
        val u = raw?.trim()?.uppercase().orEmpty()
        return when {
            u.isEmpty() -> WPA_WPA2
            u == OPEN || u == "NONE" || u == "BASIC" || u.contains("OPEN") -> OPEN
            u == WPA -> WPA
            u == WPA2 || u == "11I" -> WPA2
            u == WPA_WPA2 || u == "WPAAND11I" -> WPA_WPA2
            u.contains("WPA/") || u.contains("MIXED") -> WPA_WPA2
            u.contains("WPA2") -> WPA2
            u.contains("WPA") -> WPA
            else -> WPA_WPA2
        }
    }
}
