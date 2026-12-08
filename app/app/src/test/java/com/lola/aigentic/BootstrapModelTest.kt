package com.lola.aigentic
import org.junit.Test
import org.junit.Assert.*
class BootstrapModelTest {
    @Test fun exhaustiveBootstrapPolicy() {
        var n=0
        for (existing in listOf(false,true)) for (locked in listOf(false,true)) for (busy in listOf(false,true))
            for (choice in listOf("", "declined", "wifi", "any", "invalid")) for (connected in listOf(false,true))
            for (unmetered in listOf(false,true)) for (space in listOf(0L,BootstrapModel.REQUIRED_SPACE)) {
                val decision=BootstrapModel.decide(existing,locked,busy,choice,connected,unmetered,space)
                val permitted=!existing&&!locked&&!busy&&choice in setOf("wifi","any")&&connected&&(choice=="any"||unmetered)&&space>=BootstrapModel.REQUIRED_SPACE
                assertEquals(permitted,decision==BootstrapModel.Decision.DOWNLOAD)
                n++
            }
        assertEquals(320,n)
        assertTrue(BootstrapModel.verified(BootstrapModel.BYTES,BootstrapModel.SHA256))
        assertFalse(BootstrapModel.verified(BootstrapModel.BYTES-1,BootstrapModel.SHA256))
        assertFalse(BootstrapModel.verified(BootstrapModel.BYTES,"0".repeat(64)))
    }
}
