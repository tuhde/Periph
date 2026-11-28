package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BQ32000Test {

    private fun MockConnection.reg(reg: Int): Int = registers()[reg] ?: 0

    /** Register writes (register byte plus data) from index [from] on. */
    private fun MockConnection.dataWrites(from: Int): List<ByteArray> =
        writes().subList(from, writes().size).filter { it.size >= 2 }

    @Test
    fun constructorReadsOnly() {
        val conn = MockConnection()
        BQ32000Minimal(conn)
        assertEquals(1, conn.writes().size)
        assertArrayEquals(byteArrayOf(0x00), conn.writes()[0])
    }

    @Test
    fun datetimeDecodeAndWrite() {
        val conn = MockConnection()
        conn.setRegister(0x00, 0xC5, 0xB0, 0xD4, 0x07, 0x28, 0x11, 0x26)
        val rtc = BQ32000Minimal(conn)
        assertEquals(BQ32000Minimal.DateTime(2026, 11, 28, 6, 14, 30, 45), rtc.getDatetime())
        conn.setRegister(0x03, 0x01)
        assertEquals(0, rtc.getDatetime().weekday)

        val before = conn.writes().size
        rtc.setDatetime(2026, 11, 28, 6, 23, 59, 58)
        val w = conn.dataWrites(before)
        assertEquals(1, w.size)
        assertArrayEquals(byteArrayOf(0x00, 0x58, 0x59, 0x23, 0x07, 0x28, 0x11, 0x26), w[0])
        rtc.setDatetime(2000, 1, 2, 0, 0, 0, 0)
        assertEquals(0x01, conn.reg(0x03))

        val n = conn.writes().size
        assertThrows(IllegalArgumentException::class.java) { rtc.setDatetime(2100, 1, 1, 5, 0, 0, 0) }
        assertThrows(IllegalArgumentException::class.java) { rtc.setDatetime(1999, 1, 1, 5, 0, 0, 0) }
        assertThrows(IllegalArgumentException::class.java) { rtc.setDatetime(2026, 1, 1, 7, 0, 0, 0) }
        assertEquals(n, conn.writes().size)
    }

    @Test
    fun oscillatorAndCenturyBits() {
        val conn = MockConnection()
        conn.setRegister(0x00, 0x42, 0xB7, 0x23)
        val rtc = BQ32000Full(conn)
        assertTrue(rtc.oscillatorFailed())
        rtc.clearOscillatorFail()
        assertEquals(0x37, conn.reg(0x01))
        assertFalse(rtc.oscillatorFailed())
        rtc.stopOscillator()
        assertEquals(0xC2, conn.reg(0x00))
        rtc.startOscillator()
        assertEquals(0x42, conn.reg(0x00))
        rtc.setCentury(true, 1)
        assertEquals(0xE3, conn.reg(0x02))
        assertEquals(BQ32000Full.Century(true, 1), rtc.getCentury())
        rtc.setCentury(false)
        assertEquals(0x23, conn.reg(0x02))
    }

    @Test
    fun calibrationEncoding() {
        assertEquals(0x06, BQ32000Full.ppmToCalibration(12.2))
        assertEquals(0x25, BQ32000Full.ppmToCalibration(-20.0))
        assertEquals(0x1F, BQ32000Full.ppmToCalibration(63.0))
        assertEquals(0x3F, BQ32000Full.ppmToCalibration(-126.0))
        assertEquals(0x00, BQ32000Full.ppmToCalibration(-1.0))
        assertThrows(IllegalArgumentException::class.java) { BQ32000Full.ppmToCalibration(64.0) }
        assertThrows(IllegalArgumentException::class.java) { BQ32000Full.ppmToCalibration(-127.0) }
        assertEquals(61.035, BQ32000Full.calibrationToPpm(0x1E), 0.001)
        assertEquals(-126.139, BQ32000Full.calibrationToPpm(0x3F), 0.001)
        assertEquals(0.0, BQ32000Full.calibrationToPpm(0xC0), 0.0)

        val conn = MockConnection()
        conn.setRegister(0x07, 0x80)
        val rtc = BQ32000Full(conn)
        rtc.setCalibration(-20.0)
        assertEquals(0xA5, conn.reg(0x07))
        assertEquals(-20.345, rtc.getCalibration(), 0.001)
        val n = conn.writes().size
        assertThrows(IllegalArgumentException::class.java) { rtc.setCalibration(100.0) }
        assertEquals(n, conn.writes().size)
    }

    @Test
    fun irqAndCalibrationOutput() {
        val conn = MockConnection()
        conn.setRegister(0x07, 0xC5)
        val rtc = BQ32000Full(conn)
        rtc.setIrq(false)
        assertEquals(0x05, conn.reg(0x07))
        rtc.setIrq(true)
        assertEquals(0x85, conn.reg(0x07))

        var before = conn.writes().size
        rtc.setCalibrationOutput(1)
        val w = conn.dataWrites(before)
        assertArrayEquals(byteArrayOf(0x20, 0x5E), w[0])
        assertArrayEquals(byteArrayOf(0x21, 0xC7.toByte()), w[1])
        assertArrayEquals(byteArrayOf(0x22, 0x01), w[2])
        assertEquals(0xC5, conn.reg(0x07))

        before = conn.writes().size
        rtc.setCalibrationOutput(512)
        assertArrayEquals(byteArrayOf(0x22, 0x00), conn.dataWrites(before)[2])
        rtc.setCalibrationOutput(null)
        assertEquals(0x85, conn.reg(0x07))
        assertThrows(IllegalArgumentException::class.java) { rtc.setCalibrationOutput(32768) }
    }

    @Test
    fun trickleChargerAndRawAccess() {
        val conn = MockConnection()
        conn.setRegister(0x08, 0x90, 0xAA)
        val rtc = BQ32000Full(conn)
        rtc.enableTrickleCharge()
        assertEquals(0xA5, conn.reg(0x09))
        assertEquals(0xB0, conn.reg(0x08))
        rtc.enableTrickleCharge(true)
        assertEquals(0xE5, conn.reg(0x09))
        rtc.disableTrickleCharge()
        assertEquals(0x90, conn.reg(0x08))
        assertEquals(0xAA, conn.reg(0x09))

        rtc.writeRegister(0x08, 0xFF)
        assertEquals(0xB0, conn.reg(0x08))
        rtc.writeRegister(0x09, 0x00)
        assertEquals(0xA0, conn.reg(0x09))
        rtc.writeRegister(0x07, 0x5A)
        assertEquals(0x5A, rtc.readRegister(0x07))
        assertThrows(IllegalArgumentException::class.java) { rtc.readRegister(0x0A) }
        assertThrows(IllegalArgumentException::class.java) { rtc.writeRegister(0x22, 1) }
    }
}
