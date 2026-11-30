package it.uhde.periph.chips.gas

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class Scd41Test {

    companion object {
        fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

        fun word(v: Int) = b(v shr 8, v, Scd41Minimal.crc8(b(v shr 8, v)))

        fun words(vararg ws: Int) = ws.fold(ByteArray(0)) { acc, w -> acc + word(w) }

        fun cmd(c: Int) = b(c shr 8, c)

        fun cmd(c: Int, a: Int) = cmd(c) + word(a)

        val STOP = cmd(0x3F86)
        val START = cmd(0x21B1)
        val START_LP = cmd(0x21AC)

        fun expect(c: MockConnection, vararg want: ByteArray) {
            assertEquals(want.size, c.writes().size, "write count")
            want.forEachIndexed { i, w -> assertArrayEquals(w, c.writes()[i], "write $i") }
            c.writes().clear()
        }

        /** Initialised driver on a fake clock; returns the driver and the clock cell. */
        fun full(c: MockConnection): Pair<Scd41Full, LongArray> {
            val clock = LongArray(1)
            val s = Scd41Full(c)
            s.sleeper = { ms -> clock[0] += ms }
            s.clock = { clock[0] }
            assertTrue(c.writes().isEmpty())
            c.queueRead(words(0x1234, 0x5678, 0x9ABC))
            s.init()
            expect(c, STOP, cmd(0x3682), START)
            return s to clock
        }
    }

    @Test
    fun crc() {
        assertEquals(0x92, Scd41Minimal.crc8(b(0xBE, 0xEF)))
        assertEquals(0x48, Scd41Minimal.crc8(b(0x07, 0xE6)))
    }

    @Test
    fun readPollsAndConverts() {
        val c = MockConnection()
        val (s, _) = full(c)
        c.queueRead(word(0)); c.queueRead(word(0x8000)); c.queueRead(word(0x8006))
        c.queueRead(b(0x01, 0xF4, 0x33, 0x66, 0x67, 0xA2, 0x5E, 0xB9, 0x3C))
        val m = s.read()
        assertEquals(500.0, m.co2Ppm)
        assertEquals(25.0, m.temperatureC, 0.01)
        assertEquals(37.0, m.humidityRh, 0.01)
        expect(c, cmd(0xE4B8), cmd(0xE4B8), cmd(0xE4B8), cmd(0xEC05))
        c.queueRead(word(1)); c.queueRead(words(812, 0x6667, 0x5EB9))
        assertEquals(812.0, s.readCo2())
        c.queueRead(word(1)); c.queueRead(words(400, 0, 0x5EB9))
        assertEquals(-45.0, s.readTemperature())
        c.queueRead(word(1)); c.queueRead(words(400, 0x6667, 0x8000))
        assertEquals(50.0, s.readHumidity())
        c.queueRead(word(0x07FF))
        assertTrue(s.dataReady())
        c.queueRead(word(0xF800))
        assertFalse(s.dataReady())
        c.writes().clear()
        c.queueRead(words(1000, 0x6667, 0x5EB9))
        assertEquals(1000.0, s.readMeasurement().co2Ppm)
        expect(c, cmd(0xEC05))
    }

    @Test
    fun errorsAndTimeout() {
        val c = MockConnection()
        val (s, clock) = full(c)
        val bad = words(1, 2, 3)
        bad[8] = (bad[8].toInt() xor 1).toByte()
        c.queueRead(bad)
        assertThrows(Scd41Exception::class.java) { s.readMeasurement() }
        c.queueRead(b(0, 1))
        assertThrows(Scd41Exception::class.java) { s.readWord(0xE4B8) }
        clock[0] = 0
        repeat(80) { c.queueRead(word(0)) }
        assertThrows(Scd41Exception::class.java) { s.read() }
        assertTrue(clock[0] in 6000 until 6300, "timeout after ${clock[0]}")
    }

    @Test
    fun settingsStopAndRestart() {
        val c = MockConnection()
        val (s, _) = full(c)
        s.setTemperatureOffset(5.4)
        expect(c, STOP, cmd(0x241D, 0x07E6), START)
        c.queueRead(word(1498))
        assertEquals(4.0, s.getTemperatureOffset(), 0.01)
        assertThrows(IllegalArgumentException::class.java) { s.setTemperatureOffset(-0.5) }
        assertThrows(IllegalArgumentException::class.java) { s.setTemperatureOffset(175.0) }
        c.writes().clear()
        s.setAltitude(520)
        expect(c, STOP, cmd(0x2427, 520), START)
        c.queueRead(word(520))
        assertEquals(520, s.getAltitude())
        assertThrows(IllegalArgumentException::class.java) { s.setAltitude(65536) }
        c.writes().clear()
        s.setAmbientPressure(101325)
        s.setAmbientPressure(101350)
        expect(c, cmd(0xE000, 1013), cmd(0xE000, 1014))
        assertThrows(IllegalArgumentException::class.java) { s.setAmbientPressure(6553550) }
        s.setAutoCalibration(false)
        s.setAutoCalibration(true)
        expect(c, STOP, cmd(0x2416, 0), START, STOP, cmd(0x2416, 1), START)
        c.queueRead(word(1))
        assertTrue(s.getAutoCalibration())
        c.queueRead(word(0))
        assertFalse(s.getAutoCalibration())
    }

    @Test
    fun forcedRecalibration() {
        val c = MockConnection()
        val (s, _) = full(c)
        c.queueRead(word(0x8000 - 20))
        assertEquals(-20, s.forceRecalibration(420))
        expect(c, STOP, cmd(0x362F, 420), START)
        c.queueRead(word(0xFFFF))
        assertThrows(Scd41Exception::class.java) { s.forceRecalibration(420) }
        assertArrayEquals(START, c.writes().last())
    }

    @Test
    fun maintenance() {
        val c = MockConnection()
        val (s, _) = full(c)
        c.queueRead(words(0x1234, 0x5678, 0x9ABC))
        assertEquals(0x123456789ABCL, s.serialNumber())
        c.queueRead(word(0))
        assertTrue(s.selfTest())
        c.queueRead(word(1))
        assertFalse(s.selfTest())
        c.writes().clear()
        s.persistSettings()
        s.factoryReset()
        s.reinit()
        expect(c, STOP, cmd(0x3615), START, STOP, cmd(0x3632), START, STOP, cmd(0x3646), START)
    }

    @Test
    fun modes() {
        val c = MockConnection()
        val (s, _) = full(c)
        s.startLowPowerPeriodic()
        s.setAltitude(0)
        expect(c, STOP, START_LP, STOP, cmd(0x2427, 0), START_LP)
        s.stopPeriodic()
        s.setAltitude(100)
        s.startPeriodic()
        expect(c, STOP, cmd(0x2427, 100), START)
    }

    @Test
    fun singleShot() {
        val c = MockConnection()
        val (s, clock) = full(c)
        c.queueRead(words(650, 0x6667, 0x5EB9))
        clock[0] = 0
        val m = s.measureSingleShot()
        assertEquals(650.0, m.co2Ppm)
        assertEquals(25.0, m.temperatureC, 0.01)
        assertEquals(37.0, m.humidityRh, 0.01)
        assertTrue(clock[0] >= 5500)
        expect(c, STOP, cmd(0x219D), cmd(0xEC05), START)
        c.queueRead(words(0, 0x6667, 0x8000))
        val r = s.measureSingleShotRhtOnly()
        assertEquals(25.0, r.temperatureC, 0.01)
        assertEquals(50.0, r.humidityRh)
        expect(c, STOP, cmd(0x2196), cmd(0xEC05), START)
        s.stopPeriodic()
        c.writes().clear()
        c.queueRead(words(700, 0x6667, 0x5EB9))
        assertEquals(700.0, s.measureSingleShot().co2Ppm)
        expect(c, cmd(0x219D), cmd(0xEC05))
        val bad = words(1, 2, 3)
        bad[2] = (bad[2].toInt() xor 1).toByte()
        c.queueRead(bad)
        assertThrows(Scd41Exception::class.java) { s.measureSingleShot() }
    }

    @Test
    fun rawAccess() {
        val c = MockConnection()
        val (s, _) = full(c)
        c.queueRead(word(0xBEEF))
        assertEquals(0xBEEF, s.readWord(0x1234))
        s.writeWord(0x2427, 0xBEEF)
        expect(c, cmd(0x1234), b(0x24, 0x27, 0xBE, 0xEF, 0x92))
        assertThrows(IllegalArgumentException::class.java) { s.writeWord(0x10000, 0) }
    }
}
