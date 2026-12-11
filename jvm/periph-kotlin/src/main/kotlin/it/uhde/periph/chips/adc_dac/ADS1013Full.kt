package it.uhde.periph.chips.adc_dac

import it.uhde.periph.connection.RegisterConnection

/**
 * ADS1013 full interface — extends [ADS1013Minimal] with data-rate selection
 * and continuous conversion.
 *
 * @param connection configured I²C connection bound to the device (0x48–0x4B)
 */
class ADS1013Full(connection: RegisterConnection) : ADS1013Minimal(connection) {

    companion object {
        /** Default I²C address (`ADDR` = GND). Valid range 0x48–0x4B. */
        const val DEFAULT_ADDRESS = ADS1013Minimal.DEFAULT_ADDRESS

        /** Data rate 128 SPS. */
        const val DR_128 = 0
        /** Data rate 250 SPS. */
        const val DR_250 = 1
        /** Data rate 490 SPS. */
        const val DR_490 = 2
        /** Data rate 920 SPS. */
        const val DR_920 = 3
        /** Data rate 1600 SPS (default). */
        const val DR_1600 = 4
        /** Data rate 2400 SPS. */
        const val DR_2400 = 5
        /** Data rate 3300 SPS. */
        const val DR_3300 = 6
    }

    /** Fixed full-scale range: always 2.048 (±V). */
    fun fullScale(): Double = 2.048

    /** Size of one conversion code: always 0.001 V. */
    fun lsb(): Double = 0.001

    /**
     * Select the conversion data rate.
     *
     * @param dr [DR_128] … [DR_3300]
     * @throws IllegalArgumentException if [dr] is outside 0–6 (7 aliases 3300 SPS)
     */
    fun setDataRate(dr: Int) = doSetDataRate(dr)

    /** Read the configured `DR` code (0–6). */
    fun getDataRate(): Int = dr

    /** Current data rate: 128, 250, 490, 920, 1600, 2400 or 3300 samples per second. */
    fun dataRateSps(): Int = rates[dr]

    /** Start continuous conversion (`MODE` = 0) at the current data rate. */
    fun startContinuous() = doStartContinuous(0)

    /**
     * Read the most recent completed result without touching Config (valid at
     * least 1/DR after [startContinuous]).
     *
     * @return 12-bit two's-complement code, −2048…2047
     */
    fun readContinuousRaw(): Int = doReadContinuousRaw()

    /** Read the most recent completed result in volts: `readContinuousRaw() × lsb()`. */
    fun readContinuous(): Double = doReadContinuousRaw() * 0.001

    /** Stop continuous conversion (`MODE` = 1, single-shot / power-down). */
    fun stopContinuous() = doStopContinuous()

    /**
     * Report whether a single-shot conversion is running (`OS` = 0; only
     * meaningful in single-shot mode).
     */
    fun isConverting(): Boolean = doIsConverting()

    /** Read the raw 16-bit CONFIG register. */
    fun readConfig(): Int = readReg(REG_CONFIG)

    /** Write `CONFIG` = 0x8583 back and clear the cached settings. Not an I²C general-call reset. */
    fun reset() = doReset(false)
}
