package com.yamstack.viim.fuel

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.profile.ProfileStore
import com.yamstack.viim.profile.UserProfile
import com.yamstack.viim.ui.ViimFormat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AutoFuelPriceServiceTest {

    @Test
    fun syncsBurkinaAndCanadaCurrenciesAndPricesAutomaticallyFromGps() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("auto_fuel_test_${System.nanoTime()}", Context.MODE_PRIVATE)
        val store = ProfileStore(prefs)
        val profile = UserProfile("Awa", "+22670000000", "moto", "Bajaj", "Boxer", "2024", fuelType = "gasoline")
        store.save(profile)

        val now = 1_790_000_000_000L
        val mockCoordinator = OfficialFuelPriceLookupCoordinator(
            ontario = { _, _, locality, fuel, ts ->
                PublicFuelPriceQuote("CA", "ON", locality, fuel, 1.55, SupportedCurrency.CAD, ts, ts, OfficialFuelPriceEvidenceContract.ONTARIO_ID, OfficialFuelPriceEvidenceContract.ONTARIO_URL)
            },
            statcan = { _, region, locality, fuel, ts ->
                PublicFuelPriceQuote("CA", region, locality, fuel, 1.62, SupportedCurrency.CAD, ts, ts, OfficialFuelPriceEvidenceContract.STATCAN_ID, OfficialFuelPriceEvidenceContract.STATCAN_URL)
            },
            burkina = BurkinaRegulatedFuelPriceClient()
        )
        val mockResolver = TripEndpointLocalityResolving { lat, _ ->
            if (lat < 20.0) TripEndpointLocality.of("BF", "Centre", "Ouagadougou")
            else TripEndpointLocality.of("CA", "QC", "Montréal")
        }

        val service = AutoFuelPriceService(store, mockCoordinator, mockResolver)

        // 1. Fix GPS à Ouagadougou -> XOF + 850 FCFA/L automatique
        val bfSample = LocationSample(now, 12.3714, -1.5197, 35.0, 10f, 1f)
        val bfResult = service.syncForLocation(bfSample, profile, now)!!
        assertEquals("XOF", bfResult.currency)
        assertEquals(850.0, bfResult.pricePerLiter, 1e-6)
        assertEquals(FuelPriceSource.OFFICIAL_PUBLIC_DATA, bfResult.priceSource)
        assertTrue(bfResult.canSnapshotCost(now))

        // 2. Fix GPS à Montréal -> bascule automatique vers CAD + 1.62 $/L
        val caSample = LocationSample(now + 10_000, 45.5017, -73.5673, 45.0, 10f, 1f)
        val caResult = service.syncForLocation(caSample, profile, now + 10_000)!!
        assertEquals("CAD", caResult.currency)
        assertEquals(1.62, caResult.pricePerLiter, 1e-6)
        assertEquals("Montréal", caResult.locality)
        assertTrue(caResult.canSnapshotCost(now + 10_000))

        // 3. Vérifie le formatage FCFA et CAD sans code ISO brut "XOF"
        val xofFormatted = ViimFormat.money(1360, SupportedCurrency.XOF)
        assertTrue(xofFormatted.contains("FCFA"))
        assertFalse(xofFormatted.contains("XOF"))
        val cadFormatted = ViimFormat.money(420, SupportedCurrency.CAD)
        assertTrue(cadFormatted.contains("$"))
        assertFalse(cadFormatted.contains("CAD"))
    }
}
