package com.horadoremedio.app.data.local

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinHasherTest {

    @Test
    fun hashAndVerify_matchesCorrectPinAndRejectsWrongPin() {
        val hash1 = PinHasher.hash("1234")
        val hash2 = PinHasher.hash("1234")

        assertNotEquals("Salted hashes should differ across calls", hash1, hash2)
        assertTrue(PinHasher.verify("1234", hash1))
        assertTrue(PinHasher.verify("1234", hash2))
        assertFalse(PinHasher.verify("9999", hash1))
        assertFalse(PinHasher.verify("123", hash1))
        assertFalse(PinHasher.verify("1234", ""))
    }
}
