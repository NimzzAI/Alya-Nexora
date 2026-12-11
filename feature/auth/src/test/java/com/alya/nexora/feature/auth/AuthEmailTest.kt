package com.alya.nexora.feature.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class AuthEmailTest {
    @Test
    fun trimsAndLowercases() {
        assertEquals("me@example.com", normalizeEmail("  Me@Example.COM "))
    }

    @Test
    fun rejectsInvalidAddresses() {
        assertEquals("", normalizeEmail(""))
        assertEquals("", normalizeEmail("plain"))
        assertEquals("", normalizeEmail("@example.com"))
        assertEquals("", normalizeEmail("a@b"))
        assertEquals("", normalizeEmail("a@@b.com"))
        assertEquals("", normalizeEmail("a b@c.com"))
        assertEquals("", normalizeEmail("+491511234567"))
    }
}
