package com.example.sensors

import android.content.Context
import com.example.model.SavedCalibrationInfo

class SignalCalibrationStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        "signal_lock_rf_calibration",
        Context.MODE_PRIVATE
    )

    fun getCalibration(bssidOrMac: String): SavedCalibrationInfo? {
        val key = normalizeKey(bssidOrMac)
        if (!prefs.contains("${key}_tx1m")) return null
        val tx1m = prefs.getFloat("${key}_tx1m", Float.NaN).toDouble()
        if (tx1m.isNaN()) return null
        val dist = prefs.getFloat("${key}_dist", 1.0f).toDouble()
        val count = prefs.getInt("${key}_samples", 0)
        val ts = prefs.getLong("${key}_ts", 0L)
        return SavedCalibrationInfo(
            bssidOrMac = bssidOrMac.uppercase(),
            calibratedTxPower1m = tx1m,
            knownDistanceMeters = dist,
            sampleCount = count,
            calibratedAtMs = ts
        )
    }

    fun saveCalibration(
        bssidOrMac: String,
        txPower1m: Double,
        knownDistanceMeters: Double,
        sampleCount: Int,
        nowMs: Long = System.currentTimeMillis()
    ): SavedCalibrationInfo {
        val key = normalizeKey(bssidOrMac)
        prefs.edit()
            .putFloat("${key}_tx1m", txPower1m.toFloat())
            .putFloat("${key}_dist", knownDistanceMeters.toFloat())
            .putInt("${key}_samples", sampleCount)
            .putLong("${key}_ts", nowMs)
            .apply()
        return SavedCalibrationInfo(
            bssidOrMac = bssidOrMac.uppercase(),
            calibratedTxPower1m = txPower1m,
            knownDistanceMeters = knownDistanceMeters,
            sampleCount = sampleCount,
            calibratedAtMs = nowMs
        )
    }

    fun clearCalibration(bssidOrMac: String) {
        val key = normalizeKey(bssidOrMac)
        prefs.edit()
            .remove("${key}_tx1m")
            .remove("${key}_dist")
            .remove("${key}_samples")
            .remove("${key}_ts")
            .apply()
    }

    private fun normalizeKey(mac: String): String =
        mac.uppercase().replace(":", "_").replace("-", "_")
}
