package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.MockDisplayConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SSD1327Test {

    private fun bytes(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    private fun last(c: MockConnection): ByteArray = c.writes()[c.writes().size - 1]

    private fun payload(writes: List<ByteArray>): ByteArray = writes.flatMap { it.drop(1) }.toByteArray()

    private val setup = bytes(0x00, 0xFD, 0x12, 0xAE, 0xA8, 0x7F, 0xA1, 0x00, 0xA2, 0x00, 0xA0, 0x00,
        0xAB, 0x01, 0x81, 0x7F, 0xB1, 0x74, 0xB3, 0x00, 0xB9, 0xBC, 0x05, 0xBE, 0x05, 0xA4)
    private val window = bytes(0x00, 0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F)

    @Test
    fun initSequence() {
        val c = MockConnection()
        val lcd = SSD1327Minimal(c)
        assertEquals(128, lcd.width())
        assertEquals(128, lcd.height())
        assertArrayEquals(setup, c.writes()[0])
        assertArrayEquals(window, c.writes()[1])
        val data = c.writes().subList(2, c.writes().size - 1)
        for (w in data) {
            assertEquals(0x40, w[0].toInt())
            for (k in 1 until w.size) assertEquals(0, w[k].toInt())
        }
        assertEquals(8192, payload(data).size)
        assertEquals(32, data[0].size)
        assertArrayEquals(bytes(0x00, 0xAF), last(c))
    }

    @Test
    fun optionsAndValidation() {
        val c = MockConnection()
        SSD1327Minimal(c, 128, 96, 0x51)
        assertEquals(0x5F, c.writes()[0][5].toInt())
        assertEquals(0x51, c.writes()[0][11].toInt())
        assertEquals(6144, payload(c.writes().subList(2, c.writes().size - 1)).size)
        assertThrows(IllegalArgumentException::class.java) { SSD1327Minimal(MockConnection(), 127, 128) }
        assertThrows(IllegalArgumentException::class.java) { SSD1327Minimal(MockConnection(), 130, 128) }
        assertThrows(IllegalArgumentException::class.java) { SSD1327Minimal(MockConnection(), 128, 8) }
        assertThrows(IllegalArgumentException::class.java) { SSD1327Minimal(MockConnection(), 128, 129) }
    }

    @Test
    fun pixelsAndShow() {
        val c = MockConnection()
        val lcd = SSD1327Full(c)
        val n0 = c.writes().size
        lcd.setPixel(0, 0, 5)
        lcd.setPixel(1, 0, 9)
        lcd.setPixel(127, 127, 15)
        lcd.setPixel(128, 0, 15)
        lcd.setPixel(-1, 5, 15)
        assertEquals(n0, c.writes().size)
        lcd.show()
        assertArrayEquals(window, c.writes()[n0])
        val p = payload(c.writes().subList(n0 + 1, c.writes().size))
        assertEquals(8192, p.size)
        assertEquals(0x95, p[0].toInt() and 0xFF)
        assertEquals(0xF0, p[8191].toInt() and 0xFF)
        lcd.setPixel(1, 0, 3)
        assertEquals(3, lcd.getPixel(1, 0))
        assertEquals(5, lcd.getPixel(0, 0))
        lcd.clear(15)
        assertEquals(15, lcd.getPixel(127, 127))
        lcd.clear()
        assertEquals(0, lcd.getPixel(10, 10))
    }

    @Test
    fun drawing() {
        val f = SSD1327Full(MockConnection())
        f.setPixel(10, 4, 7)
        assertEquals(7, f.getPixel(10, 4))
        assertEquals(0, f.getPixel(-1, 0))
        f.fill(15)
        assertEquals(15, f.getPixel(127, 127))
        f.clear()
        f.drawLine(0, 0, 3, 3, 9)
        for (i in 0 until 4) assertEquals(9, f.getPixel(i, i))
        f.clear()
        f.drawRect(2, 2, 4, 3, 8)
        assertEquals(8, f.getPixel(2, 2))
        assertEquals(8, f.getPixel(5, 4))
        assertEquals(0, f.getPixel(3, 3))
        f.drawRect(10, 10, 3, 3, 6, true)
        assertEquals(6, f.getPixel(11, 11))
        f.clear()
        f.blit(0, 0, bytes(0b10100000), 3, 1, 12)
        assertEquals(12, f.getPixel(0, 0))
        assertEquals(0, f.getPixel(1, 0))
        assertEquals(12, f.getPixel(2, 0))
        f.blitGray(4, 0, bytes(0x21, 0x03), 3, 1)
        assertEquals(1, f.getPixel(4, 0))
        assertEquals(2, f.getPixel(5, 0))
        assertEquals(3, f.getPixel(6, 0))
        assertThrows(IllegalArgumentException::class.java) { f.blit(0, 0, ByteArray(0), 8, 1, 1) }
    }

    @Test
    fun showRegion() {
        val c = MockConnection()
        val f = SSD1327Full(c)
        f.setPixel(5, 2, 15)
        val n0 = c.writes().size
        f.showRegion(5, 2, 2, 1)
        assertArrayEquals(bytes(0x00, 0x15, 0x02, 0x03, 0x75, 0x02, 0x02), c.writes()[n0])
        assertArrayEquals(bytes(0x40, 0xF0, 0x00), c.writes()[n0 + 1])
    }

    @Test
    fun commands() {
        val c = MockConnection()
        val f = SSD1327Full(c)
        f.setContrast(0x40); assertArrayEquals(bytes(0x00, 0x81, 0x40), last(c))
        f.setDisplay(false); assertArrayEquals(bytes(0x00, 0xAE), last(c))
        f.setDisplay(true); assertArrayEquals(bytes(0x00, 0xAF), last(c))
        f.setInvert(true); assertArrayEquals(bytes(0x00, 0xA7), last(c))
        f.setInvert(false); assertArrayEquals(bytes(0x00, 0xA4), last(c))
        f.setAllOn(1); assertArrayEquals(bytes(0x00, 0xA5), last(c))
        f.setAllOn(2); assertArrayEquals(bytes(0x00, 0xA6), last(c))
        f.setAllOn(0); assertArrayEquals(bytes(0x00, 0xA4), last(c))
        f.setFlip(true, false); assertArrayEquals(bytes(0x00, 0xA0, 0x03), last(c))
        f.setFlip(false, true); assertArrayEquals(bytes(0x00, 0xA0, 0x10), last(c))
        f.setFlip(true, true); assertArrayEquals(bytes(0x00, 0xA0, 0x13), last(c))
        f.setRemap(0x51); assertArrayEquals(bytes(0x00, 0xA0, 0x51), last(c))
        f.setFlip(false, false); assertArrayEquals(bytes(0x00, 0xA0, 0x40), last(c))
        f.setStartLine(20); assertArrayEquals(bytes(0x00, 0xA1, 20), last(c))
        f.setDisplayOffset(16); assertArrayEquals(bytes(0x00, 0xA2, 16), last(c))
        f.setMultiplex(96); assertArrayEquals(bytes(0x00, 0xA8, 95), last(c))
        f.setClock(2, 9); assertArrayEquals(bytes(0x00, 0xB3, 0x91), last(c))
        f.setPhaseLength(3, 5); assertArrayEquals(bytes(0x00, 0xB1, 0x53), last(c))
        f.setSecondPrecharge(true, 6)
        assertArrayEquals(bytes(0x00, 0xD5, 0x62), c.writes()[c.writes().size - 2])
        assertArrayEquals(bytes(0x00, 0xB6, 6), last(c))
        f.setExternalVsl(true); assertArrayEquals(bytes(0x00, 0xD5, 0x63), last(c))
        f.setPrechargeVoltage(7); assertArrayEquals(bytes(0x00, 0xBC, 7), last(c))
        f.setVcomh(4); assertArrayEquals(bytes(0x00, 0xBE, 4), last(c))
        f.setGrayTable(intArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15))
        assertArrayEquals(bytes(0x00, 0xB8, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15), last(c))
        f.setGrayTable(null); assertArrayEquals(bytes(0x00, 0xB9), last(c))
        f.setVddRegulator(false); assertArrayEquals(bytes(0x00, 0xAB, 0x00), last(c))
        f.setVddRegulator(true); assertArrayEquals(bytes(0x00, 0xAB, 0x01), last(c))
        f.setGpio(3); assertArrayEquals(bytes(0x00, 0xB5, 3), last(c))
        f.setCommandLock(true); assertArrayEquals(bytes(0x00, 0xFD, 0x16), last(c))
        f.setCommandLock(false); assertArrayEquals(bytes(0x00, 0xFD, 0x12), last(c))
        f.setScrollHorizontal(true, 0, 127, 2); assertArrayEquals(bytes(0x00, 0x26, 0, 0, 2, 127, 0, 63, 0), last(c))
        f.setScrollHorizontal(false, 8, 40, 4, 2, 30); assertArrayEquals(bytes(0x00, 0x27, 0, 8, 4, 40, 2, 30, 0), last(c))
        f.scrollStart(); assertArrayEquals(bytes(0x00, 0x2F), last(c))
        f.sendCommand(0x84, 0x85); assertArrayEquals(bytes(0x00, 0x84, 0x85), last(c))
    }

    @Test
    fun validation() {
        val f = SSD1327Full(MockConnection())
        assertThrows(IllegalArgumentException::class.java) { f.setAllOn(3) }
        assertThrows(IllegalArgumentException::class.java) { f.setMultiplex(8) }
        assertThrows(IllegalArgumentException::class.java) { f.setClock(17, 0) }
        assertThrows(IllegalArgumentException::class.java) { f.setPhaseLength(0, 1) }
        assertThrows(IllegalArgumentException::class.java) { f.setSecondPrecharge(true, 16) }
        assertThrows(IllegalArgumentException::class.java) { f.setPrechargeVoltage(9) }
        assertThrows(IllegalArgumentException::class.java) { f.setVcomh(8) }
        assertThrows(IllegalArgumentException::class.java) { f.setGpio(4) }
        assertThrows(IllegalArgumentException::class.java) { f.setScrollHorizontal(true, 0, 1, 8) }
        assertThrows(IllegalArgumentException::class.java) { f.setGrayTable(intArrayOf(1, 2, 3)) }
        assertThrows(IllegalArgumentException::class.java) { f.setGrayTable(IntArray(15)) }
        assertThrows(IllegalArgumentException::class.java) {
            f.setGrayTable(intArrayOf(50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64))
        }
    }

    @Test
    fun scrollStopAndSleep() {
        val c = MockConnection()
        val f = SSD1327Full(c)
        val n0 = c.writes().size
        f.scrollStop()
        assertArrayEquals(bytes(0x00, 0x2E), c.writes()[n0])
        assertArrayEquals(window, c.writes()[n0 + 1])
        assertEquals(8192, payload(c.writes().subList(n0 + 2, c.writes().size)).size)
        f.sleep()
        assertArrayEquals(bytes(0x00, 0xAE), c.writes()[c.writes().size - 2])
        assertArrayEquals(bytes(0x00, 0xAB, 0x00), last(c))
        f.wake()
        assertArrayEquals(bytes(0x00, 0xAB, 0x01), c.writes()[c.writes().size - 2])
        assertArrayEquals(bytes(0x00, 0xAF), last(c))
        f.sleep(false)
        assertArrayEquals(bytes(0x00, 0xAE), last(c))
        f.wake()
        assertArrayEquals(bytes(0x00, 0xAE), c.writes()[c.writes().size - 2])
        assertArrayEquals(bytes(0x00, 0xAF), last(c))
    }

    @Test
    fun spi() {
        val dc = MockDisplayConnection()
        val lcd = SSD1327SpiMinimal(dc)
        assertEquals("reset", dc.events()[0])
        val cmds = dc.commands()
        for (i in cmds.indices) assertEquals(0, dc.commandData(i).size)
        for (i in 0 until 25) assertEquals(setup[i + 1].toInt() and 0xFF, cmds[i])
        assertEquals(listOf(0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F), cmds.subList(25, 31))
        assertEquals(0xAF, cmds[cmds.size - 1])
        var total = 0
        for (e in dc.events()) if (e.startsWith("data:")) total += (e.length - 5) / 2
        assertEquals(8192, total)
        lcd.setPixel(0, 0, 4)
        val n = dc.events().size
        lcd.show()
        val shown = dc.events().subList(n, dc.events().size)
        assertTrue(shown[6].startsWith("data:04"))
        assertEquals(128 * 2, shown[6].length - "data:".length)
        val dc2 = MockDisplayConnection()
        val sf = SSD1327SpiFull(dc2)
        val m = dc2.commands().size
        sf.setScrollHorizontal(true, 0, 127, 0)
        assertEquals(listOf(0x26, 0, 0, 0, 127, 0, 63, 0), dc2.commands().subList(m, dc2.commands().size))
    }
}
