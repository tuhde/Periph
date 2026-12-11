package it.uhde.periph.chips.adc_dac

import it.uhde.periph.connection.RegisterConnection

/**
 * ADS1013 12-bit I²C ADC with a fixed ±2.048 V range (Texas Instruments) —
 * minimal interface.
 *
 * Smallest member of the ADS101x family: one input (`AIN0` − `AIN1`), no PGA,
 * no multiplexer, no comparator and no `ALERT/RDY` pin. Registers are 16-bit,
 * big-endian, addressed through a persistent Address Pointer. Four selectable
 * addresses (0x48–0x4B) via the `ADDR` strap. The chip has no ID register, so
 * construction performs no I²C traffic.
 *
 * Defaults: 1600 SPS, single-shot. The whole Config word is written for every
 * conversion.
 *
 * @param connection configured I²C connection bound to the device (0x48–0x4B)
 *
 * Implementation shared with the ADS111x family ([ADS111xBase], 12-bit variant).
 */
open class ADS1013Minimal(connection: RegisterConnection) : ADS111xBase(connection, true) {

    companion object {
        /** Default I²C address (`ADDR` = GND). Valid range 0x48–0x4B. */
        const val DEFAULT_ADDRESS = 0x48

        // Reserved bits written at their reset values: 000010 in 14:9, 00011 in 4:0.

        const val LSB = 0.001
    }

    /**
     * Run one single-shot conversion of `AIN0` − `AIN1`. Writes the whole
     * Config word with `OS` = 1, polls `OS` until the chip is idle again, then
     * reads `CONVERSION`.
     *
     * @return 12-bit two's-complement code, −2048…2047
     */
    fun readRaw(): Int = convert(0)

    /**
     * Run one single-shot conversion and convert it to volts.
     *
     * @return voltage `AIN0` − `AIN1` in volts (`raw × 0.001`)
     */
    open fun readVoltage(): Double = readRaw() * 0.001
}
