package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/** MLX90640 error: no subpage within three refresh periods. */
class Mlx90640Exception(message: String) : IOException(message)

/**
 * MLX90640 32 × 24 far-infrared thermal array (Melexis) — minimal interface.
 *
 * Factory-calibrated 768-pixel thermal camera. The chip measures two
 * chess-pattern subpages alternately; the driver reads the raw RAM words and
 * computes every pixel temperature from the EEPROM calibration data
 * (datasheet section 11). Registers are 16-bit big-endian words at 16-bit
 * addresses: the connection must use a register width of 2.
 *
 * The calculation is a port of the Melexis reference library mlx90640-library
 * (https://github.com/melexis/mlx90640-library, Apache License 2.0,
 * functions/MLX90640_API.c at commit f6be7ca), checked against the worked
 * example of datasheet section 11.2. Where the two differ the driver follows
 * the datasheet formulas: emissivity before the gradient (TGC) compensation,
 * the compensation pixel chosen by the pixel pattern, and the range-specific
 * recalculation only outside 0 °C…CT3. The 832 EEPROM words are cached and the
 * per-pixel parameters derived from them on the fly.
 *
 * Construction makes no bus access. [init] waits the start-up time (80 ms plus
 * one refresh period) and reads the EEPROM; the chip stays at its EEPROM
 * defaults (chess pattern, 2 Hz per subpage, 18-bit ADC); emissivity 1.0,
 * reflected temperature Ta − 8 °C.
 *
 * @param connection register connection (two register-address bytes), default address 0x33
 */
open class Mlx90640Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Default 7-bit I²C address (programmable in EEPROM 0x240F). */
        const val I2C_ADDR = 0x33
        /** Pixels in a frame (24 rows × 32 columns). */
        const val PIXELS = 768
        /** RAM words (pixels plus auxiliary data). */
        const val RAM_WORDS = 832

        internal const val RAM_BASE = 0x0400
        internal const val EE_BASE = 0x2400
        internal const val EE_LAST = 0x273F
        internal const val EE_WORDS = 832
        internal const val EE_I2C_ADDRESS = 0x240F
        internal const val REG_STATUS = 0x8000
        internal const val REG_CONTROL1 = 0x800D
        internal const val STAT_START = 0x0020
        internal const val STAT_NEW_DATA = 0x0008
        internal const val STAT_SUBPAGE = 0x0007
        internal const val CTRL_CHESS = 0x1000
        internal const val CTRL_RES_MASK = 0x0C00
        internal const val CTRL_RATE_MASK = 0x0380
        internal const val CTRL_SELECT_MASK = 0x0070
        internal const val CTRL_REPEAT = 0x0008
        internal const val CTRL_SUBPAGES = 0x0001
        internal const val ROWS = 24
        internal const val COLUMNS = 32
        internal const val CHUNK_WORDS = 32
        internal const val POLL_MS = 5L
        internal const val STARTUP_MS = 80L
        internal const val EEPROM_WRITE_MS = 5L
        internal const val TA_SHIFT = 8.0

        /** Two's complement of the low [bits] bits of [value]. */
        internal fun sbits(value: Int, bits: Int): Int {
            val v = value and ((1 shl bits) - 1)
            return if (v >= 1 shl (bits - 1)) v - (1 shl bits) else v
        }

        private fun pow2(n: Int) = Math.pow(2.0, n.toDouble())
        private fun root4(x: Double) = if (x >= 0) Math.sqrt(Math.sqrt(x)) else Double.NaN
    }

    /** Waits the given milliseconds (replaceable in tests). */
    internal var sleeper: (Long) -> Unit = { ms ->
        if (ms > 0) {
            try {
                Thread.sleep(ms)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("interrupted", e)
            }
        }
    }

    internal var emissivity = 1.0
    /** Reflected temperature in °C, or null for Ta − 8 °C. */
    internal var tr: Double? = null
    internal var correct = false
    internal var frame: DoubleArray? = null
    internal var ee = IntArray(EE_WORDS)

    internal var kVdd = 1.0
    internal var vdd25 = 0.0
    internal var kvPtat = 0.0
    internal var ktPtat = 1.0
    internal var vPtat25 = 0.0
    internal var alphaPtat = 8.0
    internal var gainEe = 1.0
    internal var tgc = 0.0
    internal var ksTa = 0.0
    internal var resEe = 2
    internal var ct = DoubleArray(4)
    internal var ksTo = DoubleArray(4)
    internal var alphaCorr = DoubleArray(4)
    internal var alphaCp = DoubleArray(2)
    internal var offsetCp = DoubleArray(2)
    internal var ktaCp = 0.0
    internal var kvCp = 0.0
    internal var calChess = true
    internal var ilChess = DoubleArray(3)
    internal val occRow = IntArray(ROWS)
    internal val occCol = IntArray(COLUMNS)
    internal val accRow = IntArray(ROWS)
    internal val accCol = IntArray(COLUMNS)
    internal var occScales = IntArray(3)
    internal var accScales = IntArray(3)
    internal var offsetRef = 0.0
    internal var alphaRef = 0.0
    internal var alphaDiv = 1.0
    internal var ktaScale1 = 1.0
    internal var ktaScale2 = 1.0
    internal var kvScale = 1.0
    internal var ktaRc = DoubleArray(4)
    internal var kvT = DoubleArray(4)

    internal fun readWords(address: Int, count: Int): IntArray {
        val words = IntArray(count)
        var done = 0
        while (done < count) {
            val n = minOf(CHUNK_WORDS, count - done)
            val b = connection.read(address + done, 2 * n)
            for (i in 0 until n) words[done + i] = ((b[2 * i].toInt() and 0xFF) shl 8) or (b[2 * i + 1].toInt() and 0xFF)
            done += n
        }
        return words
    }

    internal fun readWord(address: Int): Int = readWords(address, 1)[0]

    internal fun writeWord(address: Int, value: Int) {
        connection.write(address, byteArrayOf((value shr 8).toByte(), value.toByte()))
    }

    internal fun periodMs(): Long = 2000L shr ((readWord(REG_CONTROL1) and CTRL_RATE_MASK) shr 7)

    /**
     * Waits the start-up time (80 ms plus one refresh period), reads the whole
     * EEPROM (832 words) and restores the calibration parameters.
     */
    @Synchronized
    fun init() {
        sleeper(STARTUP_MS + periodMs())
        ee = readWords(EE_BASE, EE_WORDS)
        extract()
    }

    /** Restores the common calibration parameters (datasheet 11.1). */
    internal fun extract() {
        val e = ee
        kVdd = (sbits(e[0x33] shr 8, 8) * 32).toDouble()
        vdd25 = (((e[0x33] and 0xFF) - 256) * 32 - 8192).toDouble()
        kvPtat = sbits(e[0x32] shr 10, 6) / 4096.0
        ktPtat = sbits(e[0x32], 10) / 8.0
        vPtat25 = e[0x31].toShort().toDouble()
        alphaPtat = (e[0x10] shr 12) / 4.0 + 8
        gainEe = e[0x30].toShort().toDouble()
        tgc = sbits(e[0x3C], 8) / 32.0
        resEe = (e[0x38] shr 12) and 0x3
        ksTa = sbits(e[0x3C] shr 8, 8) / 8192.0
        val step = (((e[0x3F] shr 12) and 0x3) * 10).toDouble()
        val ct3 = ((e[0x3F] shr 4) and 0xF) * step
        val ct4 = ct3 + ((e[0x3F] shr 8) and 0xF) * step
        ct = doubleArrayOf(-40.0, 0.0, ct3, ct4)
        val scale = pow2((e[0x3F] and 0xF) + 8)
        ksTo = doubleArrayOf(sbits(e[0x3D], 8) / scale, sbits(e[0x3D] shr 8, 8) / scale,
            sbits(e[0x3E], 8) / scale, sbits(e[0x3E] shr 8, 8) / scale)
        alphaCorr = doubleArrayOf(1 / (1 + ksTo[0] * 40), 1.0, 1 + ksTo[1] * ct3,
            (1 + ksTo[1] * ct3) * (1 + ksTo[2] * (ct4 - ct3)))
        val a0 = sbits(e[0x39], 10) / pow2((e[0x20] shr 12) + 27)
        alphaCp = doubleArrayOf(a0, a0 * (1 + sbits(e[0x39] shr 10, 6) / 128.0))
        val off0 = sbits(e[0x3A], 10).toDouble()
        offsetCp = doubleArrayOf(off0, off0 + sbits(e[0x3A] shr 10, 6))
        val kta1 = ((e[0x38] shr 4) and 0xF) + 8
        val kvs = (e[0x38] shr 8) and 0xF
        ktaCp = sbits(e[0x3B], 8) / pow2(kta1)
        kvCp = sbits(e[0x3B] shr 8, 8) / pow2(kvs)
        calChess = (e[0x0A] and 0x0800) == 0
        ilChess = doubleArrayOf(sbits(e[0x35], 6) / 16.0, sbits(e[0x35] shr 6, 5) / 2.0, sbits(e[0x35] shr 11, 5) / 8.0)
        fun nib(base: Int, i: Int) = sbits(e[base + (i shr 2)] shr (4 * (i % 4)), 4)
        for (i in 0 until ROWS) {
            occRow[i] = nib(0x12, i)
            accRow[i] = nib(0x22, i)
        }
        for (j in 0 until COLUMNS) {
            occCol[j] = nib(0x18, j)
            accCol[j] = nib(0x28, j)
        }
        occScales = intArrayOf((e[0x10] shr 8) and 0xF, (e[0x10] shr 4) and 0xF, e[0x10] and 0xF)
        accScales = intArrayOf((e[0x20] shr 8) and 0xF, (e[0x20] shr 4) and 0xF, e[0x20] and 0xF)
        offsetRef = e[0x11].toShort().toDouble()
        alphaRef = e[0x21].toDouble()
        alphaDiv = pow2((e[0x20] shr 12) + 30)
        ktaRc = doubleArrayOf(sbits(e[0x36] shr 8, 8).toDouble(), sbits(e[0x37] shr 8, 8).toDouble(),
            sbits(e[0x36], 8).toDouble(), sbits(e[0x37], 8).toDouble())
        ktaScale1 = pow2(kta1)
        ktaScale2 = pow2(e[0x38] and 0xF)
        kvT = doubleArrayOf(sbits(e[0x34] shr 12, 4).toDouble(), sbits(e[0x34] shr 4, 4).toDouble(),
            sbits(e[0x34] shr 8, 4).toDouble(), sbits(e[0x34], 4).toDouble())
        kvScale = pow2(kvs)
    }

    /** Offset, alpha, Kta and Kv of pixel index [p] (datasheet 11.1.3–11.1.6). */
    internal fun pixelParams(p: Int): DoubleArray {
        val w = ee[0x40 + p]
        val i = p / COLUMNS
        val j = p % COLUMNS
        val offset = offsetRef + occRow[i] * pow2(occScales[0]) + occCol[j] * pow2(occScales[1]) +
            sbits(w shr 10, 6) * pow2(occScales[2])
        val alpha = (alphaRef + accRow[i] * pow2(accScales[0]) + accCol[j] * pow2(accScales[1]) +
            sbits(w shr 4, 6) * pow2(accScales[2])) / alphaDiv
        val split = 2 * (i % 2) + (j % 2)
        val kta = (ktaRc[split] + sbits(w shr 1, 3) * ktaScale2) / ktaScale1
        val kv = kvT[split] / kvScale
        return doubleArrayOf(offset, alpha, kta, kv)
    }

    internal fun waitNewData(): Int {
        val timeout = 3 * periodMs() + 100
        var waited = 0L
        while (true) {
            val status = readWord(REG_STATUS)
            if (status and STAT_NEW_DATA != 0) return status
            if (waited >= timeout) throw Mlx90640Exception("MLX90640 new-data timeout")
            sleeper(POLL_MS)
            waited += POLL_MS
        }
    }

    internal fun clearNewData() {
        writeWord(REG_STATUS, readWord(REG_STATUS) and (STAT_NEW_DATA or STAT_START).inv() and 0xFFFF)
    }

    internal fun readRam(): IntArray = readWords(RAM_BASE, RAM_WORDS).map { it.toShort().toInt() }.toIntArray()

    /** Waits for a subpage, reads RAM and control register 1, clears new_data: (subpage, ram, control). */
    internal fun acquire(): Triple<Int, IntArray, Int> {
        val status = waitNewData()
        val ram = readRam()
        clearNewData()
        val control = readWord(REG_CONTROL1)
        return Triple(status and STAT_SUBPAGE, ram, control)
    }

    /** (vdd, ta) from the auxiliary RAM words. */
    internal fun vddTa(ram: IntArray, control: Int): Pair<Double, Double> {
        val resCorr = pow2(resEe) / pow2((control and CTRL_RES_MASK) shr 10)
        val vdd = (resCorr * ram[810] - vdd25) / kVdd + 3.3
        val ptat = ram[800].toDouble()
        val ptatArt = (ptat / (ptat * alphaPtat + ram[768])) * 262144
        val ta = (ptatArt / (1 + kvPtat * (vdd - 3.3)) - vPtat25) / ktPtat + 25
        return vdd to ta
    }

    /** Computes To of the pixels measured in [subpage] into [out] (datasheet 11.2.2); returns Ta. */
    internal fun compute(subpage: Int, ram: IntArray, control: Int, out: DoubleArray): Double {
        val (vdd, ta) = vddTa(ram, control)
        val dta = ta - 25
        val dvdd = vdd - 3.3
        val gain = gainEe / ram[778]
        val chess = control and CTRL_CHESS != 0
        val sameMode = chess == calChess
        val cpScale = (1 + ktaCp * dta) * (1 + kvCp * dvdd)
        val cp = doubleArrayOf(ram[776] * gain - offsetCp[0] * cpScale,
            ram[808] * gain - (offsetCp[1] + if (sameMode) 0.0 else ilChess[0]) * cpScale)
        val trc = tr ?: (ta - TA_SHIFT)
        val ta4 = Math.pow(ta + 273.15, 4.0)
        val tr4 = Math.pow(trc + 273.15, 4.0)
        val taTr = tr4 - (tr4 - ta4) / emissivity
        val ks = 1 + ksTa * dta
        val ks2 = ksTo[1]
        for (p in 0 until PIXELS) {
            val il = (p / COLUMNS) % 2
            val pattern = if (chess) il xor (p % 2) else il
            if (pattern != subpage) continue
            if (ee[0x40 + p] == 0) {
                out[p] = Double.NaN
                continue
            }
            val pp = pixelParams(p)
            var ir = ram[p] * gain - pp[0] * (1 + pp[2] * dta) * (1 + pp[3] * dvdd)
            if (!sameMode) {
                val conv = ((p + 2) / 4 - (p + 3) / 4 + (p + 1) / 4 - p / 4) * (1 - 2 * il)
                ir += ilChess[2] * (2 * il - 1) - ilChess[1] * conv
            }
            ir = ir / emissivity - tgc * cp[pattern]
            val a = (pp[1] - tgc * alphaCp[pattern]) * ks
            val sx = ks2 * root4(a * a * a * ir + a * a * a * a * taTr)
            var to = root4(ir / (a * (1 - ks2 * 273.15) + sx) + taTr) - 273.15
            if (to < 0 || to >= ct[2]) {
                val r = if (to < 0) 0 else if (to < ct[3]) 2 else 3
                to = root4(ir / (a * alphaCorr[r] * (1 + ksTo[r] * (to - ct[r]))) + taTr) - 273.15
            }
            out[p] = to
        }
        return ta
    }

    internal fun isBad(p: Int): Boolean {
        val w = ee[0x40 + p]
        return w == 0 || (w and 1) == 1
    }

    internal fun correctFrame(input: DoubleArray): DoubleArray {
        val fixed = input.copyOf()
        for (p in 0 until PIXELS) {
            if (!isBad(p)) continue
            val i = p / COLUMNS
            val j = p % COLUMNS
            var sum = 0.0
            var n = 0
            for ((di, dj) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) {
                val r = i + di
                val c = j + dj
                if (r < 0 || r >= ROWS || c < 0 || c >= COLUMNS) continue
                val q = r * COLUMNS + c
                if (isBad(q) || input[q].isNaN()) continue
                sum += input[q]
                n++
            }
            fixed[p] = if (n > 0) sum / n else Double.NaN
        }
        return fixed
    }

    /**
     * Reads a complete thermal image: waits for two subpages (clearing
     * new_data after each) and computes every pixel.
     *
     * @return 768 temperatures in °C, row-major (24 rows × 32 columns); failed
     *         pixels (EEPROM word 0x0000) are NaN
     * @throws Mlx90640Exception if no subpage arrives within three refresh periods
     */
    @Synchronized
    fun readFrame(): DoubleArray {
        var out = DoubleArray(PIXELS) { Double.NaN }
        repeat(2) {
            val (subpage, ram, control) = acquire()
            compute(subpage, ram, control, out)
        }
        if (correct) out = correctFrame(out)
        frame = out
        return out.copyOf()
    }

    /**
     * Reads the ambient (sensor) temperature from a new subpage.
     *
     * @return Ta in °C
     * @throws Mlx90640Exception if no subpage arrives within three refresh periods
     */
    @Synchronized
    fun readAmbient(): Double {
        val (_, ram, control) = acquire()
        return vddTa(ram, control).second
    }
}
