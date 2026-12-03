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

class LM75BTest {

    /**
     * Pointer-addressed variant of [MockConnection]: `Temp`/`Thyst`/`Tos` are
     * 16 bits wide at consecutive pointer values and `Conf` is one byte, which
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
        LM75BMinimal(m)
        assertTrue(m.log.isEmpty())
    }

    @Test
    fun temperatureDecoding() {
        val m = PointerMock()
        val s = LM75BMinimal(m)
        val cases = listOf(0x7D00 to 125.0, 0x1900 to 25.0, 0x0020 to 0.125, 0x0000 to 0.0, 0xFFE0 to -0.125,
            0xE700 to -25.0, 0xC900 to -55.0, (0x649 shl 5) to -54.875, 0x191F to 25.0)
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
        val s = LM75BFull(m)
        assertEquals(1, m.log.size)
        assertArrayEquals(byteArrayOf(0x01), m.log[0])
        m.temp(0x1900)
        assertEquals(200, s.readRaw())
        m.temp(0xC900)
        assertEquals(-440, s.readRaw())
        assertEquals(0xFA, s.readConfig())
    }

    @Test
    fun confReadModifyWrite() {
        val m = PointerMock()
        val s = LM75BFull(m)
        for ((count, want) in listOf(6 to 0x18, 4 to 0x10, 2 to 0x08, 1 to 0x00)) {
            s.setFaultQueue(count)
            assertEquals(want, m.conf())
        }
        val before = m.log.size
        assertThrows(IllegalArgumentException::class.java) { s.setFaultQueue(3) }
        assertEquals(before, m.log.size)
        s.setOsPolarity(true)
        assertEquals(0x04, m.conf())
        s.setOsMode(true)
        assertEquals(0x06, m.conf())
        s.shutdown()
        assertEquals(0x07, m.conf())
        m.log.clear()
        assertTrue(s.isShutdown())
        assertEquals(1, m.log.size)
        s.wake()
        assertEquals(0x06, m.conf())
        assertFalse(s.isShutdown())
        s.setOsPolarity(false)
        s.setOsMode(false)
        assertEquals(0x00, m.conf())
        m.log.clear()
        s.setFaultQueue(2)
        assertEquals(1, m.log.size)
        assertArrayEquals(byteArrayOf(0x01, 0x08), m.log[0])
        s.writeConfig(0xFF)
        assertEquals(0x1F, m.conf())
        m.regs[0x01] = byteArrayOf(0x01)
        s.readConfig()
        s.setOsMode(true)
        assertEquals(0x03, m.conf())
    }

    @Test
    fun limits() {
        val m = PointerMock()
        val s = LM75BFull(m)
        assertEquals(80.0, s.getTos(), 0.0)
        assertEquals(75.0, s.getThyst(), 0.0)
        s.setTos(80.0)
        assertEquals(0x5000, m.word(0x03))
        s.setThyst(75.0)
        assertEquals(0x4B00, m.word(0x02))
        s.setTos(30.3)
        assertEquals(30.5, s.getTos(), 0.0)
        s.setTos(30.8)
        assertEquals(31.0, s.getTos(), 0.0)
        s.setThyst(-25.0)
        assertEquals(0xE700, m.word(0x02))
        assertEquals(-25.0, s.getThyst(), 0.0)
        s.setThyst(-10.5)
        assertEquals(-10.5, s.getThyst(), 0.0)
        s.setTos(500.0)
        assertEquals(0x7D00, m.word(0x03))
        s.setTos(-500.0)
        assertEquals(0xC900, m.word(0x03))
        assertEquals(-55.0, s.getTos(), 0.0)
        m.regs[0x03] = byteArrayOf(0x50, 0x7F)
        assertEquals(80.0, s.getTos(), 0.0)
    }

    @Test
    fun pollInterruptModelsHysteresis() {
        val m = PointerMock()
        val s = LM75BFull(m)
        s.setTos(30.0)
        s.setThyst(28.0)
        for ((c, want) in listOf(25 to false, 30 to false, 31 to true, 29 to true, 28 to false, 29 to false)) {
            m.temp(c shl 8)
            m.log.clear()
            assertEquals(want, s.pollInterrupt(), "$c °C")
            assertArrayEquals(byteArrayOf(0x00), m.log[0])
        }
    }
}
