package it.uhde.periph.chips.adc_dac;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * ADS1014 12-bit I²C ADC with PGA and programmable comparator (Texas Instruments) — minimal
 * interface.
 *
 * <p>Single-input ({@code AIN0} − {@code AIN1}) ΔΣ ADC with internal reference and oscillator.
 * Registers are 16-bit, big-endian, addressed through a persistent Address Pointer. Four
 * selectable addresses ({@code 0x48}–{@code 0x4B}) via the {@code ADDR} strap. The chip has no ID
 * register, so the constructor performs no I²C traffic.
 *
 * <p>Defaults: ±2.048&nbsp;V range (1&nbsp;mV/LSB), 1600&nbsp;SPS, single-shot, comparator
 * disabled. The whole Config word is written for every conversion.
 *
 * <p>Implementation shared with the ADS111x family ({@link ADS111xBase}, 12-bit variant).
 */
public class ADS1014Minimal extends ADS111xBase {
    /**
     * Construct the driver. Performs no I²C traffic.
     *
     * @param connection configured I²C connection pointing at the device (0x48–0x4B)
     */
    public ADS1014Minimal(RegisterConnection connection) {
        super(connection, true);
    }

    /**
     * Run one single-shot conversion of {@code AIN0} − {@code AIN1}.
     *
     * <p>Writes the whole Config word with {@code OS} = 1, polls {@code OS} until the chip is idle
     * again, then reads {@code CONVERSION}.
     *
     * @return 12-bit two's-complement code, −2048…2047
     * @throws IOException on bus error
     */
    public int readRaw() throws IOException {
        return convert(0);
    }

    /**
     * Run one single-shot conversion and convert it to volts.
     *
     * @return voltage {@code AIN0} − {@code AIN1} in volts ({@code raw × full-scale / 2048})
     * @throws IOException on bus error
     */
    public double readVoltage() throws IOException {
        return readRaw() * doLsb();
    }
}
