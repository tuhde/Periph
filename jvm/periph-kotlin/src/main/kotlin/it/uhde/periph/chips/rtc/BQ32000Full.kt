package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.RegisterConnection

/**
 * BQ32000 full driver — extends [BQ32000Minimal] with the oscillator-fail flag, oscillator
 * stop/start, the century bits, ppm calibration, the `IRQ` level and calibration test signal,
 * the trickle charger and raw register access.
 *
 * `IRQ` is an open-drain output, not an interrupt: the chip has no alarms or timers. Its pull-up
 * must go to `VCC`.
 *
 * @param connection configured I²C connection bound to address 0x68
 */
open class BQ32000Full(connection: RegisterConnection) : BQ32000Minimal(connection) {

    companion object {
        /** Lowest accepted [setCalibration] value in ppm (reachable −126.1 plus rounding margin). */
        const val CALIBRATION_MIN_PPM = -126.5
        /** Highest accepted [setCalibration] value in ppm (reachable +63.1 plus rounding margin). */
        const val CALIBRATION_MAX_PPM = 63.5

        private const val REG_SF_KEY1 = 0x20
        private const val REG_SF_KEY2 = 0x21
        private const val REG_SFR = 0x22
        private const val SF_KEY1 = 0x5E
        private const val SF_KEY2 = 0xC7

        private const val SECONDS_STOP = 0x80
        private const val MINUTES_OF = 0x80
        private const val HOURS_CENT_EN = 0x80
        private const val HOURS_CENT = 0x40

        private const val CFG1_OUT = 0x80
        private const val CFG1_FT = 0x40
        private const val CFG1_S = 0x20
        private const val CFG1_CAL = 0x1F

        private const val TCH2_SWITCH = 0x20
        private const val CFG2_TCFE = 0x40
        private const val CFG2_MASK = 0x4F // TCFE | TCHE[3:0]
        private const val TCHE_ACTIVE = 0x05
        private const val TCHE_INACTIVE = 0x0A

        private const val SFR_FTF = 0x01

        // ppm per CAL step: S = 0 slows the RTC (+), S = 1 speeds it up (−).
        private const val PPM_PER_STEP_SLOW = 1e6 / 491520.0
        private const val PPM_PER_STEP_FAST = 1e6 / 245760.0

        /**
         * Convert a `CAL_CFG1` value into the calibration adjustment.
         *
         * @param calCfg1 `CAL_CFG1` byte (only `S` and `CAL` are used)
         * @return adjustment in ppm (positive slows the RTC, negative speeds it up)
         */
        @JvmStatic
        fun calibrationToPpm(calCfg1: Int): Double {
            val cal = calCfg1 and CFG1_CAL
            return if (calCfg1 and CFG1_S != 0) -cal * PPM_PER_STEP_FAST else cal * PPM_PER_STEP_SLOW
        }

        /**
         * `S` and `CAL` bits (`S << 5 | CAL`) for the nearest achievable adjustment.
         *
         * @param ppm requested adjustment, −126.5…+63.5 (otherwise [IllegalArgumentException])
         * @return the bits for `CAL_CFG1`
         */
        @JvmStatic
        fun ppmToCalibration(ppm: Double): Int {
            require(ppm >= CALIBRATION_MIN_PPM && ppm <= CALIBRATION_MAX_PPM) { "ppm must be -126.5..+63.5" }
            if (ppm >= 0) return minOf((ppm / PPM_PER_STEP_SLOW + 0.5).toInt(), 31)
            val cal = minOf((-ppm / PPM_PER_STEP_FAST + 0.5).toInt(), 31)
            return if (cal == 0) 0 else CFG1_S or cal
        }
    }

    /**
     * Century bits of `CENT_HOURS`.
     *
     * @property enabled `CENT_EN` — century tracking on
     * @property century `CENT` bit, 0 or 1
     */
    data class Century(val enabled: Boolean, val century: Int)

    /**
     * Read the oscillator-fail flag (`MINUTES.OF`).
     *
     * @return true after the first power-up or an oscillator interruption — the time is invalid
     *         until [setDatetime] or [clearOscillatorFail]
     */
    fun oscillatorFailed(): Boolean = readReg(REG_MINUTES) and MINUTES_OF != 0

    /** Clear `OF` (read-modify-write of `MINUTES`, keeping the minutes value). */
    fun clearOscillatorFail() = update(REG_MINUTES, MINUTES_OF, 0)

    /** Stop the oscillator (`SECONDS.STOP`=1); the clock no longer advances. */
    fun stopOscillator() = update(REG_SECONDS, 0, SECONDS_STOP)

    /**
     * Start the oscillator (`SECONDS.STOP`=0). After the very first power application call
     * [stopOscillator] then this once to make sure the oscillator runs.
     */
    fun startOscillator() = update(REG_SECONDS, SECONDS_STOP, 0)

    /**
     * Write the century bits of `CENT_HOURS`, keeping the hours.
     *
     * @param enable true enables century tracking (`CENT` toggles on 99 → 00)
     * @param century century bit, 0 or 1 (meaning is user-defined)
     */
    fun setCentury(enable: Boolean, century: Int = 0) {
        val bits = (if (enable) HOURS_CENT_EN else 0) or (if (century != 0) HOURS_CENT else 0)
        update(REG_CENT_HOURS, HOURS_CENT_EN or HOURS_CENT, bits)
    }

    /**
     * Read the century bits.
     *
     * @return `CENT_EN` and the `CENT` bit
     */
    fun getCentury(): Century {
        val reg = readReg(REG_CENT_HOURS)
        return Century(reg and HOURS_CENT_EN != 0, if (reg and HOURS_CENT != 0) 1 else 0)
    }

    /**
     * Set the calibration to the nearest achievable adjustment; `OUT` and `FT` are kept.
     * Positive values slow the RTC (`S`=0, ≈ 2.03 ppm per step, up to +63.1), negative values
     * speed it up (`S`=1, ≈ 4.07 ppm per step, down to −126.1).
     *
     * @param ppm adjustment in ppm, −126.5…+63.5 (otherwise [IllegalArgumentException])
     */
    fun setCalibration(ppm: Double) {
        val bits = ppmToCalibration(ppm)
        update(REG_CAL_CFG1, CFG1_S or CFG1_CAL, bits)
    }

    /**
     * Read the current calibration adjustment.
     *
     * @return adjustment in ppm (positive slows the RTC)
     */
    fun getCalibration(): Double = calibrationToPpm(readReg(REG_CAL_CFG1))

    /**
     * Drive `IRQ` as a static level (`FT`=0, `OUT`=level).
     *
     * @param level true releases the open-drain output (high via the pull-up), false pulls it low
     */
    fun setIrq(level: Boolean) = update(REG_CAL_CFG1, CFG1_FT or CFG1_OUT, if (level) CFG1_OUT else 0)

    /**
     * Output the calibration test signal on `IRQ`, or turn it off. 512 Hz excludes the ppm
     * adjustment; 1 Hz includes it. `SFR.FTF` is written through the special-function key
     * sequence (0x5E to 0x20, 0xC7 to 0x21).
     *
     * @param hz 512, 1, or null to return `IRQ` to the `OUT` level (otherwise [IllegalArgumentException])
     */
    fun setCalibrationOutput(hz: Int?) {
        if (hz == null) {
            update(REG_CAL_CFG1, CFG1_FT, 0)
            return
        }
        require(hz == 512 || hz == 1) { "hz must be 512, 1 or null" }
        writeReg(REG_SF_KEY1, SF_KEY1)
        writeReg(REG_SF_KEY2, SF_KEY2)
        writeReg(REG_SFR, if (hz == 1) SFR_FTF else 0)
        update(REG_CAL_CFG1, 0, CFG1_FT)
    }

    /**
     * Enable the trickle charger (`TCHE`=0x5, `TCH2`=1, `TCFE`=fetBypass). Only for a supercap
     * or a suitable rechargeable cell — never a primary coin cell. Reserved bits of `TCH2` and
     * `CFG2` are preserved.
     *
     * @param fetBypass true also closes the FET bypass switch (`TCFE`)
     */
    fun enableTrickleCharge(fetBypass: Boolean = false) {
        update(REG_CFG2, CFG2_MASK, TCHE_ACTIVE or (if (fetBypass) CFG2_TCFE else 0))
        update(REG_TCH2, 0, TCH2_SWITCH)
    }

    /** Disable the trickle charger (`TCHE`=0xA, `TCH2`=0, `TCFE`=0). */
    fun disableTrickleCharge() {
        update(REG_CFG2, CFG2_MASK, TCHE_INACTIVE)
        update(REG_TCH2, TCH2_SWITCH, 0)
    }

    /**
     * Read one register.
     *
     * @param reg register address 0x00–0x09 (otherwise [IllegalArgumentException])
     * @return register value 0–255
     */
    fun readRegister(reg: Int): Int {
        require(reg in 0..REG_CFG2) { "reg must be 0x00-0x09" }
        return readReg(reg)
    }

    /**
     * Write one register. For `TCH2` (0x08) only bit 5 and for `CFG2` (0x09) only bits 6 and 3:0
     * are taken from [value]; the reserved bits keep their read values.
     *
     * @param reg register address 0x00–0x09 (otherwise [IllegalArgumentException])
     * @param value register value 0–255
     */
    fun writeRegister(reg: Int, value: Int) {
        require(reg in 0..REG_CFG2) { "reg must be 0x00-0x09" }
        when (reg) {
            REG_TCH2 -> update(reg, TCH2_SWITCH, value and TCH2_SWITCH)
            REG_CFG2 -> update(reg, CFG2_MASK, value and CFG2_MASK)
            else -> writeReg(reg, value)
        }
    }
}
