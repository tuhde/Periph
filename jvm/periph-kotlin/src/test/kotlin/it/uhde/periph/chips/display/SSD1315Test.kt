package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.MockDisplayConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SSD1315Test {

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

    private fun setupOf(ext: Boolean, vararg iref: Int): ByteArray {
        val pump = if (ext) 0x10 else 0x14
        return bytes(0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, pump, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12,
            0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20, *iref, 0xA4, 0xA6)
    }

    private val setup = setupOf(false)

    @Test
    fun initSequence() {
        val c = MockConnection()
        val lcd = SSD1315Minimal(c)
        assertEquals(128, lcd.width())
        assertEquals(64, lcd.height())
        assertArrayEquals(setup, c.writes()[0])
        assertEquals(1 + 8 * 6 + 1, c.writes().size)
        assertArrayEquals(bytes(0x00, 0xAF), last(c))
        val i19 = MockConnection()
        SSD1315Minimal(i19, 128, 64, false, SSD1315Minimal.IREF_19_UA)
        assertArrayEquals(setupOf(false, 0xAD, 0x10), i19.writes()[0])
        val i30 = MockConnection()
        SSD1315Minimal(i30, 128, 64, false, SSD1315Minimal.IREF_30_UA)
        assertArrayEquals(setupOf(false, 0xAD, 0x30), i30.writes()[0])
        val ext = MockConnection()
        SSD1315Minimal(ext, 128, 64, true, SSD1315Minimal.IREF_EXTERNAL)
        assertArrayEquals(setupOf(true), ext.writes()[0])
        fails<IllegalArgumentException> { SSD1315Minimal(MockConnection(), 128, 64, false, 5) }
        fails<IllegalArgumentException> { SSD1315Minimal(MockConnection(), 129, 64, false, -1) }
    }

    @Test
    fun overrides() {
        val c = MockConnection()
        val f = SSD1315Full(c)
        cmd(c, 0x81, 0x55) { f.setContrast(0x55) }
        cmd(c, 0x81, 0x01) { f.setContrast(0) }
        cmd(c, 0xD9, 0x52) { f.setPrecharge(4, 10) }
        cmd(c, 0xD9, 0x32) { f.setPrecharge(3, 5) }
        cmd(c, 0xD9, 0xFF) { f.setPrecharge(30, 30) }
        cmd(c, 0xDB, 0x30) { f.setVcomh(0xFF) }
        cmd(c, 0x8D, 0x14) { f.setChargePump(true) }
        cmd(c, 0x8D, 0x94) { f.setChargePump(true, SSD1315Full.PUMP_8V5) }
        cmd(c, 0x8D, 0x95) { f.setChargePump(true, SSD1315Full.PUMP_9V0) }
        cmd(c, 0x8D, 0x10) { f.setChargePump(false) }
        fails<IllegalArgumentException> { f.setChargePump(true, 6.0) }
        cmd(c, 0x26, 0x00, 0, 7, 7, 0x00, 0x7F) { f.setScrollHorizontal(true, 0, 7, 7) }
        cmd(c, 0x27, 0x00, 1, 4, 3, 8, 120) { f.setScrollHorizontal(false, 1, 3, 4, 8, 120) }
        cmd(c, 0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F) { f.setScrollVertical(true, 0, 7, 6, 5) }
        cmd(c, 0x2A, 0x00, 2, 0, 4, 1, 4, 100) { f.setScrollVertical(false, 2, 4, 0, 1, 0, 4, 100) }
    }

    @Test
    fun newCommands() {
        val c = MockConnection()
        val f = SSD1315Full(c)
        cmd(c, 0xAD, 0x10) { f.setInternalIref(true, 19) }
        cmd(c, 0xAD, 0x30) { f.setInternalIref(true, 30) }
        cmd(c, 0xAD, 0x00) { f.setInternalIref(false, 19) }
        cmd(c, 0x2D, 0x00, 2, 0x01, 5, 8, 120) { f.scrollContent(false, 2, 5, 8, 120) }
        cmd(c, 0x2C, 0x00, 0, 0x01, 7, 0, 127) { f.scrollContent(true, 0, 7, 0, 127) }
        cmd(c, 0x23, 0x23) { f.setFade(SSD1315Full.FADE_FADE, 3) }
        cmd(c, 0x23, 0x3F) { f.setFade(SSD1315Full.FADE_BLINK, 15) }
        cmd(c, 0x23, 0x00) { f.setFade(SSD1315Full.FADE_OFF, 0) }
        fails<IllegalArgumentException> { f.setFade(3, 0) }
        cmd(c, 0xD6, 0x01) { f.setZoom(true) }
        cmd(c, 0xD6, 0x00) { f.setZoom(false) }
        cmd(c, 0xDA, 0x02) { f.setComConfig(false, false) }
        fails<IllegalStateException> { f.setZoom(true) }
        cmd(c, 0xDA, 0x12) { f.setComConfig(true, false) }
        cmd(c, 0xD6, 0x01) { f.setZoom(true) }
        val f32 = SSD1315Full(MockConnection(), 128, 32, false, -1)
        fails<IllegalStateException> { f32.setZoom(true) }
        cmd(c, 0xAF) { f.setDisplay(true) }
        f.setPixel(3, 10, true)
        assertTrue(f.getPixel(3, 10))
    }

    @Test
    fun spi() {
        val dc = MockDisplayConnection()
        val lcd = SSD1315SpiMinimal(dc)
        assertEquals("reset", dc.events()[0])
        val cmds = dc.commands()
        for (i in 0 until setup.size - 1) assertEquals(setup[i + 1].toInt() and 0xFF, cmds[i])
        assertEquals(0xAF, cmds[cmds.size - 1])
        lcd.setPixel(5, 0, true)
        lcd.show()
        val dc2 = MockDisplayConnection()
        val c = SSD1315SpiFull(dc2, 128, 64, false, SSD1315Minimal.IREF_EXTERNAL)
        val m = dc2.commands().size
        c.setZoom(true)
        assertEquals(listOf(0xD6, 0x01), dc2.commands().subList(m, dc2.commands().size))
    }
}
