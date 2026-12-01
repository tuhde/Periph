package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

class BU9796Test {

    companion object {
        @BeforeAll
        @JvmStatic
        fun noWaits() {
            BU9796Minimal.waitPercent = 0
        }
    }

    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun zeros(head: IntArray, n: Int) = ByteArray(head.size + n) { if (it < head.size) head[it].toByte() else 0 }

    private fun MockConnection.last(): ByteArray = writes().last()

    @Test
    fun initSequence() {
        val c = MockConnection()
        BU9796Minimal(c)
        assertEquals(2, c.writes().size)
        assertArrayEquals(zeros(intArrayOf(0xF2, 0xE2, 0xC0, 0xFC, 0x00), 15), c.writes()[0])
        assertArrayEquals(b(0xF5), c.writes()[1])
        assertEquals(0x3E, BU9796Minimal.DEFAULT_ADDRESS)
        assertEquals(15, BU9796Minimal.SEGMENTS)
        assertEquals(8, BU9796Minimal.COMMONS)
    }

    @Test
    fun segmentsRawAndClear() {
        val c = MockConnection()
        val lcd = BU9796Minimal(c)
        lcd.setSegment(3, 5)
        assertArrayEquals(b(0x03, 0x20), c.last())
        lcd.setSegment(3, 0, true)
        assertArrayEquals(b(0x03, 0x21), c.last())
        lcd.setSegment(3, 5, false)
        assertArrayEquals(b(0x03, 0x01), c.last())
        lcd.setSegment(14, 7, true)
        assertArrayEquals(b(0x0E, 0x80), c.last())
        assertThrows(IllegalArgumentException::class.java) { lcd.setSegment(15, 0, true) }
        assertThrows(IllegalArgumentException::class.java) { lcd.setSegment(0, 8, true) }

        lcd.update()
        val expect = zeros(intArrayOf(0x00), 15)
        expect[4] = 0x01
        expect[15] = 0x80.toByte()
        assertArrayEquals(expect, c.last())

        lcd.writeRaw(13, b(0xAA, 0x55))
        assertArrayEquals(b(0x0D, 0xAA, 0x55), c.last())
        lcd.update()
        assertEquals(0xAA.toByte(), c.last()[14])
        assertEquals(0x55.toByte(), c.last()[15])
        assertThrows(IllegalArgumentException::class.java) { lcd.writeRaw(14, b(1, 2)) }
        assertThrows(IllegalArgumentException::class.java) { lcd.writeRaw(15, b()) }

        lcd.clear()
        assertArrayEquals(zeros(intArrayOf(0x00), 15), c.last())
        lcd.update()
        assertArrayEquals(zeros(intArrayOf(0x00), 15), c.last())
    }

    @Test
    fun displayInversionContrastDutyPixels() {
        val c = MockConnection()
        val lcd = BU9796Full(c)
        lcd.displayOff()
        assertArrayEquals(b(0xF4), c.last())
        lcd.displayOn()
        assertArrayEquals(b(0xF5), c.last())
        lcd.setInversion(true)
        assertArrayEquals(b(0xF1), c.last())
        lcd.displayOff()
        assertArrayEquals(b(0xF0), c.last())
        lcd.setInversion(false)
        assertArrayEquals(b(0xF4), c.last())
        lcd.setContrast(0)
        assertArrayEquals(b(0xC0), c.last())
        lcd.setContrast(31)
        assertArrayEquals(b(0xDF), c.last())
        assertThrows(IllegalArgumentException::class.java) { lcd.setContrast(32) }
        lcd.setDuty(false)
        assertArrayEquals(b(0xFD), c.last())
        lcd.setDuty(true)
        assertArrayEquals(b(0xFC), c.last())
        lcd.allPixels(BU9796Full.AllPixels.ON)
        assertArrayEquals(b(0xFA), c.last())
        lcd.allPixels(BU9796Full.AllPixels.OFF)
        assertArrayEquals(b(0xF9), c.last())
        lcd.allPixels(BU9796Full.AllPixels.NORMAL)
        assertArrayEquals(b(0xF8), c.last())
    }

    @Test
    fun frameRates() {
        val c = MockConnection()
        val lcd = BU9796Full(c)
        val rates = arrayOf(
            intArrayOf(80, 0xE2, 0xFC), intArrayOf(71, 0xE6, 0xFC), intArrayOf(64, 0xEA, 0xFC), intArrayOf(50, 0xEE, 0xFC),
            intArrayOf(233, 0xE2, 0xFE), intArrayOf(197, 0xE6, 0xFE), intArrayOf(160, 0xEA, 0xFE), intArrayOf(122, 0xEE, 0xFE),
        )
        for (r in rates) {
            lcd.setFrameRate(r[0])
            assertArrayEquals(b(r[1], r[2]), c.last())
        }
        lcd.setDuty(false)
        assertArrayEquals(b(0xFF), c.last())
        assertThrows(IllegalArgumentException::class.java) { lcd.setFrameRate(100) }
    }

    @Test
    fun registersPixelsAndReset() {
        val c = MockConnection()
        val lcd = BU9796Full(c)
        c.queueRead(b(0x4A))
        assertEquals(0x4A, lcd.readRegister(1))
        assertArrayEquals(b(0x8F), c.last())
        c.queueRead(b(0xA4))
        assertEquals(0xA4, lcd.readRegister(2))
        assertArrayEquals(b(0x90), c.last())
        assertThrows(IllegalArgumentException::class.java) { lcd.readRegister(3) }

        lcd.setSegment(7, 2, true)
        val n = c.writes().size
        assertTrue(lcd.getPixel(7, 2))
        assertFalse(lcd.getPixel(7, 3))
        assertEquals(n, c.writes().size)
        assertThrows(IllegalArgumentException::class.java) { lcd.getPixel(15, 0) }

        lcd.setInversion(true)
        lcd.setFrameRate(122)
        lcd.setDuty(false)
        lcd.softwareReset()
        assertArrayEquals(b(0xF2), c.last())
        lcd.displayOn()
        assertArrayEquals(b(0xF5), c.last())
        lcd.setDuty(false)
        assertArrayEquals(b(0xFD), c.last())
        assertTrue(lcd.getPixel(7, 2))
    }
}
