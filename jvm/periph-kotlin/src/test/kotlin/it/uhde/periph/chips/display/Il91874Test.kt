package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import java.io.IOException
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Il91874Test {

    private fun b(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    private fun assertCommand(m: MockDisplayConnection, index: Int, cmd: Int, vararg data: Int) {
        assertEquals(cmd, m.commands()[index])
        assertArrayEquals(b(*data), m.commandData(index))
    }

    @Test
    fun initSequenceDefaultSize() {
        val m = MockDisplayConnection()
        Il91874Minimal(m)
        assertEquals("reset", m.events()[0])
        assertEquals("waitBusy:false:30000", m.events()[1])
        assertEquals(3, m.commands().size)
        assertCommand(m, 0, 0x00, 0x1F)
        assertCommand(m, 1, 0x61, 0x01, 0x40, 0x01, 0x2C)
        assertCommand(m, 2, 0x50, 0x97)
    }

    @Test
    fun initSendsTresForSmallerPanel() {
        val m = MockDisplayConnection()
        Il91874Minimal(m, 200, 100, 0)
        assertCommand(m, 1, 0x61, 0x00, 0xC8, 0x00, 0x64)
    }

    @Test
    fun invalidSizesAndTimeout() {
        val m = MockDisplayConnection()
        assertThrows(IllegalArgumentException::class.java) { Il91874Minimal(m, 321, 300, 0) }
        assertThrows(IllegalArgumentException::class.java) { Il91874Minimal(m, 322, 300, 0) }
        assertThrows(IllegalArgumentException::class.java) { Il91874Minimal(m, 320, 301, 0) }
        val bad = MockDisplayConnection()
        bad.setReady(false)
        assertThrows(IOException::class.java) { Il91874Minimal(bad) }
    }

    @Test
    fun framebufferMapping() {
        val d = Il91874Full(MockDisplayConnection(), 16, 2, 0)
        assertEquals(Il91874Minimal.WHITE, d.getPixel(0, 0))
        d.setPixel(0, 0, Il91874Minimal.BLACK)
        d.setPixel(9, 1, Il91874Minimal.RED)
        assertEquals(Il91874Minimal.BLACK, d.getPixel(0, 0))
        assertEquals(Il91874Minimal.BLACK, d.getPixel(9, 1)) // RED is drawn as BLACK in KW mode
        d.setPixel(-1, 0)
        d.setPixel(16, 0)
        d.setPixel(0, 2)
        d.setPixel(0, 0, Il91874Minimal.WHITE)
        assertEquals(Il91874Minimal.WHITE, d.getPixel(0, 0))
        d.setMode(Il91874Minimal.MODE_KWR)
        d.setPixel(9, 1, Il91874Minimal.RED)
        assertEquals(Il91874Minimal.RED, d.getPixel(9, 1))
    }

    @Test
    fun showSequenceKw() {
        val m = MockDisplayConnection()
        val d = Il91874Minimal(m, 16, 2, 1000)
        d.setPixel(0, 0, Il91874Minimal.BLACK)
        val n = m.events().size
        d.show()
        val tail = m.events().subList(n, m.events().size)
        assertEquals("command:10:", tail[0])
        assertEquals("data:80000000", tail[1]) // OLD = NOT NEW
        assertEquals("command:13:", tail[2])
        assertEquals("data:7fffffff", tail[3]) // NEW
        assertEquals("command:04:", tail[4])
        assertEquals("waitBusy:false:1000", tail[5])
        assertEquals("command:12:", tail[6])
        assertEquals("command:02:", tail[8])
        assertEquals(10, tail.size)
        m.setReady(false)
        assertThrows(IOException::class.java) { d.show() }
    }

    @Test
    fun showSequenceKwr() {
        val m = MockDisplayConnection()
        val d = Il91874Full(m, 16, 2, 0)
        d.setMode(Il91874Minimal.MODE_KWR)
        d.setPixel(0, 0, Il91874Minimal.RED)
        val n = m.events().size
        d.show()
        assertEquals("data:7fffffff", m.events()[n + 1])
        assertEquals("data:80000000", m.events()[n + 3])
    }

    @Test
    fun sleepThenShowWakes() {
        val m = MockDisplayConnection()
        val d = Il91874Minimal(m, 16, 2, 0)
        d.sleep()
        assertCommand(m, m.commands().size - 1, 0x07, 0xA5)
        assertTrue(!m.commands().contains(0x02))
        d.show()
        assertEquals(2, m.events().count { it == "reset" })
    }

    @Test
    fun settingsEncodings() {
        val m = MockDisplayConnection()
        val d = Il91874Full(m, 16, 2, 0)
        val base = m.commands().size
        d.setMode(Il91874Minimal.MODE_KWR)
        d.setMode(Il91874Minimal.MODE_KW)
        d.setFlip(true, false)
        d.setPower(10.0, 10.0, 3.0, 16.0)
        d.setPower(2.4, 15.0, 5.0, 13.0)
        d.setPower(11.0, 11.0, -3.0)
        d.setVcomDc(-1.0)
        d.setOsc(0, 60)
        d.setOsc(2, 63)
        d.setSoftStart(0x17, 0x17, 0x17)
        d.setPowerOffDelays(5, 10, 40)
        d.setInterval(7)
        d.setTemperatureSensor(true, -3)
        assertCommand(m, base, 0x00, 0x0F)
        assertCommand(m, base + 1, 0x50, 0xD7)
        assertCommand(m, base + 2, 0x00, 0x1F)
        assertCommand(m, base + 3, 0x50, 0x97)
        assertCommand(m, base + 4, 0x00, 0x1B)
        assertCommand(m, base + 5, 0x01, 0x03, 0x00, 0x26, 0x26, 0x03)
        assertCommand(m, base + 6, 0x01, 0x03, 0x03, 0x00, 0x2B, 0x0D)
        assertCommand(m, base + 7, 0x01, 0x03, 0x00, 0x2B, 0x2B, 0x43) // negative VSHR sets the sign bit
        assertCommand(m, base + 8, 0x82, 0x12)
        assertCommand(m, base + 9, 0x30, 0x3C)
        assertCommand(m, base + 10, 0x30, 0xBF)
        assertCommand(m, base + 11, 0x06, 0x17, 0x17, 0x17)
        assertCommand(m, base + 12, 0x03, 0x07)
        assertCommand(m, base + 13, 0x50, 0x97)
        assertEquals(base + 14, m.commands().size) // TSE is stored, not sent before PON
        d.writeLut(2, ByteArray(42))
        assertEquals(0x22, m.commands()[base + 14])
        assertEquals(42, m.commandData(base + 14).size)
        assertCommand(m, base + 15, 0x00, 0x3B)
        assertThrows(IllegalArgumentException::class.java) { d.writeLut(5, ByteArray(1)) }
        assertThrows(IllegalArgumentException::class.java) { d.writeLut(0, ByteArray(42)) }
    }

    @Test
    fun tseIsSentRightAfterPon() {
        val m = MockDisplayConnection()
        val d = Il91874Full(m, 16, 2, 0)
        d.setTemperatureSensor(true, -3)
        val n = m.events().size
        d.show()
        val tail = m.events().subList(n, m.events().size)
        val pon = tail.indexOf("command:04:")
        assertEquals("command:41:8b", tail[pon + 2])
    }

    @Test
    fun drawingPrimitives() {
        val d = Il91874Full(MockDisplayConnection(), 16, 2, 0)
        d.setMode(Il91874Minimal.MODE_KWR)
        d.drawLine(0, 0, 1, 1)
        assertEquals(Il91874Minimal.BLACK, d.getPixel(1, 1))
        d.drawRect(4, 0, 4, 2, Il91874Minimal.RED, true)
        assertEquals(Il91874Minimal.RED, d.getPixel(4, 0))
        assertEquals(Il91874Minimal.RED, d.getPixel(7, 1))
        d.clear()
        d.drawRect(0, 0, 4, 2)
        assertEquals(Il91874Minimal.BLACK, d.getPixel(3, 1))
        assertEquals(Il91874Minimal.WHITE, d.getPixel(4, 0))
        d.clear()
        d.blit(8, 0, b(0xA0), 4, 1)
        assertEquals(Il91874Minimal.BLACK, d.getPixel(8, 0))
        assertEquals(Il91874Minimal.WHITE, d.getPixel(9, 0))
        assertEquals(Il91874Minimal.BLACK, d.getPixel(10, 0))
        d.clear(Il91874Minimal.RED)
        assertEquals(Il91874Minimal.RED, d.getPixel(5, 1))
    }

    @Test
    fun partialWindow() {
        val m = MockDisplayConnection()
        val d = Il91874Full(m, 32, 4, 0)
        val n = m.events().size
        d.showRegion(9, 1, 6, 2)
        val tail = m.events().subList(n, m.events().size)
        assertEquals("command:04:", tail[0]) // PON first
        assertEquals("command:14:0008000100080002", tail[2])
        assertEquals("data:00", tail[3]) // OLD = NOT NEW of white
        assertEquals("command:15:0008000100080002", tail[5])
        assertEquals("data:ff", tail[6])
        assertEquals("command:16:0008000100080002", tail[8])
        assertEquals("command:02:", tail[10]) // POF after the BUSY wait
        d.showRegion(0, 0, 8, 1, true)
        assertTrue(m.events().contains("command:16:8000000000080001"))
        assertThrows(IllegalArgumentException::class.java) { d.showRegion(0, 0, 0, 1) }
        assertThrows(IllegalArgumentException::class.java) { d.showRegion(40, 0, 4, 4) }
    }

    @Test
    fun waitBusyDelegates() {
        val m = MockDisplayConnection()
        val d = Il91874Full(m, 16, 2, 0)
        assertTrue(d.waitBusy(10))
        assertEquals("waitBusy:false:10", m.events().last())
    }

    @Test
    fun reads() {
        val m = MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        val d = Il91874Full(m, 16, 2, 0)
        m.queueRead(*b(0x05))
        assertEquals(5, d.readStatus())
        m.queueRead(*b(0xE7, 0x00))
        assertEquals(-25, d.readTemperature())
        val cmds = m.commands()
        assertEquals(listOf(0x04, 0x40, 0x02), cmds.subList(cmds.size - 3, cmds.size)) // powers on around the read
        m.queueRead(*b(0x2A))
        assertEquals(0x2A, d.readRevision())
        m.queueRead(*b(0x0A))
        assertEquals(-0.60, d.readVcom(), 1e-9)
        m.queueRead(*b(0x00))
        assertTrue(d.readLowPower())
        m.queueRead(*b(0xFF, 0x11, 0x22))
        assertArrayEquals(b(0x11, 0x22), d.readOtp(2))

        val simplex = Il91874Full(MockDisplayConnection(), 16, 2, 0)
        assertThrows(UnsupportedOperationException::class.java) { simplex.readStatus() }
    }
}
