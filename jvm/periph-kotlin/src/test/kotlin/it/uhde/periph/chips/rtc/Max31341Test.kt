package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class Max31341Test {

    private fun MockConnection.reg(reg: Int): Int = registers()[reg] ?: 0

    /** Register writes (register byte plus data) from index [from] on. */
    private fun MockConnection.dataWrites(from: Int): List<ByteArray> =
        writes().subList(from, writes().size).filter { it.size >= 2 }

    private fun bytes(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    private fun make(cfg1: Int = 0x07, cfg2: Int = 0x0C, revid: Int = 0x10): MockConnection =
        MockConnection().also {
            it.setRegister(0x00, cfg1, cfg2, 0, 0, 0, 0)
            it.setRegister(0x59, revid)
        }

    private fun assertWrites(got: List<ByteArray>, vararg want: ByteArray) {
        assertEquals(want.size, got.size, "write count")
        want.forEachIndexed { i, w -> assertArrayEquals(w, got[i], "write $i") }
    }

    private class TestRtc(conn: MockConnection) : Max31341Minimal(conn) {
        val delays = mutableListOf<Long>()
        override fun sleep(ms: Long) {
            delays.add(ms)
        }
    }

    private fun iae(block: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { block() }
    }

    @Test
    fun initLeavesResetAndStartsOscillator() {
        val c = make(0x0E, 0x08)
        Max31341Minimal(c)
        assertWrites(c.dataWrites(0), bytes(0x00, 0x07), bytes(0x01, 0x0C))
    }

    @Test
    fun initRunningNoWrite() {
        val c = make()
        Max31341Minimal(c)
        assertWrites(c.dataWrites(0))
    }

    @Test
    fun initWrongRevision() {
        assertThrows(IOException::class.java) { Max31341Minimal(make(revid = 0x20)) }
    }

    @Test
    fun datetime() {
        val c = make()
        val rtc = TestRtc(c)
        c.setRegister(0x06, 0x07, 0x45, 0x13, 0x01, 0x30, 0x11, 0x26)
        assertEquals(Max31341Minimal.DateTime(2026, 11, 30, 1, 13, 45, 7), rtc.getDatetime())
        c.setRegister(0x0B, 0x82, 0x05)
        assertEquals(2105, rtc.getDatetime().year)
        var from = c.writes().size
        rtc.setDatetime(2026, 11, 30, 1, 23, 59, 58)
        assertWrites(c.dataWrites(from), bytes(0x06, 0x58, 0x59, 0x23, 0x01, 0x30, 0x11, 0x26), bytes(0x01, 0x0E), bytes(0x01, 0x0C))
        assertEquals(listOf(10L), rtc.delays)
        from = c.writes().size
        rtc.setDatetime(2199, 12, 31, 7, 0, 0, 0)
        assertArrayEquals(bytes(0x06, 0x00, 0x00, 0x00, 0x07, 0x31, 0x92, 0x99), c.dataWrites(from)[0])
        from = c.writes().size
        iae { rtc.setDatetime(1999, 1, 1, 1, 0, 0, 0) }
        iae { rtc.setDatetime(2200, 1, 1, 1, 0, 0, 0) }
        iae { rtc.setDatetime(2026, 13, 1, 1, 0, 0, 0) }
        iae { rtc.setDatetime(2026, 1, 1, 0, 0, 0, 0) }
        iae { rtc.setDatetime(2026, 1, 1, 1, 24, 0, 0) }
        assertWrites(c.dataWrites(from))
    }

    @Test
    fun flagBookkeeping() {
        val c = make()
        val rtc = Max31341Full(c)
        c.setRegister(0x05, Max31341Full.STATUS_OSC_STOP or Max31341Full.SOURCE_ALARM1)
        assertTrue(rtc.oscillatorStopped())
        c.setRegister(0x05, 0)
        assertFalse(rtc.oscillatorStopped())
        assertTrue(rtc.alarmFlag(1))
        assertFalse(rtc.alarmFlag(1))
        c.setRegister(0x05, Max31341Full.SOURCE_TIMER)
        assertFalse(rtc.alarmFlag(2))
        c.setRegister(0x05, Max31341Full.SOURCE_ALARM2)
        assertEquals(Max31341Full.SOURCE_TIMER or Max31341Full.SOURCE_ALARM2, rtc.clearFlags())
        c.setRegister(0x05, 0)
        assertEquals(0, rtc.pollInterrupt())
    }

    @Test
    fun oscillatorAndReset() {
        val c = make()
        val rtc = Max31341Full(c)
        val from = c.writes().size
        rtc.stopOscillator()
        rtc.startOscillator()
        rtc.softReset()
        assertWrites(c.dataWrites(from), bytes(0x00, 0x0F), bytes(0x00, 0x07), bytes(0x00, 0x06), bytes(0x00, 0x07))
    }

    @Test
    fun alarms() {
        val c = make()
        val rtc = Max31341Full(c)
        var from = c.writes().size
        val hms = Max31341Full.Alarm(second = 30, minute = 15, hour = 7)
        rtc.setAlarm(1, hms)
        assertArrayEquals(bytes(0x0D, 0x30, 0x15, 0x07, 0x80), c.dataWrites(from)[0])
        assertEquals(0x01, c.reg(0x04) and 0x01)
        assertEquals(hms, rtc.getAlarm(1))
        from = c.writes().size
        val day = Max31341Full.Alarm(0, 0, 12, day = 5)
        rtc.setAlarm(1, day)
        assertArrayEquals(bytes(0x0D, 0x00, 0x00, 0x12, 0x45), c.dataWrites(from)[0])
        assertEquals(day, rtc.getAlarm(1))
        from = c.writes().size
        rtc.setAlarm(1, Max31341Full.Alarm())
        assertArrayEquals(bytes(0x0D, 0x80, 0x80, 0x80, 0x80), c.dataWrites(from)[0])
        from = c.writes().size
        val date = Max31341Full.Alarm(minute = 5, hour = 6, date = 31)
        rtc.setAlarm(2, date)
        assertArrayEquals(bytes(0x11, 0x05, 0x06, 0x31), c.dataWrites(from)[0])
        assertEquals(0x02, c.reg(0x04) and 0x02)
        assertEquals(date, rtc.getAlarm(2))
        rtc.disableAlarm(2)
        assertEquals(0x01, c.reg(0x04) and 0x03)
        iae { rtc.setAlarm(3, Max31341Full.Alarm()) }
        iae { rtc.setAlarm(2, Max31341Full.Alarm(second = 1)) }
        iae { rtc.setAlarm(1, Max31341Full.Alarm(minute = 1)) }
        iae { rtc.setAlarm(1, Max31341Full.Alarm(0, 0, 0, 1, 1)) }
        iae { rtc.setAlarm(1, Max31341Full.Alarm(second = 60)) }
        iae { rtc.setAlarm(2, Max31341Full.Alarm(minute = 0, hour = 0, day = 8)) }
        iae { rtc.getAlarm(0) }
        iae { rtc.alarmFlag(3) }
    }

    @Test
    fun squareWaveAndExternalClock() {
        val c = make()
        val rtc = Max31341Full(c)
        rtc.setSquareWave(1)
        assertEquals(0x01, c.reg(0x00))
        rtc.setSquareWave(8192)
        assertEquals(0x05, c.reg(0x00))
        rtc.setSquareWave(null)
        assertEquals(0x45, c.reg(0x00))
        iae { rtc.setSquareWave(2) }
        c.setRegister(0x00, 0x07)
        rtc.setExternalClock(50)
        assertEquals(0x97, c.reg(0x00))
        assertEquals(0x01, c.reg(0x58))
        rtc.setExternalClock(1)
        assertEquals(0x87, c.reg(0x00))
        assertEquals(0x00, c.reg(0x58))
        rtc.setExternalClock(null)
        assertEquals(0x07, c.reg(0x00))
        assertEquals(0x02, c.reg(0x58))
        iae { rtc.setExternalClock(100) }
    }

    @Test
    fun timer() {
        val c = make()
        val rtc = Max31341Full(c)
        val from = c.writes().size
        rtc.setTimer(32, 16, true)
        assertWrites(c.dataWrites(from), bytes(0x03, 0x07), bytes(0x15, 32), bytes(0x03, 0x17))
        rtc.pauseTimer()
        assertEquals(0x37, c.reg(0x03))
        rtc.resumeTimer()
        assertEquals(0x17, c.reg(0x03))
        rtc.stopTimer()
        assertEquals(0x07, c.reg(0x03))
        c.setRegister(0x14, 0x2A)
        assertEquals(0x2A, rtc.readTimer())
        iae { rtc.setTimer(0, 16) }
        iae { rtc.setTimer(256, 16) }
        iae { rtc.setTimer(10, 100) }
    }

    @Test
    fun analogPowerAndInputs() {
        val c = make()
        val rtc = Max31341Full(c)
        c.setRegister(0x56, 0x0D)
        rtc.setComparator(2.0, true)
        assertEquals(0x0C, c.reg(0x56))
        assertEquals(0x20, c.reg(0x01) and 0x30)
        assertEquals(0x40, c.reg(0x02) and 0x40)
        rtc.setComparator(1.3)
        assertEquals(0x00, c.reg(0x01) and 0x30)
        iae { rtc.setComparator(1.5) }
        rtc.setPowerManagement()
        assertEquals(0x01, c.reg(0x56))
        rtc.setPowerManagement(true)
        assertEquals(0x0D, c.reg(0x56))
        rtc.setPowerManagement(false)
        assertEquals(0x05, c.reg(0x56))
        rtc.setTrickleCharger(3)
        assertEquals(0x08, c.reg(0x57))
        rtc.setTrickleCharger(11, true)
        assertEquals(0x0F, c.reg(0x57))
        rtc.setTrickleCharger(null)
        assertEquals(0x00, c.reg(0x57))
        iae { rtc.setTrickleCharger(4) }
        rtc.setDigitalInterruptPolarity(true)
        assertEquals(0x20, c.reg(0x02) and 0x20)
        c.setRegister(0x01, 0x0C)
        rtc.setTimeout(false)
        assertEquals(0x04, c.reg(0x01))
        rtc.setTimeout(true)
        val from = c.writes().size
        rtc.enterDataRetention()
        rtc.exitDataRetention()
        assertWrites(c.dataWrites(from), bytes(0x01, 0x4C), bytes(0x00, 0x0F), bytes(0x01, 0x0C), bytes(0x00, 0x07))
    }

    @Test
    fun ramRevisionAndInterrupts() {
        val c = make()
        val rtc = Max31341Full(c)
        val from = c.writes().size
        rtc.writeRam(60, "abcd".toByteArray())
        assertWrites(c.dataWrites(from), bytes(0x52, 'a'.code, 'b'.code, 'c'.code, 'd'.code))
        assertArrayEquals("abcd".toByteArray(), rtc.readRam(60, 4))
        iae { rtc.readRam(61, 4) }
        iae { rtc.readRam(64, 1) }
        iae { rtc.readRam(0, 0) }
        iae { rtc.writeRam(63, bytes(1, 2)) }
        assertEquals(1, rtc.revision())
        c.setRegister(0x00, 0x07)
        c.setRegister(0x04, 0x00)
        rtc.enableInterrupt(Max31341Full.SOURCE_TIMER or Max31341Full.SOURCE_DIGITAL or Max31341Full.SOURCE_ANALOG)
        assertEquals(0x34, c.reg(0x04))
        assertEquals(0x47, c.reg(0x00))
        rtc.disableInterrupt(Max31341Full.SOURCE_DIGITAL)
        assertEquals(0x24, c.reg(0x04))
        iae { rtc.enableInterrupt(0) }
        iae { rtc.enableInterrupt(0x08) }
        iae { rtc.disableInterrupt(0x40) }
    }
}
