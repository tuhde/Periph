package it.uhde.periph.chips.adc_dac;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * AD7705 — 2-channel, 16-bit sigma-delta ADC with SPI interface (minimal driver).
 *
 * <p>Reads calibrated voltage from Channel 1 with sensible defaults. The
 * driver uses the chip's two-phase register-access protocol (Communication
 * Register write followed by the data transfer within one CS assertion) and
 * polls the {@code 0/DRDY} bit of the Communication Register over SPI
 * rather than requiring a dedicated DRDY GPIO.
 *
 * <p>Sensible defaults baked in at construction:
 * <ul>
 *   <li>Channel 1 (AIN1) selected.</li>
 *   <li>Gain 1, bipolar, analog input buffer bypassed.</li>
 *   <li>50 Hz output rate on a 2.4576/4.9152 MHz clock, or 20 Hz on 1/2 MHz.</li>
 *   <li>Self-calibration of Channel 1 runs once at construction.</li>
 * </ul>
 *
 * <p>Full configuration control, per-channel calibration, and direct access
 * to the 24-bit calibration coefficients are in {@link Ad7705Full}.
 *
 * @param connection SPI connection bound to the device (Mode 3, ≤5 MHz).
 * @param vref       externally-supplied reference voltage in V (REF IN(+) − REF IN(−)).
 * @param mclkHz     master clock frequency in Hz; one of 1 000 000, 2 000 000,
 *                  2 457 600, or 4 915 200.
 *
 * <p>The AD7705 is the 2-channel version of the AD7706 (same register map, access protocol
 * and calibration), so it reuses the AD7706 driver with two channels.
 */
public class Ad7705Minimal extends Ad7706Minimal {

    /**
     * Construct the driver and run the Initialization Sequence (Clock Register,
     * self-calibrate Channel 1).
     *
     * @param connection SPI connection bound to the device.
     * @param vref       reference voltage in V.
     * @param mclkHz     master clock frequency in Hz.
     * @throws IOException on SPI error or if {@code mclkHz} is not one of the four
     *                     supported frequencies.
     */
    public Ad7705Minimal(Connection connection, float vref, int mclkHz) throws IOException {
        super(connection, vref, mclkHz);
    }

    @Override
    protected int channels() {
        return 2;
    }
}
