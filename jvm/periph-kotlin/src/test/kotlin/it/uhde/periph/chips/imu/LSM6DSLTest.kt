package it.uhde.periph.chips.imu

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class LSM6DSLTest {

    companion object {
        const val G = 9.80665
        const val D2R = Math.PI / 180.0
    }

    /** I²C fake: SW_RESET self-clears, STATUS_REG reports data, self-test shifts the outputs, FIFO_DATA is a queue. */
    class LsmMock : MockConnection() {
        val regs = HashMap<Int, Int>().apply { put(0x0F, 0x6A); put(0x1E, 0x07) }
        val log = ArrayList<IntArray>()
        val fifo = ArrayDeque<Int>()
        var stShift = true

        fun set(reg: Int, vararg values: Int) {
            values.forEachIndexed { i, v -> regs[reg + i] = v and 0xFF }
        }

        fun setLe(reg: Int, vararg vals: Int) {
            vals.forEachIndexed { i, v -> set(reg + 2 * i, v and 0xFF, (v shr 8) and 0xFF) }
        }

        fun wrote(vararg bytes: Int): Boolean = log.any { it.contentEquals(bytes) }

        /** Last value written to a register, -1 if never written. */
        fun last(reg: Int): Int = log.lastOrNull { it.size == 2 && it[0] == reg }?.get(1) ?: -1

        fun count(reg: Int): Int = log.count { it.size == 2 && it[0] == reg }

        override fun write(data: ByteArray) {
            val e = IntArray(data.size) { data[it].toInt() and 0xFF }
            log.add(e)
            for (i in 1 until e.size) regs[e[0] + i - 1] = e[i]
            if (e.size == 2 && e[0] == 0x12) regs[0x12] = e[1] and 0x01.inv()
            if (e.size == 2 && e[0] == 0x14 && stShift) {
                val on = e[1] and 0x0F
                if ((on and 0x01) != 0) setLe(0x28, 3278, 3278, 3278)
                else if ((on and 0x04) != 0) setLe(0x22, 4286, 4286, 4286)
                else { setLe(0x28, 0, 0, 0); setLe(0x22, 0, 0, 0) }
            }
        }

        override fun writeRead(data: ByteArray, n: Int): ByteArray {
            val reg = data[0].toInt() and 0xFF
            return ByteArray(n) {
                if (reg == 0x3E) (if (fifo.isEmpty()) 0 else fifo.removeFirst()).toByte()
                else (regs[reg + it] ?: 0).toByte()
            }
        }
    }

    private lateinit var mock: LsmMock
    private lateinit var s: LSM6DSLFull

    private fun make() {
        mock = LsmMock()
        s = LSM6DSLFull(mock)
    }

    @Test
    fun initSequence() {
        make()
        assertArrayEquals(intArrayOf(0x12, 0x01), mock.log[0])
        assertTrue(mock.wrote(0x12, 0x44))
        assertTrue(mock.wrote(0x10, 0x40))
        assertArrayEquals(intArrayOf(0x11, 0x40), mock.log.last())
    }

    @Test
    fun whoAmIMismatchThrows() {
        val bad = MockConnection()
        assertThrows(IOException::class.java) { LSM6DSLMinimal(bad) }
    }

    @Test
    fun accelGyroConversion() {
        make()
        mock.setLe(0x28, 16384, -8192, 0)
        val a = s.accel()
        assertEquals(16384 * 0.061 / 1000 * G, a[0], 1e-3)
        assertEquals(-8192 * 0.061 / 1000 * G, a[1], 1e-3)
        assertEquals(0.0, a[2], 1e-9)
        mock.setLe(0x22, 1000, -2000, 0)
        val g = s.gyro()
        assertEquals(1000 * 8.75 / 1000 * D2R, g[0], 1e-4)
        assertEquals(-2000 * 8.75 / 1000 * D2R, g[1], 1e-4)
    }

    @Test
    fun rawReadAllTemperature() {
        make()
        mock.setLe(0x20, 512, 1, 2, 3, 4, 5, 6)
        val smp = s.readAll()
        assertEquals(27.0, smp.tempC, 1e-3)
        assertEquals(8.75 / 1000 * D2R, smp.gyro[0], 1e-5)
        assertEquals(6 * 0.061 / 1000 * G, smp.accel[2], 1e-5)
        assertEquals(27.0, s.temperature(), 1e-3)
        mock.setLe(0x28, 16384, -8192, 0)
        assertArrayEquals(intArrayOf(16384, -8192, 0), s.accelRaw())
        mock.setLe(0x22, 1000, -2000, 0)
        assertArrayEquals(intArrayOf(1000, -2000, 0), s.gyroRaw())
        mock.set(0x1E, 0x05)
        val r = s.dataReady()
        assertTrue(r[0])
        assertFalse(r[1])
        assertTrue(r[2])
    }

    @Test
    fun configure() {
        make()
        s.configureAccel(3, 6, false)
        assertEquals(0x64, mock.last(0x10))
        mock.setLe(0x28, 1000, 0, 0)
        assertEquals(1000 * 0.488 / 1000 * G, s.accel()[0], 1e-3)
        s.configureAccel(1, 4, false)
        assertEquals(0x48, mock.last(0x10))
        s.configureAccel(0, 11, false)
        assertTrue(((mock.last(0x15) and 0x10)) != 0)
        s.configureAccel(0, 4, false)
        assertEquals(0, (mock.last(0x15) and 0x10))
        s.configureGyro(0, 3, false)
        assertEquals(0x32, mock.last(0x11))
        s.configureGyro(4, 7, true)
        assertEquals(0x7C, mock.last(0x11))
        assertTrue(((mock.last(0x16) and 0x80)) != 0)
        mock.setLe(0x22, 100, 0, 0)
        assertEquals(100 * 70.0 / 1000 * D2R, s.gyro()[0], 1e-4)
        assertThrows(IllegalArgumentException::class.java) { s.configureAccel(4, 4, false) }
        assertThrows(IllegalArgumentException::class.java) { s.configureGyro(5, 4, false) }
    }

    @Test
    fun filtersTimestampOffsets() {
        make()
        s.configureAccelFilters(true, true, true, 2, false, true)
        assertEquals(0x03, mock.last(0x10) and 0x03)
        assertEquals(0xC8, mock.last(0x17))
        assertTrue(((mock.last(0x19) and 0x04)) != 0)
        s.configureAccelFilters(false, false, false, 0, false, false)
        assertEquals(0, (mock.last(0x19) and 0x04))
        s.configureGyroFilters(true, 2, true, 3)
        assertTrue(((mock.last(0x13) and 0x02)) != 0)
        assertEquals(0x02, (mock.last(0x15) and 0x03))
        assertEquals(0x70, (mock.last(0x16) and 0x70))
        s.setGyroSleep(true)
        assertTrue(((mock.last(0x13) and 0x40)) != 0)
        s.enableTimestamp(true, true)
        assertTrue(((mock.last(0x19) and 0x20)) != 0)
        assertTrue(((mock.last(0x5C) and 0x10)) != 0)
        mock.set(0x40, 1, 2, 3)
        assertEquals(0x030201, s.timestamp())
        s.resetTimestamp()
        assertEquals(0xAA, mock.last(0x42))
        s.setAccelOffset(G * 0.0625, 0.0, G * 0.0625)
        assertEquals(64, mock.last(0x73))
        assertEquals(0xC0, mock.last(0x75))
        assertEquals(0, (mock.last(0x15) and 0x08))
        s.setAccelOffset(G, 0.0, 0.0)
        assertEquals(64, mock.last(0x73))
        assertTrue(((mock.last(0x15) and 0x08)) != 0)
    }

    @Test
    fun fifo() {
        make()
        mock.log.clear()
        s.configureFifo(6, 4, 1, 2, 300, true, true)
        assertArrayEquals(intArrayOf(0x0A, 0), mock.log[0])
        assertEquals(300 and 0xFF, mock.last(0x06))
        assertEquals(0x09, mock.last(0x07))
        assertEquals(0x0A, mock.last(0x08))
        assertEquals(0x88, mock.last(0x09))
        assertEquals(0x26, mock.last(0x0A))
        mock.set(0x3A, 0x03, 0x01, 0x05, 0x01)
        assertEquals(0x103, s.fifoCount())
        assertEquals(0x105, s.fifoPattern())
        mock.set(0x3B, 0xA0)
        assertEquals(0xA0, s.fifoStatus())
        mock.set(0x3A, 0x02, 0x00)
        mock.fifo.addAll(listOf(1, 2, 3, 4))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), s.readFifo(-1))
        mock.set(0x3A, 0x05, 0x00)
        assertEquals(2, s.readFifo(1).size)
        mock.log.clear()
        s.resetFifo()
        assertEquals(2, mock.count(0x0A))
        assertEquals(0x26, mock.last(0x0A))
        s.configureFifo(0, 4, 1, 1, 0, false, false)
        assertEquals(0, mock.last(0x0A))
        assertThrows(IllegalArgumentException::class.java) { s.configureFifo(2, 4, 1, 1, 0, false, false) }
    }

    @Test
    fun embeddedFunctions() {
        make()
        s.configureWakeUp(0.5, 2, false)
        assertEquals(16, mock.last(0x5B))
        assertEquals(0x40, (mock.last(0x5C) and 0x60))
        assertEquals(0x90, (mock.last(0x58) and 0x90))
        s.configureFreeFall(300, 35)
        assertEquals((((35 and 0x1F) shl 3) or 3), mock.last(0x5D))
        assertTrue(((mock.last(0x5C) and 0x80)) != 0)
        s.configureTap(1.0, 0x05, 1, 2, 5, true)
        assertEquals(16, (mock.last(0x59) and 0x1F))
        assertEquals(0x0A, (mock.last(0x58) and 0x0E))
        assertEquals(0x59, mock.last(0x5A))
        assertTrue(((mock.last(0x5B) and 0x80)) != 0)
        mock.set(0x1C, 0x3C)
        var t = s.tapStatus()
        assertEquals(2, t.count)
        assertEquals(1, t.axes)
        assertTrue(t.negative)
        mock.set(0x1C, 0x21)
        t = s.tapStatus()
        assertEquals(1, t.count)
        assertEquals(4, t.axes)
        assertFalse(t.negative)
        s.configureOrientation(60, true)
        assertEquals(0xC0, (mock.last(0x59) and 0xE0))
        mock.set(0x1D, 0x42)
        assertEquals(0x42, s.orientation())
        s.configureInactivity(2, 3)
        assertEquals(0x40, (mock.last(0x58) and 0x60))
        assertEquals(3, (mock.last(0x5C) and 0x0F))
        assertThrows(IllegalArgumentException::class.java) { s.configureInactivity(4, 0) }
    }

    @Test
    fun pedometerTiltSignificantMotion() {
        make()
        mock.log.clear()
        s.configurePedometer(20, true, 10, 5)
        assertTrue(mock.wrote(0x01, 0x80))
        assertTrue(mock.wrote(0x0F, 0x94))
        assertTrue(mock.wrote(0x14, 0x55))
        assertEquals(0, mock.last(0x01))
        assertEquals(0, mock.log[0][1] and 0xF0)
        s.enablePedometer(true)
        assertEquals(0x14, (mock.last(0x19) and 0x14))
        s.enableTilt(true)
        assertEquals(0x0C, (mock.last(0x19) and 0x0C))
        s.enablePedometer(false)
        assertTrue(((mock.last(0x19) and 0x04)) != 0)
        s.enableTilt(false)
        assertEquals(0, (mock.last(0x19) and 0x04))
        mock.log.clear()
        s.configureSignificantMotion(10)
        assertTrue(mock.wrote(0x13, 0x0A))
        s.enableSignificantMotion(true)
        assertEquals(0x05, (mock.last(0x19) and 0x05))
        mock.set(0x4B, 0x34, 0x12)
        assertEquals(0x1234, s.stepCount())
        mock.log.clear()
        s.resetStepCount()
        assertEquals(2, mock.count(0x19))
        assertEquals(0, (mock.last(0x19) and 0x02))
    }

    @Test
    fun selfTest() {
        make()
        val a = s.selfTestAccel()
        assertTrue(a.passed)
        assertEquals(3278 * 0.061 / 1000 * G, a.values[0], 0.01)
        assertTrue(s.selfTestGyro().passed)
        mock.stShift = false
        assertFalse(s.selfTestAccel().passed)
        assertEquals(0, mock.last(0x14))
        assertEquals(0x40, mock.last(0x10))
    }

    @Test
    fun interrupts() {
        make()
        mock.log.clear()
        s.enableInterrupt(LSM6DSLFull.SOURCE_DATA_READY_XL, 1)
        assertEquals(0x01, mock.last(0x0D))
        s.enableInterrupt(LSM6DSLFull.SOURCE_FIFO_THRESHOLD, 2)
        assertEquals(0x08, mock.last(0x0E))
        s.enableInterrupt(LSM6DSLFull.SOURCE_SINGLE_TAP, 1)
        assertEquals(0x40, mock.last(0x5E))
        s.enableInterrupt(LSM6DSLFull.SOURCE_STEP_DETECTED, 1)
        assertEquals(0x81, mock.last(0x0D))
        assertThrows(IllegalArgumentException::class.java) { s.enableInterrupt(LSM6DSLFull.SOURCE_STEP_DETECTED, 2) }
        assertThrows(IllegalArgumentException::class.java) { s.enableInterrupt(0x0003, 1) }
        s.disableInterrupt(LSM6DSLFull.SOURCE_SINGLE_TAP, 1)
        assertEquals(0, mock.last(0x5E))
        assertEquals(0, (mock.last(0x58) and 0x80))
        s.configureInterruptPins(true, true, true, true, true)
        assertEquals(0x30, (mock.last(0x12) and 0x30))
        assertTrue(((mock.last(0x58) and 0x01)) != 0)
        assertEquals(0x80, mock.last(0x0B))
        assertTrue(((mock.last(0x13) and 0x20)) != 0)
        mock.set(0x1B, 0x28, 0x20, 0x40, 0x07)
        mock.set(0x3B, 0xE0)
        mock.set(0x53, 0x78)
        val want = LSM6DSLFull.SOURCE_DATA_READY_XL or LSM6DSLFull.SOURCE_DATA_READY_G or LSM6DSLFull.SOURCE_DATA_READY_TEMP or
                LSM6DSLFull.SOURCE_FIFO_THRESHOLD or LSM6DSLFull.SOURCE_FIFO_OVERRUN or LSM6DSLFull.SOURCE_FIFO_FULL or
                LSM6DSLFull.SOURCE_WAKE_UP or LSM6DSLFull.SOURCE_FREE_FALL or LSM6DSLFull.SOURCE_SINGLE_TAP or
                LSM6DSLFull.SOURCE_ORIENTATION or LSM6DSLFull.SOURCE_TILT or LSM6DSLFull.SOURCE_STEP_DETECTED or
                LSM6DSLFull.SOURCE_SIGNIFICANT_MOTION or LSM6DSLFull.SOURCE_STEP_OVERFLOW
        assertEquals(want, s.pollInterrupt())
    }

    @Test
    fun resetRestoresSensitivity() {
        make()
        s.configureAccel(3, 6, false)
        mock.log.clear()
        s.reset()
        assertArrayEquals(intArrayOf(0x12, 0x01), mock.log[0])
        mock.setLe(0x28, 16384, 0, 0)
        assertEquals(16384 * 0.061 / 1000 * G, s.accel()[0], 1e-3)
    }
}
