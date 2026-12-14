package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.MockDisplayConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ST7565Test {

    private fun bytes(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    /** Command bytes (as hex pairs) among the events from index [from]. */
    private fun commands(c: MockDisplayConnection, from: Int): String =
        c.events().drop(from).filter { it.startsWith("command:") }.joinToString("") { it.substring(8, 10) }

    private fun sent(c: MockDisplayConnection, action: () -> Unit): String {
        val n = c.events().size
        action()
        return commands(c, n)
    }

    @Test
    fun initialisationOverSpi() {
        val c = MockDisplayConnection()
        val lcd = ST7565Minimal(c)
        assertEquals(128, lcd.width())
        assertEquals(64, lcd.height())
        assertEquals("reset", c.events()[0])
        val all = commands(c, 0)
        assertTrue(all.startsWith("aea2a0c840a6a4f8002781162c2e2fb01000"), all)
        assertTrue(all.endsWith("b81000af"), all)
        assertEquals(9, c.events().count { it == "data:" + "00".repeat(132) })
    }

    @Test
    fun showOptionsAndValidation() {
        val c = MockDisplayConnection()
        val lcd = ST7565Minimal(c)
        lcd.setPixel(3, 10)
        assertTrue(sent(c) { lcd.show() }.startsWith("b01004"))
        val o = MockDisplayConnection()
        val flipped = ST7565Full(o, 128, 64, 4, 7, 3.0, 0, 6, true, false)
        assertTrue(commands(o, 0).startsWith("aea3a1c040a6a4f803208100"))
        assertTrue(sent(o) { flipped.show() }.startsWith("b01000"))
        for (bad in listOf<() -> Unit>(
            { ST7565Minimal(MockDisplayConnection(), width = 133) },
            { ST7565Minimal(MockDisplayConnection(), height = 60) },
            { ST7565Minimal(MockDisplayConnection(), columnOffset = 5) },
            { ST7565Minimal(MockDisplayConnection(), bias = 8) },
            { ST7565Minimal(MockDisplayConnection(), regulationRatio = 4.2) },
            { ST7565Minimal(MockDisplayConnection(), contrast = 64) },
            { ST7565Minimal(MockDisplayConnection(), booster = 3) },
            { ST7567SpiMinimal(MockDisplayConnection(), booster = 6) },
        )) {
            assertThrows(IllegalArgumentException::class.java) { bad() }
        }
    }

    @Test
    fun i2cInitialisation() {
        val c = MockConnection()
        ST7567Minimal(c)
        assertArrayEquals(bytes(0x00, 0xE2), c.writes()[0])
        assertArrayEquals(bytes(0x00, 0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x24, 0x81, 32), c.writes()[1])
        assertArrayEquals(bytes(0x00, 0xB0, 0x10, 0x00), c.writes()[3])
        assertEquals(3 + 9 * 6 + 1, c.writes().size)
        assertArrayEquals(bytes(0x00, 0xAF), c.writes()[c.writes().size - 1])
    }

    @Test
    fun commandsAndRefresh() {
        val c = MockDisplayConnection()
        val lcd = ST7565Full(c)
        assertEquals("813f", sent(c) { lcd.setContrast(63) })
        assertEquals("25", sent(c) { lcd.setRegulationRatio(5.5) })
        assertEquals("a3", sent(c) { lcd.setBias(7) })
        assertEquals("f803", sent(c) { lcd.setBooster(6) })
        assertEquals("2d", sent(c) { lcd.setPower(true, false, true) })
        assertEquals("ae", sent(c) { lcd.setDisplay(false) })
        assertEquals("aea5", sent(c) { lcd.sleep() })
        assertEquals("a4af", sent(c) { lcd.wake() })
        assertEquals("a7", sent(c) { lcd.setInvert(true) })
        assertEquals("a5", sent(c) { lcd.setAllOn(true) })
        assertEquals("a4", sent(c) { lcd.setAllOn(false) })
        assertEquals("68", sent(c) { lcd.setStartLine(40) })
        assertTrue(sent(c) { lcd.setFlip(true, true) }.startsWith("a1c0b01000"))
        assertTrue(sent(c) { lcd.setFlip(false, false) }.startsWith("a0c8b01004"))
        assertEquals("e3e3", sent(c) { lcd.sendCommand(0xE3, 0xE3) })
        assertEquals("b21004", sent(c) { lcd.showPage(2) })
        assertEquals("", sent(c) { lcd.showPage(8) })
        assertEquals("b81004", sent(c) { lcd.writeIcons(ByteArray(128)) })
        lcd.setDisplay(false)
        val refresh = sent(c) { lcd.refresh() }
        assertTrue(refresh.startsWith("e2a3a0c868a7a4f80325813f2d"), refresh)
        assertTrue(refresh.endsWith("ae"), refresh)
        assertThrows(IllegalArgumentException::class.java) { lcd.setContrast(64) }
        assertThrows(IllegalArgumentException::class.java) { lcd.setRegulationRatio(5.25) }
        assertThrows(IllegalArgumentException::class.java) { lcd.writeIcons(ByteArray(10)) }
    }

    @Test
    fun drawingAndSt7567aMethods() {
        val c = MockDisplayConnection()
        val lcd = ST7567SpiFull(c)
        assertTrue(commands(c, 0).startsWith("aea2a0c840a6a4f800248120"))
        lcd.drawLine(0, 0, 9, 9, true)
        lcd.blit(4, 16, bytes(0xFF, 0x01), 1)
        assertTrue(lcd.getPixel(5, 5) && lcd.getPixel(4, 23) && !lcd.getPixel(5, 17))
        assertEquals("850c", sent(c) { lcd.setNLine(13) })
        assertEquals("ff6bfe", sent(c) { lcd.setHighPower(true) })
        assertTrue(sent(c) { lcd.refresh() }.contains("850cff6bfe2f"))
        assertEquals("ff64fe", sent(c) { lcd.setHighPower(false) })
        assertEquals("84", sent(c) { lcd.setNLine(0) })
        assertThrows(IllegalArgumentException::class.java) { lcd.setNLine(33) }
        assertThrows(IllegalArgumentException::class.java) { lcd.setBooster(6) }
    }
}
