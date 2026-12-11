package it.uhde.periph.chips.adc_dac

import groovy.transform.CompileStatic

import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * ADS1013 12-bit I²C ADC with a fixed ±2.048&nbsp;V range (Texas Instruments) — minimal
 * interface.
 *
 * <p>Smallest member of the ADS101x family: one input ({@code AIN0} − {@code AIN1}), no PGA, no
 * multiplexer, no comparator and no {@code ALERT/RDY} pin. Registers are 16-bit, big-endian,
 * addressed through a persistent Address Pointer. Four selectable addresses ({@code 0x48}–
 * {@code 0x4B}) via the {@code ADDR} strap. The chip has no ID register, so the constructor
 * performs no I²C traffic.
 *
 * <p>Defaults: 1600&nbsp;SPS, single-shot. The whole Config word is written for every conversion.
 *
 * <p>Implementation shared with the ADS111x family ({@link ADS111xBase}, 12-bit variant).
 */
@CompileStatic
class ADS1013Minimal extends ADS111xBase {
    /**
     * Construct the driver; makes no bus traffic.
     *
     * @param connection I²C register connection pointing at the device (0x48–0x4B)
     */
    public ADS1013Minimal(RegisterConnection connection) {
        super(connection, true)
    }

    /**
     * Run a single-shot conversion of AIN0 − AIN1.
     *
     * @return signed 16-bit code (−32768…32767)
     * @throws IOException on bus error
     */
    public int readRaw() throws IOException {
        return convert(0)
    }

    /**
     * Run a single-shot conversion and return volts (raw × 62.5&nbsp;µV at the default range).
     *
     * @return voltage AIN0 − AIN1 in V
     * @throws IOException on bus error
     */
    public double readVoltage() throws IOException {
        return readRaw() * 0.001
    }
}
