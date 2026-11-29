package it.uhde.periph.chips.light

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.io.IOException
import kotlin.math.floor
import kotlin.math.min

class Tsl2591Test {

    companion object {
        @BeforeAll
        @JvmStatic
        fun noWait() {
            Tsl2591Minimal.waitPercent = 0   // skip the waits
        }

        fun ref(ch0: Double, ch1: Double, again: Double, ms: Double): Double =
            (ch0 - ch1) * (1 - ch1 / ch0) / (ms * again / 408)

        fun counts(c: MockConnection, ch0: Int, ch1: Int) = c.setRegister(0xB4, ch0 and 0xFF, ch0 shr 8, ch1 and 0xFF, ch1 shr 8)

        fun mock(): MockConnection = MockConnection().also { it.setRegister(0xB2, 0x50, 0x01) }

        fun b(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

        fun regWrites(c: MockConnection): List<ByteArray> = c.writes().filter { it.size > 1 }

        fun last(c: MockConnection): ByteArray = regWrites(c).last()

        fun assertWrites(c: MockConnection, vararg expected: ByteArray) {
            val w = regWrites(c)
            assertEquals(expected.size, w.size)
            expected.forEachIndexed { i, e -> assertArrayEquals(e, w[i]) }
        }
    }

    /** Counts follow the CONFIG gain: the light level is fixed. */
    class LightMock(private val base: Double) : MockConnection() {
        init {
            setRegister(0xB2, 0x50, 0x01)
        }

        override fun writeRead(data: ByteArray, n: Int): ByteArray {
            if (data[0].toInt() and 0xFF == 0xB4) {
                val f = doubleArrayOf(1.0, 25.0, 428.0, 9876.0)[((registers()[0xA1] ?: 0) shr 4) and 3]
                counts(this, min(65535.0, floor(base * f)).toInt(), min(65535.0, floor(base * f * 0.2)).toInt())
            }
            return super.writeRead(data, n)
        }
    }

    class FakePin : InputPin {
        var handler: EdgeHandler? = null
        override fun onEdge(handler: EdgeHandler, trigger: EdgeTrigger) { this.handler = handler }
        override fun offEdge(handler: EdgeHandler) { if (this.handler === handler) this.handler = null }
        override fun isHigh(): Boolean = false
        override fun close() {}
    }

    @Test
    fun initSequence() {
        val c = mock()
        val chip = Tsl2591Full(c)
        assertWrites(c, b(0xA1, 0x10), b(0xA0, 0x03))
        assertEquals(Tsl2591Minimal.GAIN_MEDIUM, chip.getGain())
        assertEquals(0, chip.getIntegrationTime())
        val bad = MockConnection().also { it.setRegister(0xB2, 0x00, 0x01) }
        assertThrows(IOException::class.java) { Tsl2591Minimal(bad) }
        val slow = MockConnection().also { it.setRegister(0xB2, 0x50, 0x00) }
        assertThrows(IOException::class.java) { Tsl2591Minimal(slow) }
    }

    @Test
    fun readAndFormula() {
        val c = mock()
        counts(c, 1000, 200)
        val chip = Tsl2591Full(c)
        val lux = chip.read()
        assertEquals(ref(1000.0, 200.0, 25.0, 100.0), lux, 1e-9)
        assertEquals(104.448, lux, 1e-3)
        assertEquals(lux, chip.readLux(), 1e-12)
        assertEquals(Pair(1000, 200), chip.readRaw())
        counts(c, 0, 0)
        assertEquals(0.0, chip.read())
        counts(c, 36863, 100)
        val e = assertThrows(Tsl2591Minimal.SaturatedException::class.java) { chip.read() }
        assertEquals(36863, e.ch0)
        counts(c, 1000, 36863)
        assertThrows(Tsl2591Minimal.SaturatedException::class.java) { chip.read() }
        counts(c, 40000, 100)
        chip.setIntegrationTime(Tsl2591Minimal.ATIME_200MS)
        assertTrue(chip.read() > 0)
        counts(c, 65535, 100)
        chip.setIntegrationTime(Tsl2591Minimal.ATIME_600MS)
        assertThrows(Tsl2591Minimal.SaturatedException::class.java) { chip.read() }
        assertEquals(36863, Tsl2591Minimal.saturationCount(0))
        assertEquals(65535, Tsl2591Minimal.saturationCount(5))
        val f = doubleArrayOf(1.0, 25.0, 428.0, 9876.0)
        for (g in 0..3) for (a in 0..5) {
            assertEquals(ref(5000.0, 1200.0, f[g], (a + 1) * 100.0), Tsl2591Minimal.calculateLux(5000, 1200, g shl 4, a), 1e-9)
        }
        assertEquals(104.448, chip.luxFromRaw(1000, 200, Tsl2591Minimal.GAIN_MEDIUM, 0), 1e-3)
        assertThrows(IllegalArgumentException::class.java) { Tsl2591Minimal.calculateLux(1, 0, 0x40, 0) }
        assertThrows(IllegalArgumentException::class.java) { Tsl2591Minimal.calculateLux(1, 0, 0, 6) }
    }

    @Test
    fun gainAndIntegration() {
        val c = mock()
        val chip = Tsl2591Full(c)
        c.writes().clear()
        chip.setGain(Tsl2591Minimal.GAIN_HIGH)
        assertWrites(c, b(0xA1, 0x20), b(0xA0, 0x01), b(0xA0, 0x03))
        assertEquals(Tsl2591Minimal.GAIN_HIGH, chip.getGain())
        assertThrows(IllegalArgumentException::class.java) { chip.setGain(0x15) }
        c.writes().clear()
        chip.setIntegrationTime(Tsl2591Minimal.ATIME_300MS)
        assertArrayEquals(b(0xA1, 0x22), regWrites(c)[0])
        assertEquals(2, chip.getIntegrationTime())
        assertEquals(0.3, chip.integrationTime(), 1e-12)
        assertThrows(IllegalArgumentException::class.java) { chip.setIntegrationTime(6) }
        chip.disable()
        c.writes().clear()
        chip.setGain(Tsl2591Minimal.GAIN_LOW)
        assertWrites(c, b(0xA1, 0x02))
    }

    @Test
    fun autoGain() {
        assertEquals(Tsl2591Minimal.GAIN_HIGH, Tsl2591Full(LightMock(0.5)).autoGain())
        assertEquals(Tsl2591Minimal.GAIN_LOW, Tsl2591Full(LightMock(2000.0)).autoGain())
        assertEquals(Tsl2591Minimal.GAIN_MEDIUM, Tsl2591Full(LightMock(100.0)).autoGain())
        assertEquals(Tsl2591Minimal.GAIN_MAX, Tsl2591Full(LightMock(0.001)).autoGain())
        assertEquals(Tsl2591Minimal.GAIN_LOW, Tsl2591Full(LightMock(1e6)).autoGain())
        assertEquals(Tsl2591Minimal.GAIN_LOW, Tsl2591Full(LightMock(10.0)).autoGain(10, 100))
    }

    @Test
    fun powerStatusThresholds() {
        val c = mock()
        val chip = Tsl2591Full(c)
        c.writes().clear()
        chip.disable()
        chip.enable()
        assertWrites(c, b(0xA0, 0x00), b(0xA0, 0x03))
        assertTrue(chip.dataValid())
        c.setRegister(0xB3, 0x00)
        assertFalse(chip.dataValid())
        c.setRegister(0xB3, 0x31)
        assertEquals(Tsl2591Full.Status(true, true, true), chip.status())
        c.setRegister(0xB3, 0x10)
        assertEquals(Tsl2591Full.Status(false, true, false), chip.status())
        assertEquals(0x50, chip.deviceId())
        chip.setThresholds(0x1234, 0xABCD)
        assertArrayEquals(b(0xA4, 0x34, 0x12, 0xCD, 0xAB), last(c))
        chip.setThresholds(100, 200, true)
        assertArrayEquals(b(0xA8, 100, 0, 200, 0), last(c))
        assertThrows(IllegalArgumentException::class.java) { chip.setThresholds(-1, 10) }
        assertThrows(IllegalArgumentException::class.java) { chip.setThresholds(0, 0x10000) }
        for ((cycles, code) in listOf(3 to 3, 60 to 15, 4 to 3, 12 to 5)) {
            chip.setPersistence(cycles)
            assertArrayEquals(b(0xAC, code), last(c))
        }
        assertThrows(IllegalArgumentException::class.java) { chip.setPersistence(61) }
        chip.setSleepAfterInterrupt(true)
        assertArrayEquals(b(0xA0, 0x43), last(c))
        chip.setSleepAfterInterrupt(false)
        assertArrayEquals(b(0xA0, 0x03), last(c))
    }

    @Test
    fun interrupts() {
        val c = mock()
        val chip = Tsl2591Full(c)
        chip.enableInterrupt(Tsl2591Full.SOURCE_ALS)
        assertArrayEquals(b(0xA0, 0x13), last(c))
        chip.enableInterrupt(Tsl2591Full.SOURCE_NO_PERSIST)
        assertArrayEquals(b(0xA0, 0x93), last(c))
        chip.disable()
        assertArrayEquals(b(0xA0, 0x90), last(c))
        chip.enable()
        chip.disableInterrupt(Tsl2591Full.SOURCE_ALS or Tsl2591Full.SOURCE_NO_PERSIST)
        assertArrayEquals(b(0xA0, 0x03), last(c))
        c.writes().clear()
        chip.forceInterrupt()
        chip.clearInterrupt()
        chip.clearInterrupt(noPersist = true)
        chip.clearInterrupt(both = true)
        assertEquals(4, c.writes().size)
        listOf(0xE4, 0xE6, 0xEA, 0xE7).forEachIndexed { i, cmd -> assertArrayEquals(b(cmd), c.writes()[i]) }
        for ((status, expected, clear) in listOf(Triple(0x01, 0x00, -1), Triple(0x11, 0x10, 0xE6),
                Triple(0x21, 0x20, 0xEA), Triple(0x31, 0x30, 0xE7))) {
            c.setRegister(0xB3, status)
            c.writes().clear()
            assertEquals(expected, chip.pollInterrupt())
            val single = c.writes().filter { it.size == 1 && (it[0].toInt() and 0xFF) >= 0xE0 }
            if (clear < 0) assertTrue(single.isEmpty())
            else {
                assertEquals(1, single.size)
                assertArrayEquals(b(clear), single[0])
            }
        }
        val pin = FakePin()
        val seen = mutableListOf<Int>()
        chip.onInterrupt(pin) { seen.add(it) }
        c.setRegister(0xB3, 0x11)
        pin.handler!!.onEdge()
        c.setRegister(0xB3, 0x01)
        pin.handler!!.onEdge()
        assertEquals(listOf(0x10), seen)
        chip.offInterrupt()
        assertNull(pin.handler)
    }

    @Test
    fun resetReappliesDefaults() {
        val c = mock()
        val chip = Tsl2591Full(c)
        chip.setGain(Tsl2591Minimal.GAIN_MAX)
        chip.enableInterrupt(Tsl2591Full.SOURCE_ALS)
        c.writes().clear()
        c.failNextWrites(1, 0)
        chip.reset()
        val w = regWrites(c)
        assertArrayEquals(b(0xA1, 0x80), w[0])
        assertArrayEquals(b(0xA1, 0x10), w[1])
        assertArrayEquals(b(0xA0, 0x03), w[2])
        assertEquals(Tsl2591Minimal.GAIN_MEDIUM, chip.getGain())
        assertEquals(0, chip.getIntegrationTime())
    }
}
