package it.uhde.periph.chips.magnetometer

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.OutputPin
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class IST8310Test {

    class LogPin : OutputPin {
        val log = mutableListOf<Boolean>()
        override fun set(high: Boolean) { log.add(high) }
        override fun close() {}
    }

    companion object {
        fun mock(wai: Int = 0x10): MockConnection {
            val c = MockConnection()
            c.setRegister(0x00, wai)
            return c
        }

        fun put(c: MockConnection, x: Int, y: Int, z: Int, stat1: Int = 1) {
            c.setRegister(0x02, stat1)
            c.setRegister(0x03, x and 0xFF, (x shr 8) and 0xFF, y and 0xFF, (y shr 8) and 0xFF, z and 0xFF, (z shr 8) and 0xFF)
        }

        fun chip(c: MockConnection, pin: OutputPin? = null): IST8310Full {
            val f = IST8310Full(c, pin)
            f.sleeper = { }
            f.init()
            return f
        }

        fun regWrites(c: MockConnection): List<List<Int>> =
            c.writes().filter { it.size == 2 }.map { listOf(it[0].toInt() and 0xFF, it[1].toInt() and 0xFF) }

        fun last(c: MockConnection): List<Int> = c.writes().last().let { listOf(it[0].toInt() and 0xFF, it[1].toInt() and 0xFF) }
    }

    @Test
    fun initAppliesDefaults() {
        val c = mock()
        val m = IST8310Minimal(c)
        assertTrue(c.writes().isEmpty())
        m.init()
        assertEquals(listOf(listOf(0x41, 0x24), listOf(0x42, 0xC0)), regWrites(c))
    }

    @Test
    fun wrongWaiIsRejected() {
        assertThrows(IST8310Exception::class.java) { IST8310Minimal(mock(0x48)).init() }
    }

    @Test
    fun readFieldConvertsLittleEndian() {
        val c = mock()
        val m = IST8310Minimal(c)
        m.sleeper = { }
        m.init()
        put(c, 330, -660, 3300)
        c.writes().clear()
        val f = m.readField()
        assertEquals(listOf(0x0A, 0x01), c.writes()[0].map { it.toInt() and 0xFF })
        assertArrayEquals(doubleArrayOf(100.0, -200.0, 1000.0), f, 1e-9)
        put(c, 32767, -32768, -1)
        assertArrayEquals(doubleArrayOf(32767 / 3.3, -32768 / 3.3, -1 / 3.3), m.readField(), 1e-9)
    }

    @Test
    fun drdyTimeout() {
        val c = mock()
        val m = IST8310Minimal(c)
        m.sleeper = { }
        put(c, 0, 0, 0, 0)
        assertThrows(IST8310Exception::class.java) { m.readField() }
    }

    @Test
    fun fullRawIdentityAndOffset() {
        val c = mock()
        val f = chip(c)
        assertEquals(0x10, f.whoAmI())
        put(c, 10, 20, -30)
        assertArrayEquals(intArrayOf(10, 20, -30), f.readRaw())
        f.setOffset(1.0, 2.0, -3.0)
        assertArrayEquals(doubleArrayOf(1.0, 2.0, -3.0), f.getOffset())
        put(c, 330, 330, 330)
        assertArrayEquals(doubleArrayOf(99.0, 98.0, 103.0), f.readField(), 1e-9)
    }

    @Test
    fun statusFlags() {
        val c = mock()
        val f = chip(c)
        c.setRegister(0x02, 0x00)
        assertFalse(f.dataReady())
        assertFalse(f.dataOverrun())
        c.setRegister(0x02, 0x02)
        assertFalse(f.dataReady())
        assertTrue(f.dataOverrun())
        c.setRegister(0x02, 0x01)
        assertTrue(f.dataReady())
    }

    @Test
    fun averagingCodes() {
        val c = mock()
        val f = chip(c)
        f.setAveraging(1, 1)
        assertEquals(listOf(0x41, 0x00), last(c))
        f.setAveraging(16, 2)
        assertEquals(listOf(0x41, 0x0C), last(c))
        f.setAveraging(4, 8)
        assertEquals(listOf(0x41, 0x1A), last(c))
        assertThrows(IllegalArgumentException::class.java) { f.setAveraging(3, 1) }
        assertThrows(IllegalArgumentException::class.java) { f.setAveraging(1, 32) }
    }

    @Test
    fun softReset() {
        val c = mock()
        val f = chip(c)
        c.writes().clear()
        f.softReset()
        assertEquals(listOf(listOf(0x0B, 0x01), listOf(0x41, 0x24), listOf(0x42, 0xC0)), regWrites(c))
        assertThrows(IllegalStateException::class.java) { f.resetPin() }
    }

    @Test
    fun resetPinPulsesRstn() {
        val c = mock()
        val pin = LogPin()
        val f = chip(c, pin)
        assertEquals(listOf(true), pin.log)
        c.writes().clear()
        f.resetPin()
        assertEquals(listOf(true, false, true), pin.log)
        assertEquals(listOf(listOf(0x41, 0x24), listOf(0x42, 0xC0)), regWrites(c))
    }

    @Test
    fun headingQuadrants() {
        val c = mock()
        val f = chip(c)
        val cases = listOf(listOf(100, 0, 0, 0), listOf(0, 100, 0, 90), listOf(-100, 0, 0, 180), listOf(0, -100, 0, 270), listOf(0, -100, 10, 280), listOf(100, 0, -10, 350))
        for ((x, y, decl, want) in cases) {
            put(c, x, y, 0)
            assertEquals(want.toDouble(), f.heading(decl.toDouble()), 1e-9)
        }
    }

    @Test
    fun calibrateConstantField() {
        val c = mock()
        val f = chip(c)
        put(c, 99, 33, 66)
        val off = f.calibrate(0.05)
        assertArrayEquals(doubleArrayOf(30.0, 10.0, 20.0), off, 1e-9)
        assertArrayEquals(off, f.getOffset())
    }
}
