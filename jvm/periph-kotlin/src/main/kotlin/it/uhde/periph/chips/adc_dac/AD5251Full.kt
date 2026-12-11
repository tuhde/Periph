package it.uhde.periph.chips.adc_dac

import it.uhde.periph.connection.RegisterConnection

/**
 * AD5251 — full interface: extends [AD5251Minimal] with ratio and W–A helpers,
 * quick commands (±1 step, ±6 dB), EEMEM store/restore/reset, user EEMEM and
 * the factory RAB tolerance. Quick-command channel arguments are `Int?`:
 * `null` addresses both channels. EEMEM writes poll with the NOP quick command
 * until the chip acknowledges again (timeout 100 ms).
 *
 * The AD5251 is the 64-position version of the AD5252 (same instruction set,
 * quick commands and EEMEM), so it reuses the AD5252 driver.
 *
 * @param connection configured I²C connection bound to the device (0x2C–0x2F)
 * @param rAb        end-to-end resistance RAB in Ω
 * @param rWiper     wiper resistance RW in Ω
 */
class AD5251Full(
    connection: RegisterConnection,
    rAb: Double = DEFAULT_RAB,
    rWiper: Double = DEFAULT_RW,
) : AD5252Full(connection, rAb, rWiper) {

    companion object {
        /** Default 7-bit I²C address (AD1 = AD0 = GND); 0x2C–0x2F are possible. */
        const val DEFAULT_ADDRESS = AD5251Minimal.DEFAULT_ADDRESS

        /** Default end-to-end resistance RAB in Ω (50 kΩ part). */
        const val DEFAULT_RAB = AD5251Minimal.DEFAULT_RAB

        /** Default wiper resistance RW in Ω (typical). */
        const val DEFAULT_RW = AD5251Minimal.DEFAULT_RW
    }

    override val positions: Int get() = 64

    override val chipName: String get() = "AD5251"
}
