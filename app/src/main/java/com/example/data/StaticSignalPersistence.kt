package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.model.ScannedSignal
import com.example.model.SignalMobilityStatus
import com.example.model.SignalType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "persisted_static_signals")
data class PersistedStaticSignalEntity(
    @androidx.room.PrimaryKey val id: String,
    val name: String,
    val bssidOrMac: String,
    val signalType: String,
    val frequencyMhz: Int?,
    val bandLabel: String,
    val detailLabel: String,
    val lastRssiDbm: Int,
    val smoothedRssiDbm: Double,
    val estimatedDistanceMeters: Double,
    val estimatedBearingDeg: Float?,
    val bearingResolved: Boolean,
    val bearingSectorCount: Int,
    val mobilityConfidence: Int,
    val mobilityReason: String,
    val ouiVendor: String?,
    val manufacturerLabel: String?,
    val macAddressType: String,
    val wifiStandardLabel: String?,
    val channelNumber: Int?,
    val channelWidthLabel: String?,
    val decodedManufacturerHint: String?,
    val decodedApOrDeviceNameHint: String?,
    val decodedAsciiJoined: String,
    val decodedBase64Joined: String,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val observationCount: Int
)

@Dao
interface StaticSignalDao {
    @Query("SELECT * FROM persisted_static_signals ORDER BY lastSeenMs DESC")
    fun observeAll(): Flow<List<PersistedStaticSignalEntity>>

    @Query("SELECT * FROM persisted_static_signals ORDER BY lastSeenMs DESC")
    suspend fun getAll(): List<PersistedStaticSignalEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<PersistedStaticSignalEntity>)

    @Query("DELETE FROM persisted_static_signals WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM persisted_static_signals")
    suspend fun clearAll()
}

@Database(
    entities = [PersistedStaticSignalEntity::class],
    version = 1,
    exportSchema = false
)
abstract class SignalLockDatabase : RoomDatabase() {
    abstract fun staticSignalDao(): StaticSignalDao

    companion object {
        @Volatile
        private var INSTANCE: SignalLockDatabase? = null

        fun getInstance(context: Context): SignalLockDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SignalLockDatabase::class.java,
                    "signal_lock_awareness.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

class StaticSignalRepository(private val dao: StaticSignalDao) {

    fun observePersistedStaticSignals(): Flow<List<ScannedSignal>> {
        return dao.observeAll().map { entities -> entities.map { it.toScannedSignal() } }
    }

    suspend fun loadPersistedStaticSignals(): List<ScannedSignal> {
        return dao.getAll().map { it.toScannedSignal() }
    }

    suspend fun saveStaticSignals(signals: List<ScannedSignal>) {
        if (signals.isEmpty()) return
        dao.upsertAll(signals.map { it.toEntity() })
    }

    suspend fun removeSignal(id: String) {
        dao.deleteById(id)
    }

    suspend fun clearAll() {
        dao.clearAll()
    }

    private fun ScannedSignal.toEntity(): PersistedStaticSignalEntity = PersistedStaticSignalEntity(
        id = id,
        name = name,
        bssidOrMac = bssidOrMac,
        signalType = type.name,
        frequencyMhz = frequencyMhz,
        bandLabel = bandLabel,
        detailLabel = detailLabel,
        lastRssiDbm = rssiDbm,
        smoothedRssiDbm = smoothedRssiDbm,
        estimatedDistanceMeters = estimatedDistanceMeters,
        estimatedBearingDeg = estimatedBearingDeg,
        bearingResolved = bearingResolved,
        bearingSectorCount = bearingSectorCount,
        mobilityConfidence = mobilityConfidence,
        mobilityReason = mobilityReason,
        ouiVendor = ouiVendor,
        manufacturerLabel = manufacturerLabel,
        macAddressType = macAddressType,
        wifiStandardLabel = wifiStandardLabel,
        channelNumber = channelNumber,
        channelWidthLabel = channelWidthLabel,
        decodedManufacturerHint = decodedManufacturerHint,
        decodedApOrDeviceNameHint = decodedApOrDeviceNameHint,
        decodedAsciiJoined = decodedAsciiStrings.joinToString("\n"),
        decodedBase64Joined = decodedBase64Payloads.joinToString("\n"),
        firstSeenMs = firstSeenMs,
        lastSeenMs = lastSeenMs,
        observationCount = observationCount
    )

    private fun PersistedStaticSignalEntity.toScannedSignal(): ScannedSignal {
        val parsedType = runCatching { SignalType.valueOf(signalType) }.getOrDefault(SignalType.WIFI)
        return ScannedSignal(
            id = id,
            name = name,
            bssidOrMac = bssidOrMac,
            rssiDbm = lastRssiDbm,
            smoothedRssiDbm = smoothedRssiDbm,
            type = parsedType,
            frequencyMhz = frequencyMhz,
            bandLabel = bandLabel,
            detailLabel = detailLabel,
            lastSeenMs = lastSeenMs,
            estimatedDistanceMeters = estimatedDistanceMeters,
            firstSeenMs = firstSeenMs,
            observationCount = observationCount,
            channelNumber = channelNumber,
            channelWidthLabel = channelWidthLabel,
            wifiStandardLabel = wifiStandardLabel,
            macAddressType = macAddressType,
            ouiVendor = ouiVendor,
            manufacturerLabel = manufacturerLabel,
            decodedManufacturerHint = decodedManufacturerHint,
            decodedApOrDeviceNameHint = decodedApOrDeviceNameHint,
            decodedAsciiStrings = decodedAsciiJoined.lines().filter { it.isNotBlank() },
            decodedBase64Payloads = decodedBase64Joined.lines().filter { it.isNotBlank() },
            mobilityStatus = SignalMobilityStatus.STATIC,
            mobilityConfidence = mobilityConfidence,
            mobilityReason = "Saved static baseline (${mobilityReason})",
            dutyCyclePercent = 100,
            isCurrentlyPresent = false,
            estimatedBearingDeg = estimatedBearingDeg,
            bearingResolved = bearingResolved,
            bearingSectorCount = bearingSectorCount,
            isSavedFromPriorSession = true
        )
    }
}
