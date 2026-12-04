package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/**
 * The EEPROM holds the calibration words of datasheet Table 12 and every pixel
 * word of pixel (12, 16); the RAM holds the input data of Table 11. The
 * datasheet prints To = 80.36 °C for pixel (12, 16), but that number uses
 * pix_OS_CP_SP1 = 21.63, an arithmetic slip (its formula gives 25.78); with the
 * pixel's own subpage-0 compensation pixel the same steps give 80.153 °C.
 */
class Mlx90640Test {

    /** MLX90640 model: clearing new_data makes the other subpage available. */
    class WordMock : MockConnection() {
        val words = HashMap<Int, Int>()
        val writes = mutableListOf<Pair<Int, Int>>()
        var autoNewData = true
        var maxRead = 0

        init {
            setAddressWidth(2)
            CAL.forEachIndexed { i, v -> words[0x2410 + i] = v }
            for (p in 0 until 768) { words[0x2440 + p] = PIXEL_WORD; words[0x0400 + p] = 609 }
            words[0x2440 + FAILED] = 0
            words[0x2440 + OUTLIER] = PIXEL_WORD or 1
            for ((a, v) in listOf(0x240C to 0x1901, 0x240F to 0xBE33, 0x800D to 0x1901, 0x8000 to 0x0008,
                0x0700 to 0x4BF2, 0x0708 to 0xFFCA, 0x070A to 0x1881, 0x0720 to 0x06AF, 0x0728 to 0xFFC8, 0x072A to 0xCCC5)) words[a] = v
        }

        fun w(a: Int) = words.getOrDefault(a, 0)
        fun ram() = IntArray(832) { w(0x0400 + it).toShort().toInt() }

        override fun write(d: ByteArray) {
            if (d.size != 4) return
            val reg = ((d[0].toInt() and 0xFF) shl 8) or (d[1].toInt() and 0xFF)
            val v = ((d[2].toInt() and 0xFF) shl 8) or (d[3].toInt() and 0xFF)
            writes.add(reg to v)
            if (reg == 0x8000) {
                val old = w(0x8000)
                if (v and 8 == 0 && old and 8 != 0) words[0x8000] = ((old xor 1) and 7) or (if (autoNewData) 8 else 0)
                return
            }
            words[reg] = v
        }

        override fun writeRead(d: ByteArray, n: Int): ByteArray {
            maxRead = maxOf(maxRead, n)
            val reg = ((d[0].toInt() and 0xFF) shl 8) or (d[1].toInt() and 0xFF)
            val out = ByteArray(n)
            for (i in 0 until n / 2) {
                val v = w(reg + i)
                out[2 * i] = (v shr 8).toByte()
                out[2 * i + 1] = v.toByte()
            }
            return out
        }
    }

    companion object {
        val CAL = intArrayOf(0x4210, 0xFFBB, 0x0202, 0xF202, 0xF2F2, 0xE2E2, 0xD1E1, 0xB1D1,
            0xF10F, 0xF00F, 0xE0EF, 0xE0EF, 0xE1E1, 0xF3F2, 0xF404, 0xE504,
            0x79A6, 0x2F44, 0xFFDD, 0x2210, 0x3333, 0x2233, 0xEF01, 0x9ACC,
            0xEEDC, 0x10FF, 0x2221, 0x3333, 0x2333, 0x0112, 0xEEFF, 0xBBDD,
            0x18EF, 0x2FF1, 0x5952, 0x9D68, 0x5454, 0x0994, 0x6956, 0x5354,
            0x2363, 0xE446, 0xFBB5, 0x044B, 0xF020, 0x9797, 0x9797, 0x2889)
        const val PIXEL_WORD = 0x08A0
        const val FAILED = 5
        const val OUTLIER = 100
        const val EXAMPLE = 11 * 32 + 15
        const val EXAMPLE_TO = 80.153

        fun full(c: WordMock) = Mlx90640Full(c).also { it.sleeper = { }; it.init() }
        fun valid(v: DoubleArray) = v.count { !it.isNaN() }
    }

    @Test
    fun calibrationAndWorkedExample() {
        val c = WordMock()
        val m = Mlx90640Minimal(c).also { it.sleeper = { } }
        assertEquals(0, c.maxRead)
        m.init()
        assertTrue(c.maxRead <= 64 && c.writes.isEmpty())
        val (vdd, ta) = m.vddTa(c.ram(), 0x1901)
        assertEquals(3.3186237, vdd, 1e-6)
        assertEquals(39.184, ta, 1e-3)
        assertEquals(-3168.0, m.kVdd)
        assertEquals(-13056.0, m.vdd25)
        assertEquals(42.25, m.ktPtat)
        assertEquals(12273.0, m.vPtat25)
        assertEquals(9.0, m.alphaPtat)
        val pp = m.pixelParams(EXAMPLE)
        assertEquals(-75.0, pp[0])
        assertEquals(1.26223312690854e-07, pp[1], 1e-15)
        assertEquals(0.005126953125, pp[2])
        assertEquals(0.5, pp[3])
        assertEquals(6383.0, m.gainEe)
        assertEquals(1.0, m.tgc)
        assertEquals(-0.001953125, m.ksTa)
        assertEquals(2, m.resEe)
        assertArrayEquals(doubleArrayOf(-40.0, 0.0, 160.0, 320.0), m.ct)
        assertEquals(-0.00080108642578125, m.ksTo[1], 1e-12)
        assertArrayEquals(doubleArrayOf(-75.0, -77.0), m.offsetCp)
        assertEquals(4.07453626394272e-09, m.alphaCp[0], 1e-18)
        assertEquals(3.85171006200835e-09, m.alphaCp[1], 1e-18)
        assertEquals(0.00457763671875, m.ktaCp)
        assertEquals(0.5, m.kvCp)
        assertArrayEquals(doubleArrayOf(1.25, 3.0, 0.125), m.ilChess)
        assertTrue(m.calChess)

        val frame = m.readFrame()
        assertEquals(768, frame.size)
        assertEquals(EXAMPLE_TO, frame[EXAMPLE], 0.01)
        assertTrue(frame[FAILED].isNaN())
        assertEquals(767, valid(frame))
        assertEquals(2, c.writes.count { it.first == 0x8000 && it.second and 8 == 0 })
        assertTrue(c.maxRead <= 64)
        assertEquals(39.184, m.readAmbient(), 1e-3)
        c.autoNewData = false
        c.words[0x8000] = 0
        assertThrows(Mlx90640Exception::class.java) { m.readFrame() }
    }

    @Test
    fun subpagesPixelRaw() {
        val c = WordMock()
        val f = full(c)
        var s = f.readSubpage()
        assertEquals(0, s.subpage)
        assertTrue(s.values[EXAMPLE - 1].isNaN())
        assertEquals(EXAMPLE_TO, s.values[EXAMPLE], 0.01)
        s = f.readSubpage()
        assertEquals(1, s.subpage)
        assertFalse(s.values[EXAMPLE - 1].isNaN())
        assertTrue(s.values[EXAMPLE].isNaN())
        assertEquals(EXAMPLE_TO, f.readPixel(11, 15), 0.01)
        assertThrows(IllegalArgumentException::class.java) { f.readPixel(24, 0) }
        val raw = f.readRaw()
        assertEquals(832, raw.size)
        assertEquals(-13115, raw[810])
        assertEquals(609, raw[367])

        c.words[0x8000] = 0x0009
        assertTrue(f.dataReady())
        f.clearDataReady()
        assertEquals(0x8000 to 0x0001, c.writes.last())
        c.words[0x8000] = 0
        assertFalse(f.dataReady())
    }

    @Test
    fun controlRegister() {
        val c = WordMock()
        val f = full(c)
        f.setRefreshRate(4.0)
        assertEquals(0x1981, c.w(0x800D))
        assertEquals(4.0, f.getRefreshRate())
        assertThrows(IllegalArgumentException::class.java) { f.setRefreshRate(3.0) }
        f.setRefreshRate(2.0)
        f.setResolution(16)
        assertEquals(0x1101, c.w(0x800D))
        assertEquals(16, f.getResolution())
        assertEquals((4.0 * -13115 + 13056) / -3168 + 3.3, f.vddTa(c.ram(), 0x1101).first, 1e-9)
        assertThrows(IllegalArgumentException::class.java) { f.setResolution(20) }
        f.setResolution(18)
        f.setChessMode(false)
        assertEquals(0x0901, c.w(0x800D))
        f.setChessMode(true)
        f.setSubpageMode(Mlx90640Full.SubpageMode.SUBPAGE1)
        assertEquals(0x1919, c.w(0x800D))
        f.setSubpageMode(Mlx90640Full.SubpageMode.SUBPAGE0)
        assertEquals(0x1909, c.w(0x800D))
        f.setSubpageMode(Mlx90640Full.SubpageMode.ALTERNATE)
        assertEquals(0x1901, c.w(0x800D))
        c.words[0x8000] = 0
        f.stepMeasurement()
        assertEquals(0x8000 to 0x0020, c.writes.last())
    }

    @Test
    fun emissivityReflectedBadPixels() {
        val c = WordMock()
        val f = full(c)
        assertThrows(IllegalArgumentException::class.java) { f.setEmissivity(0.05) }
        assertThrows(IllegalArgumentException::class.java) { f.setEmissivity(1.1) }
        f.setEmissivity(0.95)
        assertEquals(0.95, f.getEmissivity())
        c.words[0x8000] = 0x0008
        assertTrue(f.readSubpage().values[EXAMPLE] > EXAMPLE_TO + 0.5)
        f.setEmissivity(0.9)
        f.setReflectedTemperature(60.0)
        c.words[0x8000] = 0x0008
        val hot = f.readSubpage().values[EXAMPLE]
        f.setReflectedTemperature(null)
        c.words[0x8000] = 0x0008
        assertTrue(hot < f.readSubpage().values[EXAMPLE])
        f.setEmissivity(1.0)

        assertEquals(listOf(FAILED, OUTLIER), f.badPixels())
        c.words[0x8000] = 0x0008
        val plain = f.readFrame()
        f.correctBadPixels(true)
        c.words[0x8000] = 0x0008
        val fixed = f.readFrame()
        assertEquals((plain[FAILED - 1] + plain[FAILED + 1] + plain[FAILED + 32]) / 3, fixed[FAILED], 1e-9)
        assertFalse(plain[OUTLIER].isNaN())
        assertEquals((plain[OUTLIER - 32] + plain[OUTLIER + 32] + plain[OUTLIER - 1] + plain[OUTLIER + 1]) / 4, fixed[OUTLIER], 1e-9)
    }

    @Test
    fun addressAndRegisters() {
        val c = WordMock()
        val f = full(c)
        assertThrows(IllegalStateException::class.java) { f.setI2cAddress(0x34) }
        assertThrows(IllegalArgumentException::class.java) { f.setI2cAddress(0x80, true) }
        c.writes.clear()
        f.setI2cAddress(0x34, true)
        assertEquals(listOf(0x240F to 0x0000, 0x240F to 0xBE34), c.writes)
        assertEquals(0x1901, f.readRegister(0x800D))
        f.writeRegister(0x800D, 0x1981)
        assertEquals(0x1981, c.w(0x800D))
        assertThrows(IllegalArgumentException::class.java) { f.writeRegister(0x2410, 0) }
        assertThrows(IllegalArgumentException::class.java) { f.writeRegister(0x800D, 0x10000) }
    }
}
