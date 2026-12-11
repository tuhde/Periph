package it.uhde.periph.chips.adc_dac

import it.uhde.periph.connection.Connection

/**
 * AD7705 — 2-channel, 16-bit sigma-delta ADC with SPI interface (minimal driver).
 *
 * Reads calibrated voltage from Channel 1 with sensible defaults. The driver
 * uses the chip's two-phase register-access protocol (Communication Register
 * write followed by the data transfer within one CS assertion) and polls the
 * 0/DRDY bit of the Communication Register over SPI rather than requiring a
 * dedicated DRDY GPIO.
 *
 * Sensible defaults baked in at construction: Channel 1 selected, gain 1,
 * bipolar, unbuffered analog input, 50 Hz output rate on a 2.4576/4.9152 MHz
 * clock (or 20 Hz on 1/2 MHz), with Channel 1 self-calibrated once.
 *
 * @property connection SPI connection bound to the device.
 * @property vref externally-supplied reference voltage in V.
 * @property mclkHz master clock frequency in Hz.
 *
 * The AD7705 is the 2-channel version of the AD7706 (same register map, access protocol
 * and calibration), so it reuses the AD7706 driver with two channels.
 */
open class Ad7705Minimal(
    connection: Connection,
    vref: Float,
    mclkHz: Int,
) : Ad7706Minimal(connection, vref, mclkHz) {
    companion object {
        /** Master clock frequency 1 MHz. */
        const val MCLK_1MHZ      = Ad7706Minimal.MCLK_1MHZ
        /** Master clock frequency 2 MHz. */
        const val MCLK_2MHZ      = Ad7706Minimal.MCLK_2MHZ
        /** Master clock frequency 2.4576 MHz. */
        const val MCLK_2_4576MHZ = Ad7706Minimal.MCLK_2_4576MHZ
        /** Master clock frequency 4.9152 MHz. */
        const val MCLK_4_9152MHZ = Ad7706Minimal.MCLK_4_9152MHZ
    }

    override val channels: Int get() = 2
}
