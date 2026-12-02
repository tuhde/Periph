package it.uhde.periph.chips.magnetometer

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AK8975Test {

    companion object {
        fun mock(asax: Int = 128, asay: Int = 128, asaz: Int = 128, wia: Int = 0x48): MockConnection {
            val c = MockConnection()
            c.setRegister(0x00, wia)
            c.setRegister(0x10, asax, asay, asaz)
            return c
        }

        fun put(c: MockConnection, x: Int, y: Int, z: Int, st1: Int = 1, st2: Int = 0) {
            c.setRegister(0x02, st1)
            c.setRegister(0x03, x and 0xFF, (x shr 8) and 0xFF, y and 0xFF, (y shr 8) and 0xFF, z and 0xFF, (z shr 8) and 0xFF, st2)
        }

        fun chip(c: MockConnection): AK8975Full {
            val f = AK8975Full(c)
            f.sleeper = { }
            f.init()
            return f
        }

        fun regWrites(c: MockConnection, vararg regs: Int): List<List<Int>> =
            c.writes().filter { it.size == 2 && (it[0].toInt() and 0xFF) in regs }
                .map { listOf(it[0].toInt() and 0xFF, it[1].toInt() and 0xFF) }
    }

    @Test
    fun initSequenceAndSensitivity() {
        val c = mock(128, 160, 96)
        val f = AK8975Full(c)
        f.sleeper = { }
        assertTrue(c.writes().isEmpty())
        f.init()
        assertEquals(listOf(listOf(0x0A, 0x00), listOf(0x0A, 0x0F), listOf(0x0A, 0x00)), regWrites(c, 0x0A))
        assertArrayEquals(intArrayOf(128, 160, 96), f.readSensitivity())
    }

    @Test
    fun wrongWiaIsRejected() {
        val f = AK8975Full(mock(wia = 0x49))
        f.sleeper = { }
        assertThrows(AK8975Exception::class.java) { f.init() }
    }

    @Test
    fun readFieldAppliesSensitivity() {
        val c = mock(128, 160, 96)
        val f = chip(c)
        put(c, 100, -200, 1000)
        c.writes().clear()
        val v = f.readField()
        assertArrayEquals(byteArrayOf(0x0A, 0x01), c.writes()[0])
        assertEquals(30.0, v[0], 1e-9)
        assertEquals(-200 * 1.125 * 0.3, v[1], 1e-9)
        assertEquals(1000 * 0.875 * 0.3, v[2], 1e-9)
        put(c, 0x0FFF, 1, -1)
        assertEquals(4095 * 0.3, f.readField()[0], 1e-9)
    }

    @Test
    fun errorsAreReported() {
        val c = mock()
        val f = chip(c)
        put(c, 0, 0, 0, st2 = 0x08)
        assertThrows(AK8975Exception::class.java) { f.readField() }
        put(c, 0, 0, 0, st2 = 0x04)
        assertThrows(AK8975Exception::class.java) { f.readField() }
        put(c, 0, 0, 0, st1 = 0)
        assertThrows(AK8975Exception::class.java) { f.readField() }
    }

    @Test
    fun rawStatusIdentityAndOffset() {
        val c = mock(130, 128, 126)
        val f = chip(c)
        c.setRegister(0x01, 0x5A)
        assertEquals(0x48, f.whoAmI())
        assertEquals(0x5A, f.info())
        put(c, 10, 20, 30)
        assertArrayEquals(intArrayOf(10, 20, 30), f.readRaw())
        f.setOffset(1.0, 2.0, -3.0)
        assertArrayEquals(doubleArrayOf(1.0, 2.0, -3.0), f.getOffset())
        put(c, 100, 100, 100)
        val v = f.readField()
        assertEquals(100 * (1 + 2 * 0.5 / 128) * 0.3 - 1, v[0], 1e-9)
        assertEquals(100 * 0.3 - 2, v[1], 1e-9)
        assertEquals(100 * (1 - 2 * 0.5 / 128) * 0.3 + 3, v[2], 1e-9)
        f.setOffset(0.0, 0.0, 0.0)
        put(c, 0, 0, 0, st2 = 0x0C)
        assertArrayEquals(booleanArrayOf(true, true, true), f.readStatus())
        put(c, 0, 0, 0, st1 = 0)
        assertArrayEquals(booleanArrayOf(false, false, false), f.readStatus())
        assertFalse(f.pollInterrupt())
        put(c, 0, 0, 0)
        assertTrue(f.pollInterrupt())
    }

    @Test
    fun headingQuadrants() {
        val c = mock()
        val f = chip(c)
        val cases = listOf(100 to 0, 0 to 100, -100 to 0, 0 to -100)
        val want = listOf(0.0, 90.0, 180.0, 270.0)
        cases.forEachIndexed { i, (x, y) ->
            put(c, x, y, 0)
            assertEquals(want[i], f.heading(), 1e-9)
        }
        put(c, 0, -100, 0)
        assertEquals(280.0, f.heading(10.0), 1e-9)
        put(c, 100, 0, 0)
        assertEquals(350.0, f.heading(-10.0), 1e-9)
    }

    @Test
    fun selfTestSequenceAndVerdict() {
        val c = mock()
        val f = chip(c)
        put(c, 10, -20, -500)
        c.writes().clear()
        val r = f.selfTest()
        assertEquals(1.0, r[0])
        assertEquals(10.0, r[1])
        assertEquals(-500.0, r[3])
        assertEquals(listOf(listOf(0x0A, 0x00), listOf(0x0C, 0x40), listOf(0x0A, 0x08), listOf(0x0C, 0x00)), regWrites(c, 0x0A, 0x0C))
        put(c, 10, -20, -200)
        assertEquals(0.0, f.selfTest()[0])
        put(c, 101, 0, -500)
        assertEquals(0.0, f.selfTest()[0])
        put(c, 0, 0, -500, st2 = 0x08)
        assertThrows(AK8975Exception::class.java) { f.selfTest() }
        assertArrayEquals(byteArrayOf(0x0C, 0x00), c.writes().last())
    }

    @Test
    fun powerDownDisableAndCalibrate() {
        val c = mock()
        val f = chip(c)
        c.writes().clear()
        f.powerDown()
        assertArrayEquals(byteArrayOf(0x0A, 0x00), c.writes()[0])
        assertThrows(IllegalArgumentException::class.java) { f.disableI2c(false) }
        c.writes().clear()
        f.disableI2c(true)
        assertArrayEquals(byteArrayOf(0x0F, 0x1B), c.writes()[0])
        put(c, 100, 50, 20)
        val o = f.calibrate(0.05)
        assertEquals(30.0, o[0], 1e-9)
        assertEquals(15.0, o[1], 1e-9)
        assertEquals(6.0, o[2], 1e-9)
        assertArrayEquals(o, f.getOffset())
    }

    @Test
    fun interruptDeliversAndRestarts() {
        val c = mock()
        val f = chip(c)
        val got = java.util.concurrent.CopyOnWriteArrayList<DoubleArray>()
        put(c, 100, 0, 0)
        f.onInterrupt({ x, y, z -> got.add(doubleArrayOf(x, y, z)) })
        val deadline = System.currentTimeMillis() + 2000
        while (got.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        f.offInterrupt()
        assertFalse(got.isEmpty())
        assertEquals(30.0, got[0][0], 1e-9)
        assertArrayEquals(byteArrayOf(0x0A, 0x00), c.writes().last())
    }
}
