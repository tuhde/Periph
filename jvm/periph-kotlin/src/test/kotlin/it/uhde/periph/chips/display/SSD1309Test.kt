package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.MockDisplayConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SSD1309Test {

    private fun bytes(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    private fun last(c: MockConnection): ByteArray = c.writes()[c.writes().size - 1]

    /** Run [call] and check the single command stream it writes. */
    private fun cmd(c: MockConnection, vararg want: Int, call: () -> Unit) {
        val n = c.writes().size
        call()
        assertEquals(n + 1, c.writes().size)
        assertArrayEquals(bytes(0x00, *want), last(c))
    }

    private inline fun <reified T : Throwable> fails(noinline call: () -> Unit) {
        assertThrows(T::class.java) { call() }
    }

    private val setup = bytes(0x00, 0xAE, 0xD5, 0x70, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12,
        0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x34, 0xA4, 0xA6)

    @Test
    fun initSequence() {
        val c = MockConnection()
        val lcd = SSD1309Minimal(c)
        assertEquals(128, lcd.width())
        assertArrayEquals(setup, c.writes()[0])
        assertEquals(1 + 8 * 6 + 1, c.writes().size)
        assertArrayEquals(bytes(0x00, 0xAF), last(c))
        fails<IllegalArgumentException> { SSD1309Minimal(MockConnection(), 128, 64, false) }
        fails<IllegalArgumentException> { SSD1309Full(MockConnection(), 128, 64, false) }
    }

    @Test
    fun overrides() {
        val c = MockConnection()
        val f = SSD1309Full(c)
        cmd(c, 0x81, 0x00) { f.setContrast(0) }
        cmd(c, 0xD9, 0x52) { f.setPrecharge(2, 5) }
        cmd(c, 0xDB, 0x3C) { f.setVcomh(0xFF) }
        val n = c.writes().size
        f.setChargePump(false)
        assertEquals(n, c.writes().size)
        fails<UnsupportedOperationException> { f.setChargePump(true) }
        assertEquals(n, c.writes().size)
        cmd(c, 0x26, 0x00, 0, 7, 7, 0x00, 0x00, 0x7F) { f.setScrollHorizontal(true, 0, 7, 7) }
        cmd(c, 0x27, 0x00, 1, 4, 3, 0x00, 8, 120) { f.setScrollHorizontal(false, 1, 3, 4, 8, 120) }
        cmd(c, 0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F) { f.setScrollVertical(true, 0, 7, 6, 5) }
        cmd(c, 0x2A, 0x00, 2, 0, 4, 1, 4, 100) { f.setScrollVertical(false, 2, 4, 0, 1, 0, 4, 100) }
    }

    @Test
    fun newCommands() {
        val c = MockConnection()
        val f = SSD1309Full(c)
        cmd(c, 0x2D, 0x00, 2, 0x01, 5, 0x00, 8, 120) { f.scrollContent(false, 2, 5, 8, 120) }
        cmd(c, 0x2C, 0x00, 0, 0x01, 7, 0x00, 0, 127) { f.scrollContent(true, 0, 7, 0, 127) }
        cmd(c, 0xDC, 0x03) { f.setGpio(3) }
        cmd(c, 0xFD, 0x16) { f.setCommandLock(true) }
        cmd(c, 0xFD, 0x12) { f.setCommandLock(false) }
        cmd(c, 0xAF) { f.setDisplay(true) }
    }

    @Test
    fun spi() {
        val dc = MockDisplayConnection()
        val lcd = SSD1309SpiMinimal(dc)
        assertEquals("reset", dc.events()[0])
        val cmds = dc.commands()
        for (i in 0 until setup.size - 1) assertEquals(setup[i + 1].toInt() and 0xFF, cmds[i])
        assertEquals(0xAF, cmds[cmds.size - 1])
        lcd.setPixel(5, 0, true)
        lcd.show()
        val dc2 = MockDisplayConnection()
        val c = SSD1309SpiFull(dc2, 128, 64, true)
        val m = dc2.commands().size
        c.setGpio(2)
        assertEquals(listOf(0xDC, 0x02), dc2.commands().subList(m, dc2.commands().size))
    }
}
