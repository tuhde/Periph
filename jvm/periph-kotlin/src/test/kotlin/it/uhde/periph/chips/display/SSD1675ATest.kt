package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import java.io.IOException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SSD1675ATest {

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

    private fun driver(w: Int, h: Int) = SSD1675AFull(mock, w, h, 30_000L)

    private inline fun <reified T : Throwable> fails(noinline action: () -> Unit) {
        assertThrows(T::class.java) { action() }
    }

    private val otp = "1A:1900 22:90 20: 22:C7 20:"

    @Test
    fun initSequence() {
        SSD1675AMinimal(mock)
        assertEquals("12: 74:54 7E:3B 01:270100 3A:30 3B:0A 3C:05 11:03 44:0013 45:00002701 4E:00 4F:0000",
            trace(0))
        assertEquals(listOf("delay:10", "reset", "waitBusy:true:30000"), mock.events().subList(0, 3))
        for (i in mock.commands().indices) assertTrue(mock.commandHeld(i))
    }

    @Test
    fun partialByteWidthUsesCeilingStride() {
        driver(122, 250)
        assertTrue(trace(0).contains("44:000F 45:0000F900"))
    }

    @Test
    fun invalidSizesAndTimeout() {
        fails<IllegalArgumentException> { driver(0, 296) }
        fails<IllegalArgumentException> { driver(161, 296) }
        fails<IllegalArgumentException> { driver(160, 15) }
        fails<IllegalArgumentException> { driver(160, 297) }
        mock.setReady(false)
        fails<IOException> { driver(16, 16) }
    }

    @Test
    fun showAndRefresh() {
        val d = driver(16, 16)
        d.setPixel(0, 0, SSD1675AMinimal.BLACK)
        d.setPixel(9, 1, SSD1675AMinimal.RED)
        d.setPixel(16, 0, SSD1675AMinimal.BLACK)
        assertEquals(SSD1675AMinimal.BLACK, d.getPixel(0, 0))
        assertEquals(SSD1675AMinimal.RED, d.getPixel(9, 1))
        assertEquals("4E:00 4F:0000 24:7FFFFFBF" + "FF".repeat(28) + " 4E:00 4F:0000 26:00000040"
            + "00".repeat(28) + " " + otp, since { d.show() })
        assertEquals(otp, since { d.refresh() })
    }

    @Test
    fun regionAndFlip() {
        val d = driver(32, 16)
        d.setPixel(8, 1, SSD1675AMinimal.BLACK)
        assertEquals("44:0101 45:01000200 4E:01 4F:0100 24:7FFF 4E:01 4F:0100 26:0000 "
            + "44:0003 45:00000F00 " + otp, since { d.showRegion(9, 1, 3, 2) })
        fails<IllegalArgumentException> { d.showRegion(0, 0, 0, 1) }
        fails<IllegalArgumentException> { d.showRegion(32, 0, 8, 1) }

        val f = driver(16, 16)
        assertEquals("11:00 44:0100 45:0F000000 4E:01 4F:0F00", since { f.setFlip(true, true) })
        f.setPixel(0, 0, SSD1675AMinimal.BLACK)
        assertTrue(since { f.show() }.contains("24:FE" + "FF".repeat(31)))
        assertEquals(SSD1675AMinimal.BLACK, f.getPixel(0, 0))
    }

    @Test
    fun sleepAndWake() {
        val d = driver(16, 16)
        assertEquals("10:01", since { d.sleep(true) })
        assertEquals("10:03", since { d.sleep(false) })
        d.show()
        assertEquals(2, mock.events().count { it == "reset" })
        d.wake()
        assertEquals(3, mock.events().count { it == "reset" })
    }

    @Test
    fun settingsEncodeRegisters() {
        val d = driver(16, 16)
        assertEquals("01:0F0005 0F:0000", since { d.setGateScan(true, false, true) })
        assertEquals("01:0F0000 0F:0500", since { d.setGateScan(false, false, false, 5) })
        assertEquals("03:19", since { d.setGateVoltage(21.0) })
        assertEquals("03:03", since { d.setGateVoltage(10.0) })
        assertEquals("03:19", since { d.setGateVoltage(30.0) })
        assertEquals("04:41A832", since { d.setSourceVoltage(15.0, 5.0, -15.0) })
        assertEquals("04:508E3E", since { d.setSourceVoltage(18.0, 2.4, -18.0) })
        assertEquals("04:23CE1A", since { d.setSourceVoltage(9.0, 8.8, -9.0) })
        assertEquals("04:23CE1A", since { d.setSourceVoltage(8.95, 8.85, -9.0) })
        assertEquals("2C:08", since { d.setVcom(-0.2) })
        assertEquals("2C:28", since { d.setVcom(-1.0) })
        assertEquals("2C:78", since { d.setVcom(-3.0) })
        assertEquals("3C:C0", since { d.setBorder(0xC0) })
        assertEquals("0C:01020304", since { d.setSoftStart(1, 2, 3, 4) })
        assertEquals("3A:30 3B:0A", since { d.setFrameTiming(48, 10) })
        assertEquals("7F:", since { d.sendCommand(0x7F, ByteArray(0)) })
    }

    @Test
    fun temperatureAndWaveformSelection() {
        val d = driver(16, 16)
        assertEquals("", since { d.setTemperature(-25.0) })
        assertEquals("1A:E700 22:90 20: 22:C7 20:", since { d.refresh() })
        d.setTemperature(0.5)
        assertEquals("1A:0080 22:90 20: 22:C7 20:", since { d.refresh() })
        d.setTemperature(25.0)
        d.useExternalSensor(true)
        assertEquals("22:B0 20: 22:C7 20:", since { d.refresh() })
        d.useExternalSensor(false)

        val lut = ByteArray(76)
        byteArrayOf(0x17, 0x41, 0xAC.toByte(), 0x32, 0x1B, 0x07).copyInto(lut, 70)
        fails<IllegalArgumentException> { d.writeLut(ByteArray(100)) }
        assertEquals("32:" + "00".repeat(70), since { d.writeLut(lut.copyOf(70)) })
        assertEquals("22:C7 20:", since { d.refresh() })
        assertEquals("32:" + "00".repeat(70) + " 03:17 04:41AC32 3A:1B 3B:07", since { d.writeLut(lut) })
        assertTrue(since { d.wake() }.contains("32:" + "00".repeat(70)))
        d.useOtpWaveform()
        assertEquals(otp, since { d.refresh() })
    }

    @Test
    fun drawingAndBusyTimeout() {
        val d = driver(16, 16)
        d.clear(SSD1675AMinimal.RED)
        assertEquals(SSD1675AMinimal.RED, d.getPixel(5, 5))
        d.clear(SSD1675AMinimal.WHITE)
        d.drawLine(0, 0, 7, 7, SSD1675AMinimal.BLACK)
        assertEquals(SSD1675AMinimal.BLACK, d.getPixel(3, 3))
        assertEquals(SSD1675AMinimal.WHITE, d.getPixel(3, 4))
        d.clear(SSD1675AMinimal.WHITE)
        d.drawRect(1, 1, 4, 4, SSD1675AMinimal.BLACK, false)
        assertEquals(SSD1675AMinimal.WHITE, d.getPixel(2, 2))
        d.drawRect(1, 1, 4, 4, SSD1675AMinimal.RED, true)
        assertEquals(SSD1675AMinimal.RED, d.getPixel(2, 2))
        d.clear(SSD1675AMinimal.WHITE)
        d.blit(8, 0, byteArrayOf(0xA0.toByte()), 4, 1, SSD1675AMinimal.BLACK)
        assertEquals(SSD1675AMinimal.BLACK, d.getPixel(8, 0))
        assertEquals(SSD1675AMinimal.WHITE, d.getPixel(9, 0))
        assertEquals(SSD1675AMinimal.BLACK, d.getPixel(10, 0))
        mock.setReady(false)
        fails<IOException> { d.waitBusy(5) }
        fails<IOException> { d.show() }
        mock.setReady(true)
        d.show()
    }
}
