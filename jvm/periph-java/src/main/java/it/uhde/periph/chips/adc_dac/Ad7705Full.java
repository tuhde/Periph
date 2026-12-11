package it.uhde.periph.chips.adc_dac;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * AD7705 — 2-channel, 16-bit sigma-delta ADC with SPI interface (full driver).
 *
 * <p>Extends {@link Ad7706Full}, the shared AD770x driver, with per-channel configuration, all eight
 * PGA gains, unipolar/bipolar selection, buffered/unbuffered analog inputs,
 * all four output rates within the {@code mclkHz} family, self- and
 * system-calibration, direct access to the 24-bit calibration coefficients,
 * standby/wakeup power control, and an optional hardware reset pin.
 *
 * <p>The AD7705 is the 2-channel version of the AD7706 (same register map, access protocol
 * and calibration), so it reuses the AD7706 driver with two channels.
 */
public class Ad7705Full extends Ad7706Full {

    /**
     * Construct and initialise the AD7705.
     *
     * @param connection SPI connection bound to the device.
     * @param vref       reference voltage in V.
     * @param mclkHz     master clock frequency in Hz.
     * @param resetPin   Optional hardware RESET pin; may be {@code null}.
     * @throws IOException on SPI error.
     */
    public Ad7705Full(Connection connection, float vref, int mclkHz, OutputPin resetPin) throws IOException {
        super(connection, vref, mclkHz, resetPin == null ? null : (Ad7706Full.OutputPin) resetPin::set);
    }

    /**
     * Construct and initialise the AD7705 without a hardware reset pin.
     *
     * @param connection SPI connection bound to the device.
     * @param vref       reference voltage in V.
     * @param mclkHz     master clock frequency in Hz.
     * @throws IOException on SPI error.
     */
    public Ad7705Full(Connection connection, float vref, int mclkHz) throws IOException {
        super(connection, vref, mclkHz);
    }

    @Override
    protected int channels() {
        return 2;
    }

    /**
     * Hardware RESET line driver — abstracts a digital output pin.
     */
    public interface OutputPin {
        /**
         * Drive the pin.
         * @param high {@code true} to drive high, {@code false} to drive low.
         * @throws IOException on GPIO error.
         */
        void set(boolean high) throws IOException;
    }
}
