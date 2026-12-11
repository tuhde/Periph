package it.uhde.periph.chips.adc_dac

import groovy.transform.CompileStatic
import it.uhde.periph.connection.RegisterConnection

/**
 * AD5251 — dual 64-position I²C digital potentiometer with EEMEM (Analog
 * Devices) — minimal interface.
 *
 * <p>Two independent 3-terminal potentiometers (A, W, B) usable as voltage
 * dividers or 2-terminal rheostats. The chip has no register map: the
 * instruction byte works as a one-byte register pointer (RDAC1 = {@code 0x01}
 * for channel 0, RDAC3 = {@code 0x03} for channel 1), so the driver uses a
 * {@link RegisterConnection} with a 1-byte register width. The I²C address is
 * 0x2C–0x2F (AD1, AD0 pins). Wipers power up from EEMEM (midscale 32 until a
 * value is stored).
 *
 * <p>Resistances follow {@code R_WB = D/64 · RAB + RW}.
 *
 * <p>The AD5251 is the 64-position version of the AD5252 (same instruction set,
 * quick commands and EEMEM), so it reuses the AD5252 driver.
 */
@CompileStatic
class AD5251Minimal extends AD5252Minimal {

    /** Default end-to-end resistance RAB in Ω (50 kΩ part). */
    public static final double DEFAULT_RAB = 50000.0d

    /**
     * Construct the driver with the default 50 kΩ / 75 Ω resistance model.
     * Performs no bus traffic.
     *
     * @param connection configured I²C connection bound to the device (0x2C–0x2F)
     */
    AD5251Minimal(RegisterConnection connection) {
        this(connection, DEFAULT_RAB, DEFAULT_RW)
    }

    /**
     * Construct the driver. Performs no bus traffic (the chip has no identity
     * register and needs no initialisation).
     *
     * @param connection configured I²C connection bound to the device (0x2C–0x2F)
     * @param rAb        end-to-end resistance RAB in Ω
     * @param rWiper     wiper resistance RW in Ω
     */
    AD5251Minimal(RegisterConnection connection, double rAb, double rWiper) {
        super(connection, rAb, rWiper)
    }

    @Override
    protected int positions() {
        return 64
    }

    @Override
    protected String chipName() {
        return 'AD5251'
    }
}
