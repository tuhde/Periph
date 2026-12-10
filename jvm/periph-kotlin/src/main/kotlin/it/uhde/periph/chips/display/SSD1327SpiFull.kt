package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * SSD1327 over 4-wire SPI — full driver (see [SSD1327Full]).
 *
 * @param connection display connection
 * @param width visible columns, even, 2..128
 * @param height rows, 16..128
 * @param remap value for the `0xA0` re-map command
 */
class SSD1327SpiFull(
    connection: DisplayConn,
    width: Int = 128,
    height: Int = HEIGHT,
    remap: Int = 0x00,
) : SSD1327Full(MonoOledSpiBus(connection, 128), width, height, remap)
