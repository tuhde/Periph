package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import java.io.IOException
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Il0376fTest {

    private fun b(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    /** LUT i filled with i + 1. */
    private fun wf(): ByteArray = ByteArray(120) { (it / 15 + 1).toByte() }

    private fun lut(i: Int): ByteArray = ByteArray(15) { (i + 1).toByte() }

    private fun assertCommand(m: MockDisplayConnection, index: Int, cmd: Int, vararg data: Int) {
        assertEquals(cmd, m.commands()[index])
        assertArrayEquals(b(*data), m.commandData(index))
    }

    @Test
    fun initSequenceDefaultSize() {
        val m = MockDisplayConnection()
        Il0376fMinimal(m, wf())
        assertEquals("reset", m.events()[0])
        assertEquals("waitBusy:false:30000", m.events()[1])
        assertEquals(13, m.commands().size)
        assertCommand(m, 0, 0x00, 0xDF)
        assertCommand(m, 1, 0x01, 0x0F, 0x00, 0x08, 0x08)
        assertCommand(m, 2, 0x61, 0xC8, 0x01, 0x2C)
        assertCommand(m, 3, 0x50, 0x17)
        assertCommand(m, 4, 0x41, 0x80)
        for (i in 0 until 8) {
            assertEquals(0x20 + i, m.commands()[5 + i])
            assertArrayEquals(lut(i), m.commandData(5 + i))
        }
    }

    @Test
    fun initSendsTresForSmallerPanel() {
        val m = MockDisplayConnection()
        Il0376fMinimal(m, wf(), 200, 200, 0)
        assertCommand(m, 2, 0x61, 0xC8, 0x00, 0xC8)
        assertEquals("waitBusy:false:0", m.events()[1])
    }

    @Test
    fun invalidArgumentsAndTimeout() {
        val m = MockDisplayConnection()
        assertThrows(IllegalArgumentException::class.java) { Il0376fMinimal(m, wf(), 201, 300, 0) }
        assertThrows(IllegalArgumentException::class.java) { Il0376fMinimal(m, wf(), 202, 300, 0) }
        assertThrows(IllegalArgumentException::class.java) { Il0376fMinimal(m, wf(), 200, 301, 0) }
        assertThrows(IllegalArgumentException::class.java) { Il0376fMinimal(m, ByteArray(119)) }
        val bad = MockDisplayConnection()
        bad.setReady(false)
        assertThrows(IOException::class.java) { Il0376fMinimal(bad, wf()) }
    }

    @Test
    fun framebufferMapping() {
        val d = Il0376fFull(MockDisplayConnection(), wf(), 16, 2, 0)
        assertEquals(Il0376fMinimal.WHITE, d.getPixel(0, 0))
        d.setPixel(0, 0, Il0376fMinimal.BLACK)
        d.setPixel(1, 0, Il0376fMinimal.GRAY1)
        d.setPixel(2, 0, Il0376fMinimal.GRAY2)
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(0, 0))
        assertEquals(Il0376fMinimal.GRAY1, d.getPixel(1, 0))
        assertEquals(Il0376fMinimal.GRAY2, d.getPixel(2, 0))
        d.setPixel(9, 1, Il0376fMinimal.RED)
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(9, 1)) // RED is drawn as BLACK in KW mode
        d.setPixel(-1, 0, Il0376fMinimal.BLACK)
        d.setPixel(16, 0, Il0376fMinimal.BLACK)
        d.setPixel(0, 2, Il0376fMinimal.BLACK)
        d.setPixel(0, 0, Il0376fMinimal.WHITE)
        assertEquals(Il0376fMinimal.WHITE, d.getPixel(0, 0))
        d.setMode(Il0376fMinimal.MODE_KWR)
        d.setPixel(9, 1, Il0376fMinimal.RED)
        assertEquals(Il0376fMinimal.RED, d.getPixel(9, 1))
    }

    @Test
    fun showSequence() {
        val m = MockDisplayConnection()
        val d = Il0376fMinimal(m, wf(), 16, 2, 1000)
        d.setPixel(0, 0, Il0376fMinimal.BLACK)
        val n = m.events().size
        d.show()
        val tail = m.events().subList(n, m.events().size)
        assertEquals("command:10:", tail[0])
        assertEquals("data:3fffffffffffffff", tail[1])
        assertEquals("command:13:", tail[2])
        assertEquals("data:00000000", tail[3]) // no red plane: zeros
        assertEquals("command:04:", tail[4])
        assertEquals("waitBusy:false:1000", tail[5])
        assertEquals("command:12:", tail[6])
        assertEquals("command:02:", tail[8])
        assertEquals(10, tail.size)
        m.setReady(false)
        assertThrows(IOException::class.java) { d.show() }
    }

    @Test
    fun showSequenceWithRed() {
        val m = MockDisplayConnection()
        val d = Il0376fFull(m, wf(), 16, 2, 0)
        d.setMode(Il0376fMinimal.MODE_KWR)
        d.setPixel(0, 0, Il0376fMinimal.RED)
        val n = m.events().size
        d.show()
        assertEquals("data:ffffffffffffffff", m.events()[n + 1]) // white under red
        assertEquals("data:80000000", m.events()[n + 3])
    }

    @Test
    fun ddxZeroInvertsTheBlackWhiteStream() {
        val m = MockDisplayConnection()
        val d = Il0376fFull(m, wf(), 16, 2, 0)
        d.setInterval(7, false, 0)
        d.setPixel(0, 0, Il0376fMinimal.BLACK)
        val n = m.events().size
        d.show()
        assertEquals("data:c000000000000000", m.events()[n + 1])
    }

    @Test
    fun sleepThenShowWakes() {
        val m = MockDisplayConnection()
        val d = Il0376fMinimal(m, wf(), 16, 2, 0)
        d.sleep()
        assertTrue(!m.commands().contains(0x02))
        d.show()
        assertEquals(2, m.events().count { it == "reset" })
        assertEquals(2, m.commands().count { it == 0x20 }) // LUTs rewritten
    }

    @Test
    fun settingsEncodings() {
        val m = MockDisplayConnection()
        val d = Il0376fFull(m, wf(), 16, 2, 0)
        val base = m.commands().size
        d.setMode(Il0376fMinimal.MODE_KWR)
        d.setMode(Il0376fMinimal.MODE_KW)
        d.setFlip(true, false)
        d.setFlip(false, true)
        d.setPower(3, 20.0, 4.0, -4.0)
        d.setPower(0, 17.0, 8.0, -2.4)
        d.setPower(2, 18.0, 2.4, -8.0)
        d.setVcomDc(-1.0)
        d.setVcomDc(-9.0)
        d.setFrameRate(50)
        d.setFrameRate(137)
        d.setFrameRate(3)
        d.setSoftStart(0x17, 0x17, 0x17)
        d.setInterval(7, false, 1)
        d.setInterval(2, true, 1)
        d.setTemperatureSensor(false)
        assertCommand(m, base, 0x00, 0xCF)
        assertCommand(m, base + 1, 0x00, 0xDF)
        assertCommand(m, base + 2, 0x00, 0xDB)
        assertCommand(m, base + 3, 0x00, 0xD7)
        assertCommand(m, base + 4, 0x01, 0x0F, 0x00, 0x08, 0x08)
        assertCommand(m, base + 5, 0x01, 0x03, 0x03, 0x1C, 0x00)
        assertCommand(m, base + 6, 0x01, 0x0B, 0x02, 0x00, 0x1C)
        assertCommand(m, base + 7, 0x82, 0x0A)
        assertCommand(m, base + 8, 0x82, 0x3F)
        assertCommand(m, base + 9, 0x30, 0x2A)
        assertCommand(m, base + 10, 0x30, 0x39)
        assertCommand(m, base + 11, 0x30, 0x0E)
        assertCommand(m, base + 12, 0x06, 0x17, 0x17, 0x17)
        assertCommand(m, base + 13, 0x50, 0x17)
        assertCommand(m, base + 14, 0x50, 0x32)
        assertCommand(m, base + 15, 0x41, 0x00)
        assertEquals(base + 16, m.commands().size)
        d.sendCommand(0xAB, b(1))
        assertCommand(m, base + 16, 0xAB, 0x01)
    }

    @Test
    fun setWaveformAndWakeKeepSettings() {
        val m = MockDisplayConnection()
        val d = Il0376fFull(m, wf(), 16, 2, 0)
        val next = ByteArray(120) { (0x40 + it / 15).toByte() }
        val base = m.commands().size
        d.setWaveform(next)
        assertEquals(0x20, m.commands()[base])
        assertEquals(0x40, m.commandData(base)[0].toInt())
        assertEquals(0x27, m.commands()[base + 7])
        assertEquals(0x47, m.commandData(base + 7)[14].toInt())
        assertThrows(IllegalArgumentException::class.java) { d.setWaveform(ByteArray(10)) }
        d.setInterval(2, true, 1)
        d.setTemperatureSensor(false)
        val n = m.commands().size
        d.wake()
        assertCommand(m, n, 0x00, 0xDF)
        assertCommand(m, n + 3, 0x50, 0x32)
        assertCommand(m, n + 4, 0x41, 0x00)
        assertEquals(0x40, m.commandData(n + 5)[0].toInt())
        assertEquals(2, m.events().count { it == "reset" })
    }

    @Test
    fun drawingPrimitives() {
        val d = Il0376fFull(MockDisplayConnection(), wf(), 16, 2, 0)
        d.setMode(Il0376fMinimal.MODE_KWR)
        d.drawLine(0, 0, 1, 1, Il0376fMinimal.BLACK)
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(0, 0))
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(1, 1))
        d.drawRect(4, 0, 4, 2, Il0376fMinimal.RED, true)
        assertEquals(Il0376fMinimal.RED, d.getPixel(4, 0))
        assertEquals(Il0376fMinimal.RED, d.getPixel(7, 1))
        d.clear(Il0376fMinimal.WHITE)
        d.drawRect(0, 0, 4, 2, Il0376fMinimal.BLACK, false)
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(3, 1))
        assertEquals(Il0376fMinimal.WHITE, d.getPixel(4, 0))
        d.clear(Il0376fMinimal.WHITE)
        d.blit(8, 0, b(0xA0), 4, 1, Il0376fMinimal.BLACK)
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(8, 0))
        assertEquals(Il0376fMinimal.WHITE, d.getPixel(9, 0))
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(10, 0))
        assertEquals(Il0376fMinimal.WHITE, d.getPixel(11, 0))
        d.clear(Il0376fMinimal.GRAY2)
        assertEquals(Il0376fMinimal.GRAY2, d.getPixel(5, 1))
        d.clear(Il0376fMinimal.RED)
        assertEquals(Il0376fMinimal.RED, d.getPixel(5, 1))
    }

    @Test
    fun waitBusyDelegates() {
        val m = MockDisplayConnection()
        val d = Il0376fFull(m, wf(), 16, 2, 0)
        assertTrue(d.waitBusy(10))
        assertEquals("waitBusy:false:10", m.events()[m.events().size - 1])
    }

    @Test
    fun reads() {
        val m = MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        val d = Il0376fFull(m, wf(), 16, 2, 0)
        m.queueRead(*b(0x05))
        assertEquals(5, d.readStatus())
        m.queueRead(*b(0xE7, 0x00))
        assertEquals(-25, d.readTemperature()) // external (default), signed
        val cmds = m.commands()
        assertEquals(listOf(0x04, 0x40, 0x02), cmds.subList(cmds.size - 3, cmds.size)) // powers on around the read
        m.queueRead(*b(0x19, 0x00))
        assertEquals(25, d.readTemperature())
        d.setTemperatureSensor(false)
        m.queueRead(*b(0x1B, 0x00))
        assertEquals(0x0B, d.readTemperature()) // internal: raw TS[3:0]
        m.queueRead(*b(0x2A))
        assertEquals(0x2A, d.readRevision())
        m.queueRead(*b(0x14))
        assertEquals(-2.0, d.readVcom(), 1e-9)
        m.queueRead(*b(0x00))
        assertTrue(d.readLowPower())
        m.queueRead(*b(0x01))
        assertTrue(!d.readLowPower())

        val simplex = Il0376fFull(MockDisplayConnection(), wf(), 16, 2, 0)
        assertThrows(UnsupportedOperationException::class.java) { simplex.readStatus() }
        assertTrue(simplex.waitBusy(1))
    }
}
