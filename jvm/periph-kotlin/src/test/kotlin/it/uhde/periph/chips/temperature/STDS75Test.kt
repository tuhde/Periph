package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class STDS75Test {

    /**
     * Pointer-addressed variant of [MockConnection]: `TEMP`/`THYS`/`TOS` are
     * 16 bits wide at consecutive pointer values and `CONF` is one byte, which
     * would overlap in the shared mock's byte-slot model. Each pointer owns its
     * bytes here.
     */
    class PointerMock : MockConnection() {
        val regs = ConcurrentHashMap(mapOf(
            0x00 to byteArrayOf(0x00, 0x00), 0x01 to byteArrayOf(0x00),
            0x02 to byteArrayOf(0x4B, 0x00), 0x03 to byteArrayOf(0x50, 0x00)))
        val log = CopyOnWriteArrayList<ByteArray>()

        override fun write(data: ByteArray) {
            log.add(data.clone())
            if (data.size > 1) regs[data[0].toInt() and 0xFF] = data.copyOfRange(1, data.size)
        }

        override fun writeRead(data: ByteArray, n: Int): ByteArray {
            log.add(data.clone())
            val r = regs[data[0].toInt() and 0xFF] ?: ByteArray(0)
            return ByteArray(n) { if (it < r.size) r[it] else 0 }
        }

        fun temp(w: Int) { regs[0x00] = byteArrayOf((w shr 8).toByte(), w.toByte()) }
        fun word(reg: Int): Int = regs[reg]!!.let { ((it[0].toInt() and 0xFF) shl 8) or (it[1].toInt() and 0xFF) }
        fun conf(): Int = regs[0x01]!![0].toInt() and 0xFF
    }

    @Test
    fun minimalMakesNoBusAccess() {
        val m = PointerMock()
        STDS75Minimal(m)
        assertTrue(m.log.isEmpty())
    }

    @Test
    fun temperatureDecoding() {
        val m = PointerMock()
        val s = STDS75Minimal(m)
        val cases = listOf(0x7D00 to 125.0, 0x1900 to 25.0, 0x0A20 to 10.125, 0x0080 to 0.5, 0x0010 to 0.0625,
            0x0000 to 0.0, 0xFF80 to -0.5, 0xE700 to -25.0, 0xC900 to -55.0)
        for ((w, c) in cases) {
            m.temp(w)
            assertEquals(c, s.readTemperature(), 0.0, "0x%04X".format(w))
        }
        assertArrayEquals(byteArrayOf(0x00), m.log.last())
    }

    @Test
    fun fullReadsConfAndRaw() {
        val m = PointerMock()
        m.regs[0x01] = byteArrayOf(0xFA.toByte())
        val s = STDS75Full(m)
        assertEquals(1, m.log.size)
        assertArrayEquals(byteArrayOf(0x01), m.log[0])
        m.temp(0x1900)
        assertEquals(0x1900, s.readRaw())
        m.temp(0xC900)
        assertEquals(-0x3700, s.readRaw())
        assertEquals(0xFA, s.readConfig())
    }

    @Test
    fun confReadModifyWrite() {
        val m = PointerMock()
        val s = STDS75Full(m)
        for ((bits, want, tc) in listOf(Triple(10, 0x20, 0.3), Triple(11, 0x40, 0.6), Triple(12, 0x60, 1.2), Triple(9, 0x00, 0.15))) {
            s.setResolution(bits)
            assertEquals(want, m.conf())
            assertEquals(bits, s.getResolution())
            assertEquals(tc, s.conversionTime(), 1e-9)
        }
        assertThrows(IllegalArgumentException::class.java) { s.setResolution(8) }
        assertThrows(IllegalArgumentException::class.java) { s.setResolution(13) }
        for ((count, want) in listOf(6 to 0x18, 4 to 0x10, 2 to 0x08, 1 to 0x00)) {
            s.setFaultTolerance(count)
            assertEquals(want, m.conf())
        }
        val before = m.log.size
        assertThrows(IllegalArgumentException::class.java) { s.setFaultTolerance(3) }
        assertEquals(before, m.log.size)
        s.setPolarity(true)
        assertEquals(0x04, m.conf())
        s.setThermostatMode(true)
        assertEquals(0x06, m.conf())
        s.setResolution(12)
        assertEquals(0x66, m.conf())
        s.shutdown()
        assertEquals(0x67, m.conf())
        m.log.clear()
        assertTrue(s.isShutdown())
        assertEquals(1, m.log.size)
        s.wake()
        assertEquals(0x66, m.conf())
        assertFalse(s.isShutdown())
        s.setPolarity(false)
        s.setThermostatMode(false)
        s.setResolution(9)
        assertEquals(0x00, m.conf())
        m.log.clear()
        s.setFaultTolerance(2)
        assertEquals(1, m.log.size)
        assertArrayEquals(byteArrayOf(0x01, 0x08), m.log[0])
        s.writeConfig(0xFF)
        assertEquals(0x7F, m.conf())
        m.regs[0x01] = byteArrayOf(0x01)
        s.readConfig()
        s.setThermostatMode(true)
        assertEquals(0x03, m.conf())
    }

    @Test
    fun limits() {
        val m = PointerMock()
        val s = STDS75Full(m)
        assertEquals(80.0, s.getTos(), 0.0)
        assertEquals(75.0, s.getThys(), 0.0)
        s.setTos(80.0)
        assertEquals(0x5000, m.word(0x03))
        s.setThys(75.0)
        assertEquals(0x4B00, m.word(0x02))
        s.setTos(30.0625)
        assertEquals(0x1E10, m.word(0x03))
        assertEquals(30.0625, s.getTos(), 0.0)
        s.setTos(30.03)
        assertEquals(30.0, s.getTos(), 0.0)
        s.setTos(30.04)
        assertEquals(30.0625, s.getTos(), 0.0)
        s.setThys(-25.0)
        assertEquals(0xE700, m.word(0x02))
        assertEquals(-25.0, s.getThys(), 0.0)
        s.setThys(-10.5)
        assertEquals(-10.5, s.getThys(), 0.0)
        s.setTos(500.0)
        assertEquals(0x7D00, m.word(0x03))
        s.setTos(-500.0)
        assertEquals(0xC900, m.word(0x03))
        assertEquals(-55.0, s.getTos(), 0.0)
        m.regs[0x03] = byteArrayOf(0x50, 0x0F)
        assertEquals(80.0, s.getTos(), 0.0)
    }

    @Test
    fun pollInterruptModelsHysteresis() {
        val m = PointerMock()
        val s = STDS75Full(m)
        s.setTos(30.0)
        s.setThys(28.0)
        for ((c, want) in listOf(25 to false, 30 to false, 31 to true, 29 to true, 28 to false, 29 to false)) {
            m.temp(c shl 8)
            m.log.clear()
            assertEquals(want, s.pollInterrupt(), "$c °C")
            assertArrayEquals(byteArrayOf(0x00), m.log[0])
        }
    }
}
