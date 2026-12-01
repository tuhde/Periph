package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PCF8563Test {

    private fun MockConnection.lastWrite(reg: Int): Int =
        writes().lastOrNull { it.size == 2 && (it[0].toInt() and 0xFF) == reg }?.let { it[1].toInt() and 0xFF } ?: -1

    private fun MockConnection.reg(reg: Int): Int = registers()[reg] ?: 0

    private fun MockConnection.dataWrites(from: Int): List<ByteArray> =
        writes().subList(from, writes().size).filter { it.size > 1 }

    @Test
    fun constructorWritesNothing() {
        val conn = MockConnection()
        PCF8563Minimal(conn)
        assertTrue(conn.dataWrites(0).isEmpty())
    }

    @Test
    fun datetimeDecodeAndSingleBurst() {
        val conn = MockConnection()
        conn.setRegister(0x02, 0xC5, 0x30, 0x14, 0x23, 0x03, 0x89, 0x26)
        val rtc = PCF8563Minimal(conn)
        assertEquals(PCF8563Minimal.DateTime(2026, 9, 23, 3, 14, 30, 45), rtc.getDatetime())

        val before = conn.writes().size
        rtc.setDatetime(2026, 12, 31, 4, 23, 59, 58)
        val w = conn.dataWrites(before)
        assertEquals(1, w.size)
        assertArrayEquals(byteArrayOf(0x02, 0x58, 0x59, 0x23, 0x31, 0x04, 0x12, 0x26), w[0])

        val n = conn.writes().size
        assertThrows(IllegalArgumentException::class.java) { rtc.setDatetime(2100, 1, 1, 5, 0, 0, 0) }
        assertThrows(IllegalArgumentException::class.java) { rtc.setDatetime(1999, 1, 1, 5, 0, 0, 0) }
        assertEquals(n, conn.writes().size)
    }

    @Test
    fun voltageLowAndStop() {
        val conn = MockConnection()
        val rtc = PCF8563Full(conn)
        conn.setRegister(0x02, 0xD9)
        assertFalse(rtc.clockValid())
        rtc.clearVl()
        assertEquals(0x59, conn.reg(0x02))
        assertTrue(rtc.clockValid())

        conn.setRegister(0x00, 0x88)
        rtc.stop()
        assertEquals(0x28, conn.reg(0x00))
        rtc.start()
        assertEquals(0x08, conn.reg(0x00))
    }

    @Test
    fun alarmRoundTripAndDisable() {
        val conn = MockConnection()
        val rtc = PCF8563Full(conn)
        conn.setRegister(0x01, 0x0E)
        val alarm = PCF8563Full.Alarm(minute = 45, weekday = 6)
        rtc.setAlarm(alarm)
        assertEquals(listOf(0x45, 0x80, 0x80, 0x06), (0x09..0x0C).map { conn.reg(it) })
        assertEquals(alarm, rtc.getAlarm())
        assertEquals(0x06, conn.lastWrite(0x01))

        conn.setRegister(0x01, 0x02)
        rtc.disableAlarm()
        assertEquals(listOf(0x80, 0x80, 0x80, 0x80), (0x09..0x0C).map { conn.reg(it) })
        assertEquals(0x0C, conn.lastWrite(0x01))
        assertEquals(PCF8563Full.Alarm(), rtc.getAlarm())
    }

    @Test
    fun timer() {
        val conn = MockConnection()
        val rtc = PCF8563Full(conn)
        rtc.configureTimer(30, PCF8563Full.SourceClock.HZ_1, pulsed = true)
        assertEquals(30, conn.reg(0x0F))
        assertEquals(0x82, conn.reg(0x0E))
        assertEquals(0x1C, conn.reg(0x01))
        rtc.configureTimer(3, PCF8563Full.SourceClock.HZ_1_60)
        assertEquals(0x83, conn.reg(0x0E))
        assertEquals(0x0C, conn.reg(0x01))
        rtc.disableTimer()
        assertEquals(0x03, conn.reg(0x0E))
        conn.setRegister(0x0F, 17)
        assertEquals(17, rtc.readTimer())
        assertThrows(IllegalArgumentException::class.java) { rtc.configureTimer(0, PCF8563Full.SourceClock.HZ_1) }
    }

    @Test
    fun clockOutputAndCentury() {
        val conn = MockConnection()
        val rtc = PCF8563Full(conn)
        rtc.setClockOutput(1)
        assertEquals(0x83, conn.reg(0x0D))
        rtc.setClockOutput(1024)
        assertEquals(0x81, conn.reg(0x0D))
        rtc.setClockOutput(null)
        assertEquals(0x00, conn.reg(0x0D))
        assertThrows(IllegalArgumentException::class.java) { rtc.setClockOutput(2048) }

        conn.setRegister(0x07, 0x12)
        rtc.setCentury(1)
        assertEquals(0x92, conn.reg(0x07))
        rtc.setCentury(0)
        assertEquals(0x12, conn.reg(0x07))
    }

    @Test
    fun flagsAndInterrupts() {
        val conn = MockConnection()
        val rtc = PCF8563Full(conn)
        conn.setRegister(0x01, 0x1F)
        assertTrue(rtc.alarmFlag())
        assertTrue(rtc.timerFlag())
        rtc.clearAlarmFlag()
        assertEquals(0x17, conn.lastWrite(0x01))
        conn.setRegister(0x01, 0x1F)
        rtc.clearTimerFlag()
        assertEquals(0x1B, conn.lastWrite(0x01))

        conn.setRegister(0x01, 0x1B)
        assertEquals(PCF8563Full.SOURCE_ALARM, rtc.pollInterrupt())
        assertEquals(0x17, conn.lastWrite(0x01))
        conn.setRegister(0x01, 0x0C)
        assertEquals(PCF8563Full.SOURCE_ALARM or PCF8563Full.SOURCE_TIMER, rtc.pollInterrupt())
        assertEquals(0x00, conn.lastWrite(0x01))
        conn.setRegister(0x01, 0x03)
        val before = conn.writes().size
        assertEquals(0, rtc.pollInterrupt())
        assertTrue(conn.dataWrites(before).isEmpty())

        conn.setRegister(0x01, 0x00)
        rtc.enableInterrupt(PCF8563Full.SOURCE_ALARM or PCF8563Full.SOURCE_TIMER)
        assertEquals(0x0F, conn.reg(0x01))
        conn.setRegister(0x01, 0x13)
        rtc.disableInterrupt(PCF8563Full.SOURCE_ALARM)
        assertEquals(0x1D, conn.reg(0x01))
    }
}
