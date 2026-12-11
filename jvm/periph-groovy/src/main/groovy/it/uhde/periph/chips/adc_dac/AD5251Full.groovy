package it.uhde.periph.chips.adc_dac

import groovy.transform.CompileStatic
import it.uhde.periph.connection.RegisterConnection

/**
 * AD5251 — full interface: extends {@link AD5251Minimal} with ratio and W–A
 * helpers, quick commands (±1 step, ±6 dB), EEMEM store/restore/reset, user
 * EEMEM and the factory RAB tolerance. Methods taking a channel have an
 * overload without it that addresses both channels. EEMEM writes poll with the
 * NOP quick command until the chip acknowledges again (timeout 100 ms).
 *
 * <p>The AD5251 is the 64-position version of the AD5252 (same instruction set,
 * quick commands and EEMEM), so it reuses the AD5252 driver.
 */
@CompileStatic
class AD5251Full extends AD5252Full {

    /** Default end-to-end resistance RAB in Ω (50 kΩ part). */
    public static final double DEFAULT_RAB = AD5251Minimal.DEFAULT_RAB

    /**
     * Construct the driver with the default 50 kΩ / 75 Ω resistance model.
     *
     * @param connection configured I²C connection bound to the device (0x2C–0x2F)
     */
    AD5251Full(RegisterConnection connection) {
        super(connection, DEFAULT_RAB, DEFAULT_RW)
    }

    /**
     * Construct the driver.
     *
     * @param connection configured I²C connection bound to the device (0x2C–0x2F)
     * @param rAb        end-to-end resistance RAB in Ω
     * @param rWiper     wiper resistance RW in Ω
     */
    AD5251Full(RegisterConnection connection, double rAb, double rWiper) {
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
