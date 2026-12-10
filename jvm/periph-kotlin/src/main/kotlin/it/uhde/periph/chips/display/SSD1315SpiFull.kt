package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * SSD1315 over 4-wire SPI — full driver (see [SSD1315Full]).
 *
 * @param connection display connection
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 16..64
 * @param externalVcc true when the board supplies VCC (the charge pump stays off)
 * @param internalIref [IREF_EXTERNAL], [IREF_19_UA] or [IREF_30_UA]
 */
class SSD1315SpiFull(
    connection: DisplayConn,
    width: Int = 128,
    height: Int = HEIGHT,
    externalVcc: Boolean = false,
    internalIref: Int = SSD1315Minimal.IREF_EXTERNAL,
) : SSD1315Full(MonoOledSpiBus(connection), width, height, externalVcc, internalIref)
