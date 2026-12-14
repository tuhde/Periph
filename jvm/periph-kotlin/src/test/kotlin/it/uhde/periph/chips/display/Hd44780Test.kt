package it.uhde.periph.chips.display

import it.uhde.periph.connection.CharLcdConnectionMock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class Hd44780Test {

    private fun writes(m: CharLcdConnectionMock): String {
        val out = m.events().filter { it.startsWith("I ") || it.startsWith("D ") }.joinToString(" ") { it.replace(" ", "") }
        m.events().clear()
        return out
    }

    private fun full(m: CharLcdConnectionMock, columns: Int = 16, rows: Int = 2, rom: String = "A00", tall: Boolean = false) =
        Hd44780Full(m, columns, rows, rom, tall).also { m.events().clear() }

    @Test
    fun initSequence() {
        val m = CharLcdConnectionMock()
        Hd44780Minimal(m)
        assertEquals(
            listOf("reset", "backlight true", "I 28", "us 100", "I 08", "us 100", "I 01", "ms 10",
                "I 06", "us 100", "I 0C", "us 100"),
            m.events(),
        )
        val wide = CharLcdConnectionMock(8, false)
        Hd44780Full(wide, 16, 1, "A00", true)
        assertEquals("I 34", wide.events()[2])
        assertThrows(IllegalArgumentException::class.java) { Hd44780Minimal(CharLcdConnectionMock(), 16, 3) }
        assertThrows(IllegalArgumentException::class.java) { Hd44780Minimal(CharLcdConnectionMock(), 16, 2, "A01") }
        assertThrows(IOException::class.java) { Hd44780Minimal(CharLcdConnectionMock().apply { failWrites() }) }
    }

    @Test
    fun textAndCharacterSets() {
        val m = CharLcdConnectionMock()
        val lcd = full(m, 20, 4)
        listOf("I82", "IC2", "I96", "ID6").forEachIndexed { row, want ->
            lcd.setCursor(2, row)
            assertEquals(want, writes(m))
        }
        lcd.setCursor(20, 0)
        assertEquals("", writes(m))
        lcd.write("A\\~¥→°Ω█é\n")
        lcd.writeChar(0xF4)
        assertEquals("D41 D3F D3F D5C D7E DDF DF4 DFF D3F D0A DF4", writes(m))
        full(m, rom = "A02").write("\\~⌂↑Ωμé€")
        assertEquals("D5C D7E D7F D18 D9A DB5 DE9 D3F", writes(m))
    }

    @Test
    fun displayControl() {
        val m = CharLcdConnectionMock()
        val lcd = full(m)
        lcd.clear()
        lcd.home()
        lcd.display(false)
        lcd.cursor(true, true)
        lcd.display(true)
        lcd.cursor(false)
        lcd.setEntryMode(true, true)
        lcd.shiftCursor(true)
        lcd.shiftCursor(false)
        lcd.shiftDisplay(true)
        lcd.shiftDisplay(false)
        lcd.sendCommand(0x80)
        lcd.sendData(0x41)
        assertEquals("I01 I02 I08 I0B I0F I0C I07 I14 I10 I1C I18 I80 D41", writes(m))
        lcd.backlight(false)
        assertEquals(listOf("backlight false"), m.events())
    }

    @Test
    fun createChar() {
        val m = CharLcdConnectionMock()
        val lcd = full(m)
        val ramp = intArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        lcd.printAt(3, 1, "ab")
        writes(m)
        lcd.createChar(2, intArrayOf(0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0xFF))
        assertEquals("I50 D00 D0A D1F D1F D0E D04 D00 D1F IC5", writes(m))
        lcd.setDdramAddress(0x67)
        lcd.writeChar(32)
        writes(m)
        lcd.createChar(0, IntArray(8))
        assertTrue(writes(m).endsWith(" I80"))
        lcd.setDdramAddress(0x05)
        lcd.setEntryMode(false, false)
        lcd.writeChar(32)
        writes(m)
        lcd.createChar(1, ramp)
        assertEquals("I4F D08 D07 D06 D05 D04 D03 D02 D01 I84", writes(m))
        assertThrows(IllegalArgumentException::class.java) { lcd.createChar(8, ramp) }
        assertThrows(IllegalArgumentException::class.java) { lcd.createChar(0, IntArray(7)) }
        val tall = full(m, rows = 1, tall = true)
        tall.createChar(3, IntArray(10) { it + 1 })
        assertEquals("I70 D01 D02 D03 D04 D05 D06 D07 D08 D09 D0A I80", writes(m))
        assertThrows(IllegalArgumentException::class.java) { tall.createChar(4, IntArray(10)) }
    }
}
