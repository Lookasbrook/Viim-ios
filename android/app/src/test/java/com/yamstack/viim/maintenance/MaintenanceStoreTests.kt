package com.yamstack.viim.maintenance

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.yamstack.viim.core.VehicleType
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MaintenanceStoreTests {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var scope: CoroutineScope
    private lateinit var store: MaintenanceStore
    private lateinit var dataStore: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>
    @Before fun setup() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dataStore = PreferenceDataStoreFactory.create(scope = scope) { temp.root.resolve("maintenance.preferences_pb") }
        store = MaintenanceStore(dataStore)
    }
    @After fun close() { scope.cancel() }
    @Test fun configureSeedsTasksForVehicleType() = runBlocking {
        val car = store.configure(VehicleType.VOITURE)
        assertEquals(listOf(MaintenanceTaskKind.OIL, MaintenanceTaskKind.BRAKES, MaintenanceTaskKind.TIRES), car.map { it.kind })
        assertEquals(5000.0, car.first().intervalKm, .001)
        val moto = store.configure(VehicleType.MOTO)
        assertEquals(listOf(MaintenanceTaskKind.OIL, MaintenanceTaskKind.CHAIN, MaintenanceTaskKind.BRAKES, MaintenanceTaskKind.TIRES), moto.map { it.kind })
        assertEquals(3000.0, moto.first().intervalKm, .001)
    }
    @Test fun markServicedPersistsAcrossInstances() = runBlocking {
        store.configure(VehicleType.VOITURE); store.markServiced(MaintenanceTaskKind.OIL, 45000.0)
        assertEquals(45000.0, MaintenanceStore(dataStore).configure(VehicleType.VOITURE).first().lastServiceOdometerKm!!, .001)
    }
    @Test fun statusProgressesFromOkToOverdueWithOdometer() {
        val task = MaintenanceTaskState(MaintenanceTaskKind.OIL, 5000.0, 45000.0, 1)
        assertEquals(MaintenanceStatus.Ok(4000.0), MaintenanceStatus.compute(task, 46000.0))
        assertEquals(MaintenanceStatus.DueSoon(300.0), MaintenanceStatus.compute(task, 49700.0))
        assertEquals(MaintenanceStatus.Overdue(1000.0), MaintenanceStatus.compute(task, 51000.0))
    }
    @Test fun statusRequiresOdometerAndInitialService() {
        val task = MaintenanceTaskState(MaintenanceTaskKind.TIRES, 40000.0)
        assertEquals(MaintenanceStatus.NeedsOdometer, MaintenanceStatus.compute(task, null))
        assertEquals(MaintenanceStatus.NotTracked, MaintenanceStatus.compute(task, 45000.0))
    }
    @Test fun changingVehicleTypeReseedsTasks() = runBlocking {
        store.configure(VehicleType.VOITURE); store.markServiced(MaintenanceTaskKind.OIL, 45000.0)
        val tasks = MaintenanceStore(dataStore).configure(VehicleType.MOTO)
        assertEquals(listOf(MaintenanceTaskKind.OIL, MaintenanceTaskKind.CHAIN, MaintenanceTaskKind.BRAKES, MaintenanceTaskKind.TIRES), tasks.map { it.kind })
        assertNull(tasks.first().lastServiceOdometerKm)
    }
    @Test fun updateIntervalRejectsAbsurdValues() = runBlocking {
        store.configure(VehicleType.VOITURE); store.updateInterval(MaintenanceTaskKind.OIL, 50.0)
        assertEquals(5000.0, store.tasks().first().intervalKm, .001)
        store.updateInterval(MaintenanceTaskKind.OIL, 7500.0)
        assertEquals(7500.0, store.tasks().first().intervalKm, .001)
    }
}
