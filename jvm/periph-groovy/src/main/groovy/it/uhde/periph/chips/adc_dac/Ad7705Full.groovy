package it.uhde.periph.chips.adc_dac

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection

/**
 * Hardware RESET line driver — abstracts a digital output pin.
 */
@FunctionalInterface
interface Ad7705ResetPin {
    /**
     * Drive the pin.
     * @param high true to drive high, false to drive low.
     */
    void set(boolean high)
}

/**
 * AD7705 — 2-channel, 16-bit sigma-delta ADC with SPI interface (full driver).
 *
 * Extends Ad7706Full, the shared AD770x driver, with per-channel configuration, all eight PGA gains,
 * unipolar/bipolar selection, buffered/unbuffered analog inputs, all four
 * output rates within the mclkHz family, self- and system-calibration,
 * direct access to the 24-bit calibration coefficients, standby/wakeup
 * power control, and an optional hardware reset pin.
 *
 * <p>The AD7705 is the 2-channel version of the AD7706 (same register map, access protocol
 * and calibration), so it reuses the AD7706 driver with two channels.
 */
@CompileStatic
class Ad7705Full extends Ad7706Full {

    /** Construct with an optional hardware reset pin. */
    Ad7705Full(Connection connection, float vref, int mclkHz, Ad7705ResetPin resetPin) {
        super(connection, vref, mclkHz, resetPin == null ? null : ({ boolean high -> resetPin.set(high) } as Ad7706ResetPin))
    }

    /** Construct without a hardware reset pin. */
    Ad7705Full(Connection connection, float vref, int mclkHz) {
        super(connection, vref, mclkHz)
    }

    @Override
    protected int channels() {
        return 2
    }
}
