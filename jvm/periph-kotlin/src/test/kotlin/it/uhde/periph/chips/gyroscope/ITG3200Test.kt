package it.uhde.periph.chips.gyroscope

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ITG3200Test {

    private fun last(m: MockConnection, reg: Int): Int {
        for (i in m.writes().indices.reversed()) {
            val w = m.writes()[i]
            if (w.size == 2 && (w[0].toInt() and 0xFF) == reg) return w[1].toInt() and 0xFF
        }
        return -1
    }

    private fun put16(m: MockConnection, reg: Int, v: Int) = m.setRegister(reg, (v shr 8) and 0xFF, v and 0xFF)

    private fun mock() = MockConnection().also { it.setRegister(0x00, 0x68) }

    @Test
    fun initWritesDefaultsAndReadsRates() {
        val m = mock()
        val g = ITG3200Minimal(m)
        assertEquals(0x18, last(m, 0x16))
        assertEquals(7, last(m, 0x15))
        assertEquals(0x01, last(m, 0x3E))
        put16(m, 0x1D, 14375)
        put16(m, 0x1F, -14375)
        put16(m, 0x21, 0)
        val r = g.readGyro()
        assertEquals(1000.0, r[0], 1e-6)
        assertEquals(-1000.0, r[1], 1e-6)
        assertEquals(0.0, r[2], 1e-6)
    }

    @Test
    fun temperatureRawAndAll() {
        val m = mock()
        val f = ITG3200Full(m)
        put16(m, 0x1B, -13200)
        assertEquals(35.0, f.readTemperature(), 1e-9)
        put16(m, 0x1B, 280)
        put16(m, 0x1D, 1438)
        put16(m, 0x1F, 0)
        put16(m, 0x21, -1438)
        assertArrayEquals(intArrayOf(1438, 0, -1438), f.readRaw())
        val a = f.readAll()
        assertEquals(35.0 + 13480.0 / 280, a[0], 1e-9)
        assertEquals(1438 / 14.375, a[1], 1e-9)
        assertEquals(-1438 / 14.375, a[3], 1e-9)
        assertEquals(0x68, f.whoAmI())
    }

    @Test
    fun sampleRateAndDlpf() {
        val m = mock()
        val f = ITG3200Full(m)
        assertEquals(1000.0, f.getSampleRate(), 1e-9)
        f.setSampleRate(100.0)
        assertEquals(79, last(m, 0x15))
        assertEquals(100.0, f.getSampleRate(), 1e-9)
        f.setDlpf(42)
        assertEquals(0x1B, last(m, 0x16))
        assertEquals(9, last(m, 0x15))
        f.setSampleRate(1000.0)
        assertEquals(0, last(m, 0x15))
        f.setDlpf(256)
        assertEquals(0x18, last(m, 0x16))
        assertEquals(7, last(m, 0x15))
        assertThrows(IllegalArgumentException::class.java) { f.setSampleRate(10.0) }
        assertThrows(IllegalArgumentException::class.java) { f.setDlpf(99) }
        f.setDlpf(5)
        assertEquals(0x1E, last(m, 0x16))
    }

    @Test
    fun powerManagementReadModifyWrite() {
        val m = mock()
        val f = ITG3200Full(m)
        f.setClockSource(3)
        assertEquals(0x03, last(m, 0x3E))
        f.setStandby(true, false, true)
        assertEquals(0x2B, last(m, 0x3E))
        f.sleep()
        assertEquals(0x6B, last(m, 0x3E))
        f.wake()
        assertEquals(0x2B, last(m, 0x3E))
        f.setStandby(false, false, false)
        assertEquals(0x03, last(m, 0x3E))
        assertThrows(IllegalArgumentException::class.java) { f.setClockSource(6) }
        m.writes().clear()
        f.reset()
        assertArrayEquals(byteArrayOf(0x3E, 0x80.toByte()), m.writes()[0])
        assertEquals(0x18, last(m, 0x16))
        assertEquals(7, last(m, 0x15))
        assertEquals(0x01, last(m, 0x3E))
    }

    @Test
    fun offsetAndCalibration() {
        val m = mock()
        val f = ITG3200Full(m)
        f.setOffset(1.0, 2.0, -3.0)
        assertArrayEquals(doubleArrayOf(1.0, 2.0, -3.0), f.getOffset(), 0.0)
        put16(m, 0x1D, 0)
        put16(m, 0x1F, 0)
        put16(m, 0x21, 0)
        assertArrayEquals(doubleArrayOf(-1.0, -2.0, 3.0), f.readGyro(), 1e-9)
        put16(m, 0x1D, 144)
        put16(m, 0x1F, -72)
        put16(m, 0x21, 29)
        val off = f.calibrate(2)
        assertEquals(144 / 14.375, off[0], 1e-9)
        assertEquals(-72 / 14.375, off[1], 1e-9)
        assertEquals(29 / 14.375, off[2], 1e-9)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 0.0), f.readGyro(), 1e-9)
        assertArrayEquals(intArrayOf(144, -72, 29), f.readRaw())
        assertThrows(IllegalArgumentException::class.java) { f.calibrate(0) }
    }

    @Test
    fun interruptConfiguration() {
        val m = mock()
        val f = ITG3200Full(m)
        f.configureInterrupt(true, true, false, false)
        assertEquals(0xC0, last(m, 0x17))
        f.configureInterrupt()
        assertEquals(0x30, last(m, 0x17))
        f.enableInterrupt(ITG3200Full.SOURCE_DATA_READY)
        assertEquals(0x31, last(m, 0x17))
        f.enableInterrupt(ITG3200Full.SOURCE_PLL_READY)
        assertEquals(0x35, last(m, 0x17))
        f.disableInterrupt(ITG3200Full.SOURCE_DATA_READY)
        assertEquals(0x34, last(m, 0x17))
        f.configureInterrupt(false, false, true, false)
        assertEquals(0x24, last(m, 0x17))
        m.setRegister(0x1A, 0x05)
        assertEquals(0x05, f.pollInterrupt())
        m.setRegister(0x1A, 0x00)
        assertEquals(0, f.pollInterrupt())
        assertThrows(IllegalArgumentException::class.java) { f.enableInterrupt(0x02) }
    }
}
