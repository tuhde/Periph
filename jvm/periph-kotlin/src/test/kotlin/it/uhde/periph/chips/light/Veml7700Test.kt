package it.uhde.periph.chips.light

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.io.IOException

class Veml7700Test {

    /** One 16-bit word per command code; with [lux] > 0 the ALS count follows that illuminance. */
    class WordMock(var lux: Double = 0.0) : MockConnection() {
        val words = mutableMapOf(0x00 to 0x0001, 0x07 to 0xC481)

        fun word(cmd: Int): Int = words[cmd] ?: 0

        override fun read(reg: Int, length: Int): ByteArray {
            super.read(reg, length)
            if (reg == 0x04 && lux > 0) {
                val conf = word(0x00)
                val gain = doubleArrayOf(1.0, 2.0, 0.125, 0.25)[(conf shr 11) and 3]
                val it = mapOf(12 to 25, 8 to 50, 0 to 100, 1 to 200, 2 to 400, 3 to 800).getValue((conf shr 6) and 15)
                words[0x04] = minOf(65535.0, lux / Veml7700Minimal.resolutionFor(gain, it)).toInt()
            }
            val w = word(reg)
            return byteArrayOf(w.toByte(), (w shr 8).toByte())
        }

        override fun write(reg: Int, data: ByteArray) {
            super.write(reg, data)
            words[reg] = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8)
        }
    }

    companion object {
        @JvmStatic
        @BeforeAll
        fun noWait() {
            Veml7700Minimal.waitPercent = 0   // skip the waits
        }
    }

    @Test
    fun initSequence() {
        val m = WordMock().apply { words[0x03] = 0x0007 }
        Veml7700Minimal(m)
        assertArrayEquals(byteArrayOf(0x07), m.writes()[0])
        assertArrayEquals(byteArrayOf(0x00, 0x00, 0x00), m.writes()[1])
        assertArrayEquals(byteArrayOf(0x03, 0x00, 0x00), m.writes()[2])
        Veml7700Minimal(WordMock().apply { words[0x07] = 0xD481 })
        assertThrows(IOException::class.java) { Veml7700Minimal(WordMock().apply { words[0x07] = 0x0026 }) }
    }

    @Test
    fun luxResolutionAndChannels() {
        val m = WordMock().apply { words[0x04] = 1000; words[0x05] = 0x1357 }
        val d = Veml7700Full(m)
        assertEquals(67.2, d.readLux(), 1e-9)
        assertEquals(0.0042, Veml7700Minimal.resolutionFor(2.0, 800), 1e-12)
        assertEquals(0.0336, Veml7700Minimal.resolutionFor(2.0, 100), 1e-12)
        assertEquals(2.1504, Veml7700Minimal.resolutionFor(0.125, 25), 1e-12)
        assertEquals(1000, d.readRaw())
        assertEquals(0x1357, d.readWhite())
        assertEquals(0xC481, d.readId())
    }

    @Test
    fun gainAndIntegrationTime() {
        val m = WordMock().apply { words[0x04] = 1000 }
        val d = Veml7700Full(m)
        d.setPersistence(8)
        d.enableThresholdFlags(true)
        for ((gain, code) in listOf(2.0 to 1, 0.125 to 2, 0.25 to 3, 1.0 to 0)) {
            d.setGain(gain)
            assertEquals((code shl 11) or 0x0032, m.word(0x00))
            assertEquals(gain, d.getGain())
        }
        for ((ms, code) in listOf(25 to 12, 50 to 8, 200 to 1, 400 to 2, 800 to 3, 100 to 0)) {
            d.setIntegrationTime(ms)
            assertEquals((code shl 6) or 0x0032, m.word(0x00))
            assertEquals(ms, d.getIntegrationTime())
        }
        d.setGain(2.0)
        d.setIntegrationTime(800)
        assertEquals(0x08F2, m.word(0x00))
        assertEquals(0.0042, d.resolution(), 1e-12)
        assertEquals(4.2, d.readLux(), 1e-9)
        assertThrows(IllegalArgumentException::class.java) { d.setGain(4.0) }
        assertThrows(IllegalArgumentException::class.java) { d.setIntegrationTime(150) }
        assertEquals(0x08F2, m.word(0x00))
    }

    @Test
    fun persistenceFlagsPowerAndThresholds() {
        val m = WordMock()
        val d = Veml7700Full(m)
        d.setGain(0.25)
        for ((count, code) in listOf(2 to 1, 4 to 2, 8 to 3, 1 to 0)) {
            d.setPersistence(count)
            assertEquals(0x1800 or (code shl 4), m.word(0x00))
        }
        assertThrows(IllegalArgumentException::class.java) { d.setPersistence(3) }
        d.enableThresholdFlags(true)
        assertEquals(0x1802, m.word(0x00))
        d.shutdown()
        assertEquals(0x1803, m.word(0x00))
        d.wake()
        assertEquals(0x1802, m.word(0x00))
        d.enableThresholdFlags(false)
        assertEquals(0x1800, m.word(0x00))
        for (mode in 1..4) {
            d.setPowerSaving(mode)
            assertEquals(((mode - 1) shl 1) or 1, m.word(0x03))
        }
        d.setPowerSaving(3, false)
        assertEquals(0x0004, m.word(0x03))
        assertThrows(IllegalArgumentException::class.java) { d.setPowerSaving(5) }
        d.setThresholds(0x0102, 0xFEDC)
        assertEquals(Veml7700Full.Thresholds(0x0102, 0xFEDC), d.getThresholds())
        assertThrows(IllegalArgumentException::class.java) { d.setThresholds(0, 0x10000) }
        m.words[0x06] = 0xFFFF
        assertEquals(0xC000, d.readInterruptFlags())
    }

    @Test
    fun autoRange() {
        for ((lux, gain, it) in listOf(Triple(1000.0, 1.0, 100), Triple(10.0, 2.0, 400), Triple(30000.0, 0.25, 25),
                                       Triple(0.001, 2.0, 800), Triple(500000.0, 0.125, 25))) {
            val d = Veml7700Full(WordMock(lux))
            val result = d.autoRange()
            assertEquals(gain, d.getGain(), "gain at $lux lx")
            assertEquals(it, d.getIntegrationTime(), "integration time at $lux lx")
            if (lux >= 10 && lux < 100000) assertEquals(lux, result, lux * 1e-3)
        }
    }
}
