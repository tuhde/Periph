package it.uhde.periph.chips.gas

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.IOException

class Scd30Test {

    companion object {
        fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

        fun word(v: Int) = b(v shr 8, v, Scd30Minimal.crc8(b(v shr 8, v)))

        fun cmd(c: Int) = b(c shr 8, c)

        fun cmd(c: Int, a: Int) = cmd(c) + word(a)

        fun meas(co2: Float, t: Float, rh: Float): ByteArray {
            var out = ByteArray(0)
            for (f in floatArrayOf(co2, t, rh)) {
                val bits = java.lang.Float.floatToIntBits(f)
                out += word(bits ushr 16) + word(bits and 0xFFFF)
            }
            return out
        }

        fun last(c: MockConnection): ByteArray = c.writes().last()

        fun full(c: MockConnection) = Scd30Full(c).apply {
            readDelayMs = 0
            pollMs = 0
            resetMs = 0
            c.queueRead(word(0x0342))
            c.queueRead(word(2))
            init()
        }
    }

    @Test
    fun crc() {
        assertEquals(0x92, Scd30Minimal.crc8(b(0xBE, 0xEF)))
        assertEquals(0x81, Scd30Minimal.crc8(b(0, 0)))
    }

    @Test
    fun initSequenceAndRead() {
        val c = MockConnection()
        val m = Scd30Minimal(c)
        assertTrue(c.writes().isEmpty())
        m.readDelayMs = 0
        m.pollMs = 0
        c.queueRead(word(0x0342))
        c.queueRead(word(2))
        m.init()
        assertArrayEquals(cmd(0xD100), c.writes()[0])
        assertArrayEquals(cmd(0x4600), c.writes()[1])
        assertArrayEquals(cmd(0x0010, 0), c.writes()[2])
        c.writes().clear()
        c.queueRead(word(0))
        c.queueRead(word(1))
        c.queueRead(meas(812.5f, 23.25f, 45.5f))
        assertEquals(Scd30Measurement(812.5, 23.25, 45.5), m.read())
        assertEquals(3, c.writes().size)
        assertArrayEquals(cmd(0x0300), last(c))
    }

    @Test
    fun singleValues() {
        val c = MockConnection()
        val s = full(c)
        c.queueRead(word(1)); c.queueRead(meas(400f, 20f, 50f))
        assertEquals(400.0, s.readCo2())
        c.queueRead(word(1)); c.queueRead(meas(400f, -5.5f, 50f))
        assertEquals(-5.5, s.readTemperature())
        c.queueRead(word(1)); c.queueRead(meas(400f, 20f, 61.25f))
        assertEquals(61.25, s.readHumidity())
        c.queueRead(word(1))
        assertTrue(s.dataReady())
        c.queueRead(word(0))
        assertFalse(s.dataReady())
        c.writes().clear()
        c.queueRead(meas(1000f, 21f, 40f))
        assertEquals(1000.0, s.readMeasurement().co2Ppm)
        assertEquals(1, c.writes().size)
    }

    @Test
    fun errors() {
        val c = MockConnection()
        val s = full(c)
        val bad = meas(1f, 2f, 3f)
        bad[17] = (bad[17].toInt() xor 1).toByte()
        c.queueRead(bad)
        assertThrows(Scd30Exception::class.java) { s.readMeasurement() }
        c.failNextReads(1)
        assertThrows(IOException::class.java) { s.readWord(0x0202) }
        s.interval = 0
        s.marginMs = 0
        c.queueRead(word(0))
        assertThrows(Scd30Exception::class.java) { s.read() }
    }

    @Test
    fun startStop() {
        val c = MockConnection()
        val s = full(c)
        for ((pa, mbar) in listOf(101325 to 1013, 70049 to 700, 70050 to 701, 0 to 0)) {
            s.start(pa)
            assertArrayEquals(cmd(0x0010, mbar), last(c))
        }
        val n = c.writes().size
        assertThrows(IllegalArgumentException::class.java) { s.start(69999) }
        assertThrows(IllegalArgumentException::class.java) { s.start(140001) }
        assertEquals(n, c.writes().size)
        s.stop()
        assertArrayEquals(cmd(0x0104), last(c))
    }

    @Test
    fun settings() {
        val c = MockConnection()
        val s = full(c)
        s.setInterval(5)
        assertArrayEquals(cmd(0x4600, 5), last(c))
        c.queueRead(word(5))
        assertEquals(5, s.getInterval())
        assertThrows(IllegalArgumentException::class.java) { s.setInterval(1) }
        assertThrows(IllegalArgumentException::class.java) { s.setInterval(1801) }
        s.setAutoCalibration(true)
        assertArrayEquals(cmd(0x5306, 1), last(c))
        s.setAutoCalibration(false)
        assertArrayEquals(cmd(0x5306, 0), last(c))
        c.queueRead(word(1))
        assertTrue(s.getAutoCalibration())
        s.setForcedCalibration(420)
        assertArrayEquals(cmd(0x5204, 420), last(c))
        c.queueRead(word(400))
        assertEquals(400, s.getForcedCalibration())
        assertThrows(IllegalArgumentException::class.java) { s.setForcedCalibration(399) }
        assertThrows(IllegalArgumentException::class.java) { s.setForcedCalibration(2001) }
        s.setTemperatureOffset(1.5)
        assertArrayEquals(cmd(0x5403, 150), last(c))
        s.setTemperatureOffset(0.014)
        assertArrayEquals(cmd(0x5403, 1), last(c))
        c.queueRead(word(275))
        assertEquals(2.75, s.getTemperatureOffset(), 1e-9)
        assertThrows(IllegalArgumentException::class.java) { s.setTemperatureOffset(-0.5) }
        assertThrows(IllegalArgumentException::class.java) { s.setTemperatureOffset(655.36) }
        assertThrows(IllegalArgumentException::class.java) { s.setTemperatureOffset(Double.NaN) }
        s.setAltitude(520)
        assertArrayEquals(cmd(0x5102, 520), last(c))
        c.queueRead(word(520))
        assertEquals(520, s.getAltitude())
        assertThrows(IllegalArgumentException::class.java) { s.setAltitude(65536) }
        c.queueRead(word(0x0342))
        assertEquals(Pair(3, 66), s.firmwareVersion())
    }

    @Test
    fun rawAndSoftReset() {
        val c = MockConnection()
        val s = full(c)
        c.queueRead(word(0xBEEF))
        assertEquals(0xBEEF, s.readWord(0x1234))
        assertArrayEquals(cmd(0x1234), last(c))
        s.writeWord(0x5102, 0xBEEF)
        assertArrayEquals(b(0x51, 0x02, 0xBE, 0xEF, 0x92), last(c))
        assertThrows(IllegalArgumentException::class.java) { s.writeWord(0x10000, 0) }
        s.start(95000)
        c.writes().clear()
        s.softReset()
        assertEquals(2, c.writes().size)
        assertArrayEquals(cmd(0x0010, 950), last(c))
        s.stop()
        c.writes().clear()
        s.softReset()
        assertEquals(1, c.writes().size)
    }

    @Test
    fun badStoredIntervalFallsBack() {
        val c = MockConnection()
        val s = Scd30Full(c)
        s.readDelayMs = 0
        c.queueRead(word(0x0342))
        c.queueRead(word(0))
        s.init()
        assertEquals(2, s.interval)
    }
}
