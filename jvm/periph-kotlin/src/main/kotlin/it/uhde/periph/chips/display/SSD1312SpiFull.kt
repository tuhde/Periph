package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * SSD1312 over 4-wire SPI — full driver (see [SSD1312Full]).
 *
 * @param connection display connection
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 16..64
 * @param externalVcc true when the board supplies VCC (the charge pump stays off)
 * @param internalIref true to select the internal IREF
 */
class SSD1312SpiFull(
    connection: DisplayConn,
    width: Int = 128,
    height: Int = HEIGHT,
    externalVcc: Boolean = false,
    internalIref: Boolean = false,
) : SSD1312Full(MonoOledSpiBus(connection), width, height, externalVcc, internalIref)
