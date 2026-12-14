package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * UC1701x LCD controller-driver — full driver (4-wire SPI).
 *
 * The methods of [UC1701Minimal] and [ST756xFullOps] plus the resistor ratio and temperature compensation. `sleep()`
 * enters power save; before cutting power call `sendCommand(0xE2)` and wait 3 ms so the LCD capacitors discharge.
 *
 * @param connection display connection (CS, D/C, RES)
 * @param width visible columns, 1..132
 * @param height rows, a multiple of 8, 8..64
 * @param columnOffset first SEG output wired to the panel; columnOffset + width at most 132
 * @param bias LCD bias, 7 (1/7) or 9 (1/9)
 * @param resistorRatio voltage regulator resistor ratio code, 0..7
 * @param contrast electronic volume, 0..63 (within the VLCD limit)
 * @param segReverse reverse the SEG direction
 * @param comReverse reverse the COM direction
 * @throws IllegalArgumentException if a setting is out of range
 * @throws IOException if a transfer fails
 */
open class UC1701Full(
    connection: DisplayConn,
    width: Int = 102,
    height: Int = ST756xCore.HEIGHT,
    columnOffset: Int = 30,
    bias: Int = 9,
    resistorRatio: Int = 7,
    contrast: Int = 16,
    segReverse: Boolean = true,
    comReverse: Boolean = false,
) : UC1701Minimal(connection, width, height, columnOffset, bias, resistorRatio, contrast, segReverse, comReverse), ST756xFullOps {

    override val core: ST756xCore
        get() = this

    /**
     * Set the regulator resistor ratio (coarse contrast).
     *
     * @param ratio ratio code 0..7
     * @throws IllegalArgumentException if ratio is out of range or the contrast exceeds the VLCD limit of the new ratio
     * @throws IOException if a transfer fails
     */
    fun setResistorRatio(ratio: Int) {
        applyRatioCode(ratio)
    }

    /**
     * Set the temperature compensation of the LCD voltage.
     *
     * @param percentPerC -0.05 or -0.11 (percent per degree Celsius)
     * @throws IllegalArgumentException for any other value
     * @throws IOException if a transfer fails
     */
    fun setTempCompensation(percentPerC: Double) {
        require(percentPerC == -0.05 || percentPerC == -0.11) { "percentPerC must be -0.05 or -0.11" }
        apc0 = if (percentPerC == -0.11) 0x90 else 0x10
        command(ST756xCore.CMD_APC0, apc0)
    }
}
