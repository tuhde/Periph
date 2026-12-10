package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * SSD1309 over 4-wire SPI — minimal driver (see [SSD1309Minimal]). SPI mode 0, up to 10 MHz (4 MHz recommended).
 *
 * @param connection display connection
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 16..64
 * @param externalVcc must be true
 */
class SSD1309SpiMinimal(
    connection: DisplayConn,
    width: Int = 128,
    height: Int = HEIGHT,
    externalVcc: Boolean = true,
) : SSD1309Minimal(MonoOledSpiBus(connection), width, height, externalVcc)
