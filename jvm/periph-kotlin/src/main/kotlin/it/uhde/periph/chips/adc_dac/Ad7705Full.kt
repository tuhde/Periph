package it.uhde.periph.chips.adc_dac

import it.uhde.periph.connection.Connection
import java.io.IOException

/**
 * Output pin abstraction for the optional hardware RESET line.
 */
fun interface Ad7705ResetPin {
    /**
     * Drive the pin.
     * @param high `true` to drive high, `false` to drive low.
     */
    @Throws(IOException::class)
    fun set(high: Boolean)
}

/**
 * AD7705 — 2-channel, 16-bit sigma-delta ADC with SPI interface (full driver).
 *
 * Extends [Ad7706Full], the shared AD770x driver, with per-channel configuration, all eight PGA gains,
 * unipolar/bipolar selection, buffered/unbuffered analog inputs, all four
 * output rates within the mclkHz family, self- and system-calibration, direct
 * access to the 24-bit calibration coefficients, standby/wakeup power control,
 * and an optional hardware reset pin.
 *
 * The AD7705 is the 2-channel version of the AD7706 (same register map, access protocol
 * and calibration), so it reuses the AD7706 driver with two channels.
 */
class Ad7705Full @JvmOverloads constructor(
    connection: Connection,
    vref: Float,
    mclkHz: Int,
    resetPin: Ad7705ResetPin? = null,
) : Ad7706Full(connection, vref, mclkHz, resetPin?.let { pin -> Ad7706ResetPin { pin.set(it) } }) {

    companion object {
        /** Master clock frequency, see [Ad7706Minimal.MCLK_1MHZ]. */
        const val MCLK_1MHZ = Ad7706Minimal.MCLK_1MHZ
        /** Master clock frequency, see [Ad7706Minimal.MCLK_2MHZ]. */
        const val MCLK_2MHZ = Ad7706Minimal.MCLK_2MHZ
        /** Master clock frequency, see [Ad7706Minimal.MCLK_2_4576MHZ]. */
        const val MCLK_2_4576MHZ = Ad7706Minimal.MCLK_2_4576MHZ
        /** Master clock frequency, see [Ad7706Minimal.MCLK_4_9152MHZ]. */
        const val MCLK_4_9152MHZ = Ad7706Minimal.MCLK_4_9152MHZ
        const val GAIN_1 = Ad7706Full.GAIN_1
        const val GAIN_2 = Ad7706Full.GAIN_2
        const val GAIN_4 = Ad7706Full.GAIN_4
        const val GAIN_8 = Ad7706Full.GAIN_8
        const val GAIN_16 = Ad7706Full.GAIN_16
        const val GAIN_32 = Ad7706Full.GAIN_32
        const val GAIN_64 = Ad7706Full.GAIN_64
        const val GAIN_128 = Ad7706Full.GAIN_128
    }

    override val channels: Int get() = 2
}
