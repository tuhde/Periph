package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * SH1107 over 4-wire SPI — minimal driver.
 *
 * Same framebuffer, drawing and initialisation as [SH1107Minimal], driven through a display connection (CS, D/C = A0,
 * RES optional, no BUSY). The chip must be strapped for 4-wire SPI (IM0 = IM1 = IM2 = 0), SPI mode 0, up to 2 MHz.
 * Every command byte, including arguments, is sent with D/C low; RAM data with D/C high. SPI cannot read:
 * `readStatus()` / `readPage()` of [SH1107SpiFull] throw [UnsupportedOperationException].
 *
 * @param connection display connection
 * @param width visible columns, 1..128
 * @param height rows, a multiple of 8, 8..128
 * @param internalDcdc true for the internal charge pump
 */
class SH1107SpiMinimal(
    connection: DisplayConn,
    width: Int = 128,
    height: Int = HEIGHT,
    internalDcdc: Boolean = true,
) : SH1107Minimal(MonoOledSpiBus(connection, 128), width, height, internalDcdc)
