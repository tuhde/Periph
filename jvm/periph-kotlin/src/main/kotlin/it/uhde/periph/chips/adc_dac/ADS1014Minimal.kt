package it.uhde.periph.chips.adc_dac

import it.uhde.periph.connection.RegisterConnection

/**
 * ADS1014 12-bit I²C ADC with PGA and programmable comparator (Texas
 * Instruments) — minimal interface.
 *
 * Single-input (`AIN0` − `AIN1`) ΔΣ ADC with internal reference and
 * oscillator. Registers are 16-bit, big-endian, addressed through a
 * persistent Address Pointer. Four selectable addresses (0x48–0x4B) via the
 * `ADDR` strap. The chip has no ID register, so construction performs no I²C
 * traffic.
 *
 * Defaults: ±2.048 V range (1 mV/LSB), 1600 SPS, single-shot, comparator
 * disabled. The whole Config word is written for every conversion.
 *
 * @param connection configured I²C connection bound to the device (0x48–0x4B)
 *
 * Implementation shared with the ADS111x family ([ADS111xBase], 12-bit variant).
 */
open class ADS1014Minimal(connection: RegisterConnection) : ADS111xBase(connection, true) {

    companion object {
        /** Default I²C address (`ADDR` = GND). Valid range 0x48–0x4B. */
        const val DEFAULT_ADDRESS = 0x48

        /** Interrupt source: a conversion finished. */
        const val SOURCE_CONVERSION_READY = 0x01

        /** Interrupt source: the result is beyond the comparator thresholds. */
        const val SOURCE_COMPARATOR = 0x02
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
     * @return voltage `AIN0` − `AIN1` in volts (`raw × full-scale / 2048`)
     */
    open fun readVoltage(): Double = readRaw() * doLsb()
}
