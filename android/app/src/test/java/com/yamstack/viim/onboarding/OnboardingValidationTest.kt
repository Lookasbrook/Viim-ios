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

    // Regression: ISSUE-004 — le numéro devait correspondre au pays choisi et l'indicatif être pré-rempli (parité iOS)
    // Found by /qa on 2026-12-08
    // Report: ~/.gstack/projects/Lookasbrook-Viim-ios/qa-reports/run-20261208T040941Z/qa-report-viim-android-2026-12-08.md
    @Test fun phoneMustMatchSelectedCountryAndPrefixFollowsCountry() {
        assertTrue(OnboardingValidation.identity("QA", "CA", "+1 418 555 0100"))
        assertFalse(OnboardingValidation.identity("QA", "CA", "+226 70 12 34 56"))
        assertFalse(OnboardingValidation.identity("QA", "BF", "+1 418 555 0100"))
        assertTrue(OnboardingValidation.identity("QA", "BF", "70123456"))
        assertFalse(OnboardingValidation.identity("QA", "other", "+1 418 555 0100"))
        assertTrue(OnboardingValidation.identity("QA", "other", "+33 6 12 34 56 78"))
        assertEquals("+1 ", OnboardingValidation.phoneAfterCountryChange("+226 ", "CA"))
        assertEquals("+226 ", OnboardingValidation.phoneAfterCountryChange("", "BF"))
        assertEquals("+1 418", OnboardingValidation.phoneAfterCountryChange("+1 418", "BF"))
        assertEquals("CA", OnboardingValidation.preferredCountry("CA")); assertEquals("other", OnboardingValidation.preferredCountry("FR"))
    }
}

