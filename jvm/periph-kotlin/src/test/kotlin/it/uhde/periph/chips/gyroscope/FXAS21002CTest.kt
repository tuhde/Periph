package it.uhde.periph.chips.gyroscope

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

class FXAS21002CTest {

    private val k = Math.PI / 180.0

    private fun mock(): MockConnection = MockConnection().apply { setRegister(0x0C, 0xD7) }

    private fun reg(c: MockConnection, r: Int): Int = c.registers()[r]!!

    /** Data bytes of every single-byte write to [r], in order. */
    private fun writesTo(c: MockConnection, r: Int): List<Int> =
        c.writes().filter { it.size == 2 && (it[0].toInt() and 0xFF) == r }.map { it[1].toInt() and 0xFF }

    @Test
    fun minimalInitAndGyro() {
        val c = mock()
        val gyro = FXAS21002CMinimal(c)
        assertEquals(0x03, reg(c, 0x0D))
        assertEquals(0x0E, reg(c, 0x13))
        val w1 = writesTo(c, 0x13)
        assertEquals(0x0C, w1.first())
        assertEquals(0x0E, w1.last())

        c.setRegister(0x01, 0x01, 0x00, 0x00, 0x00, 0xFF, 0x00) // X=256, Y=0, Z=-256
        val xyz = gyro.gyro()
        val exp = 256 * 7.8125e-3 * k
        assertEquals(exp, xyz[0], 1e-9)
        assertEquals(0.0, xyz[1], 1e-12)
        assertEquals(-exp, xyz[2], 1e-9)
    }

    @Test
    fun rejectsWrongWhoAmI() {
        val c = MockConnection().apply { setRegister(0x0C, 0xD4) }
        assertThrows(IOException::class.java) { FXAS21002CMinimal(c) }
    }

    @Test
    fun configureAndConversions() {
        val c = mock()
        val gyro = FXAS21002CFull(c)
        c.writes().clear()
        gyro.configure(200.0, 500, 1, true)
        assertEquals(0x42, reg(c, 0x0D))
        assertEquals(1, reg(c, 0x15) and 0x01)
        assertEquals(0x0A or 0x02, reg(c, 0x13))
        val w1 = writesTo(c, 0x13)
        assertEquals(0, w1.first() and 0x03)
        assertEquals(0x02, w1.last() and 0x03)

        c.setRegister(0x01, 0x00, 0x64, 0, 0, 0, 0)
        assertArrayEquals(intArrayOf(100, 0, 0), gyro.gyroRaw())
        assertEquals(100 * 31.25e-3, gyro.gyroDps()[0], 1e-9)

        assertThrows(IllegalArgumentException::class.java) { gyro.configure(100.5, 250, 0, false) }
        assertThrows(IllegalArgumentException::class.java) { gyro.configure(100.0, 300, 0, false) }
        assertThrows(IllegalArgumentException::class.java) { gyro.configure(100.0, 250, 3, false) }
    }

    @Test
    fun modesStatusAndReset() {
        val c = mock()
        val gyro = FXAS21002CFull(c)
        gyro.setMode(FXAS21002CFull.MODE_STANDBY)
        assertEquals(0, reg(c, 0x13) and 0x03)
        gyro.setMode(FXAS21002CFull.MODE_READY)
        assertEquals(1, reg(c, 0x13) and 0x03)
        gyro.setMode(FXAS21002CFull.MODE_ACTIVE)
        assertEquals(2, reg(c, 0x13) and 0x03)
        assertThrows(IllegalArgumentException::class.java) { gyro.setMode("sleep") }

        c.setRegister(0x12, 0xE2)
        assertEquals(-30, gyro.temperature())
        c.setRegister(0x07, 0x08)
        assertTrue(gyro.dataReady())
        assertEquals(0x08, gyro.readStatus())
        c.setRegister(0x07, 0x07)
        assertFalse(gyro.dataReady())
        assertEquals(0xD7, gyro.whoAmI())

        c.writes().clear()
        c.failNextWrites(1, 0)
        gyro.reset()
        assertEquals(0x40, writesTo(c, 0x13).first())
        assertEquals(0x0C, reg(c, 0x13))
        assertEquals(0x03, reg(c, 0x0D))
    }

    @Test
    fun filtersAndFifo() {
        val c = mock()
        val gyro = FXAS21002CFull(c)
        gyro.setHighPass(true, 2)
        assertEquals(0x14, reg(c, 0x0D) and 0x1C)
        assertEquals(0x03, reg(c, 0x0D) and 0x03)
        gyro.setHighPass(false, 0)
        assertEquals(0, reg(c, 0x0D) and 0x1C)
        assertThrows(IllegalArgumentException::class.java) { gyro.setHighPass(true, 4) }

        gyro.setFifo(FXAS21002CFull.FIFO_CIRCULAR, 10)
        assertEquals(0x4A, reg(c, 0x09))
        gyro.setFifo(FXAS21002CFull.FIFO_STOP, 32)
        assertEquals(0xA0, reg(c, 0x09))
        gyro.setFifo(FXAS21002CFull.FIFO_OFF, 0)
        assertEquals(0x00, reg(c, 0x09))
        assertThrows(IllegalArgumentException::class.java) { gyro.setFifo("bogus", 0) }
        assertThrows(IllegalArgumentException::class.java) { gyro.setFifo(FXAS21002CFull.FIFO_CIRCULAR, 33) }

        c.setRegister(0x08, 0xC3)
        assertEquals(3, gyro.fifoCount())
        c.setRegister(0x08, 0x02)
        c.setRegister(0x01, 0x00, 0x10, 0x00, 0x20, 0x00, 0x30)
        val samples = gyro.readFifo()
        assertEquals(2, samples.size)
        assertEquals(0x30 * 7.8125e-3 * k, samples[0][2], 1e-9)

        gyro.setWrapToOne(true)
        assertEquals(0x08, reg(c, 0x15) and 0x08)
        gyro.setWrapToOne(false)
        assertEquals(0, reg(c, 0x15) and 0x08)
    }

    @Test
    fun rateThreshold() {
        val c = mock()
        val gyro = FXAS21002CFull(c)
        // ±250 dps: one THS step = 2.0 dps, 100 dps -> THS 49
        gyro.setRateThreshold(100.0, "xz", 5, true, true)
        assertEquals(0x08 or 0x05, reg(c, 0x0E))
        assertEquals(0x80 or 49, reg(c, 0x10))
        assertEquals(5, reg(c, 0x11))
        gyro.setRateThreshold(100000.0, "xyz", 1, false, false)
        assertEquals(127, reg(c, 0x10))
        assertThrows(IllegalArgumentException::class.java) { gyro.setRateThreshold(1.0, "q", 1, false, false) }
        c.setRegister(0x0F, 0x6A)
        assertEquals(0x6A, gyro.readRateThreshold())
    }

    @Test
    fun interrupts() {
        val c = mock()
        val gyro = FXAS21002CFull(c)
        gyro.setInterruptPin(true, true)
        assertEquals(0x03, reg(c, 0x14) and 0x03)
        gyro.enableInterrupt(FXAS21002CFull.SOURCE_DATA_READY, 1)
        assertEquals(0x0C, reg(c, 0x14) and 0x0C)
        gyro.enableInterrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD, 2)
        assertEquals(0x10, reg(c, 0x14) and 0x30)
        gyro.enableInterrupt(FXAS21002CFull.SOURCE_FIFO, 1)
        assertEquals(0xC0, reg(c, 0x14) and 0xC0)
        assertEquals(0x03, reg(c, 0x14) and 0x03)
        gyro.disableInterrupt(FXAS21002CFull.SOURCE_DATA_READY)
        assertEquals(0, reg(c, 0x14) and 0x04)
        assertThrows(IllegalArgumentException::class.java) { gyro.enableInterrupt(FXAS21002CFull.SOURCE_FIFO, 3) }
        assertThrows(IllegalArgumentException::class.java) { gyro.enableInterrupt(0x03, 1) }
        c.setRegister(0x0B, 0x0F)
        assertEquals(0x07, gyro.pollInterrupt())
    }

    @Test
    fun onInterruptPollingDispatchesStatus() {
        val c = mock()
        val gyro = FXAS21002CFull(c)
        val seen = CopyOnWriteArrayList<Int>()
        gyro.onInterrupt({ seen.add(it) })
        c.setRegister(0x0B, 0x01)
        Thread.sleep(80)
        gyro.offInterrupt()
        assertTrue(seen.contains(0x01))
        assertThrows(IllegalArgumentException::class.java) { gyro.onInterrupt({ }, 3) }
    }

    @Test
    fun selfTest() {
        val c = mock()
        val gyro = FXAS21002CFull(c)
        c.setRegister(0x01, 0x00, 0x10, 0x00, 0x20, 0x00, 0x30)
        assertEquals(3, gyro.selfTest().size)
        assertEquals(0x0E, reg(c, 0x13))
        assertEquals(0x03, reg(c, 0x0D))
        assertTrue(writesTo(c, 0x13).any { it and 0x20 != 0 })
    }
}
