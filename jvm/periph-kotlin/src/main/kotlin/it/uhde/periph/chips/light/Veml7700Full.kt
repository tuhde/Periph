package it.uhde.periph.chips.light

import it.uhde.periph.connection.RegisterConnection
import java.io.IOException

/**
 * VEML7700 full interface — extends [Veml7700Minimal] with the raw and WHITE
 * channels, gain, integration time, persistence, the threshold window and its
 * flags, power saving, shutdown/wake, the device ID and auto-ranging.
 * Configuration writes go through a shadow of ALS_CONF_0 so unrelated fields are
 * preserved.
 *
 * @param connection I²C register connection bound to the device (0x10)
 * @throws IOException on bus error or an unexpected ID
 */
class Veml7700Full(connection: RegisterConnection) : Veml7700Minimal(connection) {

    /**
     * Threshold window in raw counts.
     *
     * @property low ALS_WL
     * @property high ALS_WH
     */
    data class Thresholds(val low: Int, val high: Int)

    companion object {
        /** ALS_INT bit 15: low threshold exceeded. */
        const val FLAG_LOW = 0x8000

        /** ALS_INT bit 14: high threshold exceeded. */
        const val FLAG_HIGH = 0x4000

        /** Lower count limit of [autoRange]. */
        const val AUTO_LOW = 1000

        /** Upper count limit of [autoRange]. */
        const val AUTO_HIGH = 30000

        private const val GAIN_SHIFT = 11
        private const val GAIN_MASK = 0x1800
        private const val IT_SHIFT = 6
        private const val IT_MASK = 0x03C0
        private const val PERS_SHIFT = 4
        private const val PERS_MASK = 0x0030
        private const val INT_EN = 0x0002
        private const val SD = 0x0001

        /** Gain by ALS_GAIN code. */
        private val GAINS = listOf(1.0, 2.0, 0.125, 0.25)

        /** Integration time in ms → ALS_IT code. */
        private val IT_CODES: Map<Int, Int> = mapOf(25 to 0b1100, 50 to 0b1000, 100 to 0b0000, 200 to 0b0001, 400 to 0b0010, 800 to 0b0011)
        private val PERSISTENCE = intArrayOf(1, 2, 4, 8)

        /** Auto-range ladder, least to most sensitive: (gain, integration time ms). */
        private val LADDER = listOf(
            0.125 to 25, 0.25 to 25, 1.0 to 25, 2.0 to 25, 2.0 to 50, 2.0 to 100, 2.0 to 200, 2.0 to 400, 2.0 to 800,
        )
    }

    private fun updateConf(mask: Int, value: Int) {
        conf = (conf and mask.inv()) or (value and mask)
        writeWord(REG_ALS_CONF_0, conf)
    }

    private fun apply(newGain: Double, newItMs: Int) {
        val g: Int = GAINS.indexOf(newGain)
        val it: Int = IT_CODES.getValue(newItMs)
        updateConf(GAIN_MASK or IT_MASK, (g shl GAIN_SHIFT) or (it shl IT_SHIFT))
        gainValue = newGain
        itMs = newItMs
        sleepIntegration(newItMs, 2)
    }

    /**
     * Read the raw ALS count.
     *
     * @return ALS count (0–65535)
     * @throws IOException on bus error
     */
    fun readRaw(): Int = readWord(REG_ALS)

    /**
     * Read the WHITE channel.
     *
     * @return WHITE count (0–65535); no lux conversion is specified
     * @throws IOException on bus error
     */
    fun readWhite(): Int = readWord(REG_WHITE)

    /**
     * Resolution for the current gain and integration time.
     *
     * @return lx per ALS count
     */
    fun resolution(): Double = resolutionFor(gainValue, itMs)

    /**
     * Set ALS_GAIN and wait two integration times.
     *
     * @param gain 0.125 (×1/8), 0.25 (×1/4), 1 or 2
     * @throws IOException on bus error
     * @throws IllegalArgumentException for other values
     */
    fun setGain(gain: Double) {
        require(gain in GAINS) { "gain must be 0.125, 0.25, 1 or 2" }
        apply(gain, itMs)
    }

    /**
     * Current ALS gain.
     *
     * @return 0.125, 0.25, 1 or 2
     */
    fun getGain(): Double = gainValue

    /**
     * Set ALS_IT and wait two integration times.
     *
     * @param ms 25, 50, 100, 200, 400 or 800
     * @throws IOException on bus error
     * @throws IllegalArgumentException for other values
     */
    fun setIntegrationTime(ms: Int) {
        require(ms in IT_CODES) { "ms must be 25, 50, 100, 200, 400 or 800" }
        apply(gainValue, ms)
    }

    /**
     * Current integration time.
     *
     * @return 25, 50, 100, 200, 400 or 800 ms
     */
    fun getIntegrationTime(): Int = itMs

    /**
     * Set how many consecutive crossings set a threshold flag (ALS_PERS).
     *
     * @param count 1, 2, 4 or 8
     * @throws IOException on bus error
     * @throws IllegalArgumentException for other values
     */
    fun setPersistence(count: Int) {
        val code = PERSISTENCE.indexOf(count)
        require(code >= 0) { "count must be 1, 2, 4 or 8" }
        updateConf(PERS_MASK, code shl PERS_SHIFT)
    }

    /**
     * Set the threshold window (ALS_WL / ALS_WH) in raw counts.
     *
     * @param low low threshold, 0–65535
     * @param high high threshold, 0–65535
     * @throws IOException on bus error
     * @throws IllegalArgumentException if a threshold is outside 0–65535
     */
    fun setThresholds(low: Int, high: Int) {
        require(low in 0..0xFFFF && high in 0..0xFFFF) { "thresholds must be 0-65535" }
        writeWord(REG_ALS_WL, low)
        writeWord(REG_ALS_WH, high)
    }

    /**
     * Read the threshold window.
     *
     * @return low and high thresholds in raw counts
     * @throws IOException on bus error
     */
    fun getThresholds(): Thresholds = Thresholds(readWord(REG_ALS_WL), readWord(REG_ALS_WH))

    /**
     * Enable or disable the threshold flags (ALS_INT_EN).
     *
     * @param enable true to set flags in ALS_INT on threshold crossings
     * @throws IOException on bus error
     */
    fun enableThresholdFlags(enable: Boolean) = updateConf(INT_EN, if (enable) INT_EN else 0)

    /**
     * Read the threshold flags (ALS_INT).
     *
     * @return [FLAG_LOW] (0x8000) and/or [FLAG_HIGH] (0x4000)
     * @throws IOException on bus error
     */
    fun readInterruptFlags(): Int = readWord(REG_ALS_INT) and (FLAG_LOW or FLAG_HIGH)

    /**
     * Configure power saving (POWER_SAVING). Modes 1–4 lengthen the refresh time
     * (600–4100 ms at 100 ms integration time) and lower the supply current.
     *
     * @param mode 1, 2, 3 or 4
     * @param enable true to enable power saving
     * @throws IOException on bus error
     * @throws IllegalArgumentException if [mode] is outside 1–4
     */
    @JvmOverloads
    fun setPowerSaving(mode: Int, enable: Boolean = true) {
        require(mode in 1..4) { "mode must be 1-4" }
        writeWord(REG_POWER_SAVING, ((mode - 1) shl 1) or (if (enable) 1 else 0))
    }

    /**
     * Shut the sensor down (ALS_SD = 1, 0.5 µA); the last data stays readable.
     *
     * @throws IOException on bus error
     */
    fun shutdown() = updateConf(SD, SD)

    /**
     * Power the sensor on (ALS_SD = 0) and wait one integration time.
     *
     * @throws IOException on bus error
     */
    fun wake() {
        updateConf(SD, 0)
        sleepIntegration(itMs, 1)
    }

    /**
     * Read the ID register.
     *
     * @return 0xC481 for the 0x10 part (low byte 0x81 = device ID)
     * @throws IOException on bus error
     */
    fun readId(): Int = readWord(REG_ID)

    /**
     * Pick a gain/integration time that keeps the count in 1000–30000.
     *
     * Reads at the current setting; if the count is outside the window, steps
     * along the ladder ×1/8 @ 25 ms, ×1/4 @ 25 ms, ×1 @ 25 ms, ×2 @ 25 … 800 ms
     * (waiting two integration times per step) until the count fits or the end of
     * the ladder is reached.
     *
     * @return illuminance in lux at the final setting
     * @throws IOException on bus error
     */
    fun autoRange(): Double {
        var raw = readRaw()
        repeat(LADDER.size) {
            val sensitivity = gainValue * itMs
            val step = when {
                raw < AUTO_LOW -> LADDER.firstOrNull { (g, t) -> g * t > sensitivity }
                raw > AUTO_HIGH -> LADDER.lastOrNull { (g, t) -> g * t < sensitivity }
                else -> null
            } ?: return raw * resolution()
            apply(step.first, step.second)
            raw = readRaw()
        }
        return raw * resolution()
    }
}
