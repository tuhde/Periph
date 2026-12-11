package it.uhde.periph.chips.adc_dac

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection

/**
 * AD7705 — 2-channel, 16-bit sigma-delta ADC with SPI interface (minimal driver).
 *
 * Reads calibrated voltage from Channel 1 with sensible defaults. The driver
 * uses the chip's two-phase register-access protocol and polls the 0/DRDY bit
 * of the Communication Register over SPI rather than requiring a dedicated
 * DRDY GPIO.
 *
 * Sensible defaults baked in at construction: Channel 1 selected, gain 1,
 * bipolar, unbuffered analog input, 50 Hz output rate on a 2.4576/4.9152 MHz
 * clock (or 20 Hz on 1/2 MHz), with Channel 1 self-calibrated once.
 *
 * <p>The AD7705 is the 2-channel version of the AD7706 (same register map, access protocol
 * and calibration), so it reuses the AD7706 driver with two channels.
 */
@CompileStatic
class Ad7705Minimal extends Ad7706Minimal {

    /**
     * Construct and initialise the AD7705.
     * @param connection SPI connection bound to the device.
     * @param vref reference voltage in V.
     * @param mclkHz master clock frequency in Hz.
     */
    Ad7705Minimal(Connection connection, float vref, int mclkHz) {
        super(connection, vref, mclkHz)
    }

    @Override
    protected int channels() {
        return 2
    }
}
