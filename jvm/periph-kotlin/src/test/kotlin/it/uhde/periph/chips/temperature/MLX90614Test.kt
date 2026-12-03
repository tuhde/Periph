package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.OutputPin
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException

class MLX90614Test {

    /** MLX90614 model: RAM/EEPROM words, flags and a PEC on every transfer. */
    class SMBusMock(private val sa: Int = 0x5A) : MockConnection() {
        val ram = mutableMapOf(0x04 to 0x0010, 0x05 to 0x8020, 0x06 to 0x3AD2, 0x07 to 0x3AD2, 0x08 to 0x3B00)
        val eeprom = mutableMapOf(0x00 to 0x9993, 0x01 to 0x62E3, 0x04 to 0xFFFF, 0x05 to 0x9FB4, 0x0E to 0xBE5A,
            0x1C to 0x1111, 0x1D to 0x2222, 0x1E to 0x3333, 0x1F to 0x4444)
        val log = mutableListOf<ByteArray>()
        val eeWrites = mutableListOf<Pair<Int, Int>>()
        var corrupt = false
        var stuck = false

        private fun word(cmd: Int): Int = when {
            cmd == 0xF0 -> 0x0010
            cmd < 0x20 -> ram[cmd] ?: 0
            else -> eeprom[cmd - 0x20] ?: 0
        }

        override fun write(data: ByteArray) {
            log.add(data.clone())
            val cmd = data[0].toInt() and 0xFF
            if (data.size == 4 && cmd in 0x20 until 0x40 && !stuck) {
                val lsb = data[1].toInt() and 0xFF
                val msb = data[2].toInt() and 0xFF
                if ((data[3].toInt() and 0xFF) != MLX90614Minimal.crc8(sa shl 1, cmd, lsb, msb)) throw IOException("bad PEC")
                eeprom[cmd - 0x20] = lsb or (msb shl 8)
                eeWrites.add((cmd - 0x20) to (lsb or (msb shl 8)))
            }
        }

        override fun writeRead(data: ByteArray, n: Int): ByteArray {
            log.add(data.clone())
            val cmd = data[0].toInt() and 0xFF
            val w = word(cmd)
            var pec = MLX90614Minimal.crc8(sa shl 1, cmd, (sa shl 1) or 1, w and 0xFF, w shr 8)
            if (corrupt) pec = pec xor 1
            return byteArrayOf(w.toByte(), (w shr 8).toByte(), pec.toByte()).copyOf(n)
        }

        fun last(): ByteArray = log.last()
    }

    class RecordingPin : OutputPin {
        val levels = mutableListOf<Boolean>()
        override fun set(high: Boolean) { levels.add(high) }
        override fun close() {}
    }

    @BeforeEach
    fun noWaits() {
        MLX90614Full.eepromWaitMs = 0
        MLX90614Full.wakeLowMs = 0
        MLX90614Full.wakeValidMs = 0
    }

    @Test
    fun pecDatasheetExamples() {
        assertEquals(0x30, MLX90614Minimal.crc8(0xB4, 0x07, 0xB5, 0xD2, 0x3A))
        assertEquals(0x48, MLX90614Minimal.crc8(0xB4, 0x22, 0x07, 0xC8))
        assertEquals(0xE8, MLX90614Minimal.crc8(0xB4, 0xFF))
    }

    @Test
    fun objectTemperatureAndErrors() {
        val m = SMBusMock()
        val s = MLX90614Minimal(m)
        assertTrue(m.log.isEmpty())
        assertEquals(0x3AD2 * 0.02 - 273.15, s.readObjectTemperature(), 1e-9)
        assertArrayEquals(byteArrayOf(0x07), m.last())
        m.ram[0x07] = 0x27AD
        assertEquals(-70.01, s.readObjectTemperature(), 0.005)
        m.ram[0x07] = 0x7FFF
        assertEquals(382.19, s.readObjectTemperature(), 0.005)
        m.ram[0x07] = 0x8000
        assertThrows(IOException::class.java) { s.readObjectTemperature() }
        m.ram[0x07] = 0x3AD2
        m.corrupt = true
        assertThrows(IOException::class.java) { s.readObjectTemperature() }
    }

    @Test
    fun customAddressPec() {
        val other = SMBusMock(0x5B)
        MLX90614Minimal(other, 0x5B).readObjectTemperature()
        assertThrows(IOException::class.java) { MLX90614Minimal(other).readObjectTemperature() }
    }

    @Test
    fun fullReads() {
        val m = SMBusMock()
        val s = MLX90614Full(m)
        assertEquals(0x3AD2 * 0.02 - 273.15, s.readAmbientTemperature(), 1e-9)
        assertThrows(IOException::class.java) { s.readObject2Temperature() }
        m.eeprom[0x05] = 0x9FB4 or 0x40
        assertEquals(0x3B00 * 0.02 - 273.15, s.readObject2Temperature(), 1e-9)
        assertEquals(16, s.readRawIr(1))
        assertEquals(-32, s.readRawIr(2))
        assertThrows(IllegalArgumentException::class.java) { s.readRawIr(0) }
        assertEquals(0x3AD2, s.readRam(0x06))
        assertEquals(0x9FF4, s.readEeprom(0x05))
        assertArrayEquals(byteArrayOf(0x25), m.last())
        assertThrows(IllegalArgumentException::class.java) { s.readRam(0x20) }
        assertEquals(0x0010, s.readFlags())
        assertEquals(0x4444333322221111L, s.readId())
        assertEquals(0x5A, s.getAddress())
    }

    @Test
    fun eepromWriteSequenceAndProtection() {
        val m = SMBusMock()
        val s = MLX90614Full(m)
        s.writeEeprom(0x02, 0xC807)
        assertEquals(listOf(2 to 0, 2 to 0xC807), m.eeWrites)
        assertTrue(m.log.any { it.contentEquals(byteArrayOf(0x22, 0x07, 0xC8.toByte(), 0x48)) })
        for (cell in intArrayOf(0x0F, 0x19, 0x1C, 0x1D, 0x1E, 0x1F, 0x20)) {
            assertThrows(IllegalArgumentException::class.java) { s.writeEeprom(cell, 0) }
        }
        val stuck = SMBusMock().apply { this.stuck = true }
        assertThrows(IOException::class.java) { MLX90614Full(stuck).writeEeprom(0x02, 1) }
    }

    @Test
    fun settingsMasks() {
        val m = SMBusMock()
        val s = MLX90614Full(m)
        assertEquals(1.0, s.getEmissivity(), 1e-12)
        s.setEmissivity(0.95)
        assertEquals(62258, m.eeprom[0x04])
        assertThrows(IllegalArgumentException::class.java) { s.setEmissivity(0.05) }
        assertThrows(IllegalArgumentException::class.java) { s.setEmissivity(1.01) }
        val filtered = (0x9FB4 and 0x0707.inv()) or 0x0401
        s.setFilters(128, 1)
        assertEquals(filtered, m.eeprom[0x05])
        assertThrows(IllegalArgumentException::class.java) { s.setFilters(64, 0) }
        assertThrows(IllegalArgumentException::class.java) { s.setFilters(128, 8) }
        s.setGain(3)
        assertEquals((filtered and 0x3800.inv()) or (3 shl 11), m.eeprom[0x05])
        assertThrows(IllegalArgumentException::class.java) { s.setGain(8) }
        assertEquals(m.eeprom[0x05], s.getConfig())
        s.setAddress(0x5B)
        assertEquals(0xBE5B, m.eeprom[0x0E])
        assertThrows(IllegalArgumentException::class.java) { s.setAddress(0x80) }
        assertThrows(IllegalArgumentException::class.java) { s.setAddress(0) }
        s.setRange(0.0, 50.0)
        assertEquals(27315, m.eeprom[0x01])
        assertEquals(32315, m.eeprom[0x00])
        val (lo, hi) = s.getRange()
        assertEquals(0.0, lo, 1e-9)
        assertEquals(50.0, hi, 1e-9)
        assertThrows(IllegalArgumentException::class.java) { s.setRange(50.0, 0.0) }
    }

    @Test
    fun sleepAndWake() {
        val m = SMBusMock()
        val pin = RecordingPin()
        val s = MLX90614Full(m, 0x5A, pin)
        s.sleep()
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0xE8.toByte()), m.last())
        s.wake()
        assertEquals(listOf(false, true), pin.levels)
        assertThrows(IOException::class.java) { MLX90614Full(m).wake() }
    }
}
