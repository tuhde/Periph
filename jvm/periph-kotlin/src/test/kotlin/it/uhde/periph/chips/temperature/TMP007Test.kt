package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class TMP007Test {

    /** Pointer-addressed 16-bit register file: each pointer owns its bytes (the shared mock overlaps byte slots). */
    class PointerMock : MockConnection() {
        val regs = ConcurrentHashMap<Int, ByteArray>()
        val log = CopyOnWriteArrayList<ByteArray>()

        init {
            set(0x1F, 0x0078); set(0x02, 0x1140); set(0x04, 0x4000); set(0x05, 0x0000)
        }

        fun set(reg: Int, w: Int) { regs[reg] = byteArrayOf((w shr 8).toByte(), w.toByte()) }
        fun word(reg: Int): Int = regs[reg]?.let { ((it[0].toInt() and 0xFF) shl 8) or (it[1].toInt() and 0xFF) } ?: 0

        override fun write(data: ByteArray) {
            log.add(data.clone())
            if (data.size == 3) set(data[0].toInt() and 0xFF, ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF))
        }

        override fun writeRead(data: ByteArray, n: Int): ByteArray {
            log.add(data.clone())
            val w = word(data[0].toInt() and 0xFF)
            return byteArrayOf((w shr 8).toByte(), w.toByte()).copyOf(n)
        }
    }

    @Test
    fun constructionReadsDeviceIdOnly() {
        val m = PointerMock()
        TMP007Minimal(m)
        assertEquals(1, m.log.size)
        assertArrayEquals(byteArrayOf(0x1F), m.log[0])
    }

    @Test
    fun wrongDeviceIdFails() {
        val m = PointerMock()
        m.set(0x1F, 0)
        assertThrows(IOException::class.java) { TMP007Minimal(m) }
    }

    @Test
    fun temperatureDecoding() {
        val m = PointerMock()
        val s = TMP007Minimal(m)
        m.set(0x03, 0x0C80); assertEquals(25.0, s.objectTemperature(), 1e-12)
        m.set(0x03, 0x3200); assertEquals(100.0, s.objectTemperature(), 1e-12)
        m.set(0x03, 0xE000); assertEquals(-64.0, s.objectTemperature(), 1e-12)
        m.set(0x03, 0xFFFC); assertEquals(-0.03125, s.objectTemperature(), 1e-12)
        m.set(0x01, 0x0C80); assertEquals(25.0, s.dieTemperature(), 1e-12)
        m.set(0x03, 0x3201)
        assertThrows(IllegalStateException::class.java) { s.objectTemperature() }
    }

    @Test
    fun configReadModifyWrite() {
        val m = PointerMock()
        val s = TMP007Full(m)
        s.setConversionRate(3)
        assertEquals(0x1140 or (3 shl 9), m.word(0x02))
        assertEquals(2.01, s.conversionTime(), 1e-12)
        s.setConversionRate(7)
        assertEquals(0x1140 or (7 shl 9), m.word(0x02))
        assertThrows(IllegalArgumentException::class.java) { s.setConversionRate(8) }
        s.setTransientCorrection(false)
        assertEquals(0, m.word(0x02) and 0x0040)
        s.setAlertMode(true)
        assertEquals(0x0020, m.word(0x02) and 0x0020)
        s.powerDown()
        assertEquals(0, m.word(0x02) and 0x1000)
        s.powerUp()
        assertEquals(0x1000, m.word(0x02) and 0x1000)
        m.log.clear()
        s.reset()
        assertArrayEquals(byteArrayOf(0x02, 0x80.toByte(), 0x00), m.log[0])
        assertArrayEquals(byteArrayOf(0x1F), m.log.last())
    }

    @Test
    fun rawAndStatus() {
        val m = PointerMock()
        val s = TMP007Full(m)
        m.set(0x03, 0x3200); m.set(0x01, 0x1900); m.set(0x00, 0x0100)
        assertEquals(0x0C80, s.objectTemperatureRaw())
        assertEquals(0x0640, s.dieTemperatureRaw())
        assertEquals(256 * 156.25e-9, s.sensorVoltage(), 1e-15)
        m.set(0x00, 0xFF00)
        assertEquals(-256 * 156.25e-9, s.sensorVoltage(), 1e-15)
        assertTrue(s.dataValid())
        m.set(0x03, 0x3201)
        assertFalse(s.dataValid())
        assertTrue(s.dataReady())
        m.set(0x04, 0xE200)
        assertEquals(0xE200, s.readStatus())
        assertEquals(0x0078, s.deviceId())
    }

    @Test
    fun limits() {
        val m = PointerMock()
        val s = TMP007Full(m)
        s.setObjectLimits(20.0, 40.0)
        assertEquals(40 shl 6, m.word(0x07))
        assertEquals(80 shl 6, m.word(0x06))
        assertArrayEquals(doubleArrayOf(20.0, 40.0), s.getObjectLimits())
        s.setDieLimits(-10.0, 85.5)
        assertEquals((-20 and 0x3FF) shl 6, m.word(0x09))
        assertEquals(171 shl 6, m.word(0x08))
        assertArrayEquals(doubleArrayOf(-10.0, 85.5), s.getDieLimits())
        s.setObjectLimits(-300.0, 300.0)
        assertArrayEquals(doubleArrayOf(-256.0, 255.5), s.getObjectLimits())
        s.setObjectLimits(0.24, 0.26)
        assertArrayEquals(doubleArrayOf(0.0, 0.5), s.getObjectLimits())
    }

    @Test
    fun coefficients() {
        val m = PointerMock()
        val s = TMP007Full(m)
        m.set(0x0A, 0x260E); m.set(0x0C, 0xFF9B); m.set(0x10, 0xFFF0)
        val co = s.getCoefficients()
        assertEquals(9, co.size)
        assertEquals(0x260E * 4.5475e-18, co["S0"]!!, 1e-24)
        assertEquals(-101 * 5.96e-08, co["A2"]!!, 1e-15)
        assertEquals(-4.768e-02, co["C2"]!!, 1e-12)
        s.setCoefficients(mapOf("A1" to 0.001, "C2" to -0.0477))
        assertEquals(Math.round(0.001 / 3.815e-06).toInt(), m.word(0x0B))
        assertEquals((-1 and 0xFFF) shl 4, m.word(0x10))
        assertThrows(IllegalArgumentException::class.java) { s.setCoefficients(mapOf("X1" to 1.0)) }
    }

    @Test
    fun interruptMask() {
        val m = PointerMock()
        val s = TMP007Full(m)
        s.enableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH)
        assertEquals(0xA000, m.word(0x05))
        s.enableInterrupt(TMP007Full.SOURCE_OBJECT_LOW or TMP007Full.SOURCE_DATA_INVALID)
        assertEquals(0xB200, m.word(0x05))
        s.disableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH)
        assertEquals(0x9200, m.word(0x05))
        for (bad in intArrayOf(0, 0x0001, 0x8000)) {
            assertThrows(IllegalArgumentException::class.java) { s.enableInterrupt(bad) }
        }
        m.set(0x04, 0xA000)
        assertEquals(0xA000, s.pollInterrupt())
    }
}
