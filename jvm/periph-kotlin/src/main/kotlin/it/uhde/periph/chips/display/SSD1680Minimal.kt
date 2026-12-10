package it.uhde.periph.chips.display

import it.uhde.periph.connection.DisplayConn
import java.io.IOException

/**
 * SSD1680 black/white/red e-paper controller — minimal driver.
 *
 * Drives an electrophoretic panel of up to 176 source x 296 gate outputs. The
 * driver keeps the picture in framebuffers and sends it on [show], which writes
 * both RAM planes and runs a full update (0x22 + 0x20) with the OTP waveform.
 * [show] blocks until BUSY is low again (several seconds, about 15 s for
 * three-colour panels).
 *
 * The connection is a [DisplayConn], which owns CS#, D/C#, RES# and BUSY (see
 * `specs/transport_display.md`). RES# and BUSY must be wired; BUSY is active
 * high. Give the connection a reset pulse of at least 10 000 µs. Every command
 * is sent with the CS# hold requested.
 *
 * The constructor runs the initialisation sequence; the panel picture is left
 * unchanged until [show].
 *
 * @param connection display connection
 * @param width pixels per row, a multiple of 8, 8..176
 * @param height rows, 1..296 (264 for the 2.7inch e-Paper (B) V2)
 * @param busyTimeoutMs limit for every BUSY wait in milliseconds, `<= 0` for no limit
 * @throws IllegalArgumentException if width or height is out of range
 * @throws IOException if the bus fails or BUSY never goes low
 */
open class SSD1680Minimal @JvmOverloads constructor(
    connection: DisplayConn,
    width: Int = MAX_WIDTH,
    height: Int = MAX_HEIGHT,
    busyTimeoutMs: Long = 30_000L,
) : SSD1681Minimal(connection, width, height, busyTimeoutMs, MAX_WIDTH, MAX_HEIGHT) {

    companion object {
        const val BLACK = SSD1681Minimal.BLACK
        const val WHITE = SSD1681Minimal.WHITE
        const val RED = SSD1681Minimal.RED
        const val MODE_COLOR = SSD1681Minimal.MODE_COLOR
        const val MODE_BW = SSD1681Minimal.MODE_BW
        const val MAX_WIDTH = 176
        const val MAX_HEIGHT = 296
        const val CMD_UPDATE_CTRL1 = 0x21
    }

    override val chipName: String get() = "SSD1680"
}
