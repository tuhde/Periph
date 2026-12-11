package it.uhde.periph.chips.adc_dac

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.RegisterConnection

/**
 * ADS1014 full interface — extends [ADS1014Minimal] with PGA gain, data
 * rate, continuous conversion, the programmable comparator and the Level-2
 * `ALERT/RDY` interrupt API.
 *
 * [onInterrupt] uses `connection.intPin()` if wired (edge direction follows
 * the configured `COMP_POL`), otherwise a 5 ms polling thread that reports
 * each change of [pollInterrupt].
 *
 * @param connection configured I²C connection bound to the device (0x48–0x4B)
 */
class ADS1014Full(connection: RegisterConnection) : ADS1014Minimal(connection) {

    companion object {
        /** Default I²C address (`ADDR` = GND). Valid range 0x48–0x4B. */
        const val DEFAULT_ADDRESS = ADS1014Minimal.DEFAULT_ADDRESS

        /** Interrupt source: a conversion finished. */
        const val SOURCE_CONVERSION_READY = ADS1014Minimal.SOURCE_CONVERSION_READY

        /** Interrupt source: the result is beyond the comparator thresholds. */
        const val SOURCE_COMPARATOR = ADS1014Minimal.SOURCE_COMPARATOR

        /** PGA full-scale ±6.144 V. */
        const val PGA_6_144 = 0
        /** PGA full-scale ±4.096 V. */
        const val PGA_4_096 = 1
        /** PGA full-scale ±2.048 V (default). */
        const val PGA_2_048 = 2
        /** PGA full-scale ±1.024 V. */
        const val PGA_1_024 = 3
        /** PGA full-scale ±0.512 V. */
        const val PGA_0_512 = 4
        /** PGA full-scale ±0.256 V. */
        const val PGA_0_256 = 5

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

        /** Traditional comparator. */
        const val COMP_TRADITIONAL = 0
        /** Window comparator. */
        const val COMP_WINDOW = 1
        /** `ALERT/RDY` active low (default). */
        const val ACTIVE_LOW = 0
        /** `ALERT/RDY` active high. */
        const val ACTIVE_HIGH = 1
        /** Assert after 1 out-of-range conversion. */
        const val QUEUE_1 = 0
        /** Assert after 2 consecutive out-of-range conversions. */
        const val QUEUE_2 = 1
        /** Assert after 4 consecutive out-of-range conversions. */
        const val QUEUE_4 = 2
    }

    /**
     * Select the full-scale range used by all following reads. Thresholds must
     * be rewritten after a gain change.
     *
     * @param pga [PGA_6_144] … [PGA_0_256]
     * @throws IllegalArgumentException if [pga] is outside 0–5 (6 and 7 alias ±0.256 V)
     */
    fun setGain(pga: Int) = doSetGain(pga)

    /** Read the configured PGA code (0–5). */
    fun getGain(): Int = pga

    /** Full-scale range of the current gain (±V): 6.144, 4.096, 2.048, 1.024, 0.512 or 0.256. */
    fun fullScale(): Double = doFullScale()

    /** Size of one conversion code: `fullScale() / 2048` volts. */
    fun lsb(): Double = doLsb()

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
    fun readContinuous(): Double = doReadContinuousRaw() * doLsb()

    /** Stop continuous conversion (`MODE` = 1, single-shot / power-down). */
    fun stopContinuous() = doStopContinuous()

    /**
     * Report whether a single-shot conversion is running (`OS` = 0; only
     * meaningful in single-shot mode).
     */
    fun isConverting(): Boolean = doIsConverting()

    /** Read the raw 16-bit CONFIG register. */
    fun readConfig(): Int = readReg(REG_CONFIG)

    /**
     * Write the reset values back (`CONFIG` 0x8583, `LO_THRESH` 0x8000,
     * `HI_THRESH` 0x7FFF) and clear the cached settings. Not an I²C
     * general-call reset.
     */
    fun reset() = doReset(true)

    /**
     * Configure the comparator and enable it as the `ALERT/RDY` source.
     *
     * @param mode [COMP_TRADITIONAL] or [COMP_WINDOW]
     * @param polarity [ACTIVE_LOW] or [ACTIVE_HIGH]
     * @param latch hold the alert until `CONVERSION` is read
     * @param queue [QUEUE_1], [QUEUE_2] or [QUEUE_4] consecutive out-of-range conversions
     * @throws IllegalArgumentException if an argument is out of range
     */
    fun configureComparator(mode: Int, polarity: Int, latch: Boolean, queue: Int) = doConfigureComparator(mode, polarity, latch, queue)

    /** Disable the comparator (`COMP_QUE` = 11); `ALERT/RDY` goes high-impedance. */
    fun disableComparator() = doDisableComparator()

    /**
     * Write the comparator low threshold (`LO_THRESH` = `raw << 4`).
     *
     * @param raw 12-bit two's-complement code, −2048…2047
     * Not range-checked; the register keeps the low 12 bits.
     */
    fun setLowThresholdRaw(raw: Int) = doSetLowThresholdRaw(raw)

    /**
     * Write the comparator high threshold (`HI_THRESH` = `raw << 4`).
     *
     * @param raw 12-bit two's-complement code, −2048…2047
     * Not range-checked; the register keeps the low 12 bits.
     */
    fun setHighThresholdRaw(raw: Int) = doSetHighThresholdRaw(raw)

    /**
     * Write both comparator thresholds from volts (converted with [lsb],
     * clamped to the code range).
     *
     * @throws IllegalArgumentException if [high] is not greater than [low]
     */
    fun setThresholds(low: Double, high: Double) = doSetThresholds(low, high)

    /** Read both thresholds back as sign-extended 12-bit codes `{low, high}`. */
    fun getThresholdsRaw(): IntArray = doGetThresholdsRaw()

    /** Release a latched comparator output by reading `CONVERSION`. */
    fun clearAlert() = doClearAlert()

    /**
     * Route one source to `ALERT/RDY`; the other is disabled.
     *
     * [SOURCE_CONVERSION_READY] writes `HI_THRESH` = 0x8000 and `LO_THRESH` =
     * 0x0000 and sets `COMP_QUE` = 00. [SOURCE_COMPARATOR] restores the
     * thresholds last set through the driver and the configured queue.
     *
     * @throws IllegalArgumentException for an unknown source, or for
     *   [SOURCE_COMPARATOR] when the thresholds set through the driver have
     *   `high <= low`
     */
    fun enableInterrupt(source: Int) = doEnableInterrupt(source)

    fun disableInterrupt(source: Int) = doDisableComparator()

    /**
     * Report whether the enabled source is asserted. The chip has no
     * interrupt-status register: with an [InputPin] on the connection the
     * `ALERT/RDY` level is sampled against `COMP_POL` (and a latched
     * comparator alert is cleared by reading `CONVERSION`). Without a pin,
     * [SOURCE_CONVERSION_READY] falls back to `CONFIG.OS` (single-shot only)
     * and [SOURCE_COMPARATOR] returns 0.
     *
     * @return the enabled `SOURCE_*` constant if asserted, else 0
     */
    fun pollInterrupt(): Int = doPollInterrupt()

    fun onInterrupt(callback: (Int) -> Unit, intPin: InputPin? = connection.intPin()) = doOnInterrupt(callback, intPin)

    /** Unsubscribe and stop delivery. */
    fun offInterrupt() = doOffInterrupt()
}
