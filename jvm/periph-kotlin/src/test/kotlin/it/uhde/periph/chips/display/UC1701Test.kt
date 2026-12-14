package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UC1701Test {

    /** Command bytes (as hex pairs) among the events from index [from]. */
    private fun commands(c: MockDisplayConnection, from: Int): String =
        c.events().drop(from).filter { it.startsWith("command:") }.joinToString("") { it.substring(8, 10) }

    private fun sent(c: MockDisplayConnection, action: () -> Unit): String {
        val n = c.events().size
        action()
        return commands(c, n)
    }

    private fun rejected(action: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { action() }
    }

    @Test
    fun uc1701Initialisation() {
        val c = MockDisplayConnection()
        val lcd = UC1701Minimal(c)
        assertEquals(102, lcd.width())
        assertEquals(64, lcd.height())
        assertEquals("reset", c.events()[0])
        val all = commands(c, 0)
        assertTrue(all.startsWith("aea2a1c040a6a4278110fa902c2e2fb01000"), all)
        assertTrue(all.endsWith("b81000af"), all)
        lcd.setPixel(101, 63)
        assertTrue(sent(c) { lcd.show() }.startsWith("b01000"))
    }

    @Test
    fun validation() {
        for (bad in listOf<(MockDisplayConnection) -> Unit>(
            { UC1701Minimal(it, resistorRatio = 8) },
            { UC1701Minimal(it, columnOffset = 31) },
            { UC1701Minimal(it, contrast = 38) },
            { UC1701Minimal(it, resistorRatio = 6, contrast = 49) },
            { UC1701Minimal(it, resistorRatio = 5, contrast = 63) },
        )) {
            val c = MockDisplayConnection()
            rejected { bad(c) }
            assertTrue(c.events().isEmpty())
        }
    }

    @Test
    fun uc1701FullCommands() {
        val c = MockDisplayConnection()
        val lcd = UC1701Full(c)
        assertEquals("8125", sent(c) { lcd.setContrast(37) })
        rejected { lcd.setContrast(38) }
        assertEquals("26", sent(c) { lcd.setResistorRatio(6) })
        assertEquals("8130", sent(c) { lcd.setContrast(48) })
        rejected { lcd.setResistorRatio(7) }
        rejected { lcd.setResistorRatio(8) }
        assertEquals("fa10", sent(c) { lcd.setTempCompensation(-0.05) })
        rejected { lcd.setTempCompensation(-0.1) }
        assertEquals("aea5", sent(c) { lcd.sleep() })
        assertEquals("a4af", sent(c) { lcd.wake() })
        val refresh = sent(c) { lcd.refresh() }
        assertTrue(refresh.startsWith("e2a2a1c040a6a4268130fa102f"), refresh)
        assertFalse(refresh.contains("f800"), refresh)
    }

    @Test
    fun nt7534() {
        val c = MockDisplayConnection()
        val lcd = NT7534Full(c)
        assertEquals(128, lcd.width())
        val all = commands(c, 0)
        assertTrue(all.startsWith("aea2a0c840a6a42481202c2e2f"), all)
        assertEquals("850c", sent(c) { lcd.setNLine(13) })
        assertEquals("25", sent(c) { lcd.setResistorRatio(5) })
        val refresh = sent(c) { lcd.refresh() }
        assertTrue(refresh.startsWith("e2a2a0c840a6a4258120850c2f"), refresh)
        assertEquals("84", sent(c) { lcd.setNLine(0) })
        rejected { lcd.setNLine(33) }
    }
}
