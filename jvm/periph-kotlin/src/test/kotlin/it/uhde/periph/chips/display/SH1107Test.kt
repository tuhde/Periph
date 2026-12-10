package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.MockDisplayConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SH1107Test {

    private fun bytes(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    private fun last(c: MockConnection): ByteArray = c.writes()[c.writes().size - 1]

    private val setup = bytes(0x00, 0xAE, 0xD5, 0x50, 0xA8, 0x7F, 0xD3, 0x00, 0xDC, 0x00, 0xA0, 0xC0, 0x81, 0x80,
        0xD9, 0x22, 0xDB, 0x35, 0x20, 0xA4, 0xA6)

    @Test
    fun initSequence() {
        val c = MockConnection()
        val lcd = SH1107Minimal(c)
        assertEquals(128, lcd.width())
        assertEquals(128, lcd.height())
        assertArrayEquals(setup, c.writes()[0])
        assertArrayEquals(bytes(0x00, 0xAD, 0x81), c.writes()[1])
        assertArrayEquals(bytes(0x00, 0xB0, 0x00, 0x10), c.writes()[2])
        val sizes = intArrayOf(31, 31, 31, 31, 4)
        for (i in 0 until 5) {
            val w = c.writes()[3 + i]
            assertEquals(0x40, w[0].toInt())
            assertEquals(sizes[i] + 1, w.size)
            for (k in 1 until w.size) assertEquals(0, w[k].toInt())
        }
        assertEquals(2 + 16 * 6 + 1, c.writes().size)
        assertArrayEquals(bytes(0x00, 0xBF, 0x00, 0x10), c.writes()[2 + 15 * 6])
        assertArrayEquals(bytes(0x00, 0xAF), last(c))
    }

    @Test
    fun pixelsAndShow() {
        val c = MockConnection()
        val lcd = SH1107Minimal(c)
        var n0 = c.writes().size
        lcd.setPixel(3, 10, true)
        lcd.setPixel(127, 127, true)
        lcd.setPixel(128, 0, true)
        lcd.setPixel(-1, 5, true)
        assertEquals(n0, c.writes().size)
        lcd.show()
        assertEquals(96, c.writes().size - n0)
        assertArrayEquals(bytes(0x00, 0xB1, 0x00, 0x10), c.writes()[n0 + 6])
        assertEquals(0x04, c.writes()[n0 + 7][1 + 3].toInt())
        val lastChunk = c.writes()[n0 + 95]
        assertEquals(0x80, lastChunk[lastChunk.size - 1].toInt() and 0xFF)
        lcd.clear()
        n0 = c.writes().size
        lcd.show()
        for (w in c.writes().subList(n0, c.writes().size)) {
            if (w[0].toInt() == 0x40) for (k in 1 until w.size) assertEquals(0, w[k].toInt())
        }
    }

    @Test
    fun optionsAndValidation() {
        val o = MockConnection()
        SH1107Minimal(o, 128, 64, false)
        assertArrayEquals(bytes(0x00, 0xAD, 0x80), o.writes()[1])
        assertEquals(0xA8, o.writes()[0][4].toInt() and 0xFF)
        assertEquals(0x3F, o.writes()[0][5].toInt())
        for (a in listOf(intArrayOf(129, 128), intArrayOf(128, 60), intArrayOf(128, 136), intArrayOf(0, 128))) {
            val bad = MockConnection()
            assertThrows(IllegalArgumentException::class.java) { SH1107Minimal(bad, a[0], a[1], true) }
            assertTrue(bad.writes().isEmpty())
        }
    }

    @Test
    fun commands() {
        val fc = MockConnection()
        val f = SH1107Full(fc)
        f.setContrast(0x55); assertArrayEquals(bytes(0x00, 0x81, 0x55), last(fc))
        f.setDisplay(false); assertArrayEquals(bytes(0x00, 0xAE), last(fc))
        f.setDisplay(true); assertArrayEquals(bytes(0x00, 0xAF), last(fc))
        f.sleep(); assertArrayEquals(bytes(0x00, 0xAE), last(fc))
        f.wake(); assertArrayEquals(bytes(0x00, 0xAF), last(fc))
        f.setInvert(true); assertArrayEquals(bytes(0x00, 0xA7), last(fc))
        f.setInvert(false); assertArrayEquals(bytes(0x00, 0xA6), last(fc))
        f.setAllOn(true); assertArrayEquals(bytes(0x00, 0xA5), last(fc))
        f.setAllOn(false); assertArrayEquals(bytes(0x00, 0xA4), last(fc))
        f.setFlip(true, true); assertArrayEquals(bytes(0x00, 0xA1, 0xC8), last(fc))
        f.setFlip(false, true); assertArrayEquals(bytes(0x00, 0xA0, 0xC8), last(fc))
        f.setFlip(false, false); assertArrayEquals(bytes(0x00, 0xA0, 0xC0), last(fc))
        f.setStartLine(100); assertArrayEquals(bytes(0x00, 0xDC, 100), last(fc))
        f.setDisplayOffset(90); assertArrayEquals(bytes(0x00, 0xD3, 90), last(fc))
        f.setMultiplex(128); assertArrayEquals(bytes(0x00, 0xA8, 127), last(fc))
        f.setClock(3, 8); assertArrayEquals(bytes(0x00, 0xD5, 0x82), last(fc))
        f.setPrecharge(2, 5); assertArrayEquals(bytes(0x00, 0xD9, 0x52), last(fc))
        f.setVcomDeselect(0x40); assertArrayEquals(bytes(0x00, 0xDB, 0x40), last(fc))
        f.setDcdc(false); assertArrayEquals(bytes(0x00, 0xAD, 0x80), last(fc))
        f.setDcdc(true); assertArrayEquals(bytes(0x00, 0xAD, 0x81), last(fc))
        f.setDcdc(true, 5); assertArrayEquals(bytes(0x00, 0xAD, 0x8B), last(fc))
        assertThrows(IllegalArgumentException::class.java) { f.setDcdc(true, 8) }
        f.setAddressingMode(true); assertArrayEquals(bytes(0x00, 0x21), last(fc))
        val v0 = fc.writes().size
        f.setPixel(2, 9, true)
        f.show()
        assertEquals(128 * 2, fc.writes().size - v0)
        assertArrayEquals(bytes(0x00, 0xB0, 0x02, 0x10), fc.writes()[v0 + 4])
        assertEquals(17, fc.writes()[v0 + 5].size)
        assertEquals(0x02, fc.writes()[v0 + 5][2].toInt())
        f.setAddressingMode(false); assertArrayEquals(bytes(0x00, 0x20), last(fc))
        f.sendCommand(0xE3, 0xE3); assertArrayEquals(bytes(0x00, 0xE3, 0xE3), last(fc))
        val n0 = fc.writes().size
        f.showPage(2)
        assertArrayEquals(bytes(0x00, 0xB2, 0x00, 0x10), fc.writes()[n0])
        assertEquals(6, fc.writes().size - n0)
        f.showPage(16)
        assertEquals(6, fc.writes().size - n0)
    }

    @Test
    fun drawing() {
        val f = SH1107Full(MockConnection())
        f.fill(true)
        assertTrue(f.getPixel(0, 0) && f.getPixel(127, 127))
        f.fill(false)
        assertFalse(f.getPixel(0, 0) || f.getPixel(-1, 0) || f.getPixel(0, 128))
        f.drawLine(0, 0, 9, 9, true)
        assertTrue(f.getPixel(0, 0) && f.getPixel(5, 5) && f.getPixel(9, 9) && !f.getPixel(5, 6))
        f.fill(false)
        f.drawRect(10, 20, 5, 4, true, false)
        assertTrue(f.getPixel(10, 20) && f.getPixel(14, 23) && f.getPixel(12, 20) && !f.getPixel(12, 21))
        f.fill(false)
        f.drawRect(10, 20, 3, 3, true, true)
        assertTrue(f.getPixel(11, 21) && f.getPixel(12, 22) && !f.getPixel(13, 22))
        f.fill(false)
        f.blit(4, 8, bytes(0xFF, 0x0F, 0x01, 0x80), 2)
        assertTrue(f.getPixel(4, 8) && f.getPixel(4, 15) && f.getPixel(5, 8) && !f.getPixel(5, 12) &&
            f.getPixel(5, 11) && f.getPixel(4, 16) && f.getPixel(5, 23) && !f.getPixel(4, 17))
        assertThrows(IllegalArgumentException::class.java) { f.blit(4, 3, bytes(1, 2), 1) }
    }

    @Test
    fun reads() {
        val rc = MockConnection()
        val c = SH1107Full(rc)
        rc.queueRead(bytes(0x47))
        assertEquals(0x47, c.readStatus())
        assertArrayEquals(bytes(0x00), last(rc))
        rc.queueRead(bytes(0xEE, 0x11, 0x22, 0x33))
        val k = rc.writes().size
        assertArrayEquals(bytes(0x11, 0x22, 0x33), c.readPage(2, 5, 3))
        assertArrayEquals(bytes(0x00, 0xB2, 0x05, 0x10), rc.writes()[k])
        assertArrayEquals(bytes(0x40), rc.writes()[k + 1])
    }

    @Test
    fun spi() {
        val dc = MockDisplayConnection()
        val lcd = SH1107SpiMinimal(dc)
        assertEquals("reset", dc.events()[0])
        val cmds = dc.commands()
        for (i in 0 until 20) assertEquals(setup[i + 1].toInt() and 0xFF, cmds[i])
        assertEquals(listOf(0xAD, 0x81), cmds.subList(20, 22))
        assertEquals(0xAF, cmds[cmds.size - 1])
        for (i in cmds.indices) assertEquals(0, dc.commandData(i).size)
        assertEquals(16, dc.events().count { it.startsWith("data:") })
        val n = dc.events().size
        lcd.setPixel(5, 0, true)
        lcd.show()
        val shown = dc.events().subList(n, dc.events().size)
        assertTrue(shown[0].startsWith("command:b0"))
        assertTrue(shown[1].startsWith("command:00"))
        assertTrue(shown[2].startsWith("command:10"))
        assertTrue(shown[3].startsWith("data:"))
        assertEquals(128 * 2, shown[3].length - "data:".length)
        val dc2 = MockDisplayConnection()
        val c = SH1107SpiFull(dc2)
        assertThrows(UnsupportedOperationException::class.java) { c.readStatus() }
        assertThrows(UnsupportedOperationException::class.java) { c.readPage(0, 0, 2) }
        val m = dc2.commands().size
        c.setContrast(0x20)
        assertEquals(listOf(0x81, 0x20), dc2.commands().subList(m, dc2.commands().size))
    }
}
