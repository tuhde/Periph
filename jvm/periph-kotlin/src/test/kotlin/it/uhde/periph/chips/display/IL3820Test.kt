package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import java.io.IOException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IL3820Test {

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

    private fun driver(w: Int, h: Int) = IL3820Full(mock, w, h, 30_000L)

    private inline fun <reified T : Throwable> fails(noinline action: () -> Unit) {
        assertThrows(T::class.java) { action() }
    }

    private val otp = "1A:1900 22:FF 20:"

    private fun sync(frame: String) = "4E:00 4F:0000 24:$frame"

    @Test
    fun initSequence() {
        IL3820Minimal(mock)
        assertEquals("01:3F0100 03:EA 04:0A 3A:02 3B:08 3C:33 11:03 44:001D 45:00003F01 4E:00 4F:0000",
            trace(0))
        assertEquals(listOf("delay:10", "reset", "waitBusy:true:30000"), mock.events().subList(0, 3))
        for (i in mock.commands().indices) assertTrue(mock.commandHeld(i))
    }

    @Test
    fun partialByteWidthUsesCeilingStride() {
        driver(128, 296)
        assertTrue(trace(0).contains("44:000F 45:00002701"))
    }

    @Test
    fun invalidSizesAndTimeout() {
        fails<IllegalArgumentException> { driver(0, 320) }
        fails<IllegalArgumentException> { driver(241, 320) }
        fails<IllegalArgumentException> { driver(240, 15) }
        fails<IllegalArgumentException> { driver(240, 321) }
        mock.setReady(false)
        fails<IOException> { driver(16, 16) }
    }

    @Test
    fun showAndRefresh() {
        val d = driver(16, 16)
        d.setPixel(0, 0, IL3820Minimal.BLACK)
        d.setPixel(9, 1, IL3820Minimal.BLACK)
        d.setPixel(16, 0, IL3820Minimal.BLACK)
        assertEquals(IL3820Minimal.BLACK, d.getPixel(0, 0))
        assertEquals(IL3820Minimal.BLACK, d.getPixel(9, 1))
        val frame = "7FFFFFBF" + "FF".repeat(28)
        assertEquals(sync(frame) + " " + otp + " " + sync(frame), since { d.show() })
        assertEquals(otp + " " + sync(frame), since { d.refresh() })
    }

    @Test
    fun regionAndFlip() {
        val d = driver(32, 16)
        d.setPixel(8, 1, IL3820Minimal.BLACK)
        val frame = "FF".repeat(5) + "7F" + "FF".repeat(58)
        assertEquals("44:0101 45:01000200 4E:01 4F:0100 24:7FFF 44:0003 45:00000F00 $otp " + sync(frame),
            since { d.showRegion(9, 1, 3, 2) })
        fails<IllegalArgumentException> { d.showRegion(0, 0, 0, 1) }
        fails<IllegalArgumentException> { d.showRegion(32, 0, 8, 1) }

        val f = driver(16, 16)
        assertEquals("11:00 44:0100 45:0F000000 4E:01 4F:0F00", since { f.setFlip(true, true) })
        f.setPixel(0, 0, IL3820Minimal.BLACK)
        assertTrue(since { f.show() }.contains("24:FE" + "FF".repeat(31)))
        assertEquals(IL3820Minimal.BLACK, f.getPixel(0, 0))
    }

    @Test
    fun sleepAndWake() {
        val d = driver(16, 16)
        assertEquals("10:01", since { d.sleep() })
        d.show()
        assertEquals(2, mock.events().count { it == "reset" })
        d.sleep()
        d.wake()
        assertEquals(3, mock.events().count { it == "reset" })
    }

    @Test
    fun settingsEncodeRegisters() {
        val d = driver(16, 16)
        assertEquals("01:0F0005 0F:0000", since { d.setGateScan(true, false, true) })
        assertEquals("01:0F0000 0F:0500", since { d.setGateScan(false, false, false, 5) })
        assertEquals("03:EA", since { d.setGateVoltage(22.0, -20.0) })
        assertEquals("03:00", since { d.setGateVoltage(15.0, -15.0) })
        assertEquals("03:C6", since { d.setGateVoltage(21.0, -18.0) })
        assertEquals("03:EA", since { d.setGateVoltage(30.0, -30.0) })
        assertEquals("04:0A", since { d.setSourceVoltage(15.0) })
        assertEquals("04:00", since { d.setSourceVoltage(10.0) })
        assertEquals("04:0E", since { d.setSourceVoltage(17.0) })
        assertEquals("04:0E", since { d.setSourceVoltage(20.0) })
        assertEquals("2C:55", since { d.setVcom(0x55) })
        assertEquals("3C:C0", since { d.setBorder(0xC0) })
        assertEquals("0C:CFCE8D", since { d.setSoftStart(0xCF, 0xCE, 0x8D) })
        assertEquals("0B:05", since { d.setNonOverlap(10) })
        assertEquals("0B:02", since { d.setNonOverlap(4) })
        assertEquals("0B:0E", since { d.setNonOverlap(40) })
        assertEquals("3A:16 3B:08", since { d.setFrameTiming(22, 8) })
        assertEquals("21:92", since { d.setInitialUpdate(2, true, 1) })
        assertEquals("21:01", since { d.setInitialUpdate(1, false, 0) })
        assertEquals("FF:", since { d.sendCommand(0xFF) })
    }

    @Test
    fun temperatureAndWaveformSelection() {
        val d = driver(16, 16)
        val white = sync("FF".repeat(32))
        assertEquals("", since { d.setTemperature(-25.0) })
        assertEquals("1A:E700 22:FF 20: $white", since { d.refresh() })
        d.setTemperature(0.5)
        assertEquals("1A:0080 22:FF 20: $white", since { d.refresh() })
        d.setTemperature(25.0)
        d.useExternalSensor(true)
        assertEquals("1D: 22:FF 20: $white", since { d.refresh() })
        d.useExternalSensor(false)
        d.setInitialDisplay(false)
        assertEquals("1A:1900 22:F7 20: $white", since { d.refresh() })
        d.setInitialDisplay(true)

        fails<IllegalArgumentException> { d.writeLut(ByteArray(70)) }
        assertEquals("32:" + "00".repeat(30), since { d.writeLut(ByteArray(30)) })
        assertEquals("22:C0 20: 22:0C 20: 22:03 20: $white", since { d.refresh() })
        d.setInitialDisplay(false)
        assertTrue(since { d.refresh() }.contains("22:04"))
        d.setInitialDisplay(true)
        d.setInitialUpdate(1, false, 0)
        val wake = since { d.wake() }
        assertTrue(wake.contains("32:" + "00".repeat(30)) && wake.contains("21:01"))
        d.useOtpWaveform()
        assertEquals("$otp $white", since { d.refresh() })
    }

    @Test
    fun drawingAndBusyTimeout() {
        val d = driver(16, 16)
        d.clear(IL3820Minimal.BLACK)
        assertEquals(IL3820Minimal.BLACK, d.getPixel(5, 5))
        d.clear(IL3820Minimal.WHITE)
        d.drawLine(0, 0, 7, 7, IL3820Minimal.BLACK)
        assertEquals(IL3820Minimal.BLACK, d.getPixel(3, 3))
        assertEquals(IL3820Minimal.WHITE, d.getPixel(3, 4))
        d.clear(IL3820Minimal.WHITE)
        d.drawRect(1, 1, 4, 4, IL3820Minimal.BLACK, false)
        assertEquals(IL3820Minimal.WHITE, d.getPixel(2, 2))
        d.drawRect(1, 1, 4, 4, IL3820Minimal.BLACK, true)
        assertEquals(IL3820Minimal.BLACK, d.getPixel(2, 2))
        d.clear(IL3820Minimal.WHITE)
        d.blit(8, 0, byteArrayOf(0xA0.toByte()), 4, 1, IL3820Minimal.BLACK)
        assertEquals(IL3820Minimal.BLACK, d.getPixel(8, 0))
        assertEquals(IL3820Minimal.WHITE, d.getPixel(9, 0))
        assertEquals(IL3820Minimal.BLACK, d.getPixel(10, 0))
        mock.setReady(false)
        fails<IOException> { d.waitBusy(5) }
        fails<IOException> { d.show() }
        mock.setReady(true)
        d.show()
    }
}
