package com.example

import com.example.sensors.OuiAndPayloadDecoder
import com.example.sensors.WifiIeChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class OuiAndPayloadDecoderTest {

    @Test
    fun `base64 encode and strict decode handles ascii and rejects noise`() {
        val original = "Ubiquiti-AP-North"
        val encoded = OuiAndPayloadDecoder.encodeBase64(original.toByteArray(StandardCharsets.US_ASCII))
        assertEquals("VWJpcXVpdGktQVAtTm9ydGg=", encoded)
        assertEquals(original, OuiAndPayloadDecoder.tryDecodeBase64ToReadableAscii(encoded))

        // Non-Base64 or random binary bytes should not falsely decode as ASCII
        assertNull(OuiAndPayloadDecoder.tryDecodeBase64ToReadableAscii("not_base64!!"))
        val randomBinaryB64 = OuiAndPayloadDecoder.encodeBase64(byteArrayOf(0x01, 0xFF.toByte(), 0x80.toByte(), 0x12, 0x00, 0xFE.toByte()))
        assertNull(OuiAndPayloadDecoder.tryDecodeBase64ToReadableAscii(randomBinaryB64))
    }

    @Test
    fun `wifi information elements decode WPS manufacturer model Cisco AP name and Base64 vendor blobs`() {
        // Build WPS Vendor IE (221, OUI 00:50:F2, type 0x04) with Manufacturer="TP-Link", Model="Archer AX50", Device="StudioAP"
        fun wpsTlv(tag: Int, value: String): ByteArray {
            val v = value.toByteArray(StandardCharsets.UTF_8)
            return byteArrayOf(
                ((tag ushr 8) and 0xFF).toByte(),
                (tag and 0xFF).toByte(),
                ((v.size ushr 8) and 0xFF).toByte(),
                (v.size and 0xFF).toByte()
            ) + v
        }

        val wpsBytes = byteArrayOf(0x00, 0x50, 0xF2.toByte(), 0x04) +
            wpsTlv(0x1021, "TP-Link") +
            wpsTlv(0x1023, "Archer AX50") +
            wpsTlv(0x1011, "StudioAP")

        // Cisco CCX IE 133: 10 header bytes + AP name "CORP-AP-04"
        val ciscoBytes = ByteArray(10) { 0x00 } + "CORP-AP-04".toByteArray(StandardCharsets.US_ASCII)

        // Custom Vendor IE containing Base64-encoded ASCII string ("LabSensor01")
        val b64Payload = OuiAndPayloadDecoder.encodeBase64("LabSensor01".toByteArray(StandardCharsets.US_ASCII))
        val vendorWithB64 = byteArrayOf(0x24, 0x0A, 0xC4.toByte()) + b64Payload.toByteArray(StandardCharsets.US_ASCII)

        // Base64-encoded SSID itself
        val encodedSsid = OuiAndPayloadDecoder.encodeBase64("HiddenCorp".toByteArray(StandardCharsets.US_ASCII))

        val result = OuiAndPayloadDecoder.decodeWifiInformationElements(
            elements = listOf(
                WifiIeChunk(id = 7, bytes = "US ".toByteArray(StandardCharsets.US_ASCII)),
                WifiIeChunk(id = 221, bytes = wpsBytes),
                WifiIeChunk(id = 133, bytes = ciscoBytes),
                WifiIeChunk(id = 221, bytes = vendorWithB64)
            ),
            reportedSsid = encodedSsid
        )

        assertTrue(result.manufacturerHint?.contains("TP-Link") == true)
        assertTrue(result.manufacturerHint?.contains("Archer AX50") == true)
        assertEquals("CORP-AP-04", result.apOrDeviceNameHint)
        assertTrue(result.asciiStrings.any { it.contains("Country: US") })
        assertTrue(result.asciiStrings.any { it.contains("WPS Mfg: \"TP-Link\"") })
        assertTrue(result.asciiStrings.any { it.contains("Cisco AP Name: \"CORP-AP-04\"") })
        assertTrue(result.base64DecodedStrings.any { it.contains("HiddenCorp") })
        assertTrue(result.base64DecodedStrings.any { it.contains("LabSensor01") })
        assertNotNull(result.rawBlobBase64)
    }

    @Test
    fun `ble raw AD blob extracts local name eddystone url manufacturer ascii and base64`() {
        fun adEntry(type: Int, payload: ByteArray): ByteArray {
            return byteArrayOf((payload.size + 1).toByte(), type.toByte()) + payload
        }

        val nameAd = adEntry(0x09, "OfficeTag".toByteArray(StandardCharsets.UTF_8))

        // Eddystone-URL Service Data (0x16): UUID 0xFEAA (AA FE), frame 0x10, tx -20, scheme 0x03 (https://), "example", 0x08 (.org)
        val eddyPayload = byteArrayOf(0xAA.toByte(), 0xFE.toByte(), 0x10, (-20).toByte(), 0x03) +
            "example".toByteArray(StandardCharsets.US_ASCII) +
            byteArrayOf(0x08)
        val eddyAd = adEntry(0x16, eddyPayload)

        // Manufacturer Data (0xFF): Company 0x0059 (Nordic, 59 00) + Base64 of "TempNode7"
        val b64Node = OuiAndPayloadDecoder.encodeBase64("TempNode7".toByteArray(StandardCharsets.US_ASCII))
        val mfgPayload = byteArrayOf(0x59, 0x00) + b64Node.toByteArray(StandardCharsets.US_ASCII)
        val mfgAd = adEntry(0xFF, mfgPayload)

        val rawAdBytes = nameAd + eddyAd + mfgAd + byteArrayOf(0x00, 0x00)
        val decoded = OuiAndPayloadDecoder.decodeBleRawBlob(rawBytes = rawAdBytes, record = null)

        assertEquals("OfficeTag", decoded.apOrDeviceNameHint)
        assertTrue(decoded.manufacturerHint?.contains("Nordic") == true)
        assertTrue(decoded.asciiStrings.any { it.contains("OfficeTag") })
        assertTrue(decoded.asciiStrings.any { it.contains("https://example.org") })
        assertTrue(decoded.base64DecodedStrings.any { it.contains("TempNode7") })
        assertNotNull(decoded.rawBlobBase64)
    }
}
