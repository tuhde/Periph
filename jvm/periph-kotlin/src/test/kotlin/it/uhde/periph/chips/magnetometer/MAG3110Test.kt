package it.uhde.periph.chips.magnetometer

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MAG3110Test {

    class FakePin : InputPin {
        var handler: EdgeHandler? = null
        override fun onEdge(handler: EdgeHandler, trigger: EdgeTrigger) { this.handler = handler }
        override fun offEdge(handler: EdgeHandler) { this.handler = null }
        override fun isHigh(): Boolean = false
        override fun close() {}
    }

    companion object {
        fun mock(who: Int = 0xC4): MockConnection {
            val c = MockConnection()
            c.setRegister(0x07, who)
            return c
        }

        fun put(c: MockConnection, x: Int, y: Int, z: Int, status: Int = 0x0F) {
            c.setRegister(0x00, status)
            c.setRegister(0x01, (x shr 8) and 0xFF, x and 0xFF, (y shr 8) and 0xFF, y and 0xFF, (z shr 8) and 0xFF, z and 0xFF)
        }

        fun reg(c: MockConnection, r: Int): Int = c.registers().getOrDefault(r, 0)

        fun writesTo(c: MockConnection, r: Int): List<List<Int>> =
            c.writes().filter { it.size >= 2 && (it[0].toInt() and 0xFF) == r }
                .map { w -> w.drop(1).map { it.toInt() and 0xFF } }

        fun chip(c: MockConnection): MAG3110Full {
            val f = MAG3110Full(c)
            f.sleeper = { }
            f.init()
            return f
        }
    }

    @Test
    fun initAndRead() {
        val c = mock()
        val m = MAG3110Minimal(c)
        m.sleeper = { }
        assertTrue(c.writes().isEmpty())
        m.init()
        assertEquals(listOf(listOf(0x80)), writesTo(c, 0x11))
        assertEquals(0x01, reg(c, 0x10))
        put(c, 4660, -1000, 10000)
        val f = m.readField()
        assertEquals(466.0, f[0], 1e-9)
        assertEquals(-100.0, f[1], 1e-9)
        assertEquals(1000.0, f[2], 1e-9)
        put(c, 32767, -32768, -1, 0x08)
        assertArrayEquals(intArrayOf(32767, -32768, -1), m.readRaw())
        put(c, 0, 0, 0, 0x07)
        assertThrows(MAG3110Exception::class.java) { m.readField() }
        assertThrows(MAG3110Exception::class.java) { MAG3110Minimal(mock(0x48)).init() }
    }

    @Test
    fun rate() {
        val c = mock()
        val f = chip(c)
        c.writes().clear()
        f.setRate(0.63, 32)
        assertEquals(listOf(listOf(0x00), listOf(0xC9)), writesTo(c, 0x10))
        val r = f.getRate()
        assertEquals(0.625, r[0], 1e-9)
        assertEquals(32.0, r[1])
        assertTrue(f.timeoutMs >= 3200)
        f.setRate(5.0, 128)
        assertEquals((1 shl 5) or (3 shl 3) or 0x01, reg(c, 0x10))
        assertThrows(IllegalArgumentException::class.java) { f.setRate(10.0, 48) }
        assertThrows(IllegalArgumentException::class.java) { f.setRate(0.0) }
        f.setRate(80.0)
        assertEquals(0x01, reg(c, 0x10))
    }

    @Test
    fun modes() {
        val c = mock()
        val f = chip(c)
        f.standby()
        assertEquals(0, reg(c, 0x10) and 0x01)
        f.active()
        assertEquals(1, reg(c, 0x10) and 0x01)
        put(c, 100, 200, 300, 0x08)
        c.writes().clear()
        val t = f.trigger()
        assertEquals(listOf(0x02), writesTo(c, 0x10).last())
        assertArrayEquals(doubleArrayOf(10.0, 20.0, 30.0), t, 1e-9)
        f.active()
        f.setFastRead(true)
        assertEquals(0x05, reg(c, 0x10))
        c.setRegister(0x00, 0x08)
        c.setRegister(0x01, 0x12, 0xFE, 0x7F) // FR: the burst skips the LSB registers
        assertArrayEquals(intArrayOf(0x12 * 256, -2 * 256, 0x7F * 256), f.readRaw())
        f.setFastRead(false)
        assertEquals(0x01, reg(c, 0x10))
        f.setRawMode(true)
        assertEquals(0xA0, reg(c, 0x11))
        f.setRawMode(false)
        assertEquals(0x80, reg(c, 0x11))
    }

    @Test
    fun offsetsAndCalibration() {
        val c = mock()
        val f = chip(c)
        f.setOffsets(1000, -1, -10000)
        assertEquals(listOf(0x09, 0x07, 0xD0, 0xFF, 0xFE, 0xB1, 0xE0), c.writes().last().map { it.toInt() and 0xFF })
        assertArrayEquals(intArrayOf(1000, -1, -10000), f.getOffsets())
        assertThrows(IllegalArgumentException::class.java) { f.setOffsets(10001, 0, 0) }
        put(c, 300, -50, 21, 0x08)
        c.writes().clear()
        assertArrayEquals(intArrayOf(300, -50, 21), f.calibrateOffsets(3))
        assertEquals(listOf(listOf(0xA0), listOf(0x80)), writesTo(c, 0x11))
        assertArrayEquals(intArrayOf(300, -50, 21), f.getOffsets())
        assertThrows(IllegalArgumentException::class.java) { f.calibrateOffsets(0) }
    }

    @Test
    fun statusTemperatureResetHeading() {
        val c = mock()
        val f = chip(c)
        assertEquals(0xC4, f.whoAmI())
        c.setRegister(0x0F, 0xF6)
        assertEquals(-10.0, f.readTemperature())
        c.setRegister(0x00, 0x88)
        assertEquals(0x88, f.readStatus())
        assertTrue(f.pollInterrupt())
        c.setRegister(0x00, 0x07)
        assertFalse(f.pollInterrupt())
        c.writes().clear()
        assertThrows(MAG3110Exception::class.java) { f.sensorReset() }
        assertEquals(listOf(0x90), writesTo(c, 0x11).first())
        val cases = listOf(Triple(100, 0, 0.0), Triple(0, 100, 90.0), Triple(-100, 0, 180.0), Triple(0, -100, 270.0))
        for ((x, y, want) in cases) {
            put(c, x, y, 0, 0x08)
            assertEquals(want, f.heading(), 1e-9)
        }
    }

    @Test
    fun interrupt() {
        val c = mock()
        val f = chip(c)
        val pin = FakePin()
        val got = mutableListOf<DoubleArray>()
        f.onInterrupt({ x, y, z -> got.add(doubleArrayOf(x, y, z)) }, pin)
        assertNotNull(pin.handler)
        put(c, 10, 20, 30, 0x08)
        pin.handler!!.onEdge()
        assertEquals(1, got.size)
        assertArrayEquals(doubleArrayOf(1.0, 2.0, 3.0), got[0], 1e-9)
        f.offInterrupt()
        assertNull(pin.handler)
    }
}
