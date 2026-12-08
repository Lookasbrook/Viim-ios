package com.yamstack.viim.parity

import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.sensors.SensorFiltering
import org.junit.Assert.*
import org.junit.Test

class SensorFilteringTest {
    @Test fun filterUsesVehicleCoefficient() {
        assertEquals(1.5, SensorFiltering.lowPass(10.0, 0.0, VehicleType.MOTO.lowPassAlpha), 0.000001)
        assertEquals(4.0, SensorFiltering.lowPass(10.0, 2.0, VehicleType.VOITURE.lowPassAlpha), 0.000001)
    }
    @Test fun gpsConfirmationRequiresMoreThanFiveKmh() {
        assertFalse(SensorFiltering.isGpsConfirmedSpeedChange(20.0, 25.0))
        assertTrue(SensorFiltering.isGpsConfirmedSpeedChange(20.0, 25.01))
        assertTrue(SensorFiltering.isGpsConfirmedSpeedChange(20.0, 14.99))
    }
}
