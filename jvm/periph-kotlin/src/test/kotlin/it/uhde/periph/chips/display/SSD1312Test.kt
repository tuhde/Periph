package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.MockDisplayConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SSD1312Test {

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

    private fun setupOf(ext: Boolean, iref: Boolean): ByteArray {
        val pump = if (ext) 0x10 else 0x12
        val ir = if (iref) intArrayOf(0xAD, 0x50) else intArrayOf()
        return bytes(0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, pump, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12,
            0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20, *ir, 0xA4, 0xA6)
    }

    private val setup = setupOf(false, false)

    @Test
    fun initSequence() {
        val c = MockConnection()
        val lcd = SSD1312Minimal(c)
        assertEquals(64, lcd.height())
        assertArrayEquals(setup, c.writes()[0])
        assertEquals(1 + 8 * 6 + 1, c.writes().size)
        assertArrayEquals(bytes(0x00, 0xAF), last(c))
        val i = MockConnection()
        SSD1312Minimal(i, 128, 64, false, true)
        assertArrayEquals(setupOf(false, true), i.writes()[0])
        val e = MockConnection()
        SSD1312Minimal(e, 128, 64, true, false)
        assertArrayEquals(setupOf(true, false), e.writes()[0])
    }

    @Test
    fun overrides() {
        val c = MockConnection()
        val f = SSD1312Full(c)
        cmd(c, 0x81, 0x01) { f.setContrast(0) }
        cmd(c, 0xD9, 0x52) { f.setPrecharge(4, 10) }
        cmd(c, 0xDB, 0x30) { f.setVcomh(0xFF) }
        cmd(c, 0x8D, 0x12) { f.setChargePump(true) }
        cmd(c, 0x8D, 0x52) { f.setChargePump(true, 8.0) }
        cmd(c, 0x8D, 0x72) { f.setChargePump(true, 9.0) }
        cmd(c, 0x8D, 0x92) { f.setChargePump(true, 10.0) }
        cmd(c, 0x8D, 0x10) { f.setChargePump(false) }
        fails<IllegalArgumentException> { f.setChargePump(true, 8.5) }
        cmd(c, 0xDA, 0x10) { f.setComConfig(true, false) }
        cmd(c, 0xDA, 0x00) { f.setComConfig(false, false) }
        cmd(c, 0xDA, 0x30) { f.setComConfig(true, true) }
    }

    @Test
    fun addressingAndScroll() {
        val c = MockConnection()
        val f = SSD1312Full(c)
        cmd(c, 0x20, 0x01) { f.setAddressingMode(SSD1312Full.ADDR_COM_PAGE) }
        val n = c.writes().size
        f.show()
        assertArrayEquals(bytes(0x00, 0x21, 0, 127, 0x22, 0, 7), c.writes()[n])
        cmd(c, 0x20, 0x09) { f.setAddressingMode(SSD1312Full.ADDR_SEG_PAGE) }
        val m = c.writes().size
        fails<UnsupportedOperationException> { f.show() }
        fails<UnsupportedOperationException> { f.showPage(0) }
        assertEquals(m, c.writes().size)
        cmd(c, 0x20, 0x02) { f.setAddressingMode(SSD1312Full.ADDR_PAGE_MODE) }
        fails<IllegalArgumentException> { f.setAddressingMode(SSD1306Minimal.ADDR_HORIZONTAL) }
        val k = c.writes().size
        fails<UnsupportedOperationException> { f.setScrollHorizontal(true, 0, 7, 0) }
        fails<UnsupportedOperationException> { f.setScrollVertical(true, 0, 7, 0, 1) }
        fails<UnsupportedOperationException> { f.setScrollArea(0, 8) }
        fails<UnsupportedOperationException> { f.scrollStart() }
        fails<UnsupportedOperationException> { f.scrollStop() }
        assertEquals(k, c.writes().size)
    }

    @Test
    fun newCommands() {
        val c = MockConnection()
        val f = SSD1312Full(c)
        cmd(c, 0xAD, 0x50) { f.setInternalIref(true) }
        cmd(c, 0xAD, 0x40) { f.setInternalIref(false) }
        cmd(c, 0xFD, 0x16) { f.setCommandLock(true) }
        cmd(c, 0xFD, 0x12) { f.setCommandLock(false) }
    }

    @Test
    fun spi() {
        val dc = MockDisplayConnection()
        val lcd = SSD1312SpiMinimal(dc)
        assertEquals("reset", dc.events()[0])
        val cmds = dc.commands()
        for (i in 0 until setup.size - 1) assertEquals(setup[i + 1].toInt() and 0xFF, cmds[i])
        assertEquals(0xAF, cmds[cmds.size - 1])
        lcd.setPixel(5, 0, true)
        lcd.show()
        val dc2 = MockDisplayConnection()
        val c = SSD1312SpiFull(dc2, 128, 64, false, false)
        val m = dc2.commands().size
        c.setCommandLock(true)
        assertEquals(listOf(0xFD, 0x16), dc2.commands().subList(m, dc2.commands().size))
    }
}
