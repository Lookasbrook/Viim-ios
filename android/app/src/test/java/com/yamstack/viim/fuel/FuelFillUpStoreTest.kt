package com.yamstack.viim.fuel

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yamstack.viim.data.room.ViimDatabase
import com.yamstack.viim.profile.UserProfile
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Portage de `FuelFillUpStoreTests.swift`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FuelFillUpStoreTest {
    private lateinit var db: ViimDatabase
    private lateinit var store: FuelFillUpStore
    private val profile = UserProfile("Test", "+22670000000", "voiture", "Toyota", "Corolla", "2020", fuelType = "gasoline")
    private val base get() = VehicleFuelCatalog.profile(profile)!!
    private val start = 1_788_000_000_000L
    private val day = 86_400_000L

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ViimDatabase::class.java).allowMainThreadQueries().build()
        store = FuelFillUpStore(db.fuelFillUpDao())
    }
    @After fun close() = db.close()

    private fun record(p: UserProfile, km: Double, liters: Double, at: Long) = store.recordFullTank(p, km, liters, true, at, at)

    @Test fun fullTankConfirmationIsMandatoryAndFailureWritesNothing() {
        val e = assertThrows(FuelFillUpValidationException::class.java) { store.recordFullTank(profile, 10_000.0, 35.0, false) }
        assertEquals(FuelFillUpValidationException.Reason.FULL_TANK_CONFIRMATION_REQUIRED, e.reason)
        assertTrue(store.records(profile).isEmpty())
    }

    @Test fun threeFullTanksCreateTwoIntervalsAndWeightedCalibration() {
        record(profile, 10_000.0, 35.0, start); assertNull(store.calibration(profile, base))
        record(profile, 10_300.0, 21.0, start + day); assertNull(store.calibration(profile, base))
        record(profile, 10_600.0, 24.0, start + 2 * day)
        val c = store.calibration(profile, base)!!
        assertEquals(2, c.intervalCount); assertEquals(600.0, c.totalDistanceKm, 1e-3); assertEquals(7.5, c.litersPer100Km, 1e-3)
        assertTrue(c.uncertaintyRatio >= 0.18); assertTrue(c.sourceIdentifier.startsWith("ViimFullTank.v1#"))
    }

    @Test fun aberrantIntervalIsExcluded() {
        record(profile, 20_000.0, 30.0, start); record(profile, 20_300.0, 21.0, start + day)
        record(profile, 20_600.0, 60.0, start + 2 * day); record(profile, 20_900.0, 21.0, start + 3 * day)
        val c = store.calibration(profile, base)!!
        assertEquals(2, c.intervalCount); assertEquals(7.0, c.litersPer100Km, 1e-3)
    }

    @Test fun calibrationNeverCrossesVehicleIdentity() {
        record(profile, 10_000.0, 35.0, start); record(profile, 10_300.0, 21.0, start + day); record(profile, 10_600.0, 24.0, start + 2 * day)
        val other = profile.copy(vehicleModel = "Yaris")
        assertNull(store.calibration(other, VehicleFuelCatalog.profile(other)))
        assertNotNull(store.calibration(profile, base))
    }

    @Test fun odometerMustIncreaseAndInvalidRecordIsNotSaved() {
        record(profile, 10_000.0, 35.0, start)
        val e = assertThrows(FuelFillUpValidationException::class.java) { record(profile, 9_000.0, 20.0, start + day) }
        assertEquals(FuelFillUpValidationException.Reason.NON_MONOTONIC_ODOMETER, e.reason)
        assertEquals(1, store.records(profile).size)
    }

    @Test fun deletingLatestRecalculatesWithoutTouchingOlderEvidence() {
        record(profile, 10_000.0, 35.0, start); record(profile, 10_300.0, 21.0, start + day); record(profile, 10_600.0, 24.0, start + 2 * day)
        assertEquals(10_600.0, store.deleteLatestRecord(profile)!!.odometerKm, 0.0)
        assertNull(store.calibration(profile, base)); assertEquals(2, store.records(profile).size)
    }

    @Test fun fingerprintMatchesFnv1a() {
        assertEquals("cbf29ce484222325", FuelFillUpStore.fingerprint(""))
        assertEquals("af63dc4c8601ec8c", FuelFillUpStore.fingerprint("a"))
    }
}
