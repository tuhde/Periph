package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PCD8544Test {

    private fun commands(c: MockDisplayConnection, from: Int): String =
        c.events().drop(from).filter { it.startsWith("command:") }.joinToString("") { it.substring(8, 10) }

    private fun data(c: MockDisplayConnection, from: Int): String =
        c.events().drop(from).filter { it.startsWith("data:") }.joinToString("") { it.substring(5) }

    private fun sent(c: MockDisplayConnection, action: () -> Unit): String {
        val n = c.events().size
        action()
        return commands(c, n)
    }

    @Test
    fun initialisationAndShow() {
        val c = MockDisplayConnection()
        val lcd = PCD8544Minimal(c)
        assertEquals("reset", c.events()[0])
        assertEquals("210413bc2040800c", commands(c, 0))
        assertEquals("00".repeat(504), data(c, 0))
        lcd.setPixel(83, 47)
        val n = c.events().size
        lcd.show()
        assertEquals("4080", commands(c, n))
        assertEquals("00".repeat(503) + "80", data(c, n))
    }

    @Test
    fun argumentsAreChecked() {
        val bad = MockDisplayConnection()
        for (action in listOf<() -> Unit>(
            { PCD8544Minimal(bad, contrast = 91) },
            { PCD8544Minimal(bad, bias = 8) },
            { PCD8544Minimal(bad, tempCoefficient = 4) },
        )) {
            assertThrows(IllegalArgumentException::class.java) { action() }
        }
        assertTrue(bad.events().isEmpty())
        val lcd = PCD8544Full(MockDisplayConnection())
        assertThrows(IllegalArgumentException::class.java) { lcd.setContrast(91) }
        assertThrows(IllegalArgumentException::class.java) { lcd.setBias(8) }
        assertThrows(IllegalArgumentException::class.java) { lcd.setTempCoefficient(4) }
    }

    @Test
    fun settingsAndModes() {
        val c = MockDisplayConnection()
        val lcd = PCD8544Full(c)
        assertEquals("21da20", sent(c) { lcd.setContrast(90) })
        assertEquals("211420", sent(c) { lcd.setBias(4) })
        assertEquals("210620", sent(c) { lcd.setTempCoefficient(2) })
        assertEquals("0d", sent(c) { lcd.setInvert(true) })
        assertEquals("09", sent(c) { lcd.setAllOn(true) })
        assertEquals("08", sent(c) { lcd.setDisplay(false) })
        assertEquals("", sent(c) { lcd.setInvert(false) })
        assertEquals("09", sent(c) { lcd.setDisplay(true) })
        assertEquals("0c", sent(c) { lcd.setAllOn(false) })
    }

    @Test
    fun sleepWakeRefreshAndPartialUpdate() {
        val c = MockDisplayConnection()
        val lcd = PCD8544Full(c)
        lcd.fill()
        assertEquals("08408024", sent(c) { lcd.sleep() })
        assertEquals("2040800c", sent(c) { lcd.wake() })
        assertEquals("210413bc2040800c", sent(c) { lcd.refresh() })
        assertEquals("4280", sent(c) { lcd.showPage(2) })
        assertEquals("", sent(c) { lcd.showPage(6) })
        assertTrue(lcd.getPixel(83, 47))
    }
}
