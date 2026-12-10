package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn

/**
 * SSD1327 over 4-wire SPI — minimal driver.
 *
 * Same framebuffer and initialisation as [SSD1327Minimal], driven through a display connection (CS, D/C, RES
 * optional, no BUSY). The chip must be strapped for 4-wire SPI (BS[2:0] = 000), SPI mode 0, up to 4 MHz. Every
 * command byte, including its parameters, is sent with D/C low; RAM data with D/C high.
 *
 * @param connection display connection
 * @param width visible columns, even, 2..128
 * @param height rows, 16..128
 * @param remap value for the `0xA0` re-map command
 */
class SSD1327SpiMinimal(
    connection: DisplayConn,
    width: Int = 128,
    height: Int = HEIGHT,
    remap: Int = 0x00,
) : SSD1327Minimal(MonoOledSpiBus(connection, 128), width, height, remap)
