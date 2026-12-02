package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PCF2116Test {

    private fun b(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }
    private fun i(instruction: Int): ByteArray = b(0x00, instruction)
    private fun last(c: MockConnection): ByteArray = c.writes().let { it[it.size - 1] }
    private fun prev(c: MockConnection, back: Int): ByteArray = c.writes().let { it[it.size - 1 - back] }

    private val heart = intArrayOf(0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00)

    @Test
    fun minimalInitAndText() {
        val c = MockConnection()
        val lcd = PCF2116Minimal(c)
        assertEquals(4, c.writes().size)
        assertArrayEquals(i(0x28), c.writes()[0])
        assertArrayEquals(i(0x0C), c.writes()[1])
        assertArrayEquals(i(0x01), c.writes()[2])
        assertArrayEquals(i(0x06), c.writes()[3])
        assertEquals(24, PCF2116Minimal.COLUMNS)
        assertEquals(2, PCF2116Minimal.ROWS)

        lcd.clear()
        assertArrayEquals(i(0x01), last(c))
        lcd.home()
        assertArrayEquals(i(0x02), last(c))
        lcd.setCursor(5, 0)
        assertArrayEquals(i(0x85), last(c))
        lcd.setCursor(5, 1)
        assertArrayEquals(i(0xC5), last(c))
        var n = c.writes().size
        lcd.setCursor(24, 0)
        lcd.setCursor(0, 2)
        lcd.setCursor(-1, 0)
        assertEquals(n, c.writes().size)

        lcd.write("Hi")
        assertArrayEquals(b(0x40, 0x48, 0x69), last(c))
        lcd.write("aé~\u007f")
        assertArrayEquals(b(0x40, 0x61, 0x3F, 0x7E, 0x3F), last(c))
        n = c.writes().size
        lcd.write("")
        assertEquals(n, c.writes().size)
        lcd.writeChar(0x1FF)
        assertArrayEquals(b(0x40, 0xFF), last(c))
        lcd.printAt(2, 1, "X")
        assertArrayEquals(i(0xC2), prev(c, 1))
        assertArrayEquals(b(0x40, 0x58), last(c))
    }

    @Test
    fun layoutsAndDisplayControl() {
        val c = MockConnection()
        val lcd = PCF2116Full(c)
        assertArrayEquals(i(0x28), c.writes()[0])
        assertEquals(2, lcd.lines())
        assertEquals(24, lcd.columns())
        val cases = listOf(
            intArrayOf(PCF2116Full.LAYOUT_1X24, 0x20, 1, 24), intArrayOf(PCF2116Full.LAYOUT_2X12, 0x20, 2, 12),
            intArrayOf(PCF2116Full.LAYOUT_2X24, 0x28, 2, 24), intArrayOf(PCF2116Full.LAYOUT_4X12, 0x2C, 4, 12)
        )
        for (cs in cases) {
            lcd.configure(cs[0], false)
            assertArrayEquals(i(cs[1]), last(c), "layout ${cs[0]}")
            assertEquals(cs[2], lcd.lines())
            assertEquals(cs[3], lcd.columns())
        }
        lcd.configure(PCF2116Full.LAYOUT_2X24, true)
        assertArrayEquals(i(0x2A), last(c))
        var n = c.writes().size
        assertThrows(IllegalArgumentException::class.java) { lcd.configure(7, false) }
        assertEquals(n, c.writes().size)
        val c4 = MockConnection()
        PCF2116Full(c4, PCF2116Full.LAYOUT_4X12, true)
        assertArrayEquals(i(0x2E), c4.writes()[0])

        lcd.configure(PCF2116Full.LAYOUT_4X12)
        val bases = intArrayOf(0x00, 0x20, 0x40, 0x60)
        for (row in 0 until 4) {
            lcd.setCursor(3, row)
            assertArrayEquals(i(0x80 or (bases[row] + 3)), last(c), "row $row")
        }
        n = c.writes().size
        lcd.setCursor(12, 0)
        lcd.setCursor(0, 4)
        assertEquals(n, c.writes().size)
        lcd.configure(PCF2116Full.LAYOUT_1X24)
        lcd.setCursor(23, 0)
        assertArrayEquals(i(0x80 or 23), last(c))
        lcd.configure(PCF2116Full.LAYOUT_2X24)

        lcd.display(false)
        assertArrayEquals(i(0x08), last(c))
        lcd.display(true)
        assertArrayEquals(i(0x0C), last(c))
        lcd.cursor(true, true)
        assertArrayEquals(i(0x0F), last(c))
        lcd.cursor(true, false)
        assertArrayEquals(i(0x0E), last(c))
        lcd.display(false)
        assertArrayEquals(i(0x0A), last(c))
        lcd.cursor(false)
        lcd.display(true)
        assertArrayEquals(i(0x0C), last(c))

        lcd.setEntryMode(true)
        assertArrayEquals(i(0x06), last(c))
        lcd.setEntryMode(false, true)
        assertArrayEquals(i(0x05), last(c))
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
    fun createCharAndRawWrites() {
        val c = MockConnection()
        val lcd = PCF2116Full(c)
        lcd.createChar(2, heart)
        assertArrayEquals(i(0x40 or 16), prev(c, 2))
        assertArrayEquals(b(0x40, *heart), prev(c, 1))
        assertArrayEquals(i(0x80), last(c))

        lcd.createChar(9, IntArray(8) { 0xFF })
        assertArrayEquals(i(0x40), prev(c, 2))
        val high = prev(c, 1)
        assertEquals(81, high.size)
        assertEquals(0x40, high[0].toInt())
        for (k in 0 until 8) {
            assertEquals(heart[k].toByte(), high[1 + 16 + k])
            assertEquals(0x1F, high[high.size - 8 + k].toInt())
        }
        val n = c.writes().size
        assertThrows(IllegalArgumentException::class.java) { lcd.createChar(16, heart) }
        assertThrows(IllegalArgumentException::class.java) { lcd.createChar(0, IntArray(7)) }
        assertEquals(n, c.writes().size)

        lcd.writeChars(b(1, 2, 3))
        assertArrayEquals(b(0x40, 1, 2, 3), last(c))
    }

    @Test
    fun resetByInstructionAndReadBusy() {
        val c = MockConnection()
        val lcd = PCF2116Full(c)
        val start = c.writes().size
        lcd.resetByInstruction()
        val w = c.writes()
        assertEquals(start + 7, w.size)
        for (k in 0 until 3) assertArrayEquals(i(0x30), w[start + k])
        assertArrayEquals(i(0x28), w[start + 3])
        assertArrayEquals(i(0x0C), w[start + 4])
        assertArrayEquals(i(0x01), w[start + 5])
        assertArrayEquals(i(0x06), w[start + 6])

        c.queueRead(b(0x85))
        var s = lcd.readBusy()
        assertTrue(s.busy)
        assertEquals(5, s.address)
        assertArrayEquals(b(0x20), last(c))
        c.queueRead(b(0x13))
        s = lcd.readBusy()
        assertFalse(s.busy)
        assertEquals(0x13, s.address)
    }
}
