package ai.lola.android

import org.junit.Assert.assertEquals
import org.junit.Test

class AppIdentityTest {
    @Test
    fun shellIdentifiesLolaNativeHybridArchitecture() {
        assertEquals("LOLA", AppIdentity.NAME)
        assertEquals("Native Hybrid B+", AppIdentity.ARCHITECTURE)
    }
}
