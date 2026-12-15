package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PCF2119Test {

    private fun b(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }
    private fun i(instruction: Int): ByteArray = b(0x00, instruction)
    private fun ins(vararg x: Int): MutableList<ByteArray> = x.map { i(it) }.toMutableList()
    private fun ext(vararg x: Int): MutableList<ByteArray> = ins(0x35).also { it.addAll(ins(*x)); it.addAll(ins(0x34)) }
    private fun data(first: Int, n: Int, fill: Int): ByteArray =
        ByteArray(n + 1) { if (it == 0) first.toByte() else fill.toByte() }
    private fun last(c: MockConnection): ByteArray = c.writes().let { it[it.size - 1] }

    private fun assertLog(want: List<ByteArray>, got: List<ByteArray>) {
        assertEquals(want.size, got.size, "transaction count")
        for (k in want.indices) assertArrayEquals(want[k], got[k], "write $k")
    }

    private val heart = intArrayOf(0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00)

    @Test
    fun minimalInitAndText() {
        val c = MockConnection()
        val lcd = PCF2119Minimal(c)
        val want = ins(0x30, 0x30, 0x30, 0x35, 0x02, 0x04, 0x08, 0x10, 0x42, 0x80, 0xC0, 0x34, 0x08, 0x80, 0x40)
        want.add(data(0x40, 96, 0))
        want.add(data(0x40, 32, 0))
        want.addAll(ins(0x01, 0x06, 0x0C))
        assertLog(want, c.writes())
        assertEquals(2, PCF2119Minimal.ROWS)
        assertEquals(16, lcd.columns)
        assertEquals(2, lcd.rows)

        lcd.clear()
        assertArrayEquals(i(0x01), last(c))
        lcd.home()
        assertArrayEquals(i(0x02), last(c))
        lcd.setCursor(5, 0)
        assertArrayEquals(i(0x85), last(c))
        lcd.setCursor(5, 1)
        assertArrayEquals(i(0xC5), last(c))
        val n = c.writes().size
        lcd.setCursor(16, 0)
        lcd.setCursor(0, 2)
        lcd.setCursor(-1, 0)
        assertEquals(n, c.writes().size)

        lcd.write("Hi")
        assertArrayEquals(b(0x40, 0x48, 0x69), last(c))
        lcd.write("aé~\u007f")
        assertArrayEquals(b(0x40, 0x61, 0x3F, 0x7E, 0x3F), last(c))
        lcd.writeChar(0x1FF)
        assertArrayEquals(b(0x40, 0xFF), last(c))
        lcd.printAt(2, 1, "X")
        val w = c.writes()
        assertArrayEquals(i(0xC2), w[w.size - 2])
        assertArrayEquals(b(0x40, 0x58), last(c))
    }

    @Test
    fun configAndCharsets() {
        val volts = doubleArrayOf(5.0, 2.2, 6.5)
        val codes = intArrayOf(40, 5, 58)
        for (k in 0..2) {
            val c = MockConnection()
            PCF2119Minimal(c, 2119, "A", volts[k])
            assertArrayEquals(i(0x80 or codes[k]), c.writes()[9])
        }
        val bus = MockConnection()
        assertThrows(IllegalArgumentException::class.java) { PCF2119Minimal(bus, 2119, "A", 2.0) }
        assertThrows(IllegalArgumentException::class.java) { PCF2119Minimal(bus, 2119, "A", 7.0) }
        assertThrows(IllegalArgumentException::class.java) { PCF2119Minimal(bus, 2119, "W", 0.0) }
        assertThrows(IllegalArgumentException::class.java) { PCF2119Minimal(bus, 2113, "R", 0.0) }
        assertThrows(IllegalArgumentException::class.java) { PCF2119Minimal(bus, 2116, "A", 0.0) }

        val c3 = MockConnection()
        val l3 = PCF2119Minimal(c3, 2113, "e")
        assertEquals(12, l3.columns)
        l3.write("A~ ")
        assertArrayEquals(b(0x40, 0xC1, 0xFE, 0xA0), last(c3))

        val c4 = MockConnection()
        val l4 = PCF2119Minimal(c4, 2119, "R")
        for (w in c4.writes()) assertFalse(w.contentEquals(i(0x01)), "set R must not send Clear display")
        assertTrue(c4.writes().any { it.contentEquals(data(0x40, 80, 0xA0)) })
        c4.writes().clear()
        l4.clear()
        val want = ins(0x06, 0x80)
        want.add(data(0x40, 80, 0xA0))
        want.addAll(ins(0x02, 0x06))
        assertLog(want, c4.writes())
    }

    @Test
    fun layoutsAndDisplayControl() {
        val c = MockConnection()
        val lcd = PCF2119Full(c)
        assertArrayEquals(i(0x35), c.writes()[3])
        for (l in arrayOf(intArrayOf(PCF2119Minimal.LAYOUT_1_LINE, 0x30, 1, 32), intArrayOf(PCF2119Minimal.LAYOUT_1_LINE_MUX9, 0x36, 1, 16),
            intArrayOf(PCF2119Minimal.LAYOUT_2_LINES, 0x34, 2, 16))) {
            lcd.configure(l[0])
            assertArrayEquals(i(l[1]), last(c))
            assertEquals(l[2], lcd.rows)
            assertEquals(l[3], lcd.columns)
        }
        val n = c.writes().size
        assertThrows(IllegalArgumentException::class.java) { lcd.configure(7) }
        assertEquals(n, c.writes().size)
        lcd.configure(PCF2119Minimal.LAYOUT_1_LINE)
        lcd.setCursor(31, 0)
        assertArrayEquals(i(0x80 or 31), last(c))
        lcd.configure(PCF2119Minimal.LAYOUT_2_LINES)

        lcd.display(false)
        assertArrayEquals(i(0x08), last(c))
        lcd.display(true)
        assertArrayEquals(i(0x0C), last(c))
        lcd.cursor(true, true)
        assertArrayEquals(i(0x0F), last(c))
        lcd.cursor(false)
        lcd.display(true)
        assertArrayEquals(i(0x0C), last(c))
        lcd.setEntryMode(true)
        assertArrayEquals(i(0x06), last(c))
        lcd.setEntryMode(false, true)
        assertArrayEquals(i(0x05), last(c))
        lcd.setEntryMode(true)
        lcd.shiftDisplay(true)
        assertArrayEquals(i(0x1C), last(c))
        lcd.shiftDisplay(false)
        assertArrayEquals(i(0x18), last(c))
        lcd.shiftCursor(true)
        assertArrayEquals(i(0x14), last(c))
        lcd.shiftCursor(false)
        assertArrayEquals(i(0x10), last(c))
    }

    @Test
    fun extendedTable() {
        val c = MockConnection()
        val lcd = PCF2119Full(c)
        c.writes().clear()
        lcd.setVlcd(5.0)
        assertLog(ext(0x80 or 40), c.writes())
        c.writes().clear()
        lcd.setVlcd(0.0)
        assertLog(ext(0x80), c.writes())
        c.writes().clear()
        lcd.setIconVlcd(4.0)
        assertLog(ext(0xC0 or 27), c.writes())
        assertThrows(IllegalArgumentException::class.java) { lcd.setVlcd(7.0) }
        c.writes().clear()
        lcd.setVoltageMultiplier(3)
        assertLog(ext(0x41), c.writes())
        assertThrows(IllegalArgumentException::class.java) { lcd.setVoltageMultiplier(5) }
        val codes = intArrayOf(0, 2, 1, 3)
        for (level in 0..3) {
            c.writes().clear()
            lcd.setTemperatureCoefficient(level)
            assertLog(ext(0x10 or codes[level]), c.writes())
        }
        assertThrows(IllegalArgumentException::class.java) { lcd.setTemperatureCoefficient(4) }
        c.writes().clear()
        lcd.setOrientation(true, true)
        assertLog(ext(0x07), c.writes())
        lcd.setOrientation(false, false)
        c.writes().clear()
        lcd.setScreen(true)
        assertLog(ext(0x03), c.writes())
    }

    @Test
    fun customCharsAndIcons() {
        val c = MockConnection()
        val lcd = PCF2119Full(c)
        lcd.setCursor(3, 1)
        c.writes().clear()
        lcd.createChar(2, heart)
        var want = ins(0x80, 0x40 or 16)
        want.add(b(0x40, 0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00))
        want.addAll(ins(0xC3))
        assertLog(want, c.writes())
        c.writes().clear()
        lcd.createChar(9, IntArray(8) { 0xFF })
        want = ins(0xC0, 0x40 or 8)
        want.add(data(0x40, 8, 0x1F))
        want.addAll(ins(0xC3))
        assertLog(want, c.writes())
        assertThrows(IllegalArgumentException::class.java) { lcd.createChar(16, heart) }
        assertThrows(IllegalArgumentException::class.java) { lcd.createChar(0, IntArray(7)) }
        lcd.setEntryMode(false)
        c.writes().clear()
        lcd.createChar(0, heart)
        assertArrayEquals(i(0x06), c.writes()[0])
        assertArrayEquals(i(0x04), last(c))
        lcd.setEntryMode(true)

        lcd.setCursor(0, 0)
        c.writes().clear()
        lcd.setIcon(7, true)
        want = ins(0x80, 0x41)
        want.add(b(0x40, 0x04))
        want.addAll(ins(0x80))
        assertLog(want, c.writes())
        c.writes().clear()
        lcd.setIcon(9, true)
        assertArrayEquals(b(0x40, 0x05), c.writes()[2])
        c.writes().clear()
        lcd.setIcon(7, false)
        assertArrayEquals(b(0x40, 0x01), c.writes()[2])
        assertThrows(IllegalArgumentException::class.java) { lcd.setIcon(160, true) }
        c.writes().clear()
        lcd.setIcon(0, true, true)
        assertEquals(4, c.writes().size)

        c.writes().clear()
        lcd.setIconMode(false, true)
        assertLog(ext(0x0A), c.writes().subList(0, 3))
        assertArrayEquals(i(0x80), c.writes()[3])
        assertArrayEquals(i(0x60), c.writes()[4])
        val odd = c.writes()[5]
        assertEquals(33, odd.size)
        assertArrayEquals(b(0x40, 0x00, 0x01), odd.copyOf(3))
        c.writes().clear()
        lcd.setIcon(1, true, true)
        assertArrayEquals(b(0x40, 0x18), c.writes()[2])
        assertArrayEquals(b(0x40, 0x00), c.writes()[6])
        c.writes().clear()
        lcd.setIconMode(true, false, true)
        assertLog(ext(0x0D), c.writes())
        lcd.setIconMode(false)
        c.writes().clear()
        lcd.clearIcons()
        want = ins(0x80, 0x40)
        want.add(data(0x40, 32, 0))
        want.addAll(ins(0x80))
        assertLog(want, c.writes())

        val c2 = MockConnection()
        val l2 = PCF2119Full(c2, 2113)
        c2.writes().clear()
        l2.clearIcons()
        assertArrayEquals(data(0x40, 24, 0), c2.writes()[2])
        assertThrows(IllegalArgumentException::class.java) { l2.setIcon(120, true) }

        lcd.writeChars(b(1, 2, 3))
        assertArrayEquals(b(0x40, 1, 2, 3), last(c))
    }

    @Test
    fun resetAndReadBusy() {
        val c = MockConnection()
        val lcd = PCF2119Full(c, 2119, "A", 5.0)
        lcd.setVoltageMultiplier(3)
        lcd.configure(PCF2119Minimal.LAYOUT_1_LINE)
        c.writes().clear()
        lcd.resetByInstruction()
        assertLog(ins(0x30, 0x30, 0x30, 0x31, 0x02, 0x04, 0x08, 0x10, 0x41, 0x80 or 40, 0xC0, 0x30), c.writes().subList(0, 12))

        c.setRegister(0x00, 0x85)
        var s = lcd.readBusy()
        assertTrue(s.busy)
        assertEquals(5, s.address)
        c.setRegister(0x00, 0x13)
        s = lcd.readBusy()
        assertFalse(s.busy)
        assertEquals(0x13, s.address)
    }
}
