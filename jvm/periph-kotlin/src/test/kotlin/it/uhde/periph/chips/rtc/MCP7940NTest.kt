package it.uhde.periph.chips.rtc

import it.uhde.periph.chips.rtc.MCP7940NFull.AlarmMatch
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MCP7940NTest {

    private fun MockConnection.reg(reg: Int): Int = registers()[reg] ?: 0

    private fun MockConnection.regs(start: Int, n: Int): List<Int> = (0 until n).map { reg(start + it) }

    private fun MockConnection.dataWrites(): List<ByteArray> = writes().filter { it.size >= 2 }

    private fun bytes(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    private fun make(): MockConnection = MockConnection().also {
        it.setRegister(0x00, *IntArray(0x20))
        it.setRegister(0x07, 0x80)
    }

    private fun iae(block: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { block() }
    }

    private class FakePin : InputPin {
        var handler: EdgeHandler? = null
        var trigger: EdgeTrigger? = null
        override fun onEdge(handler: EdgeHandler, trigger: EdgeTrigger) {
            this.handler = handler
            this.trigger = trigger
        }
        override fun offEdge(handler: EdgeHandler) {
            this.handler = null
        }
        override fun isHigh(): Boolean = true
        override fun close() {}
    }

    @Test
    fun initReadsOnly() {
        val c = make()
        MCP7940NMinimal(c)
        assertTrue(c.dataWrites().isEmpty())
        assertEquals(2, c.writes().size)
    }

    @Test
    fun datetime() {
        val c = make()
        c.setRegister(0x00, 0x87, 0x45, 0x13, 0x29, 0x29, 0x11, 0x26)
        val rtc = MCP7940NMinimal(c)
        assertEquals(MCP7940NMinimal.DateTime(2026, 11, 29, 0, 13, 45, 7), rtc.getDatetime())
        c.setRegister(0x03, 0x07)
        assertEquals(6, rtc.getDatetime().weekday)
        for ((r, h) in listOf(0x52 to 0, 0x72 to 12, 0x71 to 23)) {
            c.setRegister(0x02, r)
            assertEquals(h, rtc.getDatetime().hour)
        }
        c.setRegister(0x03, 0x1B)
        c.writes().clear()
        rtc.setDatetime(2027, 1, 2, 6, 23, 59, 58)
        assertEquals(1, c.dataWrites().size)
        assertArrayEquals(bytes(0x00, 0xD8, 0x59, 0x23, 0x0F, 0x02, 0x01, 0x27), c.dataWrites()[0])
        c.writes().clear()
        iae { rtc.setDatetime(2100, 1, 1, 0, 0, 0, 0) }
        iae { rtc.setDatetime(2027, 1, 1, 7, 0, 0, 0) }
        iae { rtc.setDatetime(2027, 13, 1, 0, 0, 0, 0) }
        assertTrue(c.writes().isEmpty())
    }

    @Test
    fun oscillatorBatteryPowerFail() {
        val c = make()
        val rtc = MCP7940NFull(c)
        c.setRegister(0x00, 0x45)
        c.setRegister(0x03, 0x34)
        assertTrue(rtc.oscillatorRunning())
        rtc.startOscillator()
        assertEquals(0xC5, c.reg(0x00))
        rtc.stopOscillator()
        assertEquals(0x45, c.reg(0x00))
        c.setRegister(0x03, 0x14)
        assertTrue(rtc.powerFailed())
        rtc.enableBattery(true)
        assertEquals(0x0C, c.reg(0x03))
        rtc.enableBattery(false)
        assertEquals(0x04, c.reg(0x03))
        c.setRegister(0x03, 0x1C)
        rtc.clearPowerFail()
        assertEquals(0x0C, c.reg(0x03))
        c.setRegister(0x05, 0x22)
        assertTrue(rtc.isLeapYear())
        c.setRegister(0x05, 0x02)
        assertFalse(rtc.isLeapYear())
        c.setRegister(0x18, 0x26, 0x09, 0x14, 0x63, 0x05, 0x69, 0x15, 0x63)
        val t = rtc.readPowerFailTimes()
        assertEquals(MCP7940NFull.PowerFailTime(3, 14, 9, 26), t.powerDown)
        assertEquals(MCP7940NFull.PowerFailTime(3, 15, 21, 5), t.powerUp)
    }

    @Test
    fun alarms() {
        val c = make()
        val rtc = MCP7940NFull(c)
        rtc.setAlarm(0, MCP7940NFull.Alarm(30, 15, 7, 1, 24, 12, AlarmMatch.ALL))
        assertEquals(listOf(0x30, 0x15, 0x07, 0x72, 0x24, 0x12), c.regs(0x0A, 6))
        assertEquals(0x90, c.reg(0x07))
        assertEquals(MCP7940NFull.AlarmStatus(30, 15, 7, 1, 24, 12, AlarmMatch.ALL, false, false, true), rtc.getAlarm(0))
        c.setRegister(0x0D, 0x7A)
        rtc.setAlarm(1, MCP7940NFull.Alarm(second = 5, match = AlarmMatch.SECONDS, activeHigh = true))
        assertEquals(listOf(0x05, 0x00, 0x00, 0x01, 0x01, 0x01), c.regs(0x11, 6))
        assertEquals(0xFA, c.reg(0x0D))
        assertEquals(0xB0, c.reg(0x07))
        listOf(AlarmMatch.SECONDS, AlarmMatch.MINUTES, AlarmMatch.HOURS, AlarmMatch.WEEKDAY, AlarmMatch.DATE)
            .forEachIndexed { code, m ->
                rtc.setAlarm(0, MCP7940NFull.Alarm(match = m))
                assertEquals(code, (c.reg(0x0D) and 0x70) shr 4)
            }
        c.setRegister(0x0D, 0x51)
        assertNull(rtc.getAlarm(0).match)
        c.writes().clear()
        iae { rtc.setAlarm(2, MCP7940NFull.Alarm()) }
        iae { rtc.setAlarm(0, MCP7940NFull.Alarm(hour = 24)) }
        iae { rtc.setAlarm(0, MCP7940NFull.Alarm(weekday = 7)) }
        iae { rtc.setAlarm(0, MCP7940NFull.Alarm(date = 0)) }
        iae { rtc.setAlarm(0, MCP7940NFull.Alarm(month = 13)) }
        assertTrue(c.writes().isEmpty())
        c.setRegister(0x0D, 0x7B)
        assertTrue(rtc.alarmFlag(0))
        assertFalse(rtc.alarmFlag(1))
        rtc.clearAlarmFlag(0)
        assertEquals(0x73, c.reg(0x0D))
        c.setRegister(0x07, 0xB0)
        rtc.disableAlarm(1)
        assertEquals(0x90, c.reg(0x07))
        iae { rtc.alarmFlag(2) }
    }

    @Test
    fun mfpTrimSram() {
        val c = make()
        val rtc = MCP7940NFull(c)
        c.setRegister(0x07, 0xB4)
        for ((hz, want) in listOf(4096 to 0xC1, 64 to 0xC4, 1 to 0xC0)) {
            rtc.setSquareWave(hz)
            assertEquals(want, c.reg(0x07))
        }
        rtc.setSquareWave(null)
        assertEquals(0x80, c.reg(0x07))
        iae { rtc.setSquareWave(2) }
        rtc.setOutput(false)
        assertEquals(0x00, c.reg(0x07))
        rtc.setOutput(true)
        rtc.useExternalClock(true)
        assertEquals(0x88, c.reg(0x07))
        rtc.useExternalClock(false)

        rtc.setTrim(10.0)
        assertEquals(0x8A, c.reg(0x08))
        assertEquals(10 * MCP7940NFull.TRIM_FINE_PPM, rtc.getTrim(), 1e-9)
        rtc.setTrim(-5.2)
        assertEquals(0x05, c.reg(0x08))
        rtc.setTrim(2 * MCP7940NFull.TRIM_COARSE_PPM, coarse = true)
        assertEquals(0x82, c.reg(0x08))
        assertEquals(0x84, c.reg(0x07))
        assertEquals(2 * MCP7940NFull.TRIM_COARSE_PPM, rtc.getTrim(), 1e-6)
        iae { rtc.setTrim(130.0) }
        rtc.setTrim(-129.0)
        assertEquals(1.0173, MCP7940NFull.TRIM_FINE_PPM, 1e-4)

        rtc.writeSram(0, bytes(1, 2, 3))
        assertEquals(listOf(1, 2, 3), c.regs(0x20, 3))
        assertArrayEquals(bytes(2, 3), rtc.readSram(1, 2))
        rtc.writeSram(63, bytes(0xAA))
        assertEquals(0xAA, c.reg(0x5F))
        iae { rtc.readSram(64, 1) }
        iae { rtc.readSram(60, 5) }
        iae { rtc.writeSram(63, bytes(0, 0)) }
        iae { rtc.readSram(0, 0) }
    }

    @Test
    fun interrupts() {
        val c = make()
        val rtc = MCP7940NFull(c)
        c.setRegister(0x07, 0x40)
        rtc.enableInterrupt(MCP7940NFull.SOURCE_ALARM0 or MCP7940NFull.SOURCE_ALARM1)
        assertEquals(0x30, c.reg(0x07))
        rtc.disableInterrupt(MCP7940NFull.SOURCE_ALARM1)
        assertEquals(0x10, c.reg(0x07))
        iae { rtc.enableInterrupt(0) }
        iae { rtc.disableInterrupt(4) }
        c.setRegister(0x0D, 0xF9)
        c.setRegister(0x14, 0x09)
        assertEquals(MCP7940NFull.SOURCE_ALARM0 or MCP7940NFull.SOURCE_ALARM1, rtc.pollInterrupt())
        assertEquals(0xF1, c.reg(0x0D))
        assertEquals(0x01, c.reg(0x14))
        assertEquals(0, rtc.pollInterrupt())

        val pin = FakePin()
        val got = mutableListOf<Int>()
        c.setRegister(0x0D, 0x80)
        rtc.onInterrupt({ got.add(it) }, pin)
        assertEquals(EdgeTrigger.RISING, pin.trigger)
        c.setRegister(0x14, 0x08)
        pin.handler!!.onEdge()
        assertEquals(listOf(MCP7940NFull.SOURCE_ALARM1), got)
        rtc.offInterrupt()
        assertNull(pin.handler)
        c.setRegister(0x0D, 0x00)
        rtc.onInterrupt({ got.add(it) }, pin)
        assertEquals(EdgeTrigger.FALLING, pin.trigger)
        rtc.offInterrupt()
    }
}
