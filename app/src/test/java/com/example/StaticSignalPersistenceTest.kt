package com.example

import com.example.data.PersistedStaticSignalEntity
import com.example.data.StaticSignalDao
import com.example.data.StaticSignalRepository
import com.example.model.ScannedSignal
import com.example.model.SignalMobilityStatus
import com.example.model.SignalType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class InMemoryStaticSignalDao : StaticSignalDao {
    private val store = LinkedHashMap<String, PersistedStaticSignalEntity>()
    private val state = MutableStateFlow<List<PersistedStaticSignalEntity>>(emptyList())

    override fun observeAll(): Flow<List<PersistedStaticSignalEntity>> =
        state.map { list -> list.sortedByDescending { it.lastSeenMs } }

    override suspend fun getAll(): List<PersistedStaticSignalEntity> =
        store.values.sortedByDescending { it.lastSeenMs }

    override suspend fun upsertAll(items: List<PersistedStaticSignalEntity>) {
        items.forEach { store[it.id] = it }
        state.value = store.values.toList()
    }

    override suspend fun deleteById(id: String) {
        store.remove(id)
        state.value = store.values.toList()
    }

    override suspend fun clearAll() {
        store.clear()
        state.value = emptyList()
    }
}

class StaticSignalPersistenceTest {

    private lateinit var repository: StaticSignalRepository

    @Before
    fun setUp() {
        repository = StaticSignalRepository(InMemoryStaticSignalDao())
    }

    @Test
    fun `save and reload static signals preserves bearings and marks prior session origin`() = runTest {
        val staticAp = ScannedSignal(
            id = "WIFI:00:11:22:33:44:55",
            name = "OfficeCore_AP",
            bssidOrMac = "00:11:22:33:44:55",
            rssiDbm = -56,
            smoothedRssiDbm = -56.4,
            type = SignalType.WIFI,
            frequencyMhz = 5180,
            bandLabel = "5 GHz",
            detailLabel = "WPA2",
            lastSeenMs = 10_000L,
            estimatedDistanceMeters = 5.2,
            firstSeenMs = 1_000L,
            observationCount = 8,
            ouiVendor = "Ubiquiti",
            decodedManufacturerHint = "UniFi AP",
            decodedAsciiStrings = listOf("OfficeCore_AP"),
            decodedBase64Payloads = listOf("site=HQ-Floor2"),
            mobilityStatus = SignalMobilityStatus.STATIC,
            mobilityConfidence = 88,
            mobilityReason = "Persistent AP (σ 1.2 dB)",
            estimatedBearingDeg = 128f,
            bearingResolved = true,
            bearingSectorCount = 4
        )

        repository.saveStaticSignals(listOf(staticAp))

        val loaded = repository.loadPersistedStaticSignals()
        assertEquals(1, loaded.size)
        val restored = loaded.first()
        assertEquals("WIFI:00:11:22:33:44:55", restored.id)
        assertEquals("OfficeCore_AP", restored.name)
        assertEquals(SignalMobilityStatus.STATIC, restored.mobilityStatus)
        assertTrue(restored.isSavedFromPriorSession)
        assertFalse(restored.isCurrentlyPresent)
        assertTrue(restored.bearingResolved)
        assertEquals(128f, restored.estimatedBearingDeg ?: -1f, 0.01f)
        assertEquals("Ubiquiti", restored.ouiVendor)
        assertEquals(listOf("site=HQ-Floor2"), restored.decodedBase64Payloads)
    }

    @Test
    fun `observe removeSignal and clearAll update persisted static records`() = runTest {
        val sig1 = ScannedSignal(
            id = "WIFI:AA:AA:AA:AA:AA:01",
            name = "AP-1",
            bssidOrMac = "AA:AA:AA:AA:AA:01",
            rssiDbm = -60,
            smoothedRssiDbm = -60.0,
            type = SignalType.WIFI,
            bandLabel = "2.4 GHz",
            detailLabel = "WPA2",
            lastSeenMs = 1_000L,
            estimatedDistanceMeters = 7.0,
            mobilityStatus = SignalMobilityStatus.STATIC
        )
        val sig2 = sig1.copy(
            id = "BLE:BB:BB:BB:BB:BB:02",
            name = "Beacon-2",
            bssidOrMac = "BB:BB:BB:BB:BB:02",
            type = SignalType.BLE,
            bandLabel = "BLE",
            lastSeenMs = 2_000L
        )

        repository.saveStaticSignals(listOf(sig1, sig2))
        assertEquals(2, repository.observePersistedStaticSignals().first().size)

        repository.removeSignal(sig1.id)
        val remaining = repository.loadPersistedStaticSignals()
        assertEquals(1, remaining.size)
        assertEquals(sig2.id, remaining.first().id)

        repository.clearAll()
        assertTrue(repository.loadPersistedStaticSignals().isEmpty())
    }
}
