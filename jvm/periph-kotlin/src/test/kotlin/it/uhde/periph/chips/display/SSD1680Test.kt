package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import java.io.IOException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SSD1680Test {

    private val mock = MockDisplayConnection()

    /** Commands from index [from] as "cc:bytes cc:bytes". */
    private fun trace(from: Int): String = (from until mock.commands().size).joinToString(" ") { i ->
        "%02X:".format(mock.commands()[i]) + mock.commandData(i).joinToString("") { "%02X".format(it.toInt() and 0xFF) }
    }

    private fun since(action: () -> Unit): String {
        val n = mock.commands().size
        action()
        return trace(n)
    }

    private fun driver(w: Int, h: Int) = SSD1680Full(mock, w, h, 30_000L)

    private inline fun <reified T : Throwable> fails(noinline action: () -> Unit) {
        assertThrows(T::class.java) { action() }
    }

    @Test
    fun initSequence() {
        SSD1680Minimal(mock)
        assertEquals("12: 01:270100 11:03 44:0015 45:00002701 3C:05 18:80 0C:8B9C960F 4E:00 4F:0000",
            trace(0))
        assertEquals(listOf("delay:10", "reset", "waitBusy:true:30000"), mock.events().subList(0, 3))
        for (i in mock.commands().indices) assertTrue(mock.commandHeld(i))
    }

    @Test
    fun invalidSizesAndTimeout() {
        fails<IllegalArgumentException> { driver(122, 296) }
        fails<IllegalArgumentException> { driver(184, 296) }
        fails<IllegalArgumentException> { driver(176, 297) }
        mock.setReady(false)
        fails<IOException> { driver(16, 2) }
    }

    @Test
    fun showAndRefresh() {
        val d = driver(16, 2)
        d.setPixel(0, 0, SSD1680Minimal.BLACK)
        d.setPixel(9, 1, SSD1680Minimal.RED)
        d.setPixel(16, 0, SSD1680Minimal.BLACK)
        assertEquals(SSD1680Minimal.BLACK, d.getPixel(0, 0))
        assertEquals(SSD1680Minimal.RED, d.getPixel(9, 1))
        assertEquals("4E:00 4F:0000 24:7FFFFFBF 4E:00 4F:0000 26:00000040 22:F7 20:", since { d.show() })
        d.setUpdateMode(SSD1680Minimal.MODE_BW)
        assertEquals("22:FF 20:", since { d.refresh() })
    }

    @Test
    fun regionAndFlip() {
        val d = driver(32, 4)
        d.setPixel(8, 1, SSD1680Minimal.BLACK)
        assertEquals("44:0101 45:01000200 4E:01 4F:0100 24:7FFF 4E:01 4F:0100 26:0000 "
            + "44:0003 45:00000300 22:F7 20:", since { d.showRegion(9, 1, 3, 2) })
        fails<IllegalArgumentException> { d.showRegion(0, 0, 0, 1) }
        fails<IllegalArgumentException> { d.showRegion(32, 0, 8, 1) }

        val f = driver(16, 2)
        assertEquals("11:00 44:0100 45:01000000 4E:01 4F:0100", since { f.setFlip(true, true) })
        f.setPixel(0, 0, SSD1680Minimal.BLACK)
        assertTrue(since { f.show() }.contains("24:FEFFFFFF"))
        assertEquals(SSD1680Minimal.BLACK, f.getPixel(0, 0))
    }

    @Test
    fun sleepAndWake() {
        val d = driver(16, 2)
        assertEquals("10:01", since { d.sleep(true) })
        assertEquals("10:03", since { d.sleep(false) })
        d.show()
        assertEquals(2, mock.events().count { it == "reset" })
        d.wake()
        assertEquals(3, mock.events().count { it == "reset" })
    }

    @Test
    fun settingsEncodeRegisters() {
        val d = driver(16, 2)
        assertEquals("01:010005", since { d.setGateScan(true, false, true) })
        assertEquals("03:17", since { d.setGateVoltage(20.0) })
        assertEquals("03:03", since { d.setGateVoltage(10.0) })
        assertEquals("04:41A832", since { d.setSourceVoltage(15.0, 5.0, -15.0) })
        assertEquals("04:4B8E3A", since { d.setSourceVoltage(17.0, 2.4, -17.0) })
        assertEquals("04:23CE0A", since { d.setSourceVoltage(9.0, 8.8, -5.0) })
        assertEquals("04:23CE0A", since { d.setSourceVoltage(8.95, 8.85, -5.0) })
        fails<IllegalArgumentException> { d.setSourceVoltage(5.0, 6.0, -15.0) }
        assertEquals("2C:08", since { d.setVcom(-0.2) })
        assertEquals("2C:78", since { d.setVcom(-3.0) })
        assertEquals("3C:C0", since { d.setBorder(0xC0) })
        assertEquals("0C:01020304", since { d.setSoftStart(1, 2, 3, 4) })
        assertEquals("18:48", since { d.setTemperatureSensor(false) })
        assertEquals("1A:1900", since { d.writeTemperature(25.0) })
        assertEquals("1A:E700", since { d.writeTemperature(-25.0) })
        assertEquals("1A:0080", since { d.writeTemperature(0.5) })
        assertEquals("21:0080", since { d.setSourceOutputMode(true) })
        assertEquals("7F:", since { d.sendCommand(0x7F, ByteArray(0)) })
    }

    @Test
    fun userLutSelectsDisplayOnlyUpdates() {
        val d = driver(16, 2)
        val lut = ByteArray(159)
        byteArrayOf(0x22, 0x17, 0x41, 0xA8.toByte(), 0x32, 0x36).copyInto(lut, 153)
        fails<IllegalArgumentException> { d.writeLut(ByteArray(100)) }
        assertEquals("32:" + "00".repeat(153), since { d.writeLut(lut.copyOf(153)) })
        assertEquals("22:C7 20:", since { d.refresh() })
        assertTrue(since { d.writeLut(lut) }.endsWith(" 3F:22 03:17 04:41A832 2C:36"))
        d.setUpdateMode(SSD1680Minimal.MODE_BW)
        assertEquals("22:CF 20:", since { d.refresh() })
        d.wake()
        assertEquals("22:FF 20:", since { d.refresh() })
    }

    @Test
    fun drawingAndBusyTimeout() {
        val d = driver(16, 8)
        d.clear(SSD1680Minimal.RED)
        assertEquals(SSD1680Minimal.RED, d.getPixel(5, 5))
        d.clear(SSD1680Minimal.WHITE)
        d.drawLine(0, 0, 7, 7, SSD1680Minimal.BLACK)
        assertEquals(SSD1680Minimal.BLACK, d.getPixel(3, 3))
        assertEquals(SSD1680Minimal.WHITE, d.getPixel(3, 4))
        d.clear(SSD1680Minimal.WHITE)
        d.drawRect(1, 1, 4, 4, SSD1680Minimal.BLACK, false)
        assertEquals(SSD1680Minimal.WHITE, d.getPixel(2, 2))
        d.drawRect(1, 1, 4, 4, SSD1680Minimal.RED, true)
        assertEquals(SSD1680Minimal.RED, d.getPixel(2, 2))
        d.clear(SSD1680Minimal.WHITE)
        d.blit(8, 0, byteArrayOf(0xA0.toByte()), 4, 1, SSD1680Minimal.BLACK)
        assertEquals(SSD1680Minimal.BLACK, d.getPixel(8, 0))
        assertEquals(SSD1680Minimal.WHITE, d.getPixel(9, 0))
        assertEquals(SSD1680Minimal.BLACK, d.getPixel(10, 0))
        mock.setReady(false)
        fails<IOException> { d.waitBusy(5) }
        fails<IOException> { d.show() }
        mock.setReady(true)
        d.show()
    }
}
