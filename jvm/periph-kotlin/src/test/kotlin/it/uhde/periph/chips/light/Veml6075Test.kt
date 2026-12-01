package it.uhde.periph.chips.light

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.io.IOException

class Veml6075Test {

    /** One 16-bit word per command code (low byte first on the bus). */
    class WordMock : MockConnection() {
        val words = mutableMapOf(0x0C to 0x0026)

        fun word(cmd: Int): Int = words[cmd] ?: 0

        fun data() {
            words[0x07] = 1000
            words[0x09] = 800
            words[0x0A] = 100
            words[0x0B] = 50
        }

        override fun read(reg: Int, length: Int): ByteArray {
            super.read(reg, length)
            val w = word(reg)
            return byteArrayOf(w.toByte(), (w shr 8).toByte())
        }

        override fun write(reg: Int, data: ByteArray) {
            super.write(reg, data)
            words[reg] = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8)
        }
    }

    companion object {
        private val EXPECTED = ((1000 - 2.22 * 100 - 1.33 * 50) * 0.001461 + (800 - 2.95 * 100 - 1.74 * 50) * 0.002591) / 2

        @JvmStatic
        @BeforeAll
        fun noWait() {
            Veml6075Minimal.waitPercent = 0   // skip the waits
        }
    }

    @Test
    fun initSequence() {
        val m = WordMock()
        Veml6075Minimal(m)
        assertArrayEquals(byteArrayOf(0x0C), m.writes()[0])
        assertArrayEquals(byteArrayOf(0x00, 0x10, 0x00), m.writes()[1])
        Veml6075Minimal(WordMock().apply { words[0x0C] = 0x1026 })
        assertThrows(IOException::class.java) { Veml6075Minimal(WordMock().apply { words[0x0C] = 0x0086 }) }
    }

    @Test
    fun readAndUvIndex() {
        val m = WordMock().apply { data() }
        val d = Veml6075Full(m)
        val r = d.read()
        assertEquals(1000, r.uva)
        assertEquals(800, r.uvb)
        assertEquals(EXPECTED, r.uvIndex, 1e-9)
        assertEquals(EXPECTED, d.readUvIndex(), 1e-9)
        assertEquals(1000, d.readUva())
        assertEquals(800, d.readUvb())
        assertEquals(Pair(100, 50), d.readComp())
        assertEquals(Veml6075Minimal.Channels(1000, 800, 100, 50), d.readAll())
        m.words[0x07] = 0x1234
        assertEquals(0x1234, d.readUva())
        m.words[0x07] = 1000
        d.setIntegrationTime(200)
        assertEquals(EXPECTED / 2, d.readUvIndex(), 1e-9)
        d.setIntegrationTime(100)
        d.setCompensationCoefficients(1.0, 2.0, 3.0, 4.0, 0.01, 0.02)
        assertEquals(((1000 - 100 - 100) * 0.01 + (800 - 300 - 200) * 0.02) / 2, d.readUvIndex(), 1e-9)
    }

    @Test
    fun irradiance() {
        val m = WordMock().apply { words[0x07] = 930; words[0x09] = 2100 }
        val d = Veml6075Full(m)
        assertEquals(930 / (0.93 * 2) * 0.01, d.readUvaIrradiance(), 1e-9)
        assertEquals(2100 / (2.1 * 2) * 0.01, d.readUvbIrradiance(), 1e-9)
        d.setIntegrationTime(50)
        assertEquals(10.0, d.readUvaIrradiance(), 1e-9)
    }

    @Test
    fun integrationTimeField() {
        val m = WordMock()
        val d = Veml6075Full(m)
        m.words[0x00] = 0x0B
        d.setIntegrationTime(800)
        assertEquals(0x4B, m.word(0x00))
        assertEquals(800, d.getIntegrationTime())
        d.setIntegrationTime(50)
        assertEquals(0x0B, m.word(0x00))
        assertThrows(IllegalArgumentException::class.java) { d.setIntegrationTime(150) }
        m.words[0x00] = 0x50
        assertThrows(IOException::class.java) { d.getIntegrationTime() }
    }

    @Test
    fun confBitsKeepNeighbours() {
        val m = WordMock()
        val d = Veml6075Full(m)
        m.words[0x00] = 0x33
        d.setHighDynamic(true)
        assertEquals(0x3B, m.word(0x00))
        d.setHighDynamic(false)
        assertEquals(0x33, m.word(0x00))
        d.powerOn()
        assertEquals(0x32, m.word(0x00))
        d.shutdown()
        assertEquals(0x33, m.word(0x00))
        d.setActiveForce(false)
        assertEquals(0x31, m.word(0x00))
        d.setActiveForce(true)
        assertEquals(0x33, m.word(0x00))
        m.words[0x00] = 0xFF84
        d.setHighDynamic(true)
        assertEquals(0x08, m.word(0x00))
    }

    @Test
    fun triggerAndDeviceId() {
        val m = WordMock().apply { data() }
        val d = Veml6075Full(m)
        d.setActiveForce(true)
        assertEquals(Veml6075Minimal.Channels(1000, 800, 100, 50), d.trigger())
        assertEquals(0x16, m.word(0x00))
        m.words[0x0C] = 0x1026
        assertEquals(0x1026, d.deviceId())
    }
}
