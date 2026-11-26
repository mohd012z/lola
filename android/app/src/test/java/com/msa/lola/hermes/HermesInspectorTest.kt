package com.msa.lola.hermes

import java.io.*
import java.nio.*
import java.util.zip.*
import org.junit.Test
import org.junit.Assert.*

class HermesInspectorTest {
    private fun fixture(): ByteArray {
        val a = ByteArray(208); val b = ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN)
        b.putLong(0, 0x1f1903c103bc1fc6L); b.putInt(8,94); b.putInt(32,208)
        b.putInt(40,1); b.putInt(44,1); b.putInt(52,2); b.putInt(60,8); b.putInt(84,2); b.putInt(88,9)
        b.putInt(128,180); b.putInt(144,2); b.putInt(148,3 shl 24); b.putInt(152,(5 shl 24) or (3 shl 1))
        "foohello".toByteArray().copyInto(a,156); a[164]=0x61; a[168]=0x31; b.putDouble(169,3.25)
        return a
    }
    @Test fun rawHbc() { val a=fixture(); val copy=a.clone(); val r=HermesInspector.inspect(a.inputStream()).single()
        assertTrue(r.decoded); assertEquals(listOf("foo","hello"),r.strings); assertEquals("foo",r.keys.single().value)
        assertEquals(3.25,r.values.single().value); assertArrayEquals(copy,a) }
    @Test fun archive() { val out=ByteArrayOutputStream(); ZipOutputStream(out).use { it.putNextEntry(ZipEntry("assets/index.android.bundle")); it.write(fixture()); it.closeEntry() }
        assertEquals(94L,HermesInspector.inspect(out.toByteArray().inputStream()).single().version) }
    @Test fun unknownVersion() { val a=fixture(); ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN).putInt(8,999)
        assertFalse(HermesInspector.inspect(a.inputStream()).single().decoded) }
    @Test(expected=IOException::class) fun invalidInput() { HermesInspector.inspect(byteArrayOf(1,2,3,4).inputStream()) }
    @Test(expected=IOException::class) fun truncatedRun() { HermesInspector.literals(byteArrayOf(0x31,1),emptyList()) }
    @Test(expected=IOException::class) fun badReference() { HermesInspector.literals(byteArrayOf(0x61,2),listOf("foo")) }
    @Test fun extendedRun() { assertEquals(16,HermesInspector.literals(byteArrayOf(0x90.toByte(),16),emptyList()).size) }
    @Test fun signedInt() { assertEquals(-1,HermesInspector.literals(byteArrayOf(0x71,-1,-1,-1,-1),emptyList()).single().value) }
    @Test(expected=InterruptedIOException::class) fun cancel() { HermesInspector.inspect(fixture().inputStream()) { throw InterruptedIOException() } }
}
