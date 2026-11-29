package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Ds1307Test {

    private fun MockConnection.reg(reg: Int): Int = registers()[reg] ?: 0

    /** Register writes (register byte plus data) from index [from] on. */
    private fun MockConnection.dataWrites(from: Int): List<ByteArray> =
        writes().subList(from, writes().size).filter { it.size >= 2 }

    private fun bytes(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun constructorReadsOnly() {
        val conn = MockConnection()
        Ds1307Minimal(conn)
        assertEquals(1, conn.writes().size)
        assertArrayEquals(byteArrayOf(0x00), conn.writes()[0])
    }

    @Test
    fun datetimeDecodeAndWrite() {
        val conn = MockConnection()
        conn.setRegister(0x00, 0xC5, 0x30, 0x14, 0x07, 0x29, 0x11, 0x26)
        val rtc = Ds1307Minimal(conn)
        assertEquals(Ds1307Minimal.DateTime(2026, 11, 29, 7, 14, 30, 45), rtc.getDatetime())
        for ((raw, hour) in listOf(0x62 to 14, 0x52 to 0, 0x72 to 12, 0x51 to 11, 0x23 to 23)) {
            conn.setRegister(0x02, raw)
            assertEquals(hour, rtc.getDatetime().hour, "HOURS 0x${raw.toString(16)}")
        }

        var before = conn.writes().size
        rtc.setDatetime(2026, 11, 29, 7, 23, 59, 58)
        val w = conn.dataWrites(before)
        assertEquals(1, w.size)
        assertArrayEquals(bytes(0x00, 0x58, 0x59, 0x23, 0x07, 0x29, 0x11, 0x26), w[0])

        before = conn.writes().size
        val bad = listOf(
            intArrayOf(2100, 1, 1, 5, 0, 0, 0), intArrayOf(1999, 1, 1, 5, 0, 0, 0), intArrayOf(2026, 1, 1, 0, 0, 0, 0),
            intArrayOf(2026, 1, 1, 8, 0, 0, 0), intArrayOf(2026, 13, 1, 1, 0, 0, 0), intArrayOf(2026, 1, 32, 1, 0, 0, 0),
            intArrayOf(2026, 1, 1, 1, 24, 0, 0), intArrayOf(2026, 1, 1, 1, 0, 60, 0), intArrayOf(2026, 1, 1, 1, 0, 0, 60),
        )
        for (b in bad) {
            assertThrows(IllegalArgumentException::class.java) { rtc.setDatetime(b[0], b[1], b[2], b[3], b[4], b[5], b[6]) }
        }
        assertTrue(conn.dataWrites(before).isEmpty())
    }

    @Test
    fun haltStart() {
        val conn = MockConnection()
        conn.setRegister(0x00, 0x42)
        val rtc = Ds1307Full(conn)
        assertTrue(rtc.isRunning() && rtc.valid())
        rtc.halt()
        assertEquals(0xC2, conn.reg(0x00))
        assertFalse(rtc.isRunning())
        assertFalse(rtc.valid())
        rtc.start()
        assertEquals(0x42, conn.reg(0x00))
    }

    @Test
    fun partialAccess() {
        val conn = MockConnection()
        conn.setRegister(0x00, 0x05, 0x07, 0x69, 0x03, 0x31, 0x12, 0x99)
        val rtc = Ds1307Full(conn)
        assertEquals(Ds1307Full.Time(21, 7, 5), rtc.getTime())
        assertEquals(Ds1307Full.Date(2099, 12, 31, 3), rtc.getDate())

        conn.setRegister(0x00, 0x80, 0x00, 0x40)
        var before = conn.writes().size
        rtc.setTime(13, 45, 30)
        assertArrayEquals(bytes(0x00, 0xB0, 0x45, 0x61), conn.dataWrites(before).single())
        conn.setRegister(0x00, 0x00, 0x00, 0x00)
        before = conn.writes().size
        rtc.setTime(0, 0, 9)
        assertArrayEquals(bytes(0x00, 0x09, 0x00, 0x00), conn.dataWrites(before).single())

        before = conn.writes().size
        rtc.setDate(2024, 2, 29, 4)
        assertArrayEquals(bytes(0x03, 0x04, 0x29, 0x02, 0x24), conn.dataWrites(before).single())

        before = conn.writes().size
        assertThrows(IllegalArgumentException::class.java) { rtc.setTime(24, 0, 0) }
        assertThrows(IllegalArgumentException::class.java) { rtc.setDate(2026, 0, 1, 1) }
        assertTrue(conn.dataWrites(before).isEmpty())
    }

    @Test
    fun hourMode() {
        val conn = MockConnection()
        conn.setRegister(0x02, 0x00)
        val rtc = Ds1307Full(conn)
        rtc.setHourMode(true)
        assertEquals(0x52, conn.reg(0x02))
        conn.setRegister(0x02, 0x12)
        rtc.setHourMode(true)
        assertEquals(0x72, conn.reg(0x02))
        conn.setRegister(0x02, 0x23)
        rtc.setHourMode(true)
        assertEquals(0x71, conn.reg(0x02))
        rtc.setHourMode(false)
        assertEquals(0x23, conn.reg(0x02))
    }

    @Test
    fun squareWaveAndOutput() {
        val conn = MockConnection()
        conn.setRegister(0x07, 0x83)
        val rtc = Ds1307Full(conn)
        for ((hz, value) in listOf(1 to 0x90, 4096 to 0x91, 8192 to 0x92, 32768 to 0x93)) {
            rtc.setSquareWave(hz)
            assertEquals(value, conn.reg(0x07), "$hz Hz")
        }
        rtc.setSquareWave(null)
        assertEquals(0x83, conn.reg(0x07))
        assertThrows(IllegalArgumentException::class.java) { rtc.setSquareWave(512) }
        rtc.setSquareWave(1)
        rtc.setOutput(false)
        assertEquals(0x00, conn.reg(0x07))
        rtc.setOutput(true)
        assertEquals(0x80, conn.reg(0x07))
        assertEquals(0x80, rtc.getControl())
    }

    @Test
    fun ram() {
        val conn = MockConnection()
        val rtc = Ds1307Full(conn)
        var before = conn.writes().size
        rtc.writeRam(0, "Hi".toByteArray())
        assertArrayEquals(bytes(0x08, 'H'.code, 'i'.code), conn.dataWrites(before).single())
        assertArrayEquals("Hi".toByteArray(), rtc.readRam(0, 2))
        rtc.writeRam(55, bytes(0xA5))
        assertEquals(0xA5, conn.reg(0x3F))
        assertArrayEquals(bytes(0xA5), rtc.readRam(55, 1))
        before = conn.writes().size
        assertThrows(IllegalArgumentException::class.java) { rtc.readRam(56, 1) }
        assertThrows(IllegalArgumentException::class.java) { rtc.readRam(50, 7) }
        assertThrows(IllegalArgumentException::class.java) { rtc.writeRam(55, bytes(1, 2)) }
        assertThrows(IllegalArgumentException::class.java) { rtc.readRam(0, 0) }
        assertThrows(IllegalArgumentException::class.java) { rtc.writeRam(0, ByteArray(0)) }
        assertEquals(before, conn.writes().size)
    }
}
