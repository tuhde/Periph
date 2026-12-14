package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * NT7534 LCD controller-driver — full driver (4-wire SPI).
 *
 * The methods of [NT7534Minimal] and [ST756xFullOps] plus the resistor ratio and N-line inversion.
 *
 * @param connection display connection (CS, D/C, RES)
 * @param width visible columns, 1..132
 * @param height rows, a multiple of 8, 8..64
 * @param columnOffset first SEG output wired to the panel; columnOffset + width at most 132
 * @param bias LCD bias, 7 (1/7) or 9 (1/9)
 * @param resistorRatio voltage regulator resistor ratio code, 0..7
 * @param contrast electronic volume, 0..63
 * @param segReverse reverse the SEG direction
 * @param comReverse reverse the COM direction
 * @throws IllegalArgumentException if a setting is out of range
 * @throws IOException if a transfer fails
 */
open class NT7534Full(
    connection: DisplayConn,
    width: Int = 128,
    height: Int = ST756xCore.HEIGHT,
    columnOffset: Int = 0,
    bias: Int = 9,
    resistorRatio: Int = 4,
    contrast: Int = 32,
    segReverse: Boolean = false,
    comReverse: Boolean = true,
) : NT7534Minimal(connection, width, height, columnOffset, bias, resistorRatio, contrast, segReverse, comReverse), ST756xFullOps {

    override val core: ST756xCore
        get() = this

    /**
     * Set the regulator resistor ratio (coarse contrast).
     *
     * @param ratio ratio code 0..7
     * @throws IllegalArgumentException if ratio is out of range
     * @throws IOException if a transfer fails
     */
    fun setResistorRatio(ratio: Int) {
        applyRatioCode(ratio)
    }

    /**
     * Set N-line inversion.
     *
     * @param lines 1..32 lines, or 0 for frame inversion
     * @throws IllegalArgumentException if lines is out of range
     * @throws IOException if a transfer fails
     */
    fun setNLine(lines: Int) {
        require(lines in 0..32) { "lines must be 0..32" }
        nLineCount = lines
        if (lines > 0) command(0x85, lines - 1)
        else command(0x84)
    }
}
