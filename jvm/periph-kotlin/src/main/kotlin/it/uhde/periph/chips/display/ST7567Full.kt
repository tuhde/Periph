package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * ST7567 LCD controller-driver — full driver (I2C, ST7567A / ST7567S).
 *
 * Every [ST7565Full] method plus [setNLine] and [setHighPower], which only the ST7567A silicon has. Over SPI use
 * [ST7567SpiFull].
 *
 * @param bus transport (use the public constructor with a [Connection])
 * @param width visible columns, 1..132
 * @param height rows, a multiple of 8, 8..64
 * @param columnOffset first SEG output wired to the panel; columnOffset + width at most 132
 * @param bias LCD bias, 7 (1/7) or 9 (1/9)
 * @param regulationRatio voltage regulator resistor ratio, 3.0..6.5 in steps of 0.5
 * @param contrast electronic volume, 0..63
 * @param booster booster level, 4 or 5
 * @param segReverse reverse the SEG direction
 * @param comReverse reverse the COM direction
 * @throws IllegalArgumentException if a setting is out of range
 * @throws IOException if a transfer fails
 */
open class ST7567Full protected constructor(
    bus: MonoOledBus,
    width: Int,
    height: Int,
    columnOffset: Int,
    bias: Int,
    regulationRatio: Double,
    contrast: Int,
    booster: Int,
    segReverse: Boolean,
    comReverse: Boolean,
) : ST7565Full(bus, true, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse) {

    /** Construct on an I2C connection at 0x3C..0x3F (modules usually use 0x3F) and initialise the panel. */
    constructor(
        connection: Connection,
        width: Int = 128,
        height: Int = HEIGHT,
        columnOffset: Int = 0,
        bias: Int = 9,
        regulationRatio: Double = 5.0,
        contrast: Int = 32,
        booster: Int = 4,
        segReverse: Boolean = false,
        comReverse: Boolean = true,
    ) : this(MonoOledI2cBus(connection), width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse)

    /**
     * Set N-line inversion over 1..32 lines, 0 = frame inversion (ST7567A only).
     *
     * @throws IOException if a transfer fails
     */
    fun setNLine(lines: Int) {
        require(lines in 0..32) { "lines must be 0..32" }
        nLineCount = lines
        if (lines > 0) command(0x85, lines - 1)
        else command(0x84)
    }

    /**
     * Switch the high-power mode through the extension command set (ST7567A only).
     *
     * @throws IOException if a transfer fails
     */
    fun setHighPower(on: Boolean) {
        highPowerMode = on
        command(0xFF, if (on) 0x6B else 0x64, 0xFE)
    }
}
