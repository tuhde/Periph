package it.uhde.periph.chips.imu

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection
import java.io.IOException
import java.util.function.IntConsumer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * LSM6DSL — 6-axis inertial measurement unit (STMicroelectronics), full driver extending
 * [LSM6DSLMinimal].
 *
 * Adds raw and burst reads, temperature, timestamp, full-scale / ODR / filter configuration,
 * accelerometer offsets, the FIFO, the embedded functions (wake-up, free fall, tap, orientation,
 * inactivity, pedometer, tilt, significant motion), self-test and interrupts.
 */
open class LSM6DSLFull @JvmOverloads constructor(connection: RegisterConnection) : LSM6DSLMinimal(connection) {

    companion object {
        /** Interrupt source: accelerometer data ready. */
        const val SOURCE_DATA_READY_XL = 0x0001
        /** Interrupt source: gyroscope data ready. */
        const val SOURCE_DATA_READY_G = 0x0002
        /** Interrupt source: temperature data ready (INT2 only). */
        const val SOURCE_DATA_READY_TEMP = 0x0004
        /** Interrupt source: FIFO threshold. */
        const val SOURCE_FIFO_THRESHOLD = 0x0008
        /** Interrupt source: FIFO overrun. */
        const val SOURCE_FIFO_OVERRUN = 0x0010
        /** Interrupt source: FIFO full. */
        const val SOURCE_FIFO_FULL = 0x0020
        /** Interrupt source: wake-up. */
        const val SOURCE_WAKE_UP = 0x0040
        /** Interrupt source: free fall. */
        const val SOURCE_FREE_FALL = 0x0080
        /** Interrupt source: inactivity (sleep). */
        const val SOURCE_SLEEP = 0x0100
        /** Interrupt source: single tap. */
        const val SOURCE_SINGLE_TAP = 0x0200
        /** Interrupt source: double tap. */
        const val SOURCE_DOUBLE_TAP = 0x0400
        /** Interrupt source: 4D/6D orientation change. */
        const val SOURCE_ORIENTATION = 0x0800
        /** Interrupt source: tilt. */
        const val SOURCE_TILT = 0x1000
        /** Interrupt source: step detected (INT1 only). */
        const val SOURCE_STEP_DETECTED = 0x2000
        /** Interrupt source: significant motion (INT1 only). */
        const val SOURCE_SIGNIFICANT_MOTION = 0x4000
        /** Interrupt source: step counter overflow (INT2 only). */
        const val SOURCE_STEP_OVERFLOW = 0x8000

        private const val FUNC_PEDO = 1
        private const val FUNC_TILT = 2
        private const val FUNC_SIGM = 4
        private const val FUNC_FILT = 8

        private val FS_XL_CODE = intArrayOf(0, 2, 3, 1)
        private val FF_TABLE = intArrayOf(156, 219, 250, 312, 344, 406, 469, 500)
    }

    /** One coherent sample from [readAll]. */
    class Sample(
        /** Acceleration {x, y, z} in m/s². */
        @JvmField val accel: DoubleArray,
        /** Angular rate {x, y, z} in rad/s. */
        @JvmField val gyro: DoubleArray,
        /** Die temperature in °C. */
        @JvmField val tempC: Double
    )

    /** Tap event from [tapStatus]: [count] 0 none / 1 single / 2 double, [axes] mask (bit 0 X, 1 Y, 2 Z), [negative] direction. */
    class TapStatus(@JvmField val count: Int, @JvmField val axes: Int, @JvmField val negative: Boolean)

    /** Self-test result: [passed] and the output change [values] in m/s² (accelerometer) or rad/s (gyroscope). */
    class SelfTestResult(@JvmField val passed: Boolean, @JvmField val values: DoubleArray)

    private var tapCfg = 0
    private var tapThs = 0
    private var wakeThs = 0
    private var wakeDur = 0
    private var int1 = 0
    private var int2 = 0
    private var md1 = 0
    private var md2 = 0
    private var fifoModeOdr = 0
    private var funcUsers = 0
    private var callback: IntConsumer? = null
    private var intPin: InputPin? = null
    private var pollThread: Thread? = null
    @Volatile private var polling = false
    private val edgeHandler = EdgeHandler { handleEdge() }

    // -- low-level helpers -------------------------------------------------

    private fun writeCtrl1(v: Int) { ctrl1 = v and 0xFF; w(REG_CTRL1_XL, ctrl1) }
    private fun writeCtrl2(v: Int) { ctrl2 = v and 0xFF; w(REG_CTRL2_G, ctrl2) }
    private fun writeCtrl3(v: Int) { ctrl3 = (v or 0x44) and 0xFF; w(REG_CTRL3_C, ctrl3) }
    private fun writeCtrl4(v: Int) { ctrl4 = v and 0xFF; w(REG_CTRL4_C, ctrl4) }
    private fun writeCtrl6(v: Int) { ctrl6 = v and 0xFF; w(REG_CTRL6_C, ctrl6) }
    private fun writeCtrl7(v: Int) { ctrl7 = v and 0xFF; w(REG_CTRL7_G, ctrl7) }
    private fun writeCtrl8(v: Int) { ctrl8 = v and 0xFF; w(REG_CTRL8_XL, ctrl8) }
    private fun writeCtrl10(v: Int) { ctrl10 = v and 0xFF; w(REG_CTRL10_C, ctrl10) }
    private fun writeTapCfg(v: Int) { tapCfg = v and 0xFF; w(REG_TAP_CFG, tapCfg) }

    private fun bit(cond: Boolean, mask: Int): Int = if (cond) mask else 0

    private fun basicInts() {
        if ((tapCfg and 0x80) == 0) writeTapCfg(tapCfg or 0x80)
    }

    /** Track the users of CTRL10_C.FUNC_EN and update the bit. */
    private fun funcEn(user: Int, on: Boolean) {
        funcUsers = if (on) funcUsers or user else funcUsers and user.inv()
        writeCtrl10(if (funcUsers != 0) ctrl10 or 0x04 else ctrl10 and 0x04.inv())
    }

    /** Write bank-A registers (register, value pairs) with both sensors powered down. */
    private fun bankAWrite(vararg regValuePairs: Int) {
        val c1 = ctrl1
        val c2 = ctrl2
        w(REG_CTRL1_XL, c1 and 0x0F)
        w(REG_CTRL2_G, c2 and 0x0F)
        w(REG_FUNC_CFG_ACCESS, 0x80)
        for (i in regValuePairs.indices step 2) w(regValuePairs[i], regValuePairs[i + 1])
        w(REG_FUNC_CFG_ACCESS, 0x00)
        w(REG_CTRL1_XL, c1)
        w(REG_CTRL2_G, c2)
        sleepMs(80)
    }

    private fun fullScaleG(): Double = (2 shl accelFs).toDouble()

    // -- raw data and conversions -----------------------------------------

    /** Read raw acceleration counts as signed 16-bit {x, y, z}. */
    fun accelRaw(): IntArray {
        val b = connection.read(REG_OUTX_L_XL, 6)
        return intArrayOf(le16(b, 0), le16(b, 2), le16(b, 4))
    }

    /** Read raw angular-rate counts as signed 16-bit {x, y, z}. */
    fun gyroRaw(): IntArray {
        val b = connection.read(REG_OUTX_L_G, 6)
        return intArrayOf(le16(b, 0), le16(b, 2), le16(b, 4))
    }

    /** Burst-read temperature, angular rate and acceleration so all three belong to one sample (m/s², rad/s, °C). */
    fun readAll(): Sample {
        val b = connection.read(REG_OUT_TEMP_L, 14)
        val kg = gyroSens() / 1000.0 * DEG_TO_RAD
        val ka = accelSens() / 1000.0 * G
        val g = DoubleArray(3) { le16(b, 2 + 2 * it) * kg }
        val a = DoubleArray(3) { le16(b, 8 + 2 * it) * ka }
        return Sample(a, g, 25.0 + le16(b, 0) / 256.0)
    }

    /** Read the die temperature in °C. */
    fun temperature(): Double = 25.0 + le16(connection.read(REG_OUT_TEMP_L, 2), 0) / 256.0

    /** Read the new-data flags (`STATUS_REG`) as {accelerometer, gyroscope, temperature}. */
    fun dataReady(): BooleanArray {
        val v = r1(REG_STATUS)
        return booleanArrayOf((v and 0x01) != 0, (v and 0x02) != 0, (v and 0x04) != 0)
    }

    // -- configuration -----------------------------------------------------

    /**
     * Configure the accelerometer (CTRL1_XL, CTRL6_C.XL_HM_MODE).
     *
     * @param fullScale 0 = ±2 g, 1 = ±4 g, 2 = ±8 g, 3 = ±16 g
     * @param odr output data rate code 0–11 (0 power-down, 1 = 12.5 Hz … 10 = 6.66 kHz, 11 = 1.6 Hz low power)
     * @param lowPower disable high-performance mode
     * @throws IllegalArgumentException on an out-of-range argument
     */
    @JvmOverloads
    fun configureAccel(fullScale: Int, odr: Int, lowPower: Boolean = false) {
        require(fullScale in 0..3 && odr in 0..11) { "invalid accelerometer configuration" }
        accelFs = fullScale
        writeCtrl6((ctrl6 and 0x10.inv()) or bit(lowPower || odr == 11, 0x10))
        writeCtrl1((odr shl 4) or (FS_XL_CODE[fullScale] shl 2) or (ctrl1 and 0x03))
    }

    /**
     * Configure the gyroscope (CTRL2_G, CTRL7_G.G_HM_MODE).
     *
     * @param fullScale 0 = ±125, 1 = ±250, 2 = ±500, 3 = ±1000, 4 = ±2000 dps
     * @param odr output data rate code 0–10 (0 power-down, 1 = 12.5 Hz … 10 = 6.66 kHz)
     * @param lowPower disable high-performance mode
     * @throws IllegalArgumentException on an out-of-range argument
     */
    @JvmOverloads
    fun configureGyro(fullScale: Int, odr: Int, lowPower: Boolean = false) {
        require(fullScale in 0..4 && odr in 0..10) { "invalid gyroscope configuration" }
        gyroFs = fullScale
        writeCtrl7((ctrl7 and 0x80.inv()) or bit(lowPower, 0x80))
        val fs = if (fullScale == 0) 0x02 else (fullScale - 1) shl 2
        writeCtrl2((odr shl 4) or fs)
    }

    /**
     * Configure the accelerometer filter chain (CTRL1_XL, CTRL8_XL).
     *
     * @param lpf1OdrDiv4 LPF1 bandwidth ODR/4 instead of ODR/2
     * @param analogBw400Hz 400 Hz analog bandwidth instead of 1.5 kHz
     * @param lpf2 enable LPF2
     * @param cutoff HPCF_XL cutoff code 0–3
     * @param highPass route the slope / high-pass filter
     * @param lowNoise low-noise composite filter input
     * @throws IllegalArgumentException if cutoff is outside 0–3
     */
    fun configureAccelFilters(lpf1OdrDiv4: Boolean, analogBw400Hz: Boolean, lpf2: Boolean, cutoff: Int,
                              highPass: Boolean, lowNoise: Boolean) {
        require(cutoff in 0..3) { "cutoff must be 0-3" }
        writeCtrl1((ctrl1 and 0x03.inv()) or bit(lpf1OdrDiv4, 0x02) or bit(analogBw400Hz, 0x01))
        writeCtrl8((ctrl8 and 0x11) or bit(lpf2, 0x80) or (cutoff shl 5) or bit(lowNoise, 0x08) or bit(highPass, 0x04))
        funcEn(FUNC_FILT, lpf2 || highPass)
    }

    /**
     * Configure the gyroscope filters (CTRL4_C, CTRL6_C, CTRL7_G).
     *
     * @param lpf1 enable LPF1
     * @param bandwidth FTYPE bandwidth code 0–3
     * @param highPass enable the high-pass filter
     * @param hpCutoff HPM_G cutoff code 0–3 (16 mHz / 65 mHz / 260 mHz / 1.04 Hz)
     * @throws IllegalArgumentException on an out-of-range argument
     */
    fun configureGyroFilters(lpf1: Boolean, bandwidth: Int, highPass: Boolean, hpCutoff: Int) {
        require(bandwidth in 0..3 && hpCutoff in 0..3) { "bandwidth and hpCutoff must be 0-3" }
        writeCtrl4((ctrl4 and 0x02.inv()) or bit(lpf1, 0x02))
        writeCtrl6((ctrl6 and 0x03.inv()) or bandwidth)
        writeCtrl7((ctrl7 and 0x70.inv()) or bit(highPass, 0x40) or (hpCutoff shl 4))
    }

    /** Enable or disable gyroscope sleep mode (CTRL4_C.SLEEP). */
    fun setGyroSleep(enabled: Boolean) {
        writeCtrl4((ctrl4 and 0x40.inv()) or bit(enabled, 0x40))
    }

    // -- timestamp ---------------------------------------------------------

    /** Read the 24-bit timestamp counter (needs [enableTimestamp]). */
    fun timestamp(): Int {
        val b = connection.read(REG_TIMESTAMP0, 3)
        return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8) or ((b[2].toInt() and 0xFF) shl 16)
    }

    /**
     * Enable the timestamp counter (CTRL10_C.TIMER_EN, WAKE_UP_DUR.TIMER_HR).
     *
     * @param enabled true to run the counter
     * @param highResolution 25 µs per LSB instead of 6.4 ms
     */
    @JvmOverloads
    fun enableTimestamp(enabled: Boolean = true, highResolution: Boolean = false) {
        wakeDur = (wakeDur and 0x10.inv()) or bit(highResolution, 0x10)
        w(REG_WAKE_UP_DUR, wakeDur)
        writeCtrl10((ctrl10 and 0x20.inv()) or bit(enabled, 0x20))
    }

    /** Reset the timestamp counter (writes 0xAA to TIMESTAMP2_REG). */
    fun resetTimestamp() {
        w(REG_TIMESTAMP2, 0xAA)
    }

    // -- offsets -----------------------------------------------------------

    /**
     * Set the accelerometer user offsets in m/s² (volatile). The fine weight (2⁻¹⁰ g, ±0.124 g) is
     * used when every value fits, otherwise the coarse weight (2⁻⁶ g, ±1.98 g). The Z value is
     * negated because the chip subtracts it.
     */
    fun setAccelOffset(x: Double, y: Double, z: Double) {
        val vals = doubleArrayOf(x, y, z)
        var codes = IntArray(3) { (vals[it] / G * 1024).roundToInt() }
        val coarse = codes.maxOf { abs(it) } > 127
        if (coarse) codes = IntArray(3) { (vals[it] / G * 64).roundToInt() }
        codes = IntArray(3) { max(-127, min(127, codes[it])) }
        codes[2] = -codes[2]
        writeCtrl6((ctrl6 and 0x08.inv()) or bit(coarse, 0x08))
        for (i in 0 until 3) w(REG_X_OFS_USR + i, codes[i] and 0xFF)
    }

    // -- FIFO --------------------------------------------------------------

    /**
     * Configure the FIFO (FIFO_CTRL1 … FIFO_CTRL5); the FIFO is put in bypass first, which empties it.
     *
     * @param mode 0 bypass, 1 FIFO, 3 continuous-to-FIFO, 4 bypass-to-continuous, 6 continuous
     * @param odr FIFO ODR code 0–10
     * @param gyroDecimation 0 = not stored, 1 = none, 2–7 = ÷2 ÷3 ÷4 ÷8 ÷16 ÷32
     * @param accelDecimation 0 = not stored, 1 = none, 2–7 = ÷2 ÷3 ÷4 ÷8 ÷16 ÷32
     * @param watermark threshold in 16-bit words (0–2047, 0 = off)
     * @param stopOnThreshold limit the depth to the threshold
     * @param temperature store temperature as the 4th data set
     * @throws IllegalArgumentException on an out-of-range argument
     */
    fun configureFifo(mode: Int, odr: Int, gyroDecimation: Int, accelDecimation: Int, watermark: Int,
                      stopOnThreshold: Boolean, temperature: Boolean) {
        require(mode in intArrayOf(0, 1, 3, 4, 6) && odr in 0..10 && gyroDecimation in 0..7 &&
            accelDecimation in 0..7 && watermark in 0..2047) { "invalid FIFO configuration" }
        w(REG_FIFO_CTRL5, 0x00)
        w(REG_FIFO_CTRL1, watermark and 0xFF)
        w(REG_FIFO_CTRL2, ((watermark shr 8) and 0x07) or bit(temperature, 0x08))
        w(REG_FIFO_CTRL3, (gyroDecimation shl 3) or accelDecimation)
        w(REG_FIFO_CTRL4, bit(stopOnThreshold, 0x80) or bit(temperature, 0x08))
        fifoModeOdr = if (mode == 0) 0 else (odr shl 3) or mode
        w(REG_FIFO_CTRL5, fifoModeOdr)
    }

    /** Read FIFO_STATUS2 (bit 7 watermark, 6 overrun, 5 smart-full, 4 empty). */
    fun fifoStatus(): Int = r1(REG_FIFO_STATUS2)

    /** Read the number of unread FIFO words (DIFF_FIFO[10:0]). */
    fun fifoCount(): Int {
        val b = connection.read(REG_FIFO_STATUS1, 2)
        return ((b[1].toInt() and 0x07) shl 8) or (b[0].toInt() and 0xFF)
    }

    /** Read the 10-bit FIFO_PATTERN: the index of the word the next read returns. */
    fun fifoPattern(): Int {
        val b = connection.read(REG_FIFO_STATUS3, 2)
        return ((b[1].toInt() and 0x03) shl 8) or (b[0].toInt() and 0xFF)
    }

    /**
     * Read up to [words] 16-bit words, one word per transaction.
     *
     * @param words maximum number of words, or a negative value for every unread word
     * @return little-endian words (2 bytes each); see the spec for the data-set order
     */
    @JvmOverloads
    fun readFifo(words: Int = -1): ByteArray {
        var n = fifoCount()
        if (words in 0 until n) n = words
        val out = ByteArray(2 * n)
        for (i in 0 until n) {
            val b = connection.read(REG_FIFO_DATA_OUT_L, 2)
            out[2 * i] = b[0]
            out[2 * i + 1] = b[1]
        }
        return out
    }

    /** Empty the FIFO (bypass, then the configured mode again). */
    fun resetFifo() {
        w(REG_FIFO_CTRL5, 0x00)
        w(REG_FIFO_CTRL5, fifoModeOdr)
    }

    // -- embedded functions ------------------------------------------------

    /**
     * Configure wake-up detection (WAKE_UP_THS, WAKE_UP_DUR, TAP_CFG).
     *
     * @param thresholdG threshold in g (resolution full scale / 64)
     * @param duration wake-up duration in ODR periods (0–3)
     * @param slopeFilter true for the slope filter, false for the high-pass filter
     */
    fun configureWakeUp(thresholdG: Double, duration: Int, slopeFilter: Boolean) {
        val code = (thresholdG / (fullScaleG() / 64.0)).roundToInt().coerceIn(0, 63)
        wakeThs = (wakeThs and 0x80) or code
        w(REG_WAKE_UP_THS, wakeThs)
        wakeDur = (wakeDur and 0x60.inv()) or ((duration and 3) shl 5)
        w(REG_WAKE_UP_DUR, wakeDur)
        writeTapCfg((tapCfg and 0x10.inv()) or bit(!slopeFilter, 0x10) or 0x80)
    }

    /**
     * Configure free-fall detection (FREE_FALL, WAKE_UP_DUR.FF_DUR5).
     *
     * @param thresholdMg nearest of 156 / 219 / 250 / 312 / 344 / 406 / 469 / 500 mg is used
     * @param duration duration in ODR periods (0–63)
     */
    fun configureFreeFall(thresholdMg: Int, duration: Int) {
        var best = 0
        for (i in 1 until 8) if (abs(FF_TABLE[i] - thresholdMg) < abs(FF_TABLE[best] - thresholdMg)) best = i
        val dur = duration.coerceIn(0, 63)
        w(REG_FREE_FALL, ((dur and 0x1F) shl 3) or best)
        wakeDur = (wakeDur and 0x80.inv()) or bit((dur and 0x20) != 0, 0x80)
        w(REG_WAKE_UP_DUR, wakeDur)
        basicInts()
    }

    /**
     * Configure tap detection (TAP_THS_6D, TAP_CFG, INT_DUR2, WAKE_UP_THS). Use an accelerometer
     * ODR of 416 Hz or more for useful tap timing.
     *
     * @param thresholdG threshold in g (resolution full scale / 32)
     * @param axes axis mask (bit 0 X, 1 Y, 2 Z)
     * @param shock shock duration code 0–3
     * @param quiet quiet time code 0–3
     * @param duration double-tap gap code 0–15
     * @param doubleTap enable double-tap besides single-tap
     */
    fun configureTap(thresholdG: Double, axes: Int, shock: Int, quiet: Int, duration: Int, doubleTap: Boolean) {
        val code = (thresholdG / (fullScaleG() / 32.0)).roundToInt().coerceIn(0, 31)
        tapThs = (tapThs and 0xE0) or code
        w(REG_TAP_THS_6D, tapThs)
        val cfg = (tapCfg and 0x0E.inv()) or bit((axes and 1) != 0, 0x08) or bit((axes and 2) != 0, 0x04) or
            bit((axes and 4) != 0, 0x02)
        writeTapCfg(cfg or 0x80)
        w(REG_INT_DUR2, ((duration and 0x0F) shl 4) or ((quiet and 3) shl 2) or (shock and 3))
        wakeThs = (wakeThs and 0x3F) or bit(doubleTap, 0x80)
        w(REG_WAKE_UP_THS, wakeThs)
    }

    /** Read the tap source register (clears latched flags). */
    fun tapStatus(): TapStatus {
        val v = r1(REG_TAP_SRC)
        val count = if ((v and 0x10) != 0) 2 else if ((v and 0x20) != 0) 1 else 0
        val axes = bit((v and 0x04) != 0, 1) or bit((v and 0x02) != 0, 2) or bit((v and 0x01) != 0, 4)
        return TapStatus(count, axes, (v and 0x08) != 0)
    }

    /**
     * Configure 4D/6D orientation detection (TAP_THS_6D).
     *
     * @param thresholdDeg nearest of 80, 70, 60 or 50 degrees is used
     * @param fourD disable Z-axis detection
     */
    fun configureOrientation(thresholdDeg: Int, fourD: Boolean) {
        val table = intArrayOf(80, 70, 60, 50)
        var code = 0
        for (i in 1 until 4) if (abs(table[i] - thresholdDeg) < abs(table[code] - thresholdDeg)) code = i
        tapThs = (tapThs and 0x1F) or (code shl 5) or bit(fourD, 0x80)
        w(REG_TAP_THS_6D, tapThs)
        basicInts()
    }

    /** Read the raw D6D_SRC register (clears latched flags). */
    fun orientation(): Int = r1(REG_D6D_SRC)

    /**
     * Configure activity / inactivity (TAP_CFG.INACT_EN, WAKE_UP_DUR.SLEEP_DUR).
     *
     * @param mode 0 off, 1 accelerometer to 12.5 Hz, 2 plus gyroscope sleep, 3 plus gyroscope power-down
     * @param sleepDuration inactivity time in units of 512 / ODR (0–15)
     * @throws IllegalArgumentException if mode is outside 0–3
     */
    fun configureInactivity(mode: Int, sleepDuration: Int) {
        require(mode in 0..3) { "mode must be 0-3" }
        wakeDur = (wakeDur and 0x0F.inv()) or (sleepDuration and 0x0F)
        w(REG_WAKE_UP_DUR, wakeDur)
        writeTapCfg((tapCfg and 0x60.inv()) or (mode shl 5) or 0x80)
    }

    /** Set TAP_CFG.INTERRUPTS_ENABLE (wake-up, free fall, tap, 6D, inactivity). */
    fun enableBasicInterrupts(enabled: Boolean) {
        writeTapCfg((tapCfg and 0x80.inv()) or bit(enabled, 0x80))
    }

    /**
     * Configure the pedometer (bank A; the sensors are powered down meanwhile).
     *
     * @param threshold minimum peak threshold ths_min (0–31)
     * @param use4g process with 4 g instead of 2 g
     * @param debounceTime DEB_TIME 0–31 (× 80 ms)
     * @param debounceSteps DEB_STEP 0–7
     */
    fun configurePedometer(threshold: Int, use4g: Boolean, debounceTime: Int, debounceSteps: Int) {
        bankAWrite(BANK_A_PEDO_THS, bit(use4g, 0x80) or (threshold and 0x1F),
            BANK_A_PEDO_DEB, ((debounceTime and 0x1F) shl 3) or (debounceSteps and 0x07))
    }

    /** Enable the pedometer and step detector (CTRL10_C.PEDO_EN, FUNC_EN). */
    fun enablePedometer(enabled: Boolean) {
        writeCtrl10((ctrl10 and 0x10.inv()) or bit(enabled, 0x10))
        funcEn(FUNC_PEDO, enabled)
    }

    /** Read the 16-bit step counter. */
    fun stepCount(): Int {
        val b = connection.read(REG_STEP_COUNTER, 2)
        return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8)
    }

    /** Reset the step counter (pulses CTRL10_C.PEDO_RST_STEP). */
    fun resetStepCount() {
        w(REG_CTRL10_C, ctrl10 or 0x02)
        w(REG_CTRL10_C, ctrl10)
    }

    /** Enable tilt detection (CTRL10_C.TILT_EN, FUNC_EN). */
    fun enableTilt(enabled: Boolean) {
        writeCtrl10((ctrl10 and 0x08.inv()) or bit(enabled, 0x08))
        funcEn(FUNC_TILT, enabled)
    }

    /** Configure the significant-motion threshold (bank A SM_THS; the datasheet states no units). */
    fun configureSignificantMotion(threshold: Int) {
        bankAWrite(BANK_A_SM_THS, threshold and 0xFF)
    }

    /** Enable significant-motion detection (CTRL10_C.SIGN_MOTION_EN, FUNC_EN). */
    fun enableSignificantMotion(enabled: Boolean) {
        writeCtrl10((ctrl10 and 0x01.inv()) or bit(enabled, 0x01))
        funcEn(FUNC_SIGM, enabled)
    }

    // -- self-test ---------------------------------------------------------

    private fun waitSample(mask: Int) {
        val deadline = System.nanoTime() + 500_000_000L
        while ((r1(REG_STATUS) and mask) == 0) {
            if (System.nanoTime() > deadline) throw IOException("LSM6DSL timeout waiting for data")
            sleepMs(1)
        }
    }

    private fun average(reg: Int, mask: Int): DoubleArray {
        val acc = DoubleArray(3)
        repeat(5) {
            waitSample(mask)
            val b = connection.read(reg, 6)
            for (i in 0 until 3) acc[i] += le16(b, 2 * i).toDouble()
        }
        return DoubleArray(3) { acc[it] / 5.0 }
    }

    /** Per-axis output change in LSB. */
    private fun selfTestRun(ctrlReg: Int, ctrlVal: Int, stVal: Int, dataReg: Int, mask: Int): DoubleArray {
        w(ctrlReg, ctrlVal)
        sleepMs(100)
        waitSample(mask)
        connection.read(dataReg, 6)                 // discard
        val off = average(dataReg, mask)
        w(REG_CTRL5_C, stVal)
        sleepMs(100)
        waitSample(mask)
        connection.read(dataReg, 6)
        val on = average(dataReg, mask)
        return DoubleArray(3) { abs(on[it] - off[it]) }
    }

    private fun selfTest(ctrlReg: Int, ctrlVal: Int, stVal: Int, dataReg: Int, mask: Int, saved: Int,
                         lo: Double, hi: Double, lsb: Double, scale: Double): SelfTestResult {
        w(REG_CTRL5_C, 0x00)
        val delta: DoubleArray
        try {
            delta = selfTestRun(ctrlReg, ctrlVal, stVal, dataReg, mask)
        } finally {
            w(REG_CTRL5_C, 0x00)
            w(ctrlReg, saved)
            sleepMs(80)
        }
        val pass = delta.all { it * lsb in lo..hi }
        return SelfTestResult(pass, DoubleArray(3) { delta[it] * lsb / 1000.0 * scale })
    }

    /** Run the accelerometer self-test (keep the device still): passes when every axis changes by 90–1700 mg; values in m/s². */
    fun selfTestAccel(): SelfTestResult =
        selfTest(REG_CTRL1_XL, 0x30, 0x01, REG_OUTX_L_XL, 0x01, ctrl1, 90.0, 1700.0, 0.061, G)

    /** Run the gyroscope self-test (keep the device still): passes when every axis changes by 150–700 dps; values in rad/s. */
    fun selfTestGyro(): SelfTestResult =
        selfTest(REG_CTRL2_G, 0x5C, 0x04, REG_OUTX_L_G, 0x02, ctrl2, 150000.0, 700000.0, 70.0, DEG_TO_RAD)

    /** Soft-reset the chip and wait 35 ms; cached state returns to the reset values. */
    fun reset() {
        softReset()
        ctrl1 = 0; ctrl2 = 0; ctrl4 = 0; ctrl6 = 0; ctrl7 = 0; ctrl8 = 0; ctrl10 = 0
        ctrl3 = 0x04
        tapCfg = 0; tapThs = 0; wakeThs = 0; wakeDur = 0
        int1 = 0; int2 = 0; md1 = 0; md2 = 0
        fifoModeOdr = 0
        funcUsers = 0
        accelFs = 0
        gyroFs = 1
    }

    // -- interrupts --------------------------------------------------------

    /**
     * Configure the interrupt pads (CTRL3_C, TAP_CFG, DRDY_PULSE_CFG, CTRL4_C).
     *
     * @param activeLow active-low polarity (H_LACTIVE)
     * @param openDrain open-drain outputs (PP_OD)
     * @param latched latched event interrupts
     * @param pulsedDataReady 75 µs data-ready pulses
     * @param allOnInt1 OR every source onto INT1 (INT2_on_INT1)
     */
    @JvmOverloads
    fun configureInterruptPins(activeLow: Boolean = false, openDrain: Boolean = false, latched: Boolean = false,
                               pulsedDataReady: Boolean = false, allOnInt1: Boolean = false) {
        writeCtrl3((ctrl3 and 0x30.inv()) or bit(activeLow, 0x20) or bit(openDrain, 0x10))
        writeTapCfg((tapCfg and 0x01.inv()) or bit(latched, 0x01))
        w(REG_DRDY_PULSE_CFG, bit(pulsedDataReady, 0x80))
        writeCtrl4((ctrl4 and 0x20.inv()) or bit(allOnInt1, 0x20))
    }

    /** Route info of a source: {INTx_CTRL bit, MDx_CFG bit, allowed pins (bit 0 INT1, bit 1 INT2)}. */
    private fun routeInfo(source: Int): IntArray? = when (source) {
        SOURCE_DATA_READY_XL -> intArrayOf(0x01, 0, 3)
        SOURCE_DATA_READY_G -> intArrayOf(0x02, 0, 3)
        SOURCE_DATA_READY_TEMP -> intArrayOf(0x04, 0, 2)
        SOURCE_FIFO_THRESHOLD -> intArrayOf(0x08, 0, 3)
        SOURCE_FIFO_OVERRUN -> intArrayOf(0x10, 0, 3)
        SOURCE_FIFO_FULL -> intArrayOf(0x20, 0, 3)
        SOURCE_WAKE_UP -> intArrayOf(0, 0x20, 3)
        SOURCE_FREE_FALL -> intArrayOf(0, 0x10, 3)
        SOURCE_SLEEP -> intArrayOf(0, 0x80, 3)
        SOURCE_SINGLE_TAP -> intArrayOf(0, 0x40, 3)
        SOURCE_DOUBLE_TAP -> intArrayOf(0, 0x08, 3)
        SOURCE_ORIENTATION -> intArrayOf(0, 0x04, 3)
        SOURCE_TILT -> intArrayOf(0, 0x02, 3)
        SOURCE_STEP_DETECTED -> intArrayOf(0x80, 0, 1)
        SOURCE_SIGNIFICANT_MOTION -> intArrayOf(0x40, 0, 1)
        SOURCE_STEP_OVERFLOW -> intArrayOf(0x40, 0, 2)
        else -> null
    }

    private fun route(source: Int, pin: Int, on: Boolean): IntArray {
        val info = requireNotNull(routeInfo(source)) { "unknown interrupt source 0x${source.toString(16)}" }
        require(pin in 1..2 && (info[2] and (1 shl (pin - 1))) != 0) {
            "source 0x${source.toString(16)} cannot be routed to INT$pin"
        }
        val mask = if (info[0] != 0) info[0] else info[1]
        fun upd(cur: Int) = if (on) cur or mask else cur and mask.inv()
        if (info[0] != 0) {
            if (pin == 1) { int1 = upd(int1); w(REG_INT1_CTRL, int1) } else { int2 = upd(int2); w(REG_INT2_CTRL, int2) }
        } else {
            if (pin == 1) { md1 = upd(md1); w(REG_MD1_CFG, md1) } else { md2 = upd(md2); w(REG_MD2_CFG, md2) }
        }
        return info
    }

    /**
     * Route one interrupt source to INT1 or INT2.
     *
     * @param source one `SOURCE_*` constant
     * @param pin 1 for INT1, 2 for INT2
     * @throws IllegalArgumentException for an unknown source or a pin the source cannot use
     */
    fun enableInterrupt(source: Int, pin: Int) {
        val info = route(source, pin, true)
        if (info[1] != 0) basicInts()
    }

    /**
     * Remove one interrupt source from INT1 or INT2.
     *
     * @param source one `SOURCE_*` constant
     * @param pin 1 for INT1, 2 for INT2
     * @throws IllegalArgumentException for an unknown source or a pin the source cannot use
     */
    fun disableInterrupt(source: Int, pin: Int) {
        route(source, pin, false)
        if (md1 == 0 && md2 == 0) enableBasicInterrupts(false)
    }

    /** Read the status and source registers (clearing latched flags); returns the `SOURCE_*` bit layout. */
    fun pollInterrupt(): Int {
        val src = connection.read(REG_WAKE_UP_SRC, 4)       // WAKE_UP_SRC, TAP_SRC, D6D_SRC, STATUS_REG
        val fifo = r1(REG_FIFO_STATUS2)
        val fn = r1(REG_FUNC_SRC1)
        val wu = src[0].toInt() and 0xFF
        val tap = src[1].toInt() and 0xFF
        val d6d = src[2].toInt() and 0xFF
        var status = src[3].toInt() and 0x07
        if ((fifo and 0x80) != 0) status = status or SOURCE_FIFO_THRESHOLD
        if ((fifo and 0x40) != 0) status = status or SOURCE_FIFO_OVERRUN
        if ((fifo and 0x20) != 0) status = status or SOURCE_FIFO_FULL
        if ((wu and 0x08) != 0) status = status or SOURCE_WAKE_UP
        if ((wu and 0x20) != 0) status = status or SOURCE_FREE_FALL
        if ((wu and 0x10) != 0) status = status or SOURCE_SLEEP
        if ((tap and 0x20) != 0) status = status or SOURCE_SINGLE_TAP
        if ((tap and 0x10) != 0) status = status or SOURCE_DOUBLE_TAP
        if ((d6d and 0x40) != 0) status = status or SOURCE_ORIENTATION
        if ((fn and 0x20) != 0) status = status or SOURCE_TILT
        if ((fn and 0x10) != 0) status = status or SOURCE_STEP_DETECTED
        if ((fn and 0x40) != 0) status = status or SOURCE_SIGNIFICANT_MOTION
        if ((fn and 0x08) != 0) status = status or SOURCE_STEP_OVERFLOW
        return status
    }

    /**
     * Subscribe to rising edges on the connection's interrupt pin (a 5 ms polling thread when none
     * is attached). The callback receives the [pollInterrupt] status for a non-zero status.
     */
    fun onInterrupt(callback: IntConsumer) {
        offInterrupt()
        this.callback = callback
        val pin = connection.intPin()
        if (pin != null) {
            intPin = pin
            pin.onEdge(edgeHandler, EdgeTrigger.RISING)
        } else {
            startPolling()
        }
    }

    /** Unsubscribe and stop the interrupt delivery. */
    fun offInterrupt() {
        callback = null
        intPin?.offEdge(edgeHandler)
        intPin = null
        polling = false
        pollThread?.interrupt()
        pollThread = null
    }

    private fun startPolling() {
        polling = true
        val t = Thread({
            while (polling) {
                handleEdge()
                try {
                    Thread.sleep(5)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }, "lsm6dsl-poll")
        t.isDaemon = true
        pollThread = t
        t.start()
    }

    private fun handleEdge() {
        try {
            val status = pollInterrupt()
            val cb = callback
            if (status != 0 && cb != null) cb.accept(status)
        } catch (ignored: IOException) {
            // bus error; wait for the next edge/tick rather than propagating
        }
    }
}
