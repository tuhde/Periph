package it.uhde.periph.chips.comms

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.OutputPin
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class Si4703Test {

    /** Simulated Si4702/03: no register pointer, writes start at 0x02, reads at 0x0A. */
    class Sim(dev: Int, deviceId: Int) : Connection {
        val r = IntArray(16)
        val writes = mutableListOf<ByteArray>()
        var seekTarget = 0x0A0

        init {
            r[0] = deviceId
            r[1] = dev shl 6
            r[7] = 0x0100
        }

        override fun write(data: ByteArray) {
            writes.add(data.clone())
            for (i in 0 until data.size / 2) {
                val idx = 2 + i
                val old = r[idx]
                r[idx] = ((data[2 * i].toInt() and 0xFF) shl 8) or (data[2 * i + 1].toInt() and 0xFF)
                if (idx == 3) {
                    if ((r[3] and 0x8000) != 0 && (old and 0x8000) == 0) {
                        r[11] = r[3] and 0x3FF
                        r[10] = r[10] or 0x4000
                    } else if ((r[3] and 0x8000) == 0) {
                        r[10] = r[10] and 0x4000.inv()
                    }
                }
                if (idx == 2) {
                    if ((r[2] and 0x0100) != 0 && (old and 0x0100) == 0) {
                        r[11] = seekTarget and 0x3FF
                        r[10] = r[10] or 0x4000
                        if (seekTarget == 0xFFFF) r[10] = r[10] or 0x2000
                    } else if ((r[2] and 0x0100) == 0) {
                        r[10] = r[10] and (0x4000 or 0x2000).inv()
                    }
                }
            }
        }

        override fun read(n: Int): ByteArray {
            val out = ByteArray(n)
            var idx = 0x0A
            for (i in 0 until n / 2) {
                out[2 * i] = (r[idx] shr 8).toByte()
                out[2 * i + 1] = r[idx].toByte()
                idx = (idx + 1) and 0x0F
            }
            return out
        }

        override fun writeRead(data: ByteArray, n: Int): ByteArray = ByteArray(n)
        override fun enable() {}
        override fun disable() {}
        override fun isEnabled() = true
        override fun intPin(): InputPin? = null
        override fun enPin(): OutputPin? = null
        override fun close() {}
    }

    private fun chip(sim: Sim) = Si4703Full(sim, 100.0, 8, false)

    @Test
    fun init() {
        val sim = Sim(9, 0x1242)
        val fm = chip(sim)
        assertEquals(0x4001, sim.r[2] and 0x4001)
        assertTrue((sim.r[2] and 0x0400) != 0)
        assertTrue((sim.r[4] and 0x0800) != 0)
        assertEquals((0x19 shl 8) or 0x10 or 8, sim.r[5])
        assertEquals(0x48, sim.r[6])
        assertEquals(125, sim.r[3] and 0x3FF)
        assertEquals(0x0100, sim.r[7])
        sim.writes.forEach { assertTrue(it.size <= 10, "write reaches register 0x07") }
        assertArrayEquals(intArrayOf(9, 0, 0), fm.partInfo())
        assertTrue(fm.hasRds())
    }

    @Test
    fun notFoundAndSi4702() {
        assertThrows(IOException::class.java) { Si4703Minimal(Sim(9, 0x1234)) }
        val fm = chip(Sim(1, 0x1242))
        assertFalse(fm.hasRds())
        assertThrows(UnsupportedOperationException::class.java) { fm.enableRds(true) }
    }

    @Test
    fun crystal() {
        val sim = Sim(9, 0x1242)
        val fm = Si4703Full(sim, 100.0, 8, true)
        assertEquals(0x8100, sim.r[7])
        assertEquals(12, sim.writes[0].size)
        assertThrows(IllegalArgumentException::class.java) { fm.setGpio(3, Si4703Full.GPIO_LOW) }
    }

    @Test
    fun tuneVolumeMuteSeek() {
        val sim = Sim(9, 0x1242)
        val fm = chip(sim)
        fm.setFrequency(97.5)
        assertEquals(100, sim.r[3] and 0x3FF)
        assertEquals(97.5, fm.frequency(), 0.001)
        assertThrows(IllegalArgumentException::class.java) { fm.setFrequency(80.0) }
        fm.setVolume(15)
        assertEquals(15, sim.r[5] and 0xF)
        assertThrows(IllegalArgumentException::class.java) { fm.setVolume(16) }
        fm.mute(true)
        assertEquals(0, sim.r[2] and 0x4000)
        fm.mute(false)
        assertEquals(0x4000, sim.r[2] and 0x4000)
        val f = fm.seek(true)
        assertNotNull(f)
        assertEquals(103.5, f!!, 0.001)
        assertEquals(0, sim.r[2] and 0x0100)
        assertNotEquals(0, sim.r[2] and 0x0200)
        sim.seekTarget = 0xFFFF
        assertNull(fm.seek(false))
        assertEquals(0, sim.r[2] and 0x0200)
    }

    @Test
    fun configuration() {
        val sim = Sim(9, 0x1242)
        val fm = chip(sim)
        fm.configure(Si4703Full.BAND_JAPAN, Si4703Full.SPACE_50K, 75, true)
        assertEquals(2, (sim.r[5] shr 6) and 3)
        assertEquals(2, (sim.r[5] shr 4) and 3)
        assertEquals(0, sim.r[4] and 0x0800)
        assertEquals(0, sim.r[2] and 0x0400)
        assertEquals(90.0, fm.frequency(), 0.001)
        assertThrows(IllegalArgumentException::class.java) { fm.configure(3, 0, 50, false) }
        fm.configureSeek(30, 5, 10)
        assertEquals(30, sim.r[5] shr 8)
        assertEquals(0x5A, sim.r[6] and 0xFF)
        fm.setMono(true)
        fm.setSoftmute(false, 2, 3)
        assertNotEquals(0, sim.r[2] and 0x2000)
        assertNotEquals(0, sim.r[2] and 0x8000)
        assertEquals(0xB, sim.r[6] shr 12)
        fm.setExtendedVolumeRange(true)
        fm.setStereoBlend(2)
        fm.setAgc(false)
        assertNotEquals(0, sim.r[6] and 0x0100)
        assertEquals(2, (sim.r[4] shr 6) and 3)
        assertNotEquals(0, sim.r[4] and 0x0400)
        fm.setGpio(1, Si4703Full.GPIO_HIGH)
        fm.setGpio(2, Si4703Full.GPIO_FUNCTION)
        fm.setGpio(3, Si4703Full.GPIO_LOW)
        assertEquals(0x27, sim.r[4] and 0x3F)
        assertThrows(IllegalArgumentException::class.java) { fm.setGpio(1, Si4703Full.GPIO_FUNCTION) }
    }

    @Test
    fun statusAndRds() {
        val sim = Sim(9, 0x1242)
        val fm = chip(sim)
        sim.r[10] = 0x1000 or 0x0100 or 50
        assertEquals(50, fm.signalStrength())
        assertTrue(fm.isStereo())
        assertFalse(fm.isStation())
        sim.r[10] = 0x0100 or 50
        assertTrue(fm.isStation())
        sim.r[10] = 0x0100 or 10
        assertFalse(fm.isStation())

        fm.enableRds(true)
        assertNotEquals(0, sim.r[4] and 0x1000)
        assertNotEquals(0, sim.r[2] and 0x0800)
        sim.r[10] = 0x8000 or 0x0800
        assertTrue(fm.rdsReady())
        assertTrue(fm.rdsSynchronized())
        sim.r[12] = 0x1111; sim.r[13] = 0x2222; sim.r[14] = 0x3333; sim.r[15] = 0x4444
        sim.r[11] = 0
        assertArrayEquals(intArrayOf(0x1111, 0x2222, 0x3333, 0x4444), fm.readRdsGroup())
        sim.r[11] = 3 shl 14
        assertNull(fm.readRdsGroup())
        sim.r[11] = 1 shl 14
        assertNotNull(fm.readRdsGroup(1))
        assertNull(fm.readRdsGroup(0))
        sim.r[10] = 0
        assertNull(fm.readRdsGroup())
    }

    @Test
    fun standbyAndInterrupt() {
        val sim = Sim(9, 0x1242)
        val fm = chip(sim)
        fm.mute(true)
        fm.enableRds(true)
        fm.standby(true, true)
        assertEquals(0, sim.r[4] and 0x1000)
        assertNotEquals(0, sim.r[7] and 0x4000)
        assertThrows(IllegalStateException::class.java) { fm.setFrequency(100.0) }
        sim.r[2] = 0
        fm.standby(false)
        assertEquals(0, sim.r[7] and 0x4000)
        assertEquals(0x0001, sim.r[2] and 0x4001)
        assertNotEquals(0, sim.r[4] and 0x1000)
        assertEquals(125, sim.r[3] and 0x3FF)

        fm.enableInterrupt(Si4703Full.SOURCE_SEEK_TUNE_COMPLETE or Si4703Full.SOURCE_RDS_READY)
        assertEquals(0xC000, sim.r[4] and 0xC000)
        assertEquals(1, (sim.r[4] shr 2) and 3)
        fm.disableInterrupt(Si4703Full.SOURCE_RDS_READY)
        assertEquals(1, (sim.r[4] shr 2) and 3)
        fm.disableInterrupt(Si4703Full.SOURCE_SEEK_TUNE_COMPLETE)
        assertEquals(0, (sim.r[4] shr 2) and 3)
        sim.r[10] = 0xC000
        assertEquals(3, fm.pollInterrupt())
    }

    @Test
    fun reset2wire() {
        val log = mutableListOf<String>()
        fun pin(name: String) = object : OutputPin {
            override fun set(high: Boolean) { log.add(name + if (high) "H" else "L") }
            override fun close() {}
        }
        Si4703Minimal.reset2wire(pin("rst"), pin("sdio"))
        assertEquals(listOf("sdioL", "rstL", "rstH"), log)
        log.clear()
        Si4703Minimal.reset2wire(pin("rst"))
        assertEquals(listOf("rstL", "rstH"), log)
    }
}
