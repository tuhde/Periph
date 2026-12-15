package it.uhde.periph.chips.display

import it.uhde.periph.connection.CharLcdConnectionMock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class St7032Test {

    private val tail = " d200 I38 u30 I0C u30 I01 d2 I06 u30"

    /** R reset, I<hh> instruction, D<hh> data, d<ms> and u<us> delays; clears the log. */
    private fun trace(m: CharLcdConnectionMock): String {
        val out = m.events().joinToString(" ") {
            when {
                it == "reset" -> "R"
                it.startsWith("I ") || it.startsWith("D ") -> it.replace(" ", "")
                it.startsWith("ms ") -> "d" + it.substring(3)
                it.startsWith("us ") -> "u" + it.substring(3)
                else -> "?"
            }
        }
        m.events().clear()
        return out
    }

    private fun full(m: CharLcdConnectionMock) = St7032Full(m).also { m.events().clear() }

    @Test
    fun initSequenceAndPresets() {
        val m = CharLcdConnectionMock(8, false)
        val lcd = St7032Minimal(m)
        assertEquals("R I39 u30 I14 u30 I78 u30 I56 u30 I6C u30$tail", trace(m))
        assertEquals(16, lcd.columns())
        assertEquals(2, lcd.rows())
        St7032Full(m, 2, 16, St7032Full.SUPPLY_5V)
        assertEquals("R I39 u30 I14 u30 I79 u30 I50 u30 I6C u30$tail", trace(m))
        val one = St7032Full(m, 1, 8)
        assertEquals("R I31 u30 I14 u30 I78 u30 I56 u30 I6C u30 d200 I30 u30 I0C u30 I01 d2 I06 u30", trace(m))
        assertEquals(8, one.columns())
        St7032Full(m, 2, 16, St7032Full.SUPPLY_3V3, 0x2A)
        assertEquals("R I39 u30 I14 u30 I7A u30 I56 u30 I6C u30$tail", trace(m))
        assertThrows(IllegalArgumentException::class.java) { St7032Full(CharLcdConnectionMock(8, false), 3) }
        assertThrows(IllegalArgumentException::class.java) { St7032Full(CharLcdConnectionMock(8, false), 2, 20) }
        assertThrows(IOException::class.java) { St7032Minimal(CharLcdConnectionMock(8, false).apply { failWrites() }) }
    }

    @Test
    fun textAndCursor() {
        val m = CharLcdConnectionMock(8, false)
        val lcd = St7032Minimal(m)
        trace(m)
        lcd.clear()
        assertEquals("I01 d2", trace(m))
        lcd.setCursor(3, 1)
        assertEquals("IC3 u30", trace(m))
        lcd.setCursor(16, 0)
        lcd.setCursor(0, 2)
        assertEquals("", trace(m))
        lcd.write("aäz~")
        assertEquals("D61 u30 D3F u30 D7A u30 D3F u30", trace(m))
        lcd.printAt(2, 1, "x")
        assertEquals("IC2 u30 D78 u30", trace(m))
    }

    @Test
    fun controlAndExtensionInstructions() {
        val m = CharLcdConnectionMock(8, false)
        val lcd = full(m)
        lcd.cursor(true, true)
        assertEquals("I0E u30 I0F u30", trace(m))
        lcd.setEntryMode(false, true)
        assertEquals("I05 u30", trace(m))
        lcd.shiftDisplay(true)
        assertEquals("I1C u30", trace(m))
        lcd.sendCommand(0x02)
        assertEquals("I02 d2", trace(m))
        lcd.setContrast(0x2D)
        assertEquals("I39 u30 I56 u30 I7D u30 I38 u30", trace(m))
        lcd.setBooster(false)
        assertEquals("I39 u30 I52 u30 I38 u30", trace(m))
        lcd.setFollower(true, 3)
        assertEquals("I39 u30 I6B u30 I38 u30", trace(m))
        lcd.setBias(true)
        assertEquals("I39 u30 I1C u30 I38 u30", trace(m))
        lcd.setOscFrequency(7)
        assertEquals("I39 u30 I1F u30 I38 u30", trace(m))
        lcd.icon(true)
        assertEquals("I39 u30 I5A u30 I38 u30", trace(m)) // booster was switched off above
        lcd.writeIcon(3, 0x15)
        assertEquals("I39 u30 I43 u30 D15 u30 I38 u30 I80 u30", trace(m))
    }

    @Test
    fun customCharactersAndDoubleHeight() {
        val m = CharLcdConnectionMock(8, false)
        val lcd = full(m)
        lcd.setCursor(5, 1)
        trace(m)
        lcd.createChar(2, intArrayOf(0x1F, 0x00, 0xFF, 0x01, 0x02, 0x04, 0x08, 0x10))
        assertEquals("I50 u30 D1F u30 D00 u30 D1F u30 D01 u30 D02 u30 D04 u30 D08 u30 D10 u30 IC5 u30", trace(m))
        lcd.setDoubleHeight(true)
        assertEquals("I34 u30 I80 u30", trace(m))
        lcd.setCursor(0, 1)
        assertEquals("", trace(m))
        lcd.setContrast(0x28)
        assertTrue(trace(m).startsWith("I35 u30"))
        lcd.setDoubleHeight(false)
        assertEquals("I38 u30 I80 u30", trace(m))
    }
}
