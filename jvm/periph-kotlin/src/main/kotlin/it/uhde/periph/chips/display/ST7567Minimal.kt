package it.uhde.periph.chips.display

import it.uhde.periph.connection.Connection

/**
 * ST7567 LCD controller-driver — minimal driver (I2C, ST7567A / ST7567S).
 *
 * [ST7565Minimal] with the ST7567 defaults and booster levels. I2C has no reset line: initialisation starts with a
 * software reset. Over SPI use [ST7567SpiMinimal].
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
open class ST7567Minimal protected constructor(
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
) : ST7565Minimal(bus, true, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse) {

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
}
