package com.genieacs.client.utils

object CustomerFieldSanitizer {

    data class ParsedContact(
        val name: String,
        val phone: String?,
        val whatsapp: String?,
        val address: String,
        val latitude: Double?,
        val longitude: Double?,
        val isAmbiguous: Boolean = false
    )

    /**
     * Membersihkan dan memvalidasi nomor telepon / WhatsApp.
     * Mempertahankan leading zero (misal '081234567890') atau format internasional (+62...).
     * Mengembalikan null jika kosong, hanya '-' atau tidak valid (kurang dari 8 digit).
     */
    fun cleanPhone(phone: String?): String? {
        if (phone.isNullOrBlank()) return null
        val trimmed = phone.trim()
        if (trimmed == "-" || trimmed == "--" || trimmed.equals("null", ignoreCase = true)) {
            return null
        }

        val hasLeadingPlus = trimmed.startsWith("+")
        val digits = trimmed.replace(Regex("[^0-9]"), "")
        if (digits.length < 8) return null

        return when {
            hasLeadingPlus -> "+$digits"
            digits.startsWith("62") && digits.length >= 10 -> "0" + digits.substring(2)
            !digits.startsWith("0") && digits.length >= 9 -> "0$digits"
            else -> digits
        }
    }

    /**
     * Ekstrak nomor telepon dari teks bebas (deskripsi/notes/alamat).
     */
    fun extractPhone(text: String?): String? {
        if (text.isNullOrBlank()) return null

        // Pola dengan label (Telp, Phone, WA, WhatsApp, HP, Kontak)
        val labeledRegex = Regex("""(?:Telp|Phone|WA|WhatsApp|Kontak|No\.?\s*HP|HP)\s*[:=\s]*([0-9+\s\-]{8,20})(?:\s*\||\n|\r|$)""", RegexOption.IGNORE_CASE)
        val match = labeledRegex.find(text)
        if (match != null) {
            val cleaned = cleanPhone(match.groupValues[1])
            if (cleaned != null) return cleaned
        }

        // Pola nomor telepon Indonesia standalone (+62, 62, atau 08)
        val standaloneRegex = Regex("""(?:\b|\D)((?:\+62|62|08)[0-9\s\-]{8,16})(?:\b|\D)""")
        val matchStandalone = standaloneRegex.find(text)
        if (matchStandalone != null) {
            val cleaned = cleanPhone(matchStandalone.groupValues[1])
            if (cleaned != null) return cleaned
        }

        return null
    }

    /**
     * Ekstrak koordinat Latitude & Longitude dari teks bebas.
     */
    fun extractCoordinates(text: String?): Pair<Double?, Double?> {
        if (text.isNullOrBlank()) return Pair(null, null)

        val labeledRegex = Regex("""(?:GPS|Koordinat|Titik(?:\s*koordinat)?|Location)[:\s\[]+([+-]?\d{1,2}\.\d+)[,\s]+([+-]?\d{1,3}\.\d+)[\]]?""", RegexOption.IGNORE_CASE)
        val bracketRegex = Regex("""\[\s*([+-]?\d{1,2}\.\d+)[,\s]+([+-]?\d{1,3}\.\d+)\s*\]""")
        val standaloneRegex = Regex("""(?:\b)([+-]?\d{1,2}\.\d{4,})[,\s]+([+-]?\d{1,3}\.\d{4,})(?:\b)""")

        val match = labeledRegex.find(text) ?: bracketRegex.find(text) ?: standaloneRegex.find(text)
        if (match != null) {
            val lat = match.groupValues[1].toDoubleOrNull()
            val lng = match.groupValues[2].toDoubleOrNull()
            if (lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0) {
                if (Math.abs(lat) > 0.0001 || Math.abs(lng) > 0.0001) {
                    return Pair(lat, lng)
                }
            }
        }

        return Pair(null, null)
    }

    /**
     * Membersihkan teks alamat dari kontaminasi nomor telepon, koordinat GPS, dan tag metadata.
     */
    fun cleanAddress(address: String?): String? {
        if (address.isNullOrBlank()) return null
        var clean = address.trim()
        if (clean == "-" || clean == "--" || clean.equals("null", ignoreCase = true)) {
            return null
        }

        // 1. Bersihkan tag bracket Calon Pelanggan / Objek Jaringan jika seluruh teks tercopy
        val bracketMatch = Regex("""\[(?:Calon Pelanggan|Objek Jaringan):.*?Alamat:\s*(.+?)(?:\||\])""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(clean)
        clean = if (bracketMatch != null) {
            bracketMatch.groupValues[1]
        } else {
            clean.replace(Regex("""\[(?:Calon Pelanggan|Objek Jaringan):.*?\]""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
        }

        // 2. Bersihkan pola koordinat dalam kurung siku, misal "[Titik: -6.xxx, 106.xxx]"
        clean = clean.replace(Regex("""\[(?:Titik|Koordinat|GPS):[^\]]+\]""", RegexOption.IGNORE_CASE), "")

        // 3. Bersihkan pasangan koordinat desimal numeric (minimal 3 digit desimal)
        clean = clean.replace(Regex("""(?:GPS|Koordinat|Titik(?:\s*koordinat)?|Titik|Location)?[:\s]*[+-]?\d{1,2}\.\d{3,}[,\s]+[+-]?\d{1,3}\.\d{3,}""", RegexOption.IGNORE_CASE), "")

        // 4. Bersihkan nomor telepon dengan label atau format nomor HP Indonesia
        clean = clean.replace(Regex("""(?:Telp|Phone|WA|WhatsApp|Kontak|No\.?\s*HP|HP)\s*[:=\s]*[0-9+\s\-]{8,20}""", RegexOption.IGNORE_CASE), "")
        clean = clean.replace(Regex("""(?:\b|\D)(?:\+62|62|08)[0-9]{8,13}(?:\b|\D)"""), " ")

        // 5. Bersihkan kata kunci koordinat yang berdiri sendiri (JANGAN hapus kata 'titik' biasa seperti 'titik kumpul')
        clean = clean.replace(Regex("""\b(?:titik\s+koordinat|titik\s+lokasi|titik\s+gps|titik\s+acuan\s+gps|koordinat\s+gps)\b""", RegexOption.IGNORE_CASE), "")
        clean = clean.replace(Regex("""\b(?:titik|koordinat|gps)\s*[:=]\s*""", RegexOption.IGNORE_CASE), "")

        // 6. Bersihkan prefix label alamat jika tersisa di awal
        clean = clean.replace(Regex("""^(?:Alamat|Address|Lokasi)\s*[:=-]\s*""", RegexOption.IGNORE_CASE), "")

        // 7. Bersihkan delimiter dangling dan spasi berlebih
        clean = clean.replace(Regex("""\s*\|\s*"""), " - ")
        clean = clean.replace(Regex("""\s+-\s+"""), " - ")
        clean = clean.replace(Regex("""\s+"""), " ")
        clean = clean.trim { it <= ' ' || it == '|' || it == '-' || it == ',' || it == ':' || it == ';' }

        return clean.ifBlank { null }
    }

    /**
     * Memisahkan dan merapikan data kontak:
     * - Nomor WhatsApp/telepon murni (termasuk leading zero, tanpa '-')
     * - Alamat bersih dari nomor telepon dan koordinat
     * - Latitude dan Longitude terpisah
     */
    fun sanitize(
        name: String? = null,
        phone: String? = null,
        address: String? = null,
        notesOrDesc: String? = null,
        latitude: Double? = null,
        longitude: Double? = null
    ): ParsedContact {
        // 1. Ekstrak nama bersih
        var cleanName = name?.trim().orEmpty()
        if (cleanName.isBlank() || cleanName == "-" || cleanName.equals("Pelanggan Baru", ignoreCase = true) || cleanName.equals("Pelanggan", ignoreCase = true)) {
            val bracketMatch = Regex("""\[Calon Pelanggan:\s*(.+?)\s*\|""", RegexOption.IGNORE_CASE).find(notesOrDesc.orEmpty())
            if (bracketMatch != null) {
                cleanName = bracketMatch.groupValues[1].trim()
            }
        }
        if (cleanName.isBlank() || cleanName == "-") {
            cleanName = "Pelanggan Baru"
        }

        // 2. Ekstrak telepon/WhatsApp bersih
        var cleanPhone = cleanPhone(phone)
        if (cleanPhone == null) {
            cleanPhone = extractPhone(address) ?: extractPhone(notesOrDesc)
        }

        // 3. Ekstrak koordinat jika belum tersedia
        var lat = latitude
        var lng = longitude
        if (lat == null || lng == null) {
            val (cLat, cLng) = extractCoordinates(address)
            if (cLat != null && cLng != null) {
                lat = cLat
                lng = cLng
            } else if (!notesOrDesc.isNullOrBlank()) {
                val (nLat, nLng) = extractCoordinates(notesOrDesc)
                if (nLat != null && nLng != null) {
                    lat = nLat
                    lng = nLng
                }
            }
        }

        // 4. Bersihkan alamat
        var cleanAddr = cleanAddress(address)
        if (cleanAddr == null && !notesOrDesc.isNullOrBlank()) {
            val addrMatch = Regex("""(?:Alamat|Address|Lokasi):\s*([^|\n\r]+?)(?:\s*\||\n|\r|$)""", RegexOption.IGNORE_CASE).find(notesOrDesc)
            if (addrMatch != null) {
                cleanAddr = cleanAddress(addrMatch.groupValues[1])
            }
        }

        // 5. Cek ambiguitas (lebih dari 1 nomor telepon kandidat berbeda tanpa penentu jelas)
        var isAmbiguous = false
        if (phone.isNullOrBlank()) {
            val candidateRegex = Regex("""(?:\b|\D)((?:\+62|62|08)[0-9]{8,13})(?:\b|\D)""")
            val allMatches = candidateRegex.findAll("${address.orEmpty()} ${notesOrDesc.orEmpty()}").mapNotNull {
                cleanPhone(it.groupValues[1])
            }.toSet()
            if (allMatches.size > 1) {
                isAmbiguous = true
            }
        }

        return ParsedContact(
            name = cleanName,
            phone = cleanPhone,
            whatsapp = cleanPhone,
            address = cleanAddr ?: "Alamat belum tercatat",
            latitude = lat,
            longitude = lng,
            isAmbiguous = isAmbiguous
        )
    }

    /**
     * Overload helper untuk mengekstrak dan membersihkan data pelanggan langsung dari DsBillingWorkOrder.
     */
    fun sanitize(wo: com.genieacs.client.data.model.DsBillingWorkOrder): ParsedContact {
        val cust = wo.customer
        val initialName = cust?.name ?: run {
            val t = wo.title.orEmpty()
            when {
                t.startsWith("PSB:", ignoreCase = true) -> t.substringAfter("PSB:").trim()
                t.startsWith("Instalasi:", ignoreCase = true) -> t.substringAfter("Instalasi:").trim()
                else -> t.trim().ifEmpty { "Pelanggan Baru" }
            }
        }
        val initialPhone = cust?.phone?.takeIf { it.isNotBlank() } ?: cust?.whatsapp
        val initialAddress = cust?.address?.takeIf { it.isNotBlank() }
        val notesOrDesc = "${wo.description.orEmpty()} \n ${wo.notes.orEmpty()}"
        val initialLat = wo.latitude ?: wo.ticket?.latitude ?: cust?.latitude
        val initialLng = wo.longitude ?: wo.ticket?.longitude ?: cust?.longitude

        return sanitize(
            name = initialName,
            phone = initialPhone,
            address = initialAddress,
            notesOrDesc = notesOrDesc,
            latitude = initialLat,
            longitude = initialLng
        )
    }
}
