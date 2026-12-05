package com.example.sensors

import android.bluetooth.le.ScanRecord
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.UUID

data class WifiIeChunk(
    val id: Int,
    val idExt: Int = 0,
    val bytes: ByteArray
)

data class DecodedRfBlobResult(
    val apOrDeviceNameHint: String? = null,
    val manufacturerHint: String? = null,
    val payloadHint: String? = null,
    val asciiStrings: List<String> = emptyList(),
    val base64DecodedStrings: List<String> = emptyList(),
    val rawBlobBase64: String? = null
)

object OuiAndPayloadDecoder {

    private val ouiMap = mapOf(
        // Enterprise & Consumer Networking
        "00:1A:1E" to "Aruba / HPE",
        "24:DE:C6" to "Aruba / HPE",
        "9C:1C:12" to "Aruba / HPE",
        "00:0B:86" to "Aruba / HPE",
        "00:18:0A" to "Cisco Meraki",
        "0C:8D:DB" to "Cisco Meraki",
        "88:15:44" to "Cisco Meraki",
        "00:1B:D5" to "Cisco Systems",
        "00:26:CB" to "Cisco Systems",
        "F4:CF:E2" to "Cisco Systems",
        "00:40:96" to "Cisco / Aironet",
        "00:0B:85" to "Cisco Systems",
        "04:18:D6" to "Ubiquiti UniFi",
        "18:E8:29" to "Ubiquiti UniFi",
        "24:5A:4C" to "Ubiquiti UniFi",
        "68:D7:9A" to "Ubiquiti UniFi",
        "74:83:C2" to "Ubiquiti UniFi",
        "78:8A:20" to "Ubiquiti UniFi",
        "B4:FB:E4" to "Ubiquiti UniFi",
        "DC:9F:DB" to "Ubiquiti UniFi",
        "E0:63:DA" to "Ubiquiti UniFi",
        "F0:9F:C2" to "Ubiquiti UniFi",
        "FC:EC:DA" to "Ubiquiti UniFi",
        "00:15:6D" to "Ubiquiti Networks",
        "14:CC:20" to "TP-Link",
        "50:C7:BF" to "TP-Link",
        "60:32:B1" to "TP-Link",
        "98:DA:C4" to "TP-Link",
        "B0:95:75" to "TP-Link",
        "C0:06:C3" to "TP-Link",
        "D8:07:B6" to "TP-Link",
        "E8:48:B8" to "TP-Link",
        "00:14:6C" to "Netgear",
        "28:C6:8E" to "Netgear",
        "9C:3D:CF" to "Netgear",
        "A4:2B:8C" to "Netgear",
        "E4:F4:C6" to "Netgear",
        "04:92:26" to "ASUS",
        "1C:87:2C" to "ASUS",
        "2C:FD:A1" to "ASUS",
        "38:D5:47" to "ASUS",
        "50:46:5D" to "ASUS",
        "AC:9E:17" to "ASUS",
        "00:1A:11" to "Google / Nest",
        "3C:5A:B4" to "Google / Nest",
        "54:60:09" to "Google / Nest",
        "94:EB:2C" to "Google / Nest",
        "F4:F5:D8" to "Google / Nest",
        "F4:F5:E8" to "Google / Nest",
        "DA:A1:19" to "Google Inc.",
        "1C:3B:F3" to "Amazon / Eero",
        "44:65:0D" to "Amazon / Eero",
        "68:54:FD" to "Amazon / Eero",
        "74:C2:46" to "Amazon / Eero",
        "FC:65:DE" to "Amazon / Eero",
        "00:25:9C" to "Linksys / Belkin",
        "14:91:82" to "Linksys / Belkin",
        "C0:56:27" to "Linksys / Belkin",
        // Consumer / Mobile / IoT
        "00:17:F2" to "Apple Inc.",
        "28:CF:E9" to "Apple Inc.",
        "3C:15:C2" to "Apple Inc.",
        "A4:83:E7" to "Apple Inc.",
        "F0:18:98" to "Apple Inc.",
        "00:16:32" to "Samsung",
        "34:23:BA" to "Samsung",
        "8C:77:12" to "Samsung",
        "B8:27:EB" to "Raspberry Pi",
        "DC:A6:32" to "Raspberry Pi",
        "E4:5F:01" to "Raspberry Pi",
        "18:FE:34" to "Espressif (ESP8266/IoT)",
        "24:0A:C4" to "Espressif (ESP32/IoT)",
        "24:6F:28" to "Espressif (ESP32/IoT)",
        "30:AE:A4" to "Espressif (ESP32/IoT)",
        "3C:71:BF" to "Espressif (ESP32/IoT)",
        "84:CC:A8" to "Espressif (ESP32/IoT)",
        "A4:CF:12" to "Espressif (ESP32/IoT)",
        "EC:FA:BC" to "Espressif (ESP32/IoT)",
        "00:1E:C0" to "Microchip / IoT",
        "D8:F1:5B" to "Espressif / Tuya IoT",
        "54:2A:1B" to "Sonos",
        "78:28:CA" to "Sonos",
        "94:9F:3E" to "Sonos",
        "B8:E9:37" to "Sonos",
        "00:0E:58" to "Sonos",
        "B0:A7:37" to "Roku",
        "D8:31:34" to "Roku",
        // Protocol / Silicon OUIs seen in 802.11 Vendor IEs
        "00:50:F2" to "Microsoft (WPA/WMM/WPS)",
        "50:6F:9A" to "Wi-Fi Alliance",
        "00:90:4C" to "Epigram / Broadcom",
        "00:10:18" to "Broadcom Corp.",
        "00:03:7F" to "Atheros / Qualcomm",
        "8C:FD:F0" to "Qualcomm",
        "00:0C:E7" to "MediaTek"
    )

    private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun lookupOuiVendor(mac: String): String? {
        val clean = mac.uppercase().trim()
        if (clean.length < 8) return null
        val prefix = clean.substring(0, 8)
        return ouiMap[prefix]
    }

    fun encodeBase64(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val hasB1 = i + 1 < bytes.size
            val hasB2 = i + 2 < bytes.size
            val b1 = if (hasB1) (bytes[i + 1].toInt() and 0xFF) else 0
            val b2 = if (hasB2) (bytes[i + 2].toInt() and 0xFF) else 0

            val triple = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(B64_ALPHABET[(triple ushr 18) and 0x3F])
            sb.append(B64_ALPHABET[(triple ushr 12) and 0x3F])
            sb.append(if (hasB1) B64_ALPHABET[(triple ushr 6) and 0x3F] else '=')
            sb.append(if (hasB2) B64_ALPHABET[triple and 0x3F] else '=')
            i += 3
        }
        return sb.toString()
    }

    fun decodeBase64Strict(input: String): ByteArray? {
        val clean = input.trim()
        if (clean.length < 4 || clean.length % 4 != 0) return null
        var padding = 0
        if (clean.endsWith("==")) padding = 2
        else if (clean.endsWith("=")) padding = 1

        val out = ByteArray((clean.length / 4) * 3 - padding)
        var outIdx = 0
        var i = 0
        while (i < clean.length) {
            val c0 = B64_ALPHABET.indexOf(clean[i])
            val c1 = B64_ALPHABET.indexOf(clean[i + 1])
            val ch2 = clean[i + 2]
            val ch3 = clean[i + 3]
            val c2 = if (ch2 == '=') 0 else B64_ALPHABET.indexOf(ch2)
            val c3 = if (ch3 == '=') 0 else B64_ALPHABET.indexOf(ch3)

            if (c0 < 0 || c1 < 0) return null
            if (ch2 != '=' && c2 < 0) return null
            if (ch3 != '=' && c3 < 0) return null
            if (ch2 == '=' && ch3 != '=') return null
            if ((ch2 == '=' || ch3 == '=') && i + 4 < clean.length) return null

            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            if (outIdx < out.size) out[outIdx++] = ((triple ushr 16) and 0xFF).toByte()
            if (ch2 != '=' && outIdx < out.size) out[outIdx++] = ((triple ushr 8) and 0xFF).toByte()
            if (ch3 != '=' && outIdx < out.size) out[outIdx++] = (triple and 0xFF).toByte()
            i += 4
        }
        return out
    }

    fun tryDecodeBase64ToReadableAscii(candidate: String): String? {
        val trimmed = candidate.trim()
        if (trimmed.length < 8 || trimmed.length % 4 != 0) return null
        val decoded = decodeBase64Strict(trimmed) ?: return null
        if (decoded.size < 3) return null

        var printableCount = 0
        var alphaNumCount = 0
        for (b in decoded) {
            val v = b.toInt() and 0xFF
            if (v in 0x20..0x7E) {
                printableCount++
                if (v in 'A'.code..'Z'.code || v in 'a'.code..'z'.code || v in '0'.code..'9'.code) {
                    alphaNumCount++
                }
            }
        }
        val ratio = printableCount.toDouble() / decoded.size.toDouble()
        if (ratio < 0.90 || alphaNumCount < 3) return null

        val text = String(decoded, StandardCharsets.US_ASCII).trim()
        if (text == trimmed || text.length < 3) return null
        return text
    }

    fun extractAsciiRuns(bytes: ByteArray, minLength: Int = 4): List<String> {
        if (bytes.isEmpty()) return emptyList()
        val runs = mutableListOf<String>()
        val current = StringBuilder()

        fun flush() {
            if (current.length >= minLength) {
                val str = current.toString().trim()
                val alphaNums = str.count { it.isLetterOrDigit() }
                if (str.length >= minLength && alphaNums >= 2) {
                    runs += str
                }
            }
            current.clear()
        }

        for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v in 0x20..0x7E) {
                current.append(v.toChar())
            } else {
                flush()
            }
        }
        flush()
        return runs.distinct()
    }

    fun extractEmbeddedBase64Strings(asciiRuns: List<String>): List<String> {
        val decoded = mutableListOf<String>()
        val b64TokenRegex = Regex("[A-Za-z0-9+/]{8,}={0,2}")
        for (run in asciiRuns) {
            for (match in b64TokenRegex.findAll(run)) {
                val token = match.value
                val text = tryDecodeBase64ToReadableAscii(token)
                if (text != null) {
                    decoded += "$token → \"$text\""
                }
            }
        }
        return decoded.distinct()
    }

    fun decodeWifiInformationElements(
        elements: List<WifiIeChunk>,
        reportedSsid: String? = null
    ): DecodedRfBlobResult {
        val asciiSet = linkedSetOf<String>()
        val base64Set = linkedSetOf<String>()
        var mfgHint: String? = null
        var modelHint: String? = null
        var nameHint: String? = null
        val vendorOuiNames = linkedSetOf<String>()
        val rawConcat = ArrayList<Byte>()

        reportedSsid?.trim()?.takeIf { it.isNotEmpty() }?.let { ssid ->
            tryDecodeBase64ToReadableAscii(ssid)?.let { decoded ->
                base64Set += "SSID ($ssid → \"$decoded\")"
                if (nameHint == null) nameHint = decoded
            }
        }

        for (ie in elements) {
            when (ie.id) {
                0 -> { // Raw SSID IE
                    if (ie.bytes.isNotEmpty() && ie.bytes.any { it.toInt() != 0 }) {
                        val rawSsidStr = String(ie.bytes, StandardCharsets.UTF_8)
                            .trim { it <= ' ' || it == '\u0000' }
                        if (rawSsidStr.length >= 2) {
                            asciiSet += "IE0 SSID: \"$rawSsidStr\""
                            tryDecodeBase64ToReadableAscii(rawSsidStr)?.let { decoded ->
                                base64Set += "IE0 SSID ($rawSsidStr → \"$decoded\")"
                                if (nameHint == null) nameHint = decoded
                            }
                        }
                    }
                }

                7 -> { // Country IE
                    if (ie.bytes.size >= 2) {
                        val country = String(ie.bytes, 0, 2, StandardCharsets.US_ASCII)
                            .filter { it.isLetter() }
                        if (country.length == 2) {
                            asciiSet += "Country: $country"
                        }
                    }
                }

                133 -> { // Cisco CCX AP Name IE
                    if (ie.bytes.size >= 11) {
                        val maxLen = minOf(16, ie.bytes.size - 10)
                        val apName = String(ie.bytes, 10, maxLen, StandardCharsets.US_ASCII)
                            .trim { it <= ' ' || it == '\u0000' }
                        if (apName.length >= 2 && apName.all { it.code in 0x20..0x7E }) {
                            nameHint = apName
                            asciiSet += "Cisco AP Name: \"$apName\""
                            if (mfgHint == null) mfgHint = "Cisco Aironet"
                        }
                    }
                }

                221 -> { // Vendor Specific IE (0xDD)
                    if (ie.bytes.size >= 3) {
                        rawConcat.add(0xDD.toByte())
                        rawConcat.add(ie.bytes.size.coerceAtMost(255).toByte())
                        ie.bytes.forEach { rawConcat.add(it) }

                        val oui = String.format(
                            "%02X:%02X:%02X",
                            ie.bytes[0].toInt() and 0xFF,
                            ie.bytes[1].toInt() and 0xFF,
                            ie.bytes[2].toInt() and 0xFF
                        )
                        val ouiVendor = ouiMap[oui]
                        if (ouiVendor != null && oui !in listOf("00:50:F2", "50:6F:9A")) {
                            vendorOuiNames += ouiVendor
                        } else if (ouiVendor == null) {
                            vendorOuiNames += "Vendor OUI $oui"
                        }

                        // Check Microsoft WPS IE: 00:50:F2 type 0x04
                        if (oui == "00:50:F2" && ie.bytes.size >= 5 && (ie.bytes[3].toInt() and 0xFF) == 0x04) {
                            val wps = parseWpsTlv(ie.bytes, offset = 4)
                            wps.manufacturer?.let {
                                mfgHint = it
                                asciiSet += "WPS Mfg: \"$it\""
                            }
                            wps.modelName?.let {
                                modelHint = it
                                asciiSet += "WPS Model: \"$it\""
                            }
                            wps.deviceName?.let {
                                nameHint = it
                                asciiSet += "WPS Device: \"$it\""
                            }
                        } else {
                            val payloadOnly = ie.bytes.copyOfRange(3, ie.bytes.size)
                            val runs = extractAsciiRuns(payloadOnly, minLength = 4)
                            runs.forEach { run ->
                                asciiSet += "Vendor($oui): \"$run\""
                            }
                            extractEmbeddedBase64Strings(runs).forEach { b64 ->
                                base64Set += b64
                            }
                        }
                    }
                }
            }
        }

        val combinedMfg = listOfNotNull(
            mfgHint,
            modelHint?.takeIf { mfgHint == null || !it.equals(mfgHint, ignoreCase = true) },
            vendorOuiNames.firstOrNull()?.takeIf { mfgHint == null }
        ).joinToString(" • ").ifBlank { null }

        val rawBlobB64 = if (rawConcat.isNotEmpty()) {
            val trimmedBytes = rawConcat.take(96).toByteArray()
            encodeBase64(trimmedBytes)
        } else {
            null
        }

        return DecodedRfBlobResult(
            apOrDeviceNameHint = nameHint,
            manufacturerHint = combinedMfg,
            payloadHint = listOfNotNull(
                nameHint?.let { "AP/Device: $it" },
                combinedMfg?.let { "IE Mfg: $it" }
            ).joinToString(" | ").ifBlank { null },
            asciiStrings = asciiSet.take(8),
            base64DecodedStrings = base64Set.take(6),
            rawBlobBase64 = rawBlobB64
        )
    }

    private data class WpsInfo(
        val manufacturer: String? = null,
        val modelName: String? = null,
        val deviceName: String? = null
    )

    private fun parseWpsTlv(bytes: ByteArray, offset: Int): WpsInfo {
        var mfg: String? = null
        var model: String? = null
        var dev: String? = null
        var pos = offset
        while (pos + 4 <= bytes.size) {
            val tag = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
            val len = ((bytes[pos + 2].toInt() and 0xFF) shl 8) or (bytes[pos + 3].toInt() and 0xFF)
            pos += 4
            if (len < 0 || pos + len > bytes.size) break
            val valueStr = String(bytes, pos, len, StandardCharsets.UTF_8)
                .trim { it <= ' ' || it == '\u0000' }
            if (valueStr.isNotEmpty() && valueStr.all { it.code in 0x20..0x7E }) {
                when (tag) {
                    0x1021 -> mfg = valueStr
                    0x1023 -> model = valueStr
                    0x1011 -> dev = valueStr
                }
            }
            pos += len
        }
        return WpsInfo(mfg, model, dev)
    }

    fun decodeBleRawBlob(rawBytes: ByteArray?, record: ScanRecord?): DecodedRfBlobResult {
        val asciiSet = linkedSetOf<String>()
        val base64Set = linkedSetOf<String>()
        var nameHint: String? = null
        var mfgHint: String? = null
        var payloadHint = decodeBlePayloadHint(record)

        var usedBytesLen = 0
        if (rawBytes != null && rawBytes.isNotEmpty()) {
            var pos = 0
            while (pos < rawBytes.size) {
                val len = rawBytes[pos].toInt() and 0xFF
                if (len == 0) break
                val end = pos + 1 + len
                if (end > rawBytes.size) break
                usedBytesLen = end
                if (len >= 1) {
                    val adType = rawBytes[pos + 1].toInt() and 0xFF
                    val data = rawBytes.copyOfRange(pos + 2, end)
                    when (adType) {
                        0x08, 0x09 -> { // Shortened / Complete Local Name
                            val localName = String(data, StandardCharsets.UTF_8)
                                .trim { it <= ' ' || it == '\u0000' }
                            if (localName.isNotEmpty()) {
                                nameHint = localName
                                asciiSet += "Local Name: \"$localName\""
                                tryDecodeBase64ToReadableAscii(localName)?.let { dec ->
                                    base64Set += "Name ($localName → \"$dec\")"
                                }
                            }
                        }

                        0x24 -> { // URI AD type
                            val uriText = decodeAdUri(data)
                            if (uriText != null) {
                                asciiSet += "URI: $uriText"
                                if (payloadHint == null) payloadHint = "BLE URI: $uriText"
                            }
                        }

                        0x16 -> { // 16-bit Service Data
                            if (data.size >= 2) {
                                val uuid16 = ((data[1].toInt() and 0xFF) shl 8) or (data[0].toInt() and 0xFF)
                                val svcPayload = data.copyOfRange(2, data.size)
                                if (uuid16 == 0xFEAA && svcPayload.isNotEmpty() && (svcPayload[0].toInt() and 0xFF) == 0x10) {
                                    val url = decodeEddystoneUrl(svcPayload)
                                    if (url != null) {
                                        asciiSet += "Eddystone URL: $url"
                                        payloadHint = "Eddystone-URL ($url)"
                                    }
                                } else {
                                    val runs = extractAsciiRuns(svcPayload, minLength = 4)
                                    val hexUuid = String.format("0x%04X", uuid16)
                                    runs.forEach { asciiSet += "Svc($hexUuid): \"$it\"" }
                                    extractEmbeddedBase64Strings(runs).forEach { base64Set += it }
                                }
                            }
                        }

                        0xFF -> { // Manufacturer Specific Data
                            if (data.size >= 2) {
                                val companyId = ((data[1].toInt() and 0xFF) shl 8) or (data[0].toInt() and 0xFF)
                                val companyHex = String.format("0x%04X", companyId)
                                val companyName = lookupBleCompanyName(companyId)
                                if (mfgHint == null && companyName != null) {
                                    mfgHint = "$companyName ($companyHex)"
                                }
                                val mfgPayload = data.copyOfRange(2, data.size)
                                val runs = extractAsciiRuns(mfgPayload, minLength = 4)
                                runs.forEach { asciiSet += "Mfg($companyHex): \"$it\"" }
                                extractEmbeddedBase64Strings(runs).forEach { base64Set += it }
                            }
                        }
                    }
                }
                pos = end
            }
        }

        // Fallback check on ScanRecord parsed maps if rawBytes were absent
        if (rawBytes == null && record != null) {
            record.deviceName?.takeIf { it.isNotBlank() }?.let {
                nameHint = it
                asciiSet += "Local Name: \"$it\""
            }
            val mfgData = record.manufacturerSpecificData
            if (mfgData != null && mfgData.size() > 0) {
                for (i in 0 until mfgData.size()) {
                    val companyId = mfgData.keyAt(i)
                    val payload = mfgData.valueAt(i) ?: continue
                    val runs = extractAsciiRuns(payload, minLength = 4)
                    val hexId = String.format("0x%04X", companyId)
                    runs.forEach { asciiSet += "Mfg($hexId): \"$it\"" }
                    extractEmbeddedBase64Strings(runs).forEach { base64Set += it }
                }
            }
        }

        val effectiveRaw = if (rawBytes != null && usedBytesLen > 0) {
            rawBytes.copyOfRange(0, usedBytesLen)
        } else {
            rawBytes?.takeIf { it.isNotEmpty() }
        }

        return DecodedRfBlobResult(
            apOrDeviceNameHint = nameHint,
            manufacturerHint = mfgHint,
            payloadHint = payloadHint,
            asciiStrings = asciiSet.take(8),
            base64DecodedStrings = base64Set.take(6),
            rawBlobBase64 = effectiveRaw?.let { encodeBase64(it) }
        )
    }

    fun lookupBleCompanyName(companyId: Int): String? = when (companyId) {
        0x004C -> "Apple Inc."
        0x0006 -> "Microsoft"
        0x00E0 -> "Google"
        0x0075 -> "Samsung"
        0x0059 -> "Nordic Semiconductor"
        0x0087 -> "Garmin"
        0x000D -> "Texas Instruments"
        0x0157 -> "Anhui Huami / Zepp"
        0x02D5 -> "Tile / Life360"
        0x038F -> "Xiaomi"
        0x00D2 -> "Dialog Semiconductor"
        0x0969 -> "SwitchBot / Woan"
        0x0499 -> "Ruuvi Innovations"
        0x0131 -> "Cypress / Infineon"
        else -> null
    }

    private fun decodeAdUri(data: ByteArray): String? {
        if (data.size < 2) return null
        val prefix = when (data[0].toInt() and 0xFF) {
            0x16 -> "http://"
            0x17 -> "https://"
            else -> ""
        }
        val body = String(data, 1, data.size - 1, StandardCharsets.UTF_8).trim()
        return if (body.length >= 3) "$prefix$body" else null
    }

    private fun decodeEddystoneUrl(payload: ByteArray): String? {
        if (payload.size < 3) return null
        val scheme = when (payload[2].toInt() and 0xFF) {
            0x00 -> "http://www."
            0x01 -> "https://www."
            0x02 -> "http://"
            0x03 -> "https://"
            else -> return null
        }
        val sb = StringBuilder(scheme)
        val expansions = arrayOf(
            ".com/", ".org/", ".edu/", ".net/", ".info/", ".biz/", ".gov/",
            ".com", ".org", ".edu", ".net", ".info", ".biz", ".gov"
        )
        for (i in 3 until payload.size) {
            val code = payload[i].toInt() and 0xFF
            if (code in 0..13) {
                sb.append(expansions[code])
            } else if (code in 0x20..0x7E) {
                sb.append(code.toChar())
            }
        }
        return sb.toString().takeIf { it.length > scheme.length + 2 }
    }

    fun decodeBlePayloadHint(record: ScanRecord?): String? {
        val mfgData = record?.manufacturerSpecificData ?: return null
        if (mfgData.size() == 0) return null
        val companyId = mfgData.keyAt(0)
        val payload = mfgData.valueAt(0) ?: return null

        return when (companyId) {
            0x004C -> decodeAppleContinuity(payload)
            0x0006 -> if (payload.isNotEmpty()) "Microsoft CDP / Swift Pair Beacon" else null
            0x00E0 -> "Google Nearby / Fast Pair Frame"
            0x0075 -> "Samsung Continuity / SmartThings BLE"
            0x02D5 -> "Tile / Life360 Tracker Advertisement"
            else -> null
        }
    }

    private fun decodeAppleContinuity(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        val type = payload[0].toInt() and 0xFF
        return when (type) {
            0x02 -> {
                if (payload.size >= 23 && (payload[1].toInt() and 0xFF) == 0x15) {
                    val uuidBytes = ByteBuffer.wrap(payload, 2, 16)
                    val uuid = UUID(uuidBytes.long, uuidBytes.long)
                    val major = ((payload[18].toInt() and 0xFF) shl 8) or (payload[19].toInt() and 0xFF)
                    val minor = ((payload[20].toInt() and 0xFF) shl 8) or (payload[21].toInt() and 0xFF)
                    "iBeacon (UUID ${uuid.toString().take(8)}…, Maj $major, Min $minor)"
                } else {
                    "Apple iBeacon Frame"
                }
            }
            0x05 -> "Apple AirDrop Discovery"
            0x07 -> "Apple AirPods / Beats Proximity Pairing"
            0x09 -> "Apple AirPlay Target Advertisement"
            0x0C -> "Apple Handoff Continuity"
            0x10 -> "Apple Nearby Info (iPhone / iPad / Mac)"
            0x12 -> "Apple Find My / AirTag Network Beacon"
            else -> String.format("Apple Continuity Frame (0x%02X)", type)
        }
    }
}
