package com.lola.aigentic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceIntelligenceTest {
    @Test fun validBatteryPercentage() {
        assertEquals(50, DeviceIntelligence.percentage(1, 2))
        assertEquals(100, DeviceIntelligence.percentage(100, 100))
        assertEquals(0, DeviceIntelligence.percentage(0, 100))
    }
    @Test fun invalidBatteryReadingsAreUnknown() {
        assertNull(DeviceIntelligence.percentage(-1, 100))
        assertNull(DeviceIntelligence.percentage(101, 100))
        assertNull(DeviceIntelligence.percentage(20, 0))
        assertNull(DeviceIntelligence.percentage(20, -1))
    }
}
