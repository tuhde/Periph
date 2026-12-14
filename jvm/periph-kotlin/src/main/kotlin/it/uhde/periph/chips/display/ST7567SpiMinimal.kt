package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * ST7567 over 4-wire SPI — minimal driver (see [ST7567Minimal]).
 *
 * @param connection display connection (CS, D/C = A0, RES = RSTB)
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
class ST7567SpiMinimal(
    connection: DisplayConn,
    width: Int = 128,
    height: Int = ST7565Minimal.HEIGHT,
    columnOffset: Int = 0,
    bias: Int = 9,
    regulationRatio: Double = 5.0,
    contrast: Int = 32,
    booster: Int = 4,
    segReverse: Boolean = false,
    comReverse: Boolean = true,
) : ST7567Minimal(MonoOledSpiBus(connection, ST7565Minimal.WIDTH), width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse)
