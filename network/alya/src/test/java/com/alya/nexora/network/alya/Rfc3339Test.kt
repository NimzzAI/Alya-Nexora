package com.alya.nexora.network.alya

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Rfc3339Test {
    @Test
    fun epochStart() {
        assertEquals(0L, parseRfc3339Seconds("1970-01-01T00:00:00Z"))
    }

    @Test
    fun utcWithFraction() {
        assertEquals(1796791200L, parseRfc3339Seconds("2026-12-09T04:40:00.123456789Z"))
    }

    @Test
    fun positiveOffset() {
        assertEquals(1796766000L, parseRfc3339Seconds("2026-12-09T04:40:00+07:00"))
    }

    @Test
    fun leapDay() {
        assertEquals(951868799L, parseRfc3339Seconds("2000-02-29T23:59:59Z"))
    }

    @Test
    fun invalidReturnsNull() {
        assertNull(parseRfc3339Seconds("yesterday"))
        assertNull(parseRfc3339Seconds(""))
    }
}
