package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Ds1371Test {

    private fun MockConnection.reg(reg: Int): Int = registers()[reg] ?: 0

    /** Register writes (register byte plus data) from index [from] on. */
    private fun MockConnection.dataWrites(from: Int): List<ByteArray> =
        writes().subList(from, writes().size).filter { it.size >= 2 }

    private fun bytes(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    private fun make(control: Int, status: Int): MockConnection =
        MockConnection().also { it.setRegister(0x00, 0, 0, 0, 0, 0, 0, 0, control, status) }

    private fun assertWrites(got: List<ByteArray>, vararg want: ByteArray) {
        assertEquals(want.size, got.size)
        want.forEachIndexed { i, w -> assertArrayEquals(w, got[i], "write $i") }
    }

    @Test
    fun constructorReadsOnly() {
        val conn = make(0x06, 0x80)
        Ds1371Full(conn)
        assertEquals(1, conn.writes().size)
        assertArrayEquals(byteArrayOf(0x08), conn.writes()[0])
    }

    @Test
    fun calendarConversion() {
        assertEquals(Ds1371Minimal.DateTime(1970, 1, 1, 4, 0, 0, 0), Ds1371Minimal.secondsToDatetime(0))
        assertEquals(Ds1371Minimal.DateTime(2038, 1, 19, 2, 3, 14, 7), Ds1371Minimal.secondsToDatetime(0x7FFFFFFFL))
        assertEquals(Ds1371Minimal.DateTime(2106, 2, 7, 7, 6, 28, 15), Ds1371Minimal.secondsToDatetime(0xFFFFFFFFL))
        assertEquals(Ds1371Minimal.DateTime(2000, 2, 29, 2, 0, 0, 0), Ds1371Minimal.secondsToDatetime(951782400L))
        assertEquals(1798804800L, Ds1371Minimal.datetimeToSeconds(2027, 1, 1, 12, 0, 0))
        assertEquals(0xFFFFFFFFL, Ds1371Minimal.datetimeToSeconds(2106, 2, 7, 6, 28, 15))
        assertThrows(IllegalArgumentException::class.java) { Ds1371Minimal.datetimeToSeconds(2106, 2, 7, 6, 28, 16) }
        assertThrows(IllegalArgumentException::class.java) { Ds1371Minimal.datetimeToSeconds(2027, 2, 29, 0, 0, 0) }
        assertThrows(IllegalArgumentException::class.java) { Ds1371Minimal.datetimeToSeconds(1969, 12, 31, 0, 0, 0) }
    }

    @Test
    fun counterAndDatetime() {
        val conn = make(0x06, 0x80)
        conn.setRegister(0x00, 0x80, 0x1C, 0x3E, 0x6B)
        val rtc = Ds1371Minimal(conn)
        assertEquals(0x6B3E1C80L, rtc.getSeconds())
        conn.setRegister(0x00, 0xFF, 0xFF, 0xFF, 0xFF)
        assertEquals(0xFFFFFFFFL, rtc.getSeconds())

        val before = conn.writes().size
        rtc.setSeconds(0x12345678L)
        assertWrites(conn.dataWrites(before), bytes(0x00, 0x78, 0x56, 0x34, 0x12), bytes(0x08, 0x01))
        assertThrows(IllegalArgumentException::class.java) { rtc.setSeconds(-1) }
        assertThrows(IllegalArgumentException::class.java) { rtc.setSeconds(1L shl 32) }

        conn.setRegister(0x00, 0xC0, 0x87, 0x37, 0x6B)
        assertEquals(Ds1371Minimal.DateTime(2027, 1, 1, 5, 11, 2, 24), rtc.getDatetime())
        rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0)
        assertEquals(1798804800L, rtc.getSeconds())
        assertThrows(IllegalArgumentException::class.java) { rtc.setDatetime(2027, 1, 1, 0, 12, 0, 0) }
    }

    @Test
    fun oscillatorAndSquareWave() {
        val conn = make(0x06, 0x81)
        val rtc = Ds1371Full(conn)
        assertTrue(rtc.oscillatorStopped())
        val before = conn.writes().size
        rtc.clearOscillatorFlag()
        assertWrites(conn.dataWrites(before), bytes(0x08, 0x01))
        rtc.stopOscillator()
        assertEquals(0x86, conn.reg(0x07))
        rtc.startOscillator()
        assertEquals(0x06, conn.reg(0x07))
        rtc.setSquareWave(4096)
        assertEquals(0x02, conn.reg(0x07))
        rtc.setSquareWave(null)
        assertEquals(0x0A, conn.reg(0x07))
        assertThrows(IllegalArgumentException::class.java) { rtc.setSquareWave(2) }
        assertEquals(0x0A, rtc.getControl())
    }

    @Test
    fun alarmAndWatchdogSequences() {
        val conn = make(0x66, 0x00)
        val rtc = Ds1371Full(conn)
        var before = conn.writes().size
        rtc.setAlarm(5)
        assertWrites(conn.dataWrites(before), bytes(0x07, 0x06), bytes(0x04, 5, 0, 0), bytes(0x07, 0x4F))
        rtc.setAlarm(0x123456, false)
        assertEquals(0x4E, conn.reg(0x07))
        assertEquals(0x12, conn.reg(0x06))
        assertThrows(IllegalArgumentException::class.java) { rtc.setAlarm(0) }
        assertThrows(IllegalArgumentException::class.java) { rtc.setAlarm(0x1000000) }

        conn.setRegister(0x07, 0x46)
        before = conn.writes().size
        rtc.setWatchdog(2048)
        assertWrites(conn.dataWrites(before), bytes(0x07, 0x26), bytes(0x04, 0x00, 0x08, 0x00), bytes(0x07, 0x6F))
        assertThrows(IllegalArgumentException::class.java) { rtc.setWatchdog(0) }
        assertEquals(2048, rtc.getWatchdog())
        before = conn.writes().size
        rtc.feedWatchdog()
        assertEquals(before + 1, conn.writes().size)
        assertArrayEquals(byteArrayOf(0x04), conn.writes()[before])

        rtc.disableAlarm()
        assertEquals(0x2E, conn.reg(0x07))
        rtc.writeRam(bytes(1, 2, 3))
        assertArrayEquals(bytes(1, 2, 3), rtc.readRam())
        assertThrows(IllegalArgumentException::class.java) { rtc.writeRam(bytes(1, 2)) }
    }

    @Test
    fun flagsAndInterrupts() {
        val conn = make(0x06, 0x81)
        val rtc = Ds1371Full(conn)
        assertTrue(rtc.alarmFlag())
        rtc.clearAlarmFlag()
        assertEquals(0x80, conn.reg(0x08))

        conn.setRegister(0x08, 0x01)
        assertEquals(Ds1371Full.STATUS_ALARM, rtc.pollInterrupt())
        assertEquals(0x00, conn.reg(0x08))
        var before = conn.writes().size
        assertEquals(0, rtc.pollInterrupt())
        assertTrue(conn.dataWrites(before).isEmpty())
        assertFalse(rtc.alarmFlag())

        conn.setRegister(0x07, 0x06)
        before = conn.writes().size
        rtc.enableInterrupt(Ds1371Full.SOURCE_WATCHDOG)
        assertWrites(conn.dataWrites(before), bytes(0x07, 0x26), bytes(0x07, 0x6F))
        rtc.enableInterrupt(Ds1371Full.SOURCE_ALARM)
        assertEquals(0x4F, conn.reg(0x07))
        rtc.disableInterrupt(Ds1371Full.SOURCE_ALARM)
        assertEquals(0x06, conn.reg(0x07))
        assertThrows(IllegalArgumentException::class.java) { rtc.enableInterrupt(3) }
        assertThrows(IllegalArgumentException::class.java) { rtc.disableInterrupt(0) }
    }
}
