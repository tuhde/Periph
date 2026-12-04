package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/** MLX90632 error: a timeout waiting for the EEPROM or a new measurement. */
class Mlx90632Exception(message: String) : IOException(message)

/**
 * MLX90632 far-infrared thermometer (Melexis) — minimal interface.
 *
 * Factory-calibrated contactless thermometer: object and sensor (ambient)
 * temperature. Registers are 16-bit big-endian words at 16-bit addresses: the
 * connection must use a register width of 2. Raw RAM words are converted with
 * the EEPROM calibration constants (ambient: second-order polynomial; object:
 * Stefan–Boltzmann equation, three iterations).
 *
 * Construction makes no bus access. [init] waits for the EEPROM copy, reads
 * the calibration constants once and sets `brown_out`; the chip stays in its
 * default continuous medical/standard measurement at the EEPROM refresh rate,
 * emissivity 1.0.
 *
 * @param connection register connection (two register-address bytes) bound to 0x3A or 0x3B
 */
open class Mlx90632Minimal(protected val connection: RegisterConnection) {

    companion object {
        /** Default 7-bit I²C address (ADDR low; 0x3B with ADDR high). */
        const val I2C_ADDR = 0x3A

        internal const val EE_ID0 = 0x2405
        internal const val EE_PRODUCT_CODE = 0x2409
        internal const val EE_P_R = 0x240C
        internal const val EE_KA = 0x242F
        internal const val EE_HA = 0x2481
        internal const val EE_MEAS_1 = 0x24E1
        internal const val EE_MEAS_2 = 0x24E2
        internal const val EE_FIRST = 0x2400
        internal const val EE_LAST = 0x24FF
        internal const val REG_CONTROL = 0x3001
        internal const val REG_I2C_CMD = 0x3005
        internal const val REG_STATUS = 0x3FFF
        internal const val RAM_BASE = 0x4000
        internal const val CMD_RESET = 0x0006
        internal const val CMD_EE_UNLOCK = 0x554C
        internal const val STAT_NEW_DATA = 0x0001
        internal const val STAT_BROWN_OUT = 0x0100
        internal const val STAT_EEPROM_BUSY = 0x0200
        internal const val CTRL_MODE = 0x0006
        internal const val CTRL_SOC = 0x0008
        internal const val CTRL_MEAS = 0x01F0
        internal const val MEAS_EXTENDED = 0x11
        internal const val REFRESH_MASK = 0x0700
        internal const val NEW_DATA_TIMEOUT_MS = 7000L
        internal const val EEPROM_TIMEOUT_MS = 500L
        internal const val POLL_MS = 2L
        internal const val ITERATIONS = 3
        internal const val CHUNK_WORDS = 8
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
    internal var extended = false
    internal var pR = 0.0
    internal var pG = 1.0
    internal var pT = 0.0
    internal var pO = 0.0
    internal var ea = 1.0
    internal var eb = 0.0
    internal var fa = 1.0
    internal var fb = 0.0
    internal var ga = 0.0
    internal var gb = 0.0
    internal var ka = 0.0
    internal var ha = 1.0
    internal var hb = 0.0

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

    internal fun waitEeprom() {
        var waited = 0L
        while (readWord(REG_STATUS) and STAT_EEPROM_BUSY != 0) {
            if (waited >= EEPROM_TIMEOUT_MS) throw Mlx90632Exception("MLX90632 EEPROM busy timeout")
            sleeper(1)
            waited++
        }
    }

    internal fun initDevice() {
        waitEeprom()
        val c = readWords(EE_P_R, EE_KA - EE_P_R + 1)
        fun s32(o: Int, shift: Int) = ((c[o + 1] shl 16) or c[o]) / Math.pow(2.0, shift.toDouble())
        pR = s32(0x00, 8)
        pG = s32(0x02, 20)
        pT = s32(0x04, 44)
        pO = s32(0x06, 8)
        ea = s32(0x18, 16)
        eb = s32(0x1A, 8)
        fa = s32(0x1C, 46)
        fb = s32(0x1E, 36)
        ga = s32(0x20, 36)
        gb = c[0x22].toShort() / 1024.0
        ka = c[0x23].toShort() / 1024.0
        val h = readWords(EE_HA, 2)
        ha = h[0].toShort() / 16384.0
        hb = h[1].toShort() / 1024.0
        val status = readWord(REG_STATUS)
        writeWord(REG_STATUS, (status or STAT_BROWN_OUT) and STAT_NEW_DATA.inv())
        extended = ((readWord(REG_CONTROL) and CTRL_MEAS) shr 4) == MEAS_EXTENDED
    }

    /**
     * Waits for the EEPROM, reads the calibration constants and sets `brown_out`.
     *
     * @throws Mlx90632Exception if the EEPROM stays busy for 500 ms
     * @throws IOException on a bus error
     */
    @Synchronized
    fun init() = initDevice()

    internal fun waitNewData() {
        var waited = 0L
        while (readWord(REG_STATUS) and STAT_NEW_DATA == 0) {
            if (waited >= NEW_DATA_TIMEOUT_MS) throw Mlx90632Exception("MLX90632 new-data timeout")
            sleeper(POLL_MS)
            waited += POLL_MS
        }
    }

    internal fun ram(): IntArray {
        val w = if (extended) readWords(RAM_BASE + 51, 9) else readWords(RAM_BASE + 3, 6)
        return IntArray(w.size) { w[it].toShort().toInt() }
    }

    internal fun clearNewDataInternal() {
        writeWord(REG_STATUS, readWord(REG_STATUS) and STAT_NEW_DATA.inv())
    }

    /** One RAM set: `position` and the RAM words. */
    internal fun acquire(): Pair<Int, IntArray> {
        waitNewData()
        val position = (readWord(REG_STATUS) shr 2) and 0x1F
        val r = ram()
        clearNewDataInternal()
        return Pair(position, r)
    }

    internal fun compute(set: Pair<Int, IntArray>): DoubleArray {
        val (position, r) = set
        val ambRaw = r[2].toDouble()
        val refRaw = r[5].toDouble()
        val s: Double
        val f: Double
        if (extended) {
            s = (r[0] - r[1] - r[3] + r[4]) / 2.0 + r[6] + r[7]
            f = fa / 2
        } else {
            s = if (position == 2) (r[3] + r[4]) / 2.0 else (r[0] + r[1]) / 2.0
            f = fa
        }
        val vrTa = refRaw + gb * (ambRaw / 12)
        val amb = ((ambRaw / 12) / vrTa) * 524288
        val d = amb - pR
        val ambientC = pO + d / pG + pT * d * d
        val vrTo = refRaw + ka * (ambRaw / 12)
        val sto = ((s / 12) / vrTo) * 524288
        val taDut = (amb - eb) / ea + 25
        val taK4 = Math.pow(taDut + 273.15, 4.0)
        var to = 25.0
        repeat(ITERATIONS) {
            val alpha = emissivity * f * ha * (1 + ga * (to - 25) + fb * (taDut - 25))
            to = Math.sqrt(Math.sqrt(sto / alpha + taK4)) - 273.15 - hb
        }
        return doubleArrayOf(to, ambientC)
    }

    /**
     * Reads the object and ambient temperature: waits for `new_data`, reads
     * `cycle_position` and the RAM words, clears `new_data` and converts.
     *
     * @return {objectC, ambientC} in °C
     * @throws Mlx90632Exception if no new data arrives within 7 s
     * @throws IOException on a bus error
     */
    @Synchronized
    fun read(): DoubleArray = compute(acquire())
}
