package com.yamstack.viim.onboarding

import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.fuel.VehicleFuelType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingValidationTest {
    @Test fun veloNeedsOnlyOptionalOdometer() {
        assertTrue(OnboardingValidation.vehicle(VehicleType.VELO, "", "", "", null, ""))
        assertFalse(OnboardingValidation.vehicle(VehicleType.VELO, "", "", "", null, "abc"))
    }
    @Test fun motorVehicleRequiresBrandModelYearAndFuel() {
        assertTrue(OnboardingValidation.vehicle(VehicleType.MOTO, "Yamaha", "Crypton", "2020", VehicleFuelType.GASOLINE, "", 2026))
        assertFalse(OnboardingValidation.vehicle(VehicleType.MOTO, "Yamaha", "Crypton", "2020", null, "", 2026))
        assertFalse(OnboardingValidation.vehicle(VehicleType.MOTO, "Yamaha", "Crypton", "1949", VehicleFuelType.GASOLINE, "", 2026))
        assertTrue(OnboardingValidation.vehicle(VehicleType.MOTO, "Yamaha", "Crypton", "2027", VehicleFuelType.GASOLINE, "", 2026))
        assertFalse(OnboardingValidation.vehicle(VehicleType.MOTO, "Yamaha", "Crypton", "2028", VehicleFuelType.GASOLINE, "", 2026))
        assertFalse(OnboardingValidation.vehicle(null, "Yamaha", "Crypton", "2020", VehicleFuelType.GASOLINE, ""))
    }
    @Test fun odometerParsing() {
        assertEquals(12500.0, OnboardingValidation.odometer(" 12 500 ")!!, 0.0)
        assertEquals(null, OnboardingValidation.odometer("-3"))
        assertEquals(null, OnboardingValidation.odometer(""))
    }
    @Test fun safetyContactIsOptionalButMustBeValid() {
        assertTrue(OnboardingValidation.safety("", ""))
        assertFalse(OnboardingValidation.safety("Awa", ""))
        assertFalse(OnboardingValidation.safety("", "70000000"))
    }
}
