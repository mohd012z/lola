package com.msa.lola.database

import org.junit.Assert.*
import org.junit.Test

class BackupCipherTest {
    private val password="synthetic recovery password".toCharArray()
    @Test fun roundTrip(){
        val data="local chat".toByteArray()
        val a=BackupCipher.seal(data,password)
        assertArrayEquals(data,BackupCipher.open(a,password))
        assertFalse(a.contentEquals(BackupCipher.seal(data,password)))
    }
    @Test fun wrongPassword(){
        val a=BackupCipher.seal(byteArrayOf(1),password)
        assertTrue(runCatching{BackupCipher.open(a,"incorrect recovery password".toCharArray())}.isFailure)
    }
    @Test fun tampering(){
        val a=BackupCipher.seal(byteArrayOf(1),password)
        a[a.lastIndex]=(a.last().toInt() xor 1).toByte()
        assertTrue(runCatching{BackupCipher.open(a,password)}.isFailure)
    }
}
