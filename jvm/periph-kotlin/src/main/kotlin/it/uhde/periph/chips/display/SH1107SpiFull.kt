package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * SH1107 over 4-wire SPI — full driver (see [SH1107Full]; `readStatus()` and `readPage()` throw
 * [UnsupportedOperationException] because SPI is write-only).
 *
 * @param connection display connection
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 8..128
 * @param internalDcdc true for the internal charge pump
 */
class SH1107SpiFull(
    connection: DisplayConn,
    width: Int = 128,
    height: Int = HEIGHT,
    internalDcdc: Boolean = true,
) : SH1107Full(MonoOledSpiBus(connection, 128), width, height, internalDcdc)
