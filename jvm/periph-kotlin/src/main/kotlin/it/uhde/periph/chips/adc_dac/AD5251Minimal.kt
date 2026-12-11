package it.uhde.periph.chips.adc_dac

import it.uhde.periph.connection.RegisterConnection

/**
 * AD5251 — dual 64-position I²C digital potentiometer with EEMEM (Analog
 * Devices) — minimal interface.
 *
 * Two independent 3-terminal potentiometers (A, W, B) usable as voltage
 * dividers or 2-terminal rheostats. The chip has no register map: the
 * instruction byte works as a one-byte register pointer (RDAC1 = `0x01` for
 * channel 0, RDAC3 = `0x03` for channel 1), so the driver uses a
 * [RegisterConnection] with a 1-byte register width. The I²C address is
 * 0x2C–0x2F (AD1, AD0 pins). Wipers power up from EEMEM (midscale 32 until a
 * value is stored).
 *
 * Resistances follow `R_WB = D/64 · RAB + RW`.
 *
 * The AD5251 is the 64-position version of the AD5252 (same instruction set,
 * quick commands and EEMEM), so it reuses the AD5252 driver.
 *
 * @param connection configured I²C connection bound to the device (0x2C–0x2F)
 * @param rAb        end-to-end resistance RAB in Ω (default 50 kΩ part)
 * @param rWiper     wiper resistance RW in Ω (default 75 Ω, typical)
 */
open class AD5251Minimal(
    connection: RegisterConnection,
    rAb: Double = DEFAULT_RAB,
    rWiper: Double = DEFAULT_RW,
) : AD5252Minimal(connection, rAb, rWiper) {

    companion object {
        /** Default 7-bit I²C address (AD1 = AD0 = GND); 0x2C–0x2F are possible. */
        const val DEFAULT_ADDRESS = AD5252Minimal.DEFAULT_ADDRESS

        /** Default end-to-end resistance RAB in Ω (50 kΩ part). */
        const val DEFAULT_RAB = 50000.0

        /** Default wiper resistance RW in Ω (typical). */
        const val DEFAULT_RW = AD5252Minimal.DEFAULT_RW
    }

    override val positions: Int get() = 64

    override val chipName: String get() = "AD5251"
}
