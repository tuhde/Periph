package it.uhde.periph.chips.rtc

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

class PCF8573Test {

    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun MockConnection.assertWrites(vararg expected: ByteArray) {
        val w = writes()
        assertEquals(expected.size, w.size)
        expected.forEachIndexed { i, e -> assertArrayEquals(e, w[i]) }
    }

    @Test
    fun constructorNoBusAccess() {
        val conn = MockConnection()
        PCF8573Minimal(conn)
        PCF8573Full(conn)
        assertTrue(conn.writes().isEmpty())
        assertEquals(0x68, PCF8573Minimal.DEFAULT_ADDRESS)
    }

    @Test
    fun getAndSetTime() {
        val conn = MockConnection()
        conn.setRegister(0x00, 0xD4, 0xB0, 0xE3, 0xE9)
        val rtc = PCF8573Minimal(conn)
        assertEquals(PCF8573Minimal.Time(9, 23, 14, 30), rtc.getTime())
        rtc.setTime(12, 31, 23, 59)
        conn.assertWrites(b(0x00), b(0x00, 0x23, 0x59, 0x31, 0x12), b(0x20))
        for (bad in listOf(listOf(0, 1, 0, 0), listOf(13, 1, 0, 0), listOf(1, 0, 0, 0),
                listOf(1, 32, 0, 0), listOf(1, 1, 24, 0), listOf(1, 1, 0, 60))) {
            assertThrows(IllegalArgumentException::class.java) { rtc.setTime(bad[0], bad[1], bad[2], bad[3]) }
        }
        assertEquals(3, conn.writes().size)
    }

    @Test
    fun flagsAndPowerFail() {
        val conn = MockConnection()
        val rtc = PCF8573Full(conn)
        conn.setRegister(0x10, 0x01)
        assertTrue(rtc.powerFailed())
        conn.setRegister(0x10, 0x1E)
        assertFalse(rtc.powerFailed())
        assertEquals(PCF8573Full.Flags(true, true, false, true, true), rtc.readFlags())
        conn.setRegister(0x10, 0x05)
        assertEquals(PCF8573Full.Flags(true, false, true, false, false), rtc.readFlags())
        conn.setRegister(0x10, 0x02)
        assertTrue(rtc.alarmFlag())
        conn.setRegister(0x10, 0x1D)
        assertFalse(rtc.alarmFlag())

        val conn2 = MockConnection()
        conn2.setRegister(0x00, 0x07, 0x45, 0x28, 0x02)
        PCF8573Full(conn2).clearPowerFailed()
        conn2.assertWrites(b(0x00), b(0x00, 0x07, 0x45, 0x28, 0x02))
    }

    @Test
    fun alarmAndControls() {
        val conn = MockConnection()
        val rtc = PCF8573Full(conn)
        rtc.setAlarm(2, 29, 6, 5)
        assertEquals(PCF8573Minimal.Time(2, 29, 6, 5), rtc.getAlarm())
        assertThrows(IllegalArgumentException::class.java) { rtc.setAlarm(1, 1, 25, 0) }
        rtc.setCompareDate(true)
        rtc.setCompareDate(false)
        rtc.clearAlarmFlag()
        rtc.adjustTime()
        rtc.resetPrescaler()
        rtc.setDay(29)
        assertThrows(IllegalArgumentException::class.java) { rtc.setDay(0) }
        assertThrows(IllegalArgumentException::class.java) { rtc.setDay(32) }
        conn.assertWrites(b(0x04, 0x06, 0x05, 0x29, 0x02), b(0x04), b(0x40), b(0x50), b(0x60),
            b(0x30), b(0x20), b(0x02, 0x29))
    }

    @Test
    fun interrupts() {
        val conn = MockConnection()
        val rtc = PCF8573Full(conn)
        conn.setRegister(0x10, 0x00)
        assertFalse(rtc.pollInterrupt())
        conn.setRegister(0x10, 0x0A)
        assertTrue(rtc.pollInterrupt())
        conn.assertWrites(b(0x10), b(0x10), b(0x60))

        var handler: EdgeHandler? = null
        var trigger: EdgeTrigger? = null
        val pin = object : InputPin {
            override fun onEdge(h: EdgeHandler, t: EdgeTrigger) { handler = h; trigger = t }
            override fun offEdge(h: EdgeHandler) { handler = null }
            override fun isHigh() = false
            override fun close() {}
        }
        val seen = mutableListOf<Int>()
        rtc.onInterrupt({ seen.add(it) }, pin)
        assertEquals(EdgeTrigger.RISING, trigger)
        conn.setRegister(0x10, 0x02)
        handler!!.onEdge()
        conn.setRegister(0x10, 0x00)
        handler!!.onEdge()
        assertEquals(listOf(0x02), seen)
        rtc.offInterrupt()
        assertNull(handler)
    }
}
