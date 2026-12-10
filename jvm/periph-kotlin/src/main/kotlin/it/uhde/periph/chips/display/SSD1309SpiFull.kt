package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * SSD1309 over 4-wire SPI — full driver (see [SSD1309Full]).
 *
 * @param connection display connection
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 16..64
 * @param externalVcc must be true
 */
class SSD1309SpiFull(
    connection: DisplayConn,
    width: Int = 128,
    height: Int = HEIGHT,
    externalVcc: Boolean = true,
) : SSD1309Full(MonoOledSpiBus(connection), width, height, externalVcc)
