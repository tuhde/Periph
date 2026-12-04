package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.MockConnection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class Mlx90632Test {

    /** MLX90632 model: 16-bit words at 16-bit addresses, status/control side effects, EEPROM unlock. */
    class WordMock : MockConnection() {
        val words = HashMap<Int, Int>()
        val eeWrites = mutableListOf<Pair<Int, Int>>()
        var unlocked = false
        var violation = false
        var autoNewData = true
        var resets = 0
        var socCount = 0

        init {
            setAddressWidth(2)
            for ((a, v) in listOf(0x240C to 0x00587F5B, 0x240E to 0x04A10289, 0x2410 to -432392, 0x2412 to 0x1E0F,
                0x2424 to 4859535, 0x2426 to 5686508, 0x2428 to 53855361, 0x242A to 42874149, 0x242C to -14556410)) s32(a, v)
            for ((a, v) in listOf(0x242E to 9728, 0x242F to 10752, 0x2481 to 16384, 0x2482 to 0, 0x2405 to 0x1111,
                0x2406 to 0x2222, 0x2407 to 0x3333, 0x2409 to 0x0105, 0x24E1 to 0x820D, 0x24E2 to 0x821D,
                0x3001 to 0x0006, 0x3FFF to 0)) words[a] = v
        }

        fun s32(a: Int, v: Int) { words[a] = v and 0xFFFF; words[a + 1] = (v ushr 16) and 0xFFFF }
        fun w(a: Int) = words.getOrDefault(a, 0)
        fun setRam(n: Int, vararg vals: Int) { vals.forEachIndexed { i, v -> words[0x4000 + n - 1 + i] = v and 0xFFFF } }
        fun setStatus(pos: Int) { words[0x3FFF] = (w(0x3FFF) and 0x7C.inv()) or 1 or (pos shl 2) }

        override fun write(d: ByteArray) {
            if (d.size != 4) return
            val reg = ((d[0].toInt() and 0xFF) shl 8) or (d[1].toInt() and 0xFF)
            var v = ((d[2].toInt() and 0xFF) shl 8) or (d[3].toInt() and 0xFF)
            if (reg == 0x3005) {
                if (v == 0x0006) { resets++; words[0x3001] = 0x0006; words[0x3FFF] = w(0x3FFF) and 0x0100.inv() }
                else if (v == 0x554C) unlocked = true
                return
            }
            if (reg in 0x2400..0x24FF) {
                if (!unlocked || (w(0x3001) and 6) != 0) violation = true
                unlocked = false
                eeWrites.add(reg to v)
            } else if (reg == 0x3001 && (v and 0x0008) != 0) {
                socCount++
                v = v and 0x0008.inv()
                if (autoNewData) words[0x3FFF] = w(0x3FFF) or 1
            }
            words[reg] = v
        }

        override fun writeRead(d: ByteArray, n: Int): ByteArray {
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
        const val RAM6 = 19874
        const val RAM9 = 23030
        val FA = 53855361 / Math.pow(2.0, 46.0)

        fun pre(num: Double, amb: Double, ref: Double, k: Double) = ((num / 12) / (ref + k * amb / 12)) * 524288
        fun amb() = pre(RAM6.toDouble(), RAM6.toDouble(), RAM9.toDouble(), 9.5)
        fun taExp(): Double {
            val d = amb() - 0x00587F5B / 256.0
            return 0x1E0F / 256.0 + d / (0x04A10289 / 1048576.0) + (-432392 / Math.pow(2.0, 44.0)) * d * d
        }
        fun rawS(to: Double, eps: Double, fa: Double): Double {
            val taDut = (amb() - 5686508 / 256.0) / (4859535 / 65536.0) + 25
            val alpha = eps * fa * (1 + (-14556410 / Math.pow(2.0, 36.0)) * (to - 25) + (42874149 / Math.pow(2.0, 36.0)) * (taDut - 25))
            val sto = alpha * (Math.pow(to + 273.15, 4.0) - Math.pow(taDut + 273.15, 4.0))
            return sto / 524288 * 12 * (RAM9 + 10.5 * RAM6 / 12)
        }
        fun full(c: WordMock) = Mlx90632Full(c).also { it.sleeper = { } }
        fun minimal(c: WordMock) = Mlx90632Minimal(c).also { it.sleeper = { } }
    }

    @Test
    fun workedExample() {
        assertEquals(24086.738, pre(22500.0, 22500.0, 23000.0, 9.5), 0.001)
        val c = WordMock()
        c.s32(0x240C, 0); c.s32(0x240E, 1 shl 20); c.s32(0x2410, 0); c.s32(0x2412, 0)
        c.setRam(4, 0, 0, 22500, 0, 0, 23000)
        val m = minimal(c)
        m.init()
        c.setStatus(1)
        assertEquals(24086.738, m.read()[1], 0.001)
    }

    @Test
    fun minimalReadAndTimeouts() {
        val c = WordMock()
        c.words[0x3FFF] = 1
        val m = minimal(c)
        m.init()
        assertTrue((c.w(0x3FFF) and 0x0100) != 0 && (c.w(0x3FFF) and 1) == 0)
        assertEquals(-432392 / Math.pow(2.0, 44.0), m.pT, 1e-20)
        assertEquals(9.5, m.gb)
        assertEquals(10.5, m.ka)
        val s1 = rawS(36.6, 1.0, FA).toInt()
        val s2 = rawS(60.0, 1.0, FA).toInt()
        c.setRam(4, s1, s1 + 1, RAM6, s2, s2 + 1, RAM9)
        c.setStatus(1)
        val r = m.read()
        assertEquals(36.6, r[0], 0.02)
        assertEquals(taExp(), r[1], 1e-9)
        assertEquals(0, c.w(0x3FFF) and 1)
        c.setStatus(2)
        assertEquals(60.0, m.read()[0], 0.02)
        c.autoNewData = false
        assertThrows(Mlx90632Exception::class.java) { m.read() }

        val b = WordMock()
        b.words[0x3FFF] = 0x0200
        assertThrows(Mlx90632Exception::class.java) { minimal(b).init() }
    }

    @Test
    fun fullApi() {
        val c = WordMock()
        val f = full(c)
        f.init()
        val s1 = rawS(36.6, 1.0, FA).toInt()
        c.setRam(4, s1, s1 + 1, RAM6, s1, s1 + 1, RAM9)
        c.setStatus(1)
        assertEquals(36.6, f.readObject(), 0.02)
        c.setStatus(1)
        assertEquals(taExp(), f.readAmbient(), 1e-9)
        assertArrayEquals(intArrayOf(s1, s1 + 1, RAM6, s1, s1 + 1, RAM9), f.readRaw())
        c.setRam(4, -5)
        assertEquals(-5, f.readRaw()[0])
        c.setStatus(2)
        assertTrue(f.newData())
        assertEquals(2, f.cyclePosition())
        f.clearNewData()
        assertFalse(f.newData())

        assertThrows(IllegalArgumentException::class.java) { f.setEmissivity(0.05) }
        f.setEmissivity(0.95)
        val se = rawS(36.6, 0.95, FA).toInt()
        c.setRam(4, se, se, RAM6, se, se, RAM9)
        c.setStatus(1)
        assertEquals(36.6, f.readObject(), 0.03)
        assertEquals(0.95, f.getEmissivity())
        f.setEmissivity(1.0)

        for ((mode, bits) in Mlx90632Full.Mode.values().zip(listOf(0, 2, 4, 6))) {
            f.setMode(mode)
            assertEquals(bits, c.w(0x3001) and 6)
        }

        f.setMode(Mlx90632Full.Mode.STEP)
        c.setRam(4, s1, s1 + 1, RAM6, s1, s1 + 1, RAM9)
        c.socCount = 0
        var r = f.measureOnce()
        assertEquals(2, c.socCount)
        assertEquals(36.6, r[0], 0.02)
        assertEquals(4, c.w(0x3001) and 6)

        f.setMode(Mlx90632Full.Mode.CONTINUOUS)
        c.resets = 0
        f.setMeasurementType(true)
        assertEquals(1, c.resets)
        assertEquals(0x11, (c.w(0x3001) shr 4) and 0x1F)
        assertEquals(6, c.w(0x3001) and 6)
        val sx = rawS(36.6, 1.0, FA / 2)
        val half = (sx / 2).toInt()
        c.setRam(52, 200, 100, RAM6, 50, 150, RAM9, half, sx.toInt() - half - 100, 0)
        c.words[0x3FFF] = c.w(0x3FFF) or 1
        r = f.read()
        assertEquals(36.6, r[0], 0.02)
        assertEquals(taExp(), r[1], 1e-9)
        assertEquals(9, f.readRaw().size)
        f.setMeasurementType(false)
        assertEquals(6, f.readRaw().size)

        assertEquals(2.0, f.getRefreshRate())
        assertThrows(IllegalStateException::class.java) { f.setRefreshRate(8.0) }
        assertTrue(c.eeWrites.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { f.setRefreshRate(3.0, true) }
        f.setRefreshRate(8.0, true)
        assertEquals(listOf(0x24E1 to 0, 0x24E1 to 0x840D, 0x24E2 to 0, 0x24E2 to 0x841D), c.eeWrites)
        assertFalse(c.violation)
        assertEquals(8.0, f.getRefreshRate())
        c.eeWrites.clear()
        f.setRefreshRate(8.0, true)
        assertTrue(c.eeWrites.isEmpty())

        assertEquals(0x0105, f.productCode())
        assertArrayEquals(intArrayOf(0x1111, 0x2222, 0x3333), f.chipId())
        c.resets = 0
        c.words[0x3001] = 0x0116
        f.softReset()
        assertEquals(1, c.resets)
        assertEquals(0x0006, c.w(0x3001))
        assertEquals(0x0105, f.readRegister(0x2409))
        assertThrows(IllegalArgumentException::class.java) { f.writeRegister(0x24C0, 1) }
        f.writeRegister(0x25C0, 0x1234)
        assertEquals(0x1234, c.w(0x25C0))
    }
}
