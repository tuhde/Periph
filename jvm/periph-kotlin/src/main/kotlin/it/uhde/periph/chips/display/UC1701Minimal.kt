package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * UC1701x 132 x 65 monochrome dot-matrix LCD controller-driver — minimal driver (4-wire SPI).
 *
 * Drives a monochrome LCD (by default the 102 x 64 EA DOGS102) over SPI mode 0 through a display connection (CS,
 * D/C = CD, RES = RST, no BUSY). The chip cannot be read, so initialisation cannot detect a missing display. All
 * drawing goes into a framebuffer of `width * height / 8` bytes; [show] sends it page by page.
 *
 * The LCD drive voltage is `V = K[ratio] * (1 - (63 - contrast) / 162) * 1.68 V` with K = 3.77..8.14. It must stay
 * under 11.5 V, so ratio 5 allows contrast up to 62, ratio 6 up to 48 and ratio 7 up to 37. A 128 x 64 module needs
 * at least width 128 and a matching column offset (commonly 0, unverified).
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
open class UC1701Minimal(
    connection: DisplayConn,
    width: Int = 102,
    height: Int = ST756xCore.HEIGHT,
    columnOffset: Int = 30,
    bias: Int = 9,
    resistorRatio: Int = 7,
    contrast: Int = 16,
    segReverse: Boolean = true,
    comReverse: Boolean = false,
) : ST756xCore(
    MonoOledSpiBus(connection, ST756xCore.WIDTH), ST756xVariant.UC1701, width, height, columnOffset, bias, resistorRatio,
    contrast, 0, segReverse, comReverse,
)
